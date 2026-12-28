package dev.android.dynamicisland.island.source;

import static org.junit.Assert.*;

import dev.android.dynamicisland.island.model.Plan;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class PlanReaderTest {
    private static void varint(ByteArrayOutputStream out, long value) {
        for (; value > 127; value >>>= 7) out.write((int) (value & 0x7F | 0x80));
        out.write((int) value);
    }

    private static byte[] number(int field, long value) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        varint(out, field << 3);
        varint(out, value);
        return out.toByteArray();
    }

    private static byte[] message(int field, byte[]... parts) {
        ByteArrayOutputStream body = new ByteArrayOutputStream(), out = new ByteArrayOutputStream();
        for (byte[] part : parts) body.writeBytes(part);
        varint(out, field << 3 | 2);
        varint(out, body.size());
        out.writeBytes(body.toByteArray());
        return out.toByteArray();
    }

    private static byte[] text(int field, String value) { return message(field, value.getBytes(StandardCharsets.UTF_8)); }

    /** A message of Claude 1.261225.19 as seen on the phone: an old plan's step, then a plan of three. */
    private static byte[] claude(int session, int... states) {
        return message(1, text(10, "x"), message(1, message(2, text(1, "cse_1"), text(2, "Title"), number(3, session),
                message(16, number(1, 1), number(2, 3), text(3, "Scrivendo il codice"),
                        message(4, text(1, "Vecchia"), number(2, 3), text(3, "1"), number(7, 1)),
                        message(4, text(1, "Leggere i file"), number(2, states[0]), text(3, "5")),
                        message(4, text(1, "Scrivere il codice"), number(2, states[1]), text(3, "6")),
                        message(4, text(1, "È finita"), number(2, states[2]), text(3, "7")),
                        text(6, "1/3 · Scrivendo il codice")))));
    }

    @Test public void readsClaudesPlanWithoutTheStepsOfAnEarlierOne() {
        PlanReader.Session session = PlanReader.claude(claude(2, 3, 2, 1));
        assertTrue(session.working());
        assertArrayEquals(new String[] {"Leggere i file", "Scrivere il codice", "È finita"}, session.plan().steps());
        assertArrayEquals(new int[] {Plan.DONE, Plan.DOING, Plan.TODO}, session.plan().states());
        assertEquals("Scrivendo il codice", session.plan().now());
        assertEquals(1, session.plan().current());
        assertFalse(PlanReader.claude(claude(1, 3, 3, 3)).working());
    }

    @Test public void otherMessagesHaveNoPlan() {
        byte[] whole = claude(2, 3, 2, 1);
        for (int length = 0; length < whole.length; length++) assertNull(PlanReader.claude(java.util.Arrays.copyOf(whole, length)));
        assertNull(PlanReader.claude("not a protobuf message at all".getBytes(StandardCharsets.UTF_8)));
        assertNull(PlanReader.claude(message(1, message(1, message(2, text(1, "cse_1"))))).plan());
    }

    @Test public void aReplyKeepsItsPlanAndIgnoresOneAlreadyOver() {
        AssistantBridge.Run run = new AssistantBridge.Run(null);
        run.planned(PlanReader.claude(claude(1, 3, 3, 3)).plan());
        assertNull(run.plan);
        run.sessionWorking = true;
        run.planned(PlanReader.claude(claude(2, 3, 2, 1)).plan());
        run.planned(null);
        assertTrue(run.midPlan());
        run.planned(PlanReader.claude(claude(2, 3, 3, 3)).plan());
        assertTrue(run.plan.complete());
        assertFalse(run.midPlan());
    }

    @Test public void readsChatGptsPlan() {
        String event = "{\"v\":{\"message\":{\"author\":{\"role\":\"assistant\"},\"recipient\":\"turn_plan.update_turn_plan\",\"content\":"
                + "{\"content_type\":\"text\",\"parts\":[\"%s\"]}}}}";
        Plan plan = PlanReader.chatGpt(event.formatted("{\\\"plan\\\":[{\\\"step\\\":\\\"Read\\\",\\\"status\\\":\\\"completed\\\"},"
                + "{\\\"step\\\":\\\"Write\\\",\\\"status\\\":\\\"in_progress\\\"},{\\\"step\\\":\\\"Test\\\",\\\"status\\\":\\\"pending\\\"}]}"));
        assertArrayEquals(new String[] {"Read", "Write", "Test"}, plan.steps());
        assertArrayEquals(new int[] {Plan.DONE, Plan.DOING, Plan.TODO}, plan.states());
        // ChatGPT empties the arguments of some tools
        assertNull(PlanReader.chatGpt(event.formatted("")));
        assertNull(ChatGptEvents.step(event.formatted("")));
    }
}
