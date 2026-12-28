package dev.android.dynamicisland.island.source;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/** The shapes of the events of ChatGPT 1.2026.356. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class ChatGptEventsTest {
    @Test public void readsToolsAndThoughts() {
        assertEquals("web", step("tool", "\"web.run\"", "all", "\"content_type\":\"text\",\"parts\":[\"\"]", false));
        assertEquals("web", step("assistant", "null", "web.run", "\"content_type\":\"text\",\"parts\":[\"\"]", false));
        assertEquals("", step("assistant", "null", "all", "\"content_type\":\"thoughts\",\"thoughts\":[]", false));
        assertEquals("Ricerca effettuata in 14 siti web", step("assistant", "null", "all",
                "\"content_type\":\"thoughts\",\"thoughts\":[{\"summary\":\"Prima\"},{\"summary\":\"Ricerca effettuata in 14 siti web\"},{\"summary\":\"\"}]", false));
    }

    @Test public void readsPatchedThoughts() {
        assertEquals("Confronto", ChatGptEvents.step("{\"p\":\"/message/content/thoughts\",\"o\":\"append\",\"v\":[{\"summary\":\"Confronto\"}]}"));
        assertEquals("Confronto", ChatGptEvents.step("{\"p\":\"/message/content/thoughts/0/summary\",\"o\":\"replace\",\"v\":\"Confronto\"}"));
        assertEquals("Confronto", ChatGptEvents.step("{\"o\":\"patch\",\"v\":[{\"p\":\"/message/content/thoughts/1\",\"o\":\"add\",\"v\":{\"summary\":\"Confronto\"}},"
                + "{\"p\":\"/message/status\",\"o\":\"replace\",\"v\":\"finished_successfully\"}]}"));
        assertNull(ChatGptEvents.step("{\"p\":\"/message/content/thoughts/0/content\",\"o\":\"append\",\"v\":\" e poi\"}"));
    }

    @Test public void ignoresEverythingElse() {
        assertNull("user", step("user", "null", "all", "\"content_type\":\"text\",\"parts\":[\"ciao\"]", false));
        assertNull("answer", step("assistant", "null", "all", "\"content_type\":\"text\",\"parts\":[\"ciao\"]", false));
        assertNull("recap", step("assistant", "null", "all", "\"content_type\":\"reasoning_recap\",\"content\":\"Elaborato per 13s\"", false));
        assertNull("hidden", step("assistant", "null", "all", "\"content_type\":\"thoughts\",\"thoughts\":[]", true));
        assertNull("tool without a name", step("tool", "null", "all", "\"content_type\":\"text\"", false));
        assertNull(ChatGptEvents.step("{\"p\":\"/message/content/parts/0\",\"o\":\"append\",\"v\":\" ciao\"}"));
        assertNull(ChatGptEvents.step("{\"type\":\"title_generation\",\"title\":\"Notizie\"}"));
        assertNull(ChatGptEvents.step("{\"v\":{\"message\":{\"author\""));
        assertNull(ChatGptEvents.step("\"author\""));
        assertNull(ChatGptEvents.step(null));
    }

    private static String step(String role, String name, String recipient, String content, boolean hidden) {
        return ChatGptEvents.step("{\"v\":{\"message\":{\"author\":{\"role\":\"" + role + "\",\"name\":" + name + "},\"content\":{" + content
                + "},\"metadata\":{\"is_visually_hidden_from_conversation\":" + hidden + "},\"recipient\":\"" + recipient + "\"}}}");
    }
}
