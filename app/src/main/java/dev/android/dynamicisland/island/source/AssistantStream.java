package dev.android.dynamicisland.island.source;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads the server-sent events of a Claude or ChatGPT reply, one chunk at a time, and tells a sink what the assistant
 * is doing. Only what the island shows is picked out: the tools being used, thinking, and the end of the reply.
 */
public final class AssistantStream {
    public interface Sink {
        /** A step began: the tool's name, or null while the assistant is thinking. */
        void step(String tool);

        void done();
    }

    private static final int MAX_LINE = 64 * 1024;
    private static final Pattern NAME = Pattern.compile("\"name\"\\s*:\\s*\"([^\"]{1,60})\"");
    private final StringBuilder line = new StringBuilder();
    private boolean skipping;
    private final Sink sink;

    public AssistantStream(Sink sink) {
        this.sink = sink;
    }

    public void feed(CharSequence chunk) {
        for (int i = 0; i < chunk.length(); i++) {
            char c = chunk.charAt(i);
            if (c == '\n') {
                if (!skipping) handle(line.toString());
                line.setLength(0);
                skipping = false;
            } else if (!skipping) {
                if (line.length() >= MAX_LINE) { line.setLength(0); skipping = true; }
                else line.append(c);
            }
        }
    }

    private void handle(String raw) {
        if (!raw.startsWith("data:")) return;
        String data = raw.substring(5).trim();
        if (data.equals("[DONE]") || data.contains("\"message_stop\"")) {
            sink.done();
        } else if (data.contains("\"content_block_start\"")) {
            if (data.contains("\"thinking\"")) {
                sink.step(null);
            } else if (data.contains("\"tool_use\"")) {
                Matcher name = NAME.matcher(data);
                sink.step(name.find() ? name.group(1) : "tool");
            }
        }
    }

    /** "web_search" becomes "Web search". */
    public static String pretty(String tool) {
        if (tool == null || tool.isEmpty()) return "";
        String text = tool.replace('_', ' ').replace('-', ' ').trim();
        return Character.toUpperCase(text.charAt(0)) + text.substring(1);
    }
}
