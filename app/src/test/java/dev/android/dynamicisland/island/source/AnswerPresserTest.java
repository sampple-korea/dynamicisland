package dev.android.dynamicisland.island.source;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import java.util.List;
import org.junit.Test;

public class AnswerPresserTest {
    private static final String QUESTION = "Quale colore preferisci?";
    private static final AnswerPresser.Node ROOT = new AnswerPresser.Node(-1, null, "", "", false);
    private static final AnswerPresser.Node ASKED = node(1, -1, QUESTION, false);
    private static final AnswerPresser.Node ROW = node(2, -1, "", true);

    @Test public void pressesTheRowAroundTheOption() {
        assertEquals(Integer.valueOf(2), choose(ROOT, ASKED, ROW, node(3, 2, "Rosso", false), node(4, -1, "Blu", true)));
    }

    @Test public void readsContentDescriptions() {
        assertEquals(Integer.valueOf(3), choose(ROOT, ASKED, new AnswerPresser.Node(3, -1, "", "Rosso", true)));
    }

    @Test public void pressesNothingWhenUnsure() {
        assertNull("no question", choose(ROOT, ROW, node(3, 2, "Rosso", false)));
        assertNull("twice", choose(ROOT, ASKED, ROW, node(3, 2, "Rosso", false), node(4, -1, "Rosso", true)));
        assertNull("not a button", choose(ROOT, ASKED, node(3, -1, "Rosso", false)));
        assertNull("only part of a text", choose(ROOT, ASKED, node(3, -1, "Rosso scuro", true)));
    }

    private static Integer choose(AnswerPresser.Node... nodes) {
        return AnswerPresser.choose(List.of(nodes), QUESTION, "Rosso");
    }

    private static AnswerPresser.Node node(int id, int parent, String text, boolean clickable) {
        return new AnswerPresser.Node(id, parent, text, "", clickable);
    }
}
