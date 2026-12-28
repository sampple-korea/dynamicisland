package dev.android.dynamicisland.island.source;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Reads what ChatGPT is doing from the events of a streaming reply: whole messages, then patches to the last one. */
final class ChatGptEvents {
    private static final String THOUGHTS = "/message/content/thoughts";

    private static final String PLAN = "turn_plan";

    private ChatGptEvents() {}

    /** The step an event announces: a tool's name or a label, "" while thinking, null when it says nothing about that. */
    static String step(String json) {
        // Most events are pieces of the answer, many a second and up to 35 KB: not worth parsing.
        if (json == null || !json.contains("\"author\"") && !json.contains(THOUGHTS)) return null;
        try {
            JSONObject event = new JSONObject(json);
            Object value = event.opt("v");
            if (value instanceof JSONObject body && body.opt("message") instanceof JSONObject message) return message(message);
            if (value instanceof JSONArray patches && !event.optString("p").startsWith(THOUGHTS)) {
                String last = null;
                for (int i = 0; i < patches.length(); i++) {
                    String summary = patches.opt(i) instanceof JSONObject patch ? patched(patch) : null;
                    if (summary != null) last = summary;
                }
                return last;
            }
            return patched(event);
        } catch (JSONException error) {
            return null;
        }
    }

    private static String message(JSONObject message) {
        JSONObject author = message.optJSONObject("author");
        JSONObject content = message.optJSONObject("content");
        JSONObject metadata = message.optJSONObject("metadata");
        if (author == null || metadata != null && metadata.optBoolean("is_visually_hidden_from_conversation")) return null;
        String role = author.optString("role");
        if (role.equals("tool")) return PLAN.equals(tool(author, "name")) ? null : tool(author, "name");
        if (!role.equals("assistant")) return null;
        String recipient = tool(message, "recipient");
        if (PLAN.equals(recipient)) return null; // the card shows the plan itself
        if (recipient != null && !recipient.equals("all")) return recipient;
        if (content == null || !content.optString("content_type").equals("thoughts")) return null;
        String summary = summary(content.opt("thoughts"));
        return summary == null ? "" : summary;
    }

    /** "web.run" is the tool "web". */
    private static String tool(JSONObject from, String key) {
        String name = from.isNull(key) ? "" : from.optString(key).split("\\.", 2)[0].trim();
        return name.isEmpty() ? null : name;
    }

    private static String patched(JSONObject patch) {
        String path = patch.optString("p");
        if (!path.startsWith(THOUGHTS)) return null;
        Object value = patch.opt("v");
        // An appended piece of a summary is not a label.
        if (value instanceof String text) return path.endsWith("/summary") && !patch.optString("o").equals("append") ? label(text) : null;
        return summary(value);
    }

    /** The last summary in one thought or a list of them, or null. */
    private static String summary(Object thoughts) {
        if (thoughts instanceof JSONObject thought) return thought.isNull("summary") ? null : label(thought.optString("summary"));
        if (!(thoughts instanceof JSONArray list)) return null;
        for (int i = list.length() - 1; i >= 0; i--) {
            String summary = list.opt(i) instanceof JSONObject thought ? summary(thought) : null;
            if (summary != null) return summary;
        }
        return null;
    }

    private static String label(String text) {
        return text.isBlank() ? null : text.trim();
    }
}
