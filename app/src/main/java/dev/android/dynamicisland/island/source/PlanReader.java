package dev.android.dynamicisland.island.source;

import dev.android.dynamicisland.island.model.Plan;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Finds the assistant's plan in what the Claude and ChatGPT apps receive. */
final class PlanReader {
    /** A Claude Code session as a message describes it: its plan (null without one) and whether Claude is at work. */
    record Session(Plan plan, boolean working) {}

    private PlanReader() {}

    /**
     * The session a Claude message describes, or null. Field numbers of Claude 1.261225.19: 1.1.2 is the session, its 3
     * is 2 while Claude works, its 16 the plan: 3 what it is doing, 4 each step (1 title, 2 state, 7 set on the steps of
     * an earlier plan).
     */
    static Session claude(byte[] message) {
        try {
            for (byte[] update : messages(message, 1)) {
                for (byte[] body : messages(update, 1)) {
                    for (byte[] session : messages(body, 2)) {
                        if (!text(session, 1).startsWith("cse_")) continue;
                        List<byte[]> plans = messages(session, 16);
                        return new Session(plans.isEmpty() ? null : claudePlan(plans.get(0)), number(session, 3) == 2);
                    }
                }
            }
        } catch (IndexOutOfBoundsException notThisLayout) {
            // another kind of message
        }
        return null;
    }

    private static Plan claudePlan(byte[] plan) {
        List<String> steps = new ArrayList<>();
        List<Integer> states = new ArrayList<>();
        for (byte[] step : messages(plan, 4)) {
            if (number(step, 7) != 0 || text(step, 1).isBlank()) continue;
            steps.add(text(step, 1));
            states.add((int) number(step, 2));
        }
        return plan(steps, states, text(plan, 3));
    }

    /**
     * The plan ChatGPT sends to its "turn_plan" tool, or null.
     * shortcut: written after Codex's update_plan arguments, never seen in a real reply; check once ChatGPT sends one.
     */
    static Plan chatGpt(String event) {
        if (event == null || !event.contains("\"turn_plan")) return null;
        try {
            JSONObject message = new JSONObject(event).getJSONObject("v").getJSONObject("message");
            if (!message.optString("recipient").startsWith("turn_plan")) return null;
            JSONObject content = message.getJSONObject("content");
            JSONArray parts = content.optJSONArray("parts");
            JSONArray list = new JSONObject(parts == null ? content.getString("text") : parts.getString(0)).getJSONArray("plan");
            List<String> steps = new ArrayList<>();
            List<Integer> states = new ArrayList<>();
            for (int i = 0; i < list.length(); i++) {
                JSONObject step = list.getJSONObject(i);
                steps.add(step.getString("step"));
                states.add(switch (step.optString("status")) {
                    case "completed" -> Plan.DONE;
                    case "in_progress" -> Plan.DOING;
                    default -> Plan.TODO;
                });
            }
            return plan(steps, states, "");
        } catch (JSONException noPlan) {
            return null;
        }
    }

    private static Plan plan(List<String> steps, List<Integer> states, String now) {
        return steps.isEmpty() ? null : new Plan(steps.toArray(new String[0]),
                states.stream().mapToInt(Integer::intValue).toArray(), now.isBlank() ? null : now);
    }

    // ---- protobuf: a field is a tag (number and kind), then a number or a length and that many bytes ----

    private static List<byte[]> messages(byte[] in, int field) {
        List<byte[]> out = new ArrayList<>();
        read(in, field, out);
        return out;
    }

    private static String text(byte[] in, int field) {
        List<byte[]> found = messages(in, field);
        return found.isEmpty() ? "" : new String(found.get(0), StandardCharsets.UTF_8);
    }

    private static long number(byte[] in, int field) { return read(in, field, new ArrayList<>()); }

    /** Adds the field's byte values to {@code bytes} and returns its number, 0 when it has none. */
    private static long read(byte[] in, int field, List<byte[]> bytes) {
        long number = 0;
        int[] at = {0};
        while (at[0] < in.length) {
            long tag = varint(in, at);
            boolean wanted = tag >>> 3 == field;
            switch ((int) tag & 7) {
                case 0 -> {
                    long value = varint(in, at);
                    if (wanted) number = value;
                }
                case 1 -> at[0] += 8;
                case 2 -> {
                    long length = varint(in, at);
                    if (length < 0 || length > in.length - at[0]) throw new IndexOutOfBoundsException();
                    if (wanted) bytes.add(java.util.Arrays.copyOfRange(in, at[0], at[0] + (int) length));
                    at[0] += (int) length;
                }
                case 5 -> at[0] += 4;
                default -> throw new IndexOutOfBoundsException();
            }
        }
        return number;
    }

    private static long varint(byte[] in, int[] at) {
        long value = 0;
        for (int shift = 0; shift < 64; shift += 7) {
            byte next = in[at[0]++];
            value |= (long) (next & 0x7F) << shift;
            if (next >= 0) return value;
        }
        throw new IndexOutOfBoundsException();
    }
}
