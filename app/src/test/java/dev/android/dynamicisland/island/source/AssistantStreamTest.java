package dev.android.dynamicisland.island.source;

import static org.junit.Assert.assertEquals;

import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

public class AssistantStreamTest {
    private final List<String> log = new ArrayList<>();
    private final AssistantStream stream = new AssistantStream(new AssistantStream.Sink() {
        @Override public void step(String tool) { log.add("step:" + tool); }
        @Override public void done() { log.add("done"); }
    });

    @Test public void toolThinkingAndEndAcrossSplitChunks() {
        stream.feed("event: content_block_start\ndata: {\"type\":\"content_block_start\",\"content_block\":{\"type\":\"thin");
        stream.feed("king\"}}\n\ndata: {\"type\":\"content_block_start\",\"content_block\":{\"type\":\"tool_use\",\"id\":\"x\",\"name\":\"web_search\"}}\n");
        stream.feed("data: {\"type\":\"content_block_delta\",\"delta\":{\"type\":\"input_json_delta\"}}\ndata: {\"type\":\"message_stop\"}\n");
        assertEquals(List.of("step:null", "step:web_search", "done"), log);
    }

    @Test public void chatGptDoneMarkerAndPlainTextIgnored() {
        stream.feed("data: {\"v\":\"hello\"}\n: ping\ndata: [DONE]\n");
        assertEquals(List.of("done"), log);
    }

    @Test public void prettyNames() {
        assertEquals("Web search", AssistantStream.pretty("web_search"));
    }
}
