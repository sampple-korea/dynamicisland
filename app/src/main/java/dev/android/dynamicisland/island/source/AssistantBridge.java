package dev.android.dynamicisland.island.source;

import android.app.BroadcastOptions;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import de.robv.android.xposed.XC_MethodHook;
import dev.android.dynamicisland.island.model.Plan;
import dev.android.dynamicisland.xposed.Refl;
import dev.android.dynamicisland.xposed.XLog;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.zip.GZIPInputStream;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

/**
 * Runs inside the Claude and ChatGPT apps and tells System UI when the assistant is working, which tools it uses and
 * when it is done. ChatGPT collects a reply in one coroutine, watched from its launch to its end. Claude streams its
 * reply as length-prefixed protobuf messages, read where the app unframes them. Both places are looked up in the
 * installed APK by {@link DexScan}, as every update renames them.
 */
public final class AssistantBridge {
    public static final String CLAUDE = "com.anthropic.claude";
    public static final String CHATGPT = "com.openai.chatgpt";
    static final String ACTION = "dev.android.dynamicisland.ASSISTANT";
    static final String SYSTEM_UI = "com.android.systemui";
    static final String APP = "app";
    static final String WORKING = "working";
    static final String STEPS = "steps";
    /** The plan's steps, their states (see {@link Plan}) and what is being done now. */
    static final String PLAN = "plan";
    static final String PLAN_STATES = "plan_states";
    static final String PLAN_NOW = "plan_now";
    static final String QUESTION = "question";
    /** The answers the open question offers, when they fit on buttons. */
    static final String OPTIONS = "options";
    /** A binder of this process: System UI learns from it when the app is closed. */
    static final String TOKEN = "token";
    /** From System UI to Claude: press {@link #ANSWER} for {@link #QUESTION}. */
    static final String ACTION_ANSWER = "dev.android.dynamicisland.ASSISTANT_ANSWER";
    static final String ANSWER = "answer";
    private static final int MAX_OPTIONS = 3;
    private static final int MAX_STEPS = 3;
    /** Created where Claude unframes its messages, when the stream breaks off. Not renamed by updates so far. */
    private static final String CLAUDE_CUT_SHORT = "Lcom/anthropic/claude/networking/rpc/contract/StreamCutShortException;";
    /** The name ChatGPT gives the coroutine that collects a reply. */
    private static final String CHATGPT_REPLY = "ConversationCoordinator/streamConversation";
    /** Only the ChatGPT method that takes a reply's events apart mentions this. */
    private static final String CHATGPT_EVENTS = "delta_encoding";
    private static final String QUESTION_JSON = "{\"questions\":[";
    private static final int MAX_FRAME = 1 << 20;
    /** A reply that goes quiet for this long is over, whether or not its stream said so. */
    private static final long IDLE_MS = 6_000;
    /** The same while a step of a plan runs: one long command sends nothing until it ends. */
    private static final long PLAN_IDLE_MS = 15 * 60_000;
    /** While a reply runs, say so again this often so System UI does not time it out. */
    private static final long REFRESH_MS = 60_000;

    private static final Handler HANDLER = new Handler(Looper.getMainLooper());
    private static final Binder ALIVE = new Binder();
    private static String app;
    /** The replies under way, oldest first. */
    static final List<Run> runs = new ArrayList<>();
    private static final Runnable REFRESH = new Runnable() {
        @Override public void run() {
            synchronized (AssistantBridge.class) {
                if (runs.isEmpty()) return;
                // An open question is left alone: System UI decides how long it stays.
                for (Run run : runs) if (run.question == null) { report(); break; }
                HANDLER.postDelayed(this, REFRESH_MS);
            }
        }
    };

    private AssistantBridge() {}

    public static void install(String pkg, ClassLoader cl) {
        app = pkg;
        // reading the APK takes a moment: not on the thread that starts the app
        new Thread(() -> {
            try {
                Context application = (Context) awaitApplication();
                String apk = application.getApplicationInfo().sourceDir;
                boolean claude = CLAUDE.equals(pkg);
                if (claude) listenForAnswers(application);
                DexScan.Target target = DexScan.inApk(apk, claude
                        ? dex -> dex.creatingAndCalling(CLAUDE_CUT_SHORT, "readInt") : dex -> dex.callTakingString(CHATGPT_REPLY));
                int hooked = target == null ? 0 : claude ? hookClaudeFrames(cl, target) : hookChatGptLaunch(cl, target);
                XLog.i("assistant hooks (" + pkg + "): " + hooked + " at " + target);
                if (!claude) {
                    DexScan.Target events = DexScan.inApk(apk, dex -> dex.loadingString(CHATGPT_EVENTS));
                    XLog.i("assistant events (" + pkg + "): " + (events == null ? 0 : hookChatGptEvents(cl, events)) + " at " + events);
                }
            } catch (Exception | LinkageError error) {
                XLog.e("assistant hooks (" + pkg + ")", error);
            }
        }, "island-assistant").start();
    }

    /** The module loads before the app's Application exists. */
    private static Object awaitApplication() throws ReflectiveOperationException, InterruptedException {
        for (int i = 0; i < 100; i++) {
            Object application = Refl.callStatic(Class.forName("android.app.ActivityThread"), "currentApplication");
            if (application != null) return application;
            Thread.sleep(50);
        }
        throw new IllegalStateException("no application");
    }

    /** Only the system may send an answer: it presses a button in the user's name. */
    private static void listenForAnswers(Context application) {
        try {
            application.registerReceiver(new BroadcastReceiver() {
                @Override public void onReceive(Context context, Intent intent) {
                    answer(intent.getStringExtra(QUESTION), intent.getStringExtra(ANSWER));
                }
            }, new IntentFilter(ACTION_ANSWER), "android.permission.STATUS_BAR_SERVICE", HANDLER, Context.RECEIVER_EXPORTED);
        } catch (RuntimeException error) {
            XLog.once("assistant answers", error);
        }
    }

    private static void answer(String question, String answer) {
        if (question == null || answer == null) return;
        Run asking = null;
        synchronized (AssistantBridge.class) {
            for (Run run : runs) if (question.equals(run.question) && run.options.contains(answer)) asking = run;
        }
        if (asking == null) return;
        // Not under the lock: the press runs the app's own code.
        boolean pressed = AnswerPresser.press(question, answer);
        XLog.i("assistant answer " + (pressed ? "pressed" : "not pressed"));
        if (!pressed) return;
        synchronized (AssistantBridge.class) {
            if (asking.disconnected) {
                asking.finish();
            } else {
                asking.clearQuestion();
                report();
            }
        }
    }

    private static int hookChatGptEvents(ClassLoader cl, DexScan.Target events) {
        return Refl.hookAll(cl, events.className(), events.method(), new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam param) {
                for (Object arg : param.args) {
                    if (!(arg instanceof String event) || !event.startsWith("{")) continue;
                    String step = ChatGptEvents.step(event);
                    Plan plan = PlanReader.chatGpt(event);
                    if (step == null && plan == null) continue;
                    synchronized (AssistantBridge.class) {
                        // shortcut: an event does not say which reply it belongs to; matters once two run at a time
                        if (runs.isEmpty()) continue;
                        Run run = runs.get(runs.size() - 1);
                        if (plan != null) run.planned(plan);
                        if (step != null) run.step(step);
                    }
                }
            }
        });
    }

    /** Waits for the launch of the coroutine that collects a reply, then watches that kind of coroutine. */
    private static int hookChatGptLaunch(ClassLoader cl, DexScan.Target launch) {
        Set<Class<?>> watched = new HashSet<>();
        return Refl.hookAll(cl, launch.className(), launch.method(), new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam param) {
                if (!Arrays.asList(param.args).contains(CHATGPT_REPLY)) return;
                for (Object block : param.args) {
                    if (block == null || Refl.method(block.getClass(), "invokeSuspend", 1) == null) continue;
                    synchronized (watched) {
                        if (watched.add(block.getClass())) hookChatGptReply(block);
                    }
                }
            }
        });
    }

    private static void hookChatGptReply(Object block) {
        Object kind = coroutineKind(block);
        Map<Object, Run> replies = new IdentityHashMap<>();
        Refl.hookAll(block.getClass(), "invokeSuspend", new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam param) {
                if (!Objects.equals(kind, coroutineKind(param.thisObject))) return;
                synchronized (AssistantBridge.class) {
                    if (replies.containsKey(param.thisObject)) return;
                    Run run = new Run(null);
                    replies.put(param.thisObject, run);
                    run.begin();
                    XLog.i("assistant chatgpt reply started");
                }
            }

            @Override protected void afterHookedMethod(MethodHookParam param) {
                // A suspended coroutine still owns the reply. A final return or exception ends it.
                if (!param.hasThrowable() && param.getResult() instanceof Enum<?> marker
                        && marker.name().equals("COROUTINE_SUSPENDED")) return;
                synchronized (AssistantBridge.class) {
                    Run run = replies.remove(param.thisObject);
                    if (run == null) return;
                    run.finish();
                    XLog.i("assistant chatgpt reply ended");
                }
            }
        });
    }

    /** The app's compiler merges several coroutines into one class and tells them apart by a byte field. */
    static Object coroutineKind(Object coroutine) {
        for (Field field : coroutine.getClass().getDeclaredFields()) {
            if (field.getType() == byte.class && !Modifier.isStatic(field.getModifiers())) return Refl.get(coroutine, field.getName());
        }
        return null;
    }

    /**
     * Claude's reply arrives as length-prefixed messages: a flag byte, a 4-byte length and the message. The app decodes
     * each one straight from its source, so it is read here first, from a peek that leaves the app's own read untouched.
     */
    private static int hookClaudeFrames(ClassLoader cl, DexScan.Target unframe) {
        return Refl.hookAll(cl, unframe.className(), unframe.method(), new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam param) {
                byte[] message = null;
                Object source = source(param);
                if (source == null) return;
                try {
                    InputStream in = peek(source);
                    if (in == null) return;
                    message = readFrame(in);
                } catch (IOException | ReflectiveOperationException | RuntimeException error) {
                    XLog.once("assistant frame", error); // a broken stream: the app meets the same error itself
                }
                onClaudeFrame(source, message);
            }
        });
    }

    /** The stream the hooked method reads from: one of its arguments or its object's fields. */
    private static Object source(XC_MethodHook.MethodHookParam param) {
        List<Object> candidates = new ArrayList<>(Arrays.asList(param.args));
        if (param.thisObject != null) {
            for (Field field : param.thisObject.getClass().getDeclaredFields()) {
                if (!field.getType().isPrimitive()) candidates.add(Refl.get(param.thisObject, field.getName()));
            }
        }
        for (Object source : candidates) {
            if (source != null && Refl.method(source.getClass(), "readInt", 0) != null && Refl.method(source.getClass(), "peek", 0) != null) return source;
        }
        XLog.once("assistant frame source", new NoSuchFieldException("no source to read"));
        return null;
    }

    /** What is waiting in {@code source}, read without taking it from the app. */
    private static InputStream peek(Object source) throws ReflectiveOperationException {
        Object copy = Refl.call(source, "peek");
        if (copy != null) {
            for (Method method : copy.getClass().getMethods()) {
                if (method.getParameterCount() == 0 && method.getReturnType() == InputStream.class) return (InputStream) method.invoke(copy);
            }
        }
        XLog.once("assistant frame peek", new NoSuchMethodException("no stream to read"));
        return null;
    }

    /** The next message, unpacked; null when the stream ends; empty when it is too long to be worth a copy. */
    static byte[] readFrame(InputStream stream) throws IOException {
        DataInputStream in = new DataInputStream(stream);
        int flags = in.read();
        if (flags < 0 || (flags & 2) != 0) return null;
        int length = in.readInt();
        if (length < 0 || length > MAX_FRAME) return new byte[0];
        byte[] message = new byte[length];
        in.readFully(message);
        return (flags & 1) == 0 || length == 0 ? message : new GZIPInputStream(new ByteArrayInputStream(message)).readAllBytes();
    }

    /** {@code stream} tells replies that run at the same time apart. */
    static synchronized void onClaudeFrame(Object stream, byte[] message) {
        Run run = null;
        for (Run known : runs) if (known.stream != null && known.stream.get() == stream) run = known;
        if (message == null) {
            // Claude drops the connection seconds after the user leaves it; a question it asked still waits for them.
            if (run != null && run.question != null) run.disconnected = true;
            else if (run != null) run.finish();
            return;
        }
        if (!isReplyFrame(message)) return;
        if (run == null) run = new Run(stream);
        run.begin();
        PlanReader.Session session = PlanReader.claude(message);
        if (session != null) {
            run.sessionWorking = session.working();
            run.planned(session.plan());
        }
        run.reading(messageStrings(message));
        run.readOptions(message);
        // Back on line, Claude sends the question again if it is still open: the run that kept it is over.
        for (Run old : new ArrayList<>(runs.subList(0, runs.indexOf(run)))) {
            if (old.disconnected && (old.session == null || run.session == null || old.session.equals(run.session))) old.finish();
        }
        HANDLER.removeCallbacks(run.idle);
        // Claude goes quiet while it waits for an answer; that is not the end of the reply.
        if (run.question == null) HANDLER.postDelayed(run.idle, run.midPlan() ? PLAN_IDLE_MS : IDLE_MS);
    }

    /**
     * The text fields of one framed message. The message is protobuf: a text field is its length (one byte, or
     * two from 128 on) followed by that many printable bytes. shortcut: a heuristic, not a schema; a binary field that looks like one gives a stray string, which the callers ignore. A "ccr:" entry marks a
     * Claude Code session's message.
     */
    static List<String> messageStrings(byte[] bytes) {
        List<String> out = new ArrayList<>();
        if (new String(bytes, StandardCharsets.ISO_8859_1).contains("ccr:")) out.add("ccr:");
        for (int i = 0; i < bytes.length; i++) {
            int length = textLength(bytes, i);
            // A field's tag can pass for a length too; the real length, right after it, then reaches further.
            if (length == 0 || textLength(bytes, i + 1) >= Math.max(32, length)) continue;
            int start = i + lengthBytes(length);
            out.add(new String(bytes, start, length, StandardCharsets.UTF_8));
            i = start + length - 1;
        }
        return out;
    }

    /** The length at {@code at} when that many printable bytes follow it, else 0. */
    private static int textLength(byte[] bytes, int at) {
        int length = at < bytes.length ? bytes[at] & 0xFF : 0;
        if (length > 127) {
            int high = at + 1 < bytes.length ? bytes[at + 1] : 0;
            if (high < 1 || high > 7) return 0;
            length = (length & 0x7F) | high << 7;
        }
        int start = at + lengthBytes(length);
        if (length < 6 || start + length > bytes.length) return 0;
        for (int k = start; k < start + length; k++) if ((bytes[k] & 0xFF) < 32) return 0;
        return length;
    }

    private static int lengthBytes(int length) { return length > 127 ? 2 : 1; }

    /**
     * Only a reply's messages carry content-block ids ({@code cblk_}, {@code dgrp_}); other messages on the same stream
     * (limits, the conversation list) do not. The ids can sit anywhere in the message, after a long session id.
     */
    static boolean isReplyFrame(byte[] bytes) {
        String text = new String(bytes, StandardCharsets.ISO_8859_1);
        return text.contains("cblk_") || text.contains("dgrp_");
    }

    /** One streaming reply. */
    static final class Run {
        /** What the reply is read from; null for ChatGPT, whose replies are told apart by their coroutine. */
        final WeakReference<Object> stream;
        final List<String> steps = new ArrayList<>();
        /** Null without one, or when it was already over as the reply began. */
        Plan plan;
        boolean sessionWorking;
        /** The question Claude is waiting on, or null, and the answers it offers. */
        String question;
        List<String> options = List.of();
        /** The step label shown while the question is open; a different step means it was answered. */
        private String askLabel;
        /** Claude's id of the conversation, once a message has named it. */
        private String session;
        boolean started;
        boolean finished;
        boolean disconnected;
        private long updated;
        final Runnable idle = this::finish;

        Run(Object stream) {
            this.stream = stream == null ? null : new WeakReference<>(stream);
        }

        void begin() {
            synchronized (AssistantBridge.class) {
                if (started) return;
                started = true;
                updated = System.nanoTime();
                if (runs.isEmpty()) HANDLER.postDelayed(REFRESH, REFRESH_MS);
                runs.add(this);
                report();
            }
        }

        void planned(Plan now) {
            synchronized (AssistantBridge.class) {
                if (now == null || plan == null && now.complete()) return; // not every message repeats the plan
                plan = now;
                updated = System.nanoTime();
                report();
            }
        }

        boolean midPlan() { return sessionWorking && plan != null && !plan.complete(); }

        void clearQuestion() {
            question = null;
            options = List.of();
        }

        private boolean thinkingOver;
        /** The block whose messages are reasoning summaries; those of other blocks are the answer. */
        private String thinkingBlock;
        private final Set<String> seen = new HashSet<>();

        /**
         * A step is a display group: its "dgrp_" id, the message's id, then a label ("Searching the web"). A chat's
         * reasoning summaries follow in messages of their own, one phrase each, under the id of the thinking block.
         */
        void reading(List<String> strings) {
            // shortcut: a pending question sits right after the last "dgrp_" id: status label, tool label, the question,
            // then the tool name. An answered one has more strings in between. Layout of Claude 1.261211.19.
            for (String text : strings) if (session == null && text.startsWith("cse_")) session = text;
            int group = -1;
            for (int i = 0; i < strings.size(); i++) if (strings.get(i).startsWith("dgrp_")) group = i;
            int ask = group >= 0 && group + 4 < strings.size() && "AskUserQuestion".equals(strings.get(group + 4)) ? group + 4 : -1;
            synchronized (AssistantBridge.class) {
                String before = question;
                // Frames about the same question follow, some without its text: only a different step, or the end of
                // the reply, clears it.
                if (ask > 0) {
                    if (!strings.get(ask - 1).equals(question)) clearQuestion();
                    question = strings.get(ask - 1);
                    askLabel = AssistantStream.pretty(strings.get(group + 1));
                }
                if (!Objects.equals(before, question)) report();
            }
            int at = labelIndex(strings);
            if (strings.contains("ccr:")) {
                if (at > 0) step(strings.get(at));
                return;
            }
            if (at > 0) {
                thinkingOver = true;
                String id = strings.get(at - 2);
                boolean thinking = strings.get(at).equals("Thinking");
                if (thinking) {
                    for (int i = 1; i < strings.size(); i++) {
                        if (strings.get(i).equals(id) && strings.get(i - 1).startsWith("cblk_")) thinkingBlock = strings.get(i - 1);
                    }
                }
                // Later messages repeat the groups that are over.
                if (seen.add(id + strings.get(at))) step(thinking ? null : strings.get(at));
                return;
            }
            for (String text : strings) if (text.startsWith("dgrp_")) thinkingOver = true;
            boolean phrase = strings.size() == 3 && strings.get(1).startsWith("cblk_") && strings.get(2).contains(" ");
            if (phrase && (!thinkingOver || strings.get(1).equals(thinkingBlock))) step(strings.get(2));
        }

        /** The answers to the open question, from the tool's arguments. */
        void readOptions(byte[] message) {
            if (question == null || !options.isEmpty()) return;
            String text = new String(message, StandardCharsets.UTF_8);
            for (int at = text.indexOf(QUESTION_JSON); at >= 0; at = text.indexOf(QUESTION_JSON, at + 1)) {
                List<String> found = optionsOf(text.substring(at));
                if (found.isEmpty()) continue;
                options = found;
                report();
                return;
            }
        }

        /** Empty unless a press on one button answers the question: one question, one choice, few enough options. */
        private List<String> optionsOf(String json) {
            try {
                if (!(new JSONTokener(json).nextValue() instanceof JSONObject input)) return List.of();
                JSONArray questions = input.getJSONArray("questions");
                JSONObject asked = questions.getJSONObject(0);
                JSONArray choices = asked.getJSONArray("options");
                if (questions.length() != 1 || asked.optBoolean("multiSelect") || !question.equals(asked.getString("question"))
                        || choices.length() < 1 || choices.length() > MAX_OPTIONS) return List.of();
                List<String> labels = new ArrayList<>();
                for (int i = 0; i < choices.length(); i++) labels.add(choices.getJSONObject(i).getString("label"));
                return labels;
            } catch (JSONException cutShort) {
                return List.of();
            }
        }

        /** Where the first display group's label is, or -1. The same bytes also hold the tool's arguments, never read. */
        private static int labelIndex(List<String> strings) {
            for (int i = 2; i < strings.size(); i++) {
                String label = strings.get(i);
                if (strings.get(i - 2).startsWith("dgrp_") && strings.get(i - 1).matches("\\$?[0-9a-f]{8}-[0-9a-f]{4}-.*")
                        && !label.equalsIgnoreCase("Using tools") && !label.startsWith("dgrp_") && !label.startsWith("cblk_")) return i;
            }
            return -1;
        }

        void step(String tool) {
            synchronized (AssistantBridge.class) {
                // a stray length byte can leave a symbol in front of a label
                String text = tool == null ? "" : AssistantStream.pretty(tool).replaceFirst("^[^\\p{L}\\p{N}]+", "");
                updated = System.nanoTime();
                if (question != null && !text.equals(askLabel)) clearQuestion();
                if (!steps.isEmpty() && steps.get(steps.size() - 1).equals(text)) return;
                steps.add(text);
                while (steps.size() > MAX_STEPS) steps.remove(0);
            }
            report();
        }

        void finish() {
            synchronized (AssistantBridge.class) {
                if (!started || finished) return;
                finished = true;
                clearQuestion();
                runs.remove(this);
                HANDLER.removeCallbacks(idle);
                if (runs.isEmpty()) HANDLER.removeCallbacks(REFRESH);
                report();
            }
        }
    }

    /** The reply the card is about: one that waits for the user, else the one that moved last. */
    static synchronized Run shown() {
        Run shown = null;
        for (Run run : runs) {
            boolean asks = run.question != null;
            if (shown == null || (asks == (shown.question != null) ? run.updated >= shown.updated : asks)) shown = run;
        }
        return shown;
    }

    private static synchronized void report() {
        try {
            Object application = Refl.callStatic(Class.forName("android.app.ActivityThread"), "currentApplication");
            if (!(application instanceof Context context)) return;
            Run run = shown();
            Bundle extras = new Bundle();
            extras.putBinder(TOKEN, ALIVE);
            Intent intent = new Intent(ACTION).setPackage(SYSTEM_UI).putExtras(extras).putExtra(APP, app)
                    .putExtra(WORKING, run != null).putExtra(STEPS, run == null ? new String[0] : run.steps.toArray(new String[0]));
            if (run != null && run.plan != null) {
                intent.putExtra(PLAN, run.plan.steps()).putExtra(PLAN_STATES, run.plan.states()).putExtra(PLAN_NOW, run.plan.now());
            }
            if (run != null && run.question != null) intent.putExtra(QUESTION, run.question);
            if (run != null && !run.options.isEmpty()) intent.putExtra(OPTIONS, run.options.toArray(new String[0]));
            BroadcastOptions options = BroadcastOptions.makeBasic();
            options.setShareIdentityEnabled(true);
            context.sendBroadcast(intent, null, options.toBundle());
        } catch (ReflectiveOperationException | RuntimeException error) {
            XLog.once("assistant relay", error);
        }
    }
}
