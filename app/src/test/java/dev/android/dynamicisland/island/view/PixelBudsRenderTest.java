package dev.android.dynamicisland.island.view;

import android.app.Activity;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.view.Choreographer;
import dev.android.dynamicisland.island.IslandText;
import dev.android.dynamicisland.island.graphics.GlyphIcon;
import dev.android.dynamicisland.island.model.HeadphoneCard;
import dev.android.dynamicisland.island.model.IslandItem;
import dev.android.dynamicisland.island.view.card.CardBody;
import dev.android.dynamicisland.settings.ModuleSettings;
import dev.android.dynamicisland.testutil.RenderCapture;
import java.io.File;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;
import org.junit.experimental.categories.Category;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowChoreographer;
import org.robolectric.shadows.ShadowSystemClock;

/**
 * Captures of the headphone bubble, pill and card (run with -Prender). The icons are stand-ins drawn here:
 * the real ones belong to the Pixel Buds app.
 */
@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Category(RenderCapture.class)
@Config(sdk = 35, qualifiers = "it-rIT-w440dp-h400dp-xxhdpi")
public class PixelBudsRenderTest {
    private static final String LONG_NAME = "Pixel Buds 2a con un nome molto lungo per la scheda";

    @Test public void bubbleBesideMusic() throws Exception {
        for (int others = 0; others <= 11; others += others == 1 ? 10 : 1) {
            List<IslandItem> items = new ArrayList<>();
            items.add(plain("music", 100));
            items.add(buds(7, 0, null, "Pixel Buds 2a"));
            for (int i = 0; i < others; i++) items.add(plain("other" + i, 0));
            save("bubble_hidden" + others, scene(items));
        }
    }

    @Test public void pills() throws Exception {
        for (int mask : new int[] {7, 1, 2, 0}) save("pill_mask" + mask, scene(List.of(buds(mask, 0, null, "Pixel Buds 2a"))));
        IslandItem intro = buds(7, 0, null, LONG_NAME);
        intro.budsIntro = true;
        save("pill_intro", scene(List.of(intro)));
    }

    @Test public void cards() throws Exception {
        card("card", buds(7, 2, null, "Pixel Buds 2a"));
        card("card_long_name", buds(3, 1, null, LONG_NAME));
        card("card_failed", buds(3, 1, "island_buds_noise_failed", LONG_NAME));
        card("card_unavailable", buds(0, -1, "island_buds_noise_unavailable", "Pixel Buds 2a"));
    }

    private static Bitmap scene(List<IslandItem> items) {
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16));
        ShadowChoreographer.setPaused(true);
        SharedPreferences prefs = RuntimeEnvironment.getApplication().getSharedPreferences("buds-render", 0);
        prefs.edit().clear().putBoolean(ModuleSettings.KEY_I_MODE, true)
                .putBoolean(ModuleSettings.KEY_AMBIENT_GLOW, false).commit();
        ModuleSettings.configurePreview(prefs);
        try (var activity = Robolectric.buildActivity(Activity.class).setup()) {
            IslandView view = new IslandView(activity.get(), IslandHost.NONE);
            activity.get().setContentView(view);
            float dp = view.dp(1);
            int width = Math.round(440 * dp), height = Math.round(60 * dp);
            view.setGeometry(width, width / 2, Math.round(30 * dp), Math.round(22 * dp), false);
            view.layout(0, 0, width, Math.round(400 * dp));
            view.setItems(items);
            for (int i = 0; i < 120; i++) {
                ShadowSystemClock.advanceBy(Duration.ofMillis(16));
                view.doFrame(IslandView.now() * 1_000_000);
                Choreographer.getInstance().removeFrameCallback(view);
            }
            Bitmap frame = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(frame);
            canvas.drawColor(0xFF6E8CA8);
            view.draw(canvas);
            return frame;
        }
    }

    private static void card(String name, IslandItem item) throws Exception {
        IslandView view = new IslandView(RuntimeEnvironment.getApplication(), IslandHost.NONE);
        CardBody body = view.bodies().create(item, view.dp(337), false);
        Bitmap frame = Bitmap.createBitmap(Math.round(body.w), Math.round(body.h), Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(frame);
        canvas.drawColor(0xFF000000);
        body.draw(canvas, 0, 0, 1, 1000);
        save(name, frame);
    }

    private static void save(String name, Bitmap frame) throws Exception {
        RenderCapture.write(frame, new File("build/pixel-buds", name + ".png"));
    }

    private static IslandItem plain(String key, int priorityTime) {
        IslandItem item = new IslandItem(key);
        item.title = key;
        item.icon = GlyphIcon.of(GlyphIcon.Kind.HEADPHONES);
        item.postTime = priorityTime;
        if (priorityTime > 0) item.kind = IslandItem.Kind.CALL;
        return item;
    }

    private static IslandItem buds(int currentMask, int selected, String detail, String title) {
        IslandItem item = new IslandItem("buds-render");
        item.kind = IslandItem.Kind.EVENT;
        item.eventLayout = IslandItem.EventLayout.BUDS;
        item.title = title;
        item.icon = new StandIn(true, true, false);
        Drawable[] parts = {new StandIn(true, false, false), new StandIn(false, true, false), new StandIn(false, false, true)};
        int[] levels = {100, 65, 40};
        List<HeadphoneCard.Battery> batteries = new ArrayList<>();
        for (int i = 0; i < 3; i++) batteries.add(new HeadphoneCard.Battery(levels[i], (currentMask & 1 << i) != 0, parts[i]));
        HeadphoneCard.Mode mode = new HeadphoneCard.Mode(new StandIn(true, true, false), () -> {});
        item.headphones = new HeadphoneCard(batteries, List.of(mode, mode, mode), selected);
        if (detail != null) item.detail = IslandText.get(RuntimeEnvironment.getApplication(), detail);
        return item;
    }

    /** Earbuds and case outlined on the 24-unit grid of the real symbols. */
    private static final class StandIn extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final boolean left, right, box;

        StandIn(boolean left, boolean right, boolean box) {
            this.left = left;
            this.right = right;
            this.box = box;
        }

        @Override public void draw(Canvas canvas) {
            int save = canvas.save();
            canvas.translate(getBounds().left, getBounds().top);
            canvas.scale(getBounds().width() / 24f, getBounds().height() / 24f);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2);
            float shift = left && right ? 0 : 5;
            if (left) bud(canvas, 7 + shift, 1);
            if (right) bud(canvas, 17 - shift, -1);
            if (box) {
                canvas.drawRoundRect(new RectF(4, 6, 20, 18), 6, 6, paint);
                canvas.drawLine(4, 11, 20, 11, paint);
            }
            canvas.restoreToCount(save);
        }

        private void bud(Canvas canvas, float x, int side) {
            canvas.drawCircle(x, 9, 4, paint);
            canvas.drawLine(x + side * 2, 13, x + side * 2, 20, paint);
        }

        @Override public void setTint(int color) { paint.setColor(color); }
        @Override public void setAlpha(int alpha) {}
        @Override public void setColorFilter(ColorFilter filter) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        @Override public int getIntrinsicWidth() { return 24; }
        @Override public int getIntrinsicHeight() { return 24; }
    }
}
