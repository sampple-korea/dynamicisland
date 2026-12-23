package dev.android.dynamicisland.island.view;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.ColorDrawable;
import android.os.SystemClock;
import android.view.Choreographer;
import dev.android.dynamicisland.island.model.IslandItem;
import dev.android.dynamicisland.settings.ModuleSettings;
import dev.android.dynamicisland.testutil.RenderCapture;
import java.io.File;
import java.time.Duration;
import java.util.List;
import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowChoreographer;
import org.robolectric.shadows.ShadowSystemClock;

/** The digits of a sports score roll when the score changes, on the pill and on the card that opens for it (#72). */
@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 35, qualifiers = "en-rUS-w440dp-h400dp-mdpi")
public class ScoreRollTest {
    private static final int WIDTH = 440, HEIGHT = 300;
    private final Context context = RuntimeEnvironment.getApplication();

    private static IslandItem match(String score) {
        IslandItem item = new IslandItem("oa:match");
        item.title = "Quarter-final";
        item.leftImage = new ColorDrawable(0xffc03030);
        item.rightImage = new ColorDrawable(0xff3050c0);
        item.trailing = IslandItem.Trailing.TEXT;
        item.trailingText = score;
        return item;
    }

    private IslandView view(boolean hole, boolean iMotion) {
        ShadowChoreographer.setPaused(true);
        ShadowSystemClock.advanceBy(Duration.ofSeconds(10));
        SharedPreferences prefs = context.getSharedPreferences("score-roll", 0);
        prefs.edit().clear().putBoolean(ModuleSettings.KEY_I_MODE, iMotion).putBoolean(ModuleSettings.KEY_AMBIENT_GLOW, false).commit();
        ModuleSettings.configurePreview(prefs);
        IslandView view = new IslandView(context, IslandHost.NONE);
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        activity.setContentView(view);
        view.setGeometry(WIDTH, 220f, 30f, hole ? 22f : 0f, false);
        view.layout(0, 0, WIDTH, HEIGHT);
        return view;
    }

    @After public void restore() { ModuleSettings.configurePreview(context.getSharedPreferences("none", 0)); }

    private static Bitmap step(IslandView view, int frames) {
        Bitmap bitmap = null;
        for (int i = 0; i < frames; i++) {
            ShadowSystemClock.advanceBy(Duration.ofMillis(16));
            view.doFrame(SystemClock.uptimeMillis() * 1_000_000L);
            Choreographer.getInstance().removeFrameCallback(view);
            bitmap = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bitmap);
            // open cards are painted by their own layer behind the view
            for (int card = view.cards().size() - 1; card >= 0; card--) view.drawCard(canvas, view.cards().get(card), SystemClock.uptimeMillis());
            view.draw(canvas);
        }
        return bitmap;
    }

    private static void save(Bitmap bitmap, String name) throws Exception {
        File dir = new File("build/render");
        dir.mkdirs();
        RenderCapture.write(bitmap, new File(dir, name + ".png"));
    }

    @Test public void theChangedDigitRollsOnThePillAndSettlesOnTheNewScore() throws Exception {
        for (boolean iMotion : new boolean[] {false, true}) for (boolean hole : new boolean[] {true, false}) {
            IslandView view = view(hole, iMotion);
            view.setItems(List.of(match("1-0")));
            Bitmap before = step(view, 150);
            assertFalse(view.scores().rolling());
            view.setItems(List.of(match("2-0")));
            Bitmap during = step(view, 12);
            save(during, "score_roll_pill_" + hole + "_" + iMotion);
            assertTrue(view.scores().rolling());
            Bitmap after = step(view, 150);
            assertFalse("the roll ends", view.scores().rolling());
            assertFalse(before.sameAs(during));
            assertFalse(during.sameAs(after));
            IslandView fresh = view(hole, iMotion);
            fresh.setItems(List.of(match("2-0")));
            assertTrue("it ends on exactly the score a new pill shows", step(fresh, 150).sameAs(after));
        }
    }

    @Test public void aCardThatOpensForTheGoalRollsOnceItCanBeSeen() throws Exception {
        for (boolean iMotion : new boolean[] {false, true}) {
            IslandView view = view(true, iMotion);
            view.setItems(List.of(match("1 - 9")));
            step(view, 150);
            IslandItem goal = match("1 - 10");
            view.setItems(List.of(goal));
            assertTrue(view.peek(goal, 5000));
            for (int i = 1; i <= 4; i++) save(step(view, 8), "score_roll_card_" + iMotion + "_" + i);
            assertTrue("the card still rolls after the pill has gone", view.scores().rolling());
            save(step(view, 150), "score_roll_card_" + iMotion + "_end");
            assertFalse(view.scores().rolling());
        }
    }

    @Test public void anUpdateWithTheSameScoreDoesNotRoll() {
        IslandView view = view(true, false);
        view.setItems(List.of(match("1-0")));
        step(view, 150);
        view.setItems(List.of(match("1 - 0")));
        step(view, 2);
        assertFalse(view.scores().rolling());
    }
}
