package dev.android.dynamicisland.island.source;

import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityNodeProvider;
import android.view.inspector.WindowInspector;
import dev.android.dynamicisland.xposed.Refl;
import dev.android.dynamicisland.xposed.XLog;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Answers a question of Claude's by pressing the option on Claude's own screen, found by its text the way a screen
 * reader finds it. Presses nothing unless the question is there and exactly one button has that text.
 */
final class AnswerPresser {
    private static final int MAX_NODES = 5_000;

    /** A node of the screen; {@code parent} is null for the root. */
    record Node(int id, Integer parent, String text, String description, boolean clickable) { }

    private AnswerPresser() {}

    /** Main thread, inside the Claude app. */
    static boolean press(String question, String option) {
        try {
            List<View> views = new ArrayList<>();
            for (View root : WindowInspector.getGlobalWindowViews()) collect(root, views);
            AccessibilityNodeProvider chosen = null;
            int button = 0;
            for (View view : views) {
                AccessibilityNodeProvider provider = view.getAccessibilityNodeProvider();
                Integer found = provider == null ? null : choose(read(provider), question, option);
                if (found == null) continue;
                if (chosen != null) return false; // on screen twice: which one is current is a guess
                chosen = provider;
                button = found;
            }
            return chosen != null && chosen.performAction(button, AccessibilityNodeInfo.ACTION_CLICK, null);
        } catch (RuntimeException | LinkageError error) {
            XLog.once("assistant answer", error);
            return false;
        }
    }

    /** The id of the one button named {@code option}, or null when the question is missing or the choice is not clear. */
    static Integer choose(List<Node> nodes, String question, String option) {
        if (question == null || question.isBlank() || option == null || option.isBlank()) return null;
        Map<Integer, Node> byId = new HashMap<>();
        for (Node node : nodes) byId.put(node.id(), node);
        boolean asked = false;
        Set<Integer> buttons = new HashSet<>();
        for (Node node : nodes) {
            asked |= node.text().contains(question) || node.description().contains(question);
            if (!node.text().trim().equals(option.trim()) && !node.description().trim().equals(option.trim())) continue;
            Node button = node;
            while (button != null && !button.clickable()) button = button.parent() == null ? null : byId.get(button.parent());
            if (button != null) buttons.add(button.id());
        }
        return asked && buttons.size() == 1 ? buttons.iterator().next() : null;
    }

    private static void collect(View view, List<View> out) {
        out.add(view);
        if (view instanceof ViewGroup group) for (int i = 0; i < group.getChildCount(); i++) collect(group.getChildAt(i), out);
    }

    private static List<Node> read(AccessibilityNodeProvider provider) {
        List<Node> out = new ArrayList<>();
        read(provider, AccessibilityNodeProvider.HOST_VIEW_ID, null, new HashSet<>(), out);
        return out;
    }

    private static void read(AccessibilityNodeProvider provider, int id, Integer parent, Set<Integer> seen, List<Node> out) {
        if (out.size() >= MAX_NODES || !seen.add(id)) return;
        AccessibilityNodeInfo info = provider.createAccessibilityNodeInfo(id);
        if (info == null) return;
        out.add(new Node(id, parent, text(info.getText()), text(info.getContentDescription()), info.isClickable()));
        for (int i = 0; i < info.getChildCount(); i++) {
            // The virtual id is the upper half; a child that is a real view has the host's, already seen.
            if (Refl.call(info, "getChildId", i) instanceof Long child) read(provider, (int) (child >> 32), id, seen, out);
        }
    }

    private static String text(CharSequence text) {
        return text == null ? "" : text.toString();
    }
}
