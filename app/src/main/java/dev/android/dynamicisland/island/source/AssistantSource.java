package dev.android.dynamicisland.island.source;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.RemoteException;
import android.os.SystemClock;
import dev.android.dynamicisland.island.IslandText;
import dev.android.dynamicisland.island.model.IslandItem;
import dev.android.dynamicisland.island.model.Plan;
import dev.android.dynamicisland.settings.ModuleSettings;
import dev.android.dynamicisland.xposed.XLog;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Island card for the Claude and ChatGPT apps: working, its plan or else the steps it takes, and a short "done". */
public final class AssistantSource {
    private static final long DONE_MS = 4_000;
    /** A reply that sends nothing for this long is taken as gone (the app was killed mid-stream). */
    private static final long STALE_MS = 120_000;
    /** shortcut: an answer given on another device is not seen while Claude is not connected, so a question ends here at the latest. */
    private static final long QUESTION_MS = 30 * 60_000;
    /** How long Claude has to take an answer given on the card before it is opened instead. */
    private static final long ANSWER_MS = 4_000;

    private static final class State {
        boolean working;
        String[] steps = new String[0];
        Plan plan;
        String question;
        String[] options;
        /** Lives as long as the app's process. */
        IBinder token;
        boolean gone;
        long at;
        /** The app's icon, read again with each reply so it follows an updated app. */
        android.graphics.drawable.Drawable mark;
    }

    private final Context ctx;
    private final Handler main;
    private final Runnable onChange;
    private final Map<String, State> apps = new ConcurrentHashMap<>();
    private boolean registered;
    private final Runnable expiry;
    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            String sender = getSentFromPackage();
            String app = intent.getStringExtra(AssistantBridge.APP);
            if (sender == null || !sender.equals(app) || !known(app)) return;
            update(app, intent);
        }
    };

    void update(String app, Intent intent) {
        State state = apps.computeIfAbsent(app, key -> new State());
        boolean wasWorking = state.working;
        state.working = intent.getBooleanExtra(AssistantBridge.WORKING, false);
        String[] steps = intent.getStringArrayExtra(AssistantBridge.STEPS);
        state.steps = steps == null ? new String[0] : steps;
        String[] plan = intent.getStringArrayExtra(AssistantBridge.PLAN);
        int[] states = intent.getIntArrayExtra(AssistantBridge.PLAN_STATES);
        state.plan = plan == null || states == null || plan.length == 0 || plan.length != states.length ? null
                : new Plan(plan, states, intent.getStringExtra(AssistantBridge.PLAN_NOW));
        state.question = intent.getStringExtra(AssistantBridge.QUESTION);
        state.options = intent.getStringArrayExtra(AssistantBridge.OPTIONS);
        state.at = SystemClock.uptimeMillis();
        watch(app, state, intent.getExtras() == null ? null : intent.getExtras().getBinder(AssistantBridge.TOKEN));
        if (!wasWorking) state.mark = null;
        onChange.run();
    }

    /** Learns when the app's process ends, which it cannot tell itself. */
    private void watch(String app, State state, IBinder token) {
        state.gone = false;
        if (token == null || token.equals(state.token)) return;
        try {
            // an old token's end no longer matters once a newer one is here
            token.linkToDeath(() -> main.post(() -> {
                if (state.token == token) gone(app, state);
            }), 0);
            state.token = token;
        } catch (RemoteException dead) {
            gone(app, state);
        }
    }

    private void gone(String app, State state) {
        state.token = null;
        state.gone = true;
        if (state.question == null) apps.remove(app, state); // a question still waits in the conversation
        onChange.run();
    }

    public AssistantSource(Context ctx, Handler main, Runnable onChange) {
        this.ctx = ctx;
        this.main = main;
        this.onChange = onChange;
        expiry = onChange::run;
    }

    private static boolean known(String app) {
        return AssistantBridge.CLAUDE.equals(app) || AssistantBridge.CHATGPT.equals(app);
    }

    /** Called at start-up and whenever the settings reload. */
    public void syncSettings() {
        if (!ModuleSettings.assistantCard()) {
            if (registered) {
                try { ctx.unregisterReceiver(receiver); } catch (RuntimeException ignored) { }
            }
            registered = false;
            apps.clear();
            return;
        }
        if (registered) return;
        try {
            ctx.registerReceiver(receiver, new IntentFilter(AssistantBridge.ACTION), null, main, Context.RECEIVER_EXPORTED);
            registered = true;
        } catch (RuntimeException error) {
            XLog.once("AssistantSource.register", error);
        }
    }

    public void collect(List<IslandItem> out) {
        if (!registered || !ModuleSettings.assistantCard()) return;
        long now = SystemClock.uptimeMillis();
        long next = Long.MAX_VALUE;
        for (Map.Entry<String, State> entry : apps.entrySet()) {
            State state = entry.getValue();
            long left = state.at + (state.question != null ? QUESTION_MS : state.working ? STALE_MS : DONE_MS) - now;
            if (left <= 0 || state.steps == null) continue;
            next = Math.min(next, left);
            boolean claude = AssistantBridge.CLAUDE.equals(entry.getKey());
            IslandItem item = new IslandItem("event:assistant:" + entry.getKey());
            item.kind = IslandItem.Kind.EVENT;
            item.eventLayout = IslandItem.EventLayout.STATUS;
            item.packageName = entry.getKey();
            item.title = claude ? "Claude" : "ChatGPT";
            item.subtitle = state.question != null ? state.question
                    : state.working ? current(state) : IslandText.get(ctx, "island_assistant_done");
            if (state.question != null) item.description = state.question;
            else if (state.working && state.plan != null) item.plan = state.plan;
            else if (state.working && state.steps.length > 1) item.description = java.util.Arrays.stream(state.steps).map(this::label).collect(java.util.stream.Collectors.joining("\n"));
            if (state.question != null) {
                String pkg = entry.getKey();
                String question = state.question;
                if (state.options == null || state.options.length == 0) {
                    item.actions.add(new IslandItem.Action(IslandText.get(ctx, "island_assistant_answer"), null, null, () -> open(pkg), false));
                } else {
                    for (String option : state.options) {
                        item.actions.add(new IslandItem.Action(option, null, null, () -> answer(pkg, question, option), false));
                    }
                }
            }
            if (state.mark == null) state.mark = claude ? claudeMark() : icon(entry.getKey());
            if (state.mark != null) {
                item.icon = new dev.android.dynamicisland.island.graphics.FixedColourIcon(state.mark, claude ? Integer.valueOf(0xFFD97757) : null)
                        .pulsing(state.working && !state.gone && state.question == null && !ModuleSettings.stillIcons());
            }
            item.iconIsImage = true;
            item.cardIcon = item.icon;
            item.postTime = state.at;
            item.assistantFirst = ModuleSettings.assistantFirst();
            out.add(item);
        }
        // nothing else may refresh the island when a card's time is up
        main.removeCallbacks(expiry);
        if (next != Long.MAX_VALUE) main.postDelayed(expiry, next + 50);
    }

    private void answer(String pkg, String question, String option) {
        ctx.sendBroadcast(new Intent(AssistantBridge.ACTION_ANSWER).setPackage(pkg).addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                .putExtra(AssistantBridge.QUESTION, question).putExtra(AssistantBridge.ANSWER, option));
        main.postDelayed(() -> {
            State state = apps.get(pkg);
            if (state != null && question.equals(state.question)) open(pkg);
        }, ANSWER_MS);
    }

    private void open(String pkg) {
        android.content.Intent launch = ctx.getPackageManager().getLaunchIntentForPackage(pkg);
        if (launch != null) ctx.startActivity(launch.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    private CharSequence current(State state) {
        if (state.plan != null) return state.plan.now() != null ? state.plan.now() : state.plan.steps()[state.plan.current()];
        if (state.steps.length == 0) return IslandText.get(ctx, "island_assistant_working");
        return label(state.steps[state.steps.length - 1]);
    }

    /** A step as shown: empty while thinking, "web" for ChatGPT's search tool, otherwise the app's own words. */
    private String label(String step) {
        if (step.isEmpty()) return IslandText.get(ctx, "island_assistant_thinking");
        return step.equalsIgnoreCase("web") ? IslandText.get(ctx, "island_assistant_searching") : step;
    }

    /**
     * Claude's own mark, read from the app's resources so it follows the installed version and
     * not the launcher icon, which a user may have replaced. Falls back to a starburst drawn here when the app has no
     * resource by that name (an update renamed it).
     */
    private android.graphics.drawable.Drawable claudeMark() {
        try {
            android.content.res.Resources res = ctx.getPackageManager().getResourcesForApplication(AssistantBridge.CLAUDE);
            int id = res.getIdentifier("claude_spark_icon", "drawable", AssistantBridge.CLAUDE);
            android.graphics.drawable.Drawable mark = id == 0 ? null : res.getDrawable(id, null);
            if (mark != null) return mark;
        } catch (PackageManager.NameNotFoundException | RuntimeException error) {
            XLog.once("AssistantSource.mark", error);
        }
        return new dev.android.dynamicisland.island.graphics.StarburstIcon(0xFFD97757);
    }

    private android.graphics.drawable.Drawable icon(String pkg) {
        try {
            return ctx.getPackageManager().getApplicationIcon(pkg);
        } catch (PackageManager.NameNotFoundException | RuntimeException error) {
            return null;
        }
    }
}
