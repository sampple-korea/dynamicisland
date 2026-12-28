package dev.android.dynamicisland.island.source;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.app.Application;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import dev.android.dynamicisland.island.IslandText;
import dev.android.dynamicisland.island.model.IslandItem;
import dev.android.dynamicisland.settings.ModuleSettings;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowSystemClock;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class AssistantSourceTest {
    /** Stands for the app's process. */
    private static final class Process extends Binder {
        private DeathRecipient recipient;

        @Override public void linkToDeath(DeathRecipient recipient, int flags) { this.recipient = recipient; }

        void die() {
            recipient.binderDied();
            shadowOf(Looper.getMainLooper()).idle();
        }
    }

    private final Application app = RuntimeEnvironment.getApplication();
    private final Process process = new Process();
    private AssistantSource source;

    @Before public void start() {
        settings(true);
        source = new AssistantSource(app, new Handler(Looper.getMainLooper()), () -> { });
        source.syncSettings();
    }

    private void settings(boolean first) {
        SharedPreferences prefs = ModuleSettings.openStore(app);
        prefs.edit().clear().putBoolean(ModuleSettings.KEY_ASSISTANT_CARD, true).putBoolean(ModuleSettings.KEY_ASSISTANT_FIRST, first).commit();
        ModuleSettings.configurePreview(prefs);
    }

    private void working(String question, String[] options, String... steps) {
        Bundle extras = new Bundle();
        extras.putBinder(AssistantBridge.TOKEN, process);
        source.update(AssistantBridge.CLAUDE, new Intent(AssistantBridge.ACTION).putExtras(extras)
                .putExtra(AssistantBridge.WORKING, true).putExtra(AssistantBridge.STEPS, steps)
                .putExtra(AssistantBridge.QUESTION, question).putExtra(AssistantBridge.OPTIONS, options));
    }

    private List<IslandItem> items() {
        List<IslandItem> out = new ArrayList<>();
        source.collect(out);
        return out;
    }

    @Test public void aPlanTakesThePlaceOfTheSteps() {
        source.update(AssistantBridge.CLAUDE, new Intent(AssistantBridge.ACTION).putExtra(AssistantBridge.WORKING, true)
                .putExtra(AssistantBridge.STEPS, new String[] {"Bash", "Edit"})
                .putExtra(AssistantBridge.PLAN, new String[] {"Read", "Write"}).putExtra(AssistantBridge.PLAN_STATES, new int[] {3, 2})
                .putExtra(AssistantBridge.PLAN_NOW, "Writing"));
        IslandItem item = items().get(0);
        assertArrayEquals(new String[] {"Read", "Write"}, item.plan.steps());
        assertEquals("Writing", item.subtitle);
        assertNull(item.description);
        working("Red or blue?", null);
        assertNull(items().get(0).plan);
    }

    @Test public void anOpenQuestionOutlivesAQuietReplyButNotForever() {
        working(null, null);
        ShadowSystemClock.advanceBy(Duration.ofMinutes(3));
        assertTrue(items().isEmpty());
        working("Red or blue?", null);
        ShadowSystemClock.advanceBy(Duration.ofMinutes(3));
        assertEquals("Red or blue?", items().get(0).subtitle);
        ShadowSystemClock.advanceBy(Duration.ofMinutes(30));
        assertTrue(items().isEmpty());
    }

    @Test public void theEndOfTheAppEndsAReplyButNotAQuestion() {
        working("Red or blue?", null);
        process.die();
        assertEquals("Red or blue?", items().get(0).subtitle);
        working(null, null);
        assertEquals(1, items().size());
        process.die();
        assertTrue(items().isEmpty());
    }

    @Test public void eachOptionIsAButtonThatSendsTheAnswer() {
        working("Red or blue?", new String[] {"Red", "Blue"});
        List<IslandItem.Action> actions = items().get(0).actions;
        assertEquals(2, actions.size());
        assertEquals("Blue", actions.get(1).title);
        actions.get(1).runnable.run();
        List<Intent> sent = shadowOf(app).getBroadcastIntents();
        Intent answer = sent.get(sent.size() - 1);
        assertEquals(AssistantBridge.ACTION_ANSWER, answer.getAction());
        assertEquals(AssistantBridge.CLAUDE, answer.getPackage());
        assertEquals("Red or blue?", answer.getStringExtra(AssistantBridge.QUESTION));
        assertEquals("Blue", answer.getStringExtra(AssistantBridge.ANSWER));

        working("Red or blue?", null);
        assertEquals(IslandText.get(app, "island_assistant_answer"), items().get(0).actions.get(0).title);
    }

    @Test public void theSearchToolHasWordsOfItsOwn() {
        working(null, null, "", "Web");
        String searching = IslandText.get(app, "island_assistant_searching");
        assertEquals(searching, items().get(0).subtitle);
        assertEquals(IslandText.get(app, "island_assistant_thinking") + "\n" + searching, items().get(0).description);
    }

    @Test public void theSettingPutsTheCardBeforeOrAfterCharging() {
        IslandItem popup = new IslandItem("event:charging");
        popup.kind = IslandItem.Kind.EVENT;
        popup.transientPopup = true;
        IslandItem charging = new IslandItem("event:charging");
        charging.kind = IslandItem.Kind.EVENT;
        working(null, null);
        assertTrue(items().get(0).priority() > popup.priority());
        settings(false);
        assertTrue(items().get(0).priority() < charging.priority());
    }

    @Test public void anOpenQuestionDoesNotPulse() {
        List<IslandItem> out = new ArrayList<>();
        working(null, null, "Web");
        source.collect(out);
        assertTrue(((dev.android.dynamicisland.island.graphics.FixedColourIcon) out.get(0).icon).animating());
        out.clear();
        working("Rosso o blu?", null, "Web");
        source.collect(out);
        assertFalse(((dev.android.dynamicisland.island.graphics.FixedColourIcon) out.get(0).icon).animating());
    }
}
