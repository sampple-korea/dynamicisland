package dev.android.dynamicisland.island.source;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.zip.GZIPOutputStream;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class AssistantBridgeTest {
    /** The sample: {@code unframe} creates a CutShort and calls readInt, {@code start} calls launch(scope, "sample/reply"). */
    @Test public void findsMethodsByWhatTheirCodeRefersTo() throws IOException {
        DexScan dex;
        try (InputStream in = getClass().getResourceAsStream("/dex-scan-sample.dex")) { dex = new DexScan(in.readAllBytes()); }
        assertEquals(new DexScan.Target("sample.Sample", "unframe"), dex.creatingAndCalling("Lsample/Sample$CutShort;", "readInt"));
        assertEquals(new DexScan.Target("sample.Sample", "launch"), dex.callTakingString("sample/reply"));
        assertNull(dex.creatingAndCalling("Lsample/Missing;", "readInt"));
        assertNull(dex.callTakingString("sample/missing"));
    }

    @Test public void readsPlainAndCompressedFramesAndTheEndOfTheStream() throws IOException {
        byte[] text = "cblk_1 hello".getBytes();
        assertArrayEquals(text, AssistantBridge.readFrame(frame(0, text)));
        ByteArrayOutputStream packed = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(packed)) { gzip.write(text); }
        assertArrayEquals(text, AssistantBridge.readFrame(frame(1, packed.toByteArray())));
        assertTrue(AssistantBridge.isReplyFrame(text));
        assertNull("end-of-stream message", AssistantBridge.readFrame(frame(2, text)));
        assertNull("closed stream", AssistantBridge.readFrame(new ByteArrayInputStream(new byte[0])));
    }

    @Test public void tellsMergedCoroutinesApart() {
        assertEquals((byte) 4, AssistantBridge.coroutineKind(new Object() { byte kind = 4; }));
        assertNull(AssistantBridge.coroutineKind(new Object()));
    }

    @Test public void readsLongTextWhole() {
        String phrase = "Comparing search results to pick the current ones";
        assertEquals(List.of("cblk_01XoQW819", phrase), AssistantBridge.messageStrings(fields("cblk_01XoQW819", phrase)));
    }

    /** The order of the messages of a chat reply that searches the web, Claude 1.261225.19. */
    @Test public void showsTheStepsOfAChatReply() {
        String message = MESSAGE;
        AssistantBridge.Run run = new AssistantBridge.Run(null);
        read(run, "1798471335265-0", "dgrp_search", message, "Cercando sul web", "dgrp_search", "cblk_search");
        read(run, "1798471336859-0", "dgrp_search", message, "Cercato sul web", "dgrp_search", "cblk_search");
        read(run, "1798471337660-0", "dgrp_think", message, "Thinking", "dgrp_search", message, "Cercato sul web", "cblk_think", "dgrp_think", "Sto pensando");
        assertEquals(List.of("Cercando sul web", "Cercato sul web", ""), run.steps);
        read(run, "1798471338401-0", "cblk_think", "Comparing search results to pick the current ones");
        List<String> all = List.of("Cercato sul web", "", "Comparing search results to pick the current ones");
        assertEquals(all, run.steps);
        read(run, "1798471343042-0", "dgrp_think", message, "Thinking", "dgrp_answer", message, "cblk_answer", "dgrp_answer");
        read(run, "1798471343171-0", "cblk_answer", "notizie recenti su Android");
        read(run, "1798471343458-0", "dgrp_search", message, "Cercato sul web", "cblk_answer", "dgrp_answer");
        assertEquals("the answer is not a step", all, run.steps);
    }

    @Test public void keepsAnOpenQuestionWhenTheConnectionDrops() {
        Object before = new Object();
        AssistantBridge.onClaudeFrame(before, asking("cse_one", ASK));
        assertEquals(ASK, AssistantBridge.shown().question);
        AssistantBridge.onClaudeFrame(before, null);
        assertEquals("the user left Claude", ASK, AssistantBridge.shown().question);
        Object other = new Object();
        AssistantBridge.onClaudeFrame(other, fields("cse_other", "cblk_text", "dgrp_text"));
        assertEquals("another conversation", ASK, AssistantBridge.shown().question);
        Object after = new Object();
        AssistantBridge.onClaudeFrame(after, fields("cse_one", "cblk_text", "dgrp_text"));
        assertNull("back in Claude, already answered", AssistantBridge.shown().question);
        AssistantBridge.onClaudeFrame(other, null);
        AssistantBridge.onClaudeFrame(after, null);
        assertNull(AssistantBridge.shown());
    }

    @Test public void repliesAtTheSameTimeDoNotMix() {
        Object one = new Object();
        Object two = new Object();
        AssistantBridge.onClaudeFrame(one, asking("cse_one", ASK));
        AssistantBridge.onClaudeFrame(two, fields("ccr:2.1", "cse_two", "dgrp_run", MESSAGE, "Eseguendo un comando"));
        assertEquals(2, AssistantBridge.runs.size());
        assertEquals("the question goes first", ASK, AssistantBridge.shown().question);
        assertEquals(List.of("Eseguendo un comando"), AssistantBridge.runs.get(1).steps);
        AssistantBridge.runs.get(0).finish();
        assertEquals(List.of("Eseguendo un comando"), AssistantBridge.shown().steps);
        AssistantBridge.onClaudeFrame(two, null);
        assertNull(AssistantBridge.shown());
    }

    @Test public void offersTheAnswersOfTheOpenQuestionOnly() {
        assertEquals(List.of("Rosso", "Blu"), optionsFor(ASK, false));
        assertEquals("an earlier question", List.of(), optionsFor("Quale numero?", false));
        assertEquals("more than one answer", List.of(), optionsFor(ASK, true));
        Object stream = new Object();
        AssistantBridge.onClaudeFrame(stream, asking("cse_one", ASK));
        AssistantBridge.onClaudeFrame(stream, fields("cblk_ask", "{\"questions\":[{\"question\":\"" + ASK));
        assertEquals("cut short", List.of(), AssistantBridge.shown().options);
        AssistantBridge.runs.get(0).finish();
    }

    @Test public void readsLongQuestionsWhole() {
        String ask = "Quale di queste strade preferisci? ".repeat(8).trim();
        Object stream = new Object();
        AssistantBridge.onClaudeFrame(stream, asking("cse_one", ask));
        assertEquals(ask, AssistantBridge.shown().question);
        AssistantBridge.runs.get(0).finish();
    }

    private static final String ASK = "Quale colore preferisci tra rosso e blu?";
    private static final String MESSAGE = "01a2bd3e-b44e-7ef3-84b2-9a3a3a0a0054";

    private static byte[] asking(String session, String question) {
        return fields("ccr:22.1798", session, "cblk_ask", "dgrp_ask", "Facendo una domanda", "Fare una domanda", question, "AskUserQuestion");
    }

    private static List<String> optionsFor(String question, boolean multiSelect) {
        Object stream = new Object();
        AssistantBridge.onClaudeFrame(stream, asking("cse_one", ASK));
        AssistantBridge.onClaudeFrame(stream, fields("ccr:23.1798", "cblk_ask", "{\"questions\":[{\"header\":\"Colore\",\"multiSelect\":" + multiSelect
                + ",\"options\":[{\"description\":\"Scegli il rosso\",\"label\":\"Rosso\"},{\"description\":\"Scegli il blu\",\"label\":\"Blu\"}],"
                + "\"question\":\"" + question + "\"}]}"));
        List<String> options = AssistantBridge.shown().options;
        AssistantBridge.runs.get(0).finish();
        return options;
    }

    private static void read(AssistantBridge.Run run, String... texts) {
        run.reading(AssistantBridge.messageStrings(fields(texts)));
    }

    /** Protobuf text fields, all with tag 1. */
    private static byte[] fields(String... texts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (String text : texts) {
            out.write(0x0a);
            byte[] bytes = text.getBytes();
            if (bytes.length > 127) {
                out.write(bytes.length & 0x7f | 0x80);
                out.write(bytes.length >> 7);
            } else {
                out.write(bytes.length);
            }
            out.writeBytes(bytes);
        }
        return out.toByteArray();
    }

    private static InputStream frame(int flags, byte[] body) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        DataOutputStream data = new DataOutputStream(out);
        data.writeByte(flags);
        data.writeInt(body.length);
        data.write(body);
        return new ByteArrayInputStream(out.toByteArray());
    }
}
