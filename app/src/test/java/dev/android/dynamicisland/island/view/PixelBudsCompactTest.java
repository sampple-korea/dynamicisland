package dev.android.dynamicisland.island.view;

import static org.junit.Assert.*;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.RectF;
import android.graphics.drawable.ColorDrawable;
import android.text.StaticLayout;
import android.view.Choreographer;
import dev.android.dynamicisland.island.IslandText;
import dev.android.dynamicisland.island.model.HeadphoneCard;
import dev.android.dynamicisland.island.model.IslandItem;
import dev.android.dynamicisland.island.view.card.CardBody;
import dev.android.dynamicisland.island.view.card.HeadphoneBody;
import dev.android.dynamicisland.settings.ModuleSettings;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowChoreographer;
import org.robolectric.shadows.ShadowSystemClock;
import org.robolectric.util.ReflectionHelpers;

@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 35, qualifiers = "mdpi")
public class PixelBudsCompactTest {
    @Test public void drawsTheConnectionRingsAndMirrorsTheSingleBudAroundTheCamera() {
        IslandView view = new IslandView(RuntimeEnvironment.getApplication(), IslandHost.NONE);
        view.setGeometry(360, 180, 20, 10, false);
        IslandItem item = new IslandItem("buds-test");
        item.eventLayout = IslandItem.EventLayout.BUDS;
        item.title = "Pixel Buds 2a";
        setBatteries(item, 3, 100, 100, 100);
        item.budsIntro = true;
        CompactContent intro = new CompactContent(view, item);
        float introWidth = intro.desiredWidth();
        Bitmap frame = render(intro);
        assertTrue(hasGreen(frame, 90, 142));
        assertTrue(hasGray(frame, 144, 164));
        assertFalse(hasGreen(frame, 180, 270));

        item.budsIntro = false;
        CompactContent pair = new CompactContent(view, item);
        assertTrue(pair.desiredWidth() < introWidth);
        assertTrue(hasGreen(render(pair), 191, 219));

        setBatteries(item, 1, 100, 100, 100);
        Bitmap left = render(new CompactContent(view, item));
        assertTrue(hasGreen(left, 141, 170));
        assertFalse(hasGreen(left, 190, 219));
        assertTrue(hasWhite(left, 190, 219));

        setBatteries(item, 2, 100, 100, 100);
        Bitmap right = render(new CompactContent(view, item));
        assertTrue(hasGreen(right, 190, 219));
        assertFalse(hasGreen(right, 141, 170));
        assertTrue(hasWhite(right, 141, 170));
    }

    @Test public void keepsTheBatteryRingsAlignedWithTheCutoutWhenThePillIsShifted() {
        IslandView view = new IslandView(RuntimeEnvironment.getApplication(), IslandHost.NONE);
        IslandItem item = buds(false);
        view.setGeometry(360, 180, 20, 10, false);
        CompactContent centered = new CompactContent(view, item);
        float centeredWidth = centered.desiredWidth();
        Bitmap centeredFrame = render(centered, centeredWidth);

        view.setGeometry(360, 196, 26, 10, -16, false);
        CompactContent shifted = new CompactContent(view, item);
        assertEquals(centeredWidth + 32, shifted.desiredWidth(), .01f);
        Bitmap shiftedFrame = Bitmap.createBitmap(360, 40, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(shiftedFrame);
        canvas.drawColor(Color.BLACK);
        float half = shifted.desiredWidth() / 2;
        shifted.draw(canvas, new RectF(196 - half, 5, 196 + half, 35), 1, 1000);
        assertTrue(centeredFrame.sameAs(shiftedFrame));

        view.setGeometry(360, 310, 26, 10, -130, false);
        float farWidth = new CompactContent(view, item).desiredWidth();
        view.setGeometry(360, 310, 26, 0, false);
        assertEquals(new CompactContent(view, item).desiredWidth(), farWidth, .01f);
    }

    @Test public void movesTheRightRingAcrossThePillAndKeepsItsPositionIfReversed() {
        IslandView view = new IslandView(RuntimeEnvironment.getApplication(), IslandHost.NONE);
        view.setGeometry(360, 180, 20, 10, false);
        CompactContent intro = new CompactContent(view, buds(true));
        CompactContent pair = new CompactContent(view, buds(false), intro);
        float width = intro.desiredWidth();

        assertTrue(render(intro, width).sameAs(render(pair, width)));
        ShadowSystemClock.advanceBy(Duration.ofMillis(170));
        Bitmap halfway = render(pair, width);
        assertTrue(hasGreen(halfway, 170, 178));
        assertTrue(pair.budsAnimating(IslandView.now()));

        CompactContent refreshed = new CompactContent(view, buds(false), pair);
        CompactContent reversed = new CompactContent(view, buds(true), refreshed);
        assertTrue(halfway.sameAs(render(refreshed, width)));
        assertTrue(halfway.sameAs(render(reversed, width)));

        ShadowSystemClock.advanceBy(Duration.ofMillis(340));
        assertFalse(reversed.budsAnimating(IslandView.now()));
        assertTrue(render(intro, width).sameAs(render(reversed, width)));
        assertTrue(hasGreen(render(pair, width), 192, 215));
    }

    @Test public void singleBudRequestsOutputAudioWithoutAMediaSession() {
        var context = RuntimeEnvironment.getApplication();
        var prefs = context.getSharedPreferences("buds-audio", 0);
        prefs.edit().clear().putBoolean(ModuleSettings.KEY_VISUALIZER, true).commit();
        ModuleSettings.configurePreview(prefs);
        try (var activity = Robolectric.buildActivity(Activity.class).setup()) {
            IslandView view = new IslandView(activity.get(), IslandHost.NONE);
            activity.get().setContentView(view);
            view.setGeometry(360, 180, 20, 10, false);
            view.layout(0, 0, 360, 320);
            view.setSuppressed(false);
            IslandItem single = buds(false);
            setBatteries(single, 1, 100, 100, 100);
            view.setItems(List.of(single));

            for (int i = 0; i < 60; i++) {
                ShadowSystemClock.advanceBy(Duration.ofMillis(16));
                view.doFrame(IslandView.now() * 1_000_000);
            }
            assertTrue(view.needsAudio());
            view.setItems(List.of(buds(false)));
            assertFalse(view.needsAudio());
        }
    }

    @Test public void confirmedListeningModeMovesTheDiscContinuouslyAcrossCardRefreshes() {
        IslandView view = new IslandView(RuntimeEnvironment.getApplication(), IslandHost.NONE);
        IslandItem transparent = buds(false);
        setModes(transparent, 0);
        CardBody before = view.bodies().create(transparent, 337, false);
        assertEquals(Color.WHITE, renderCard(before).getPixel(306, 31));

        IslandItem reduction = buds(false);
        setModes(reduction, 2);
        CardBody moving = view.bodies().create(reduction, 337, false, before);
        assertTrue(renderCard(before).sameAs(renderCard(moving)));
        ShadowSystemClock.advanceBy(Duration.ofMillis(110));
        Bitmap midway = renderCard(moving);
        assertEquals(Color.WHITE, midway.getPixel(306, 48));
        assertNotEquals(Color.WHITE, midway.getPixel(306, 87));

        CardBody refreshed = view.bodies().create(reduction, 337, false, moving);
        assertTrue(midway.sameAs(renderCard(refreshed)));
        CardBody reversed = view.bodies().create(transparent, 337, false, refreshed);
        assertTrue(midway.sameAs(renderCard(reversed)));

        ShadowSystemClock.advanceBy(Duration.ofMillis(260));
        assertFalse(reversed.animating(IslandView.now()));
        assertTrue(renderCard(before).sameAs(renderCard(reversed)));
        assertEquals(Color.WHITE, renderCard(moving).getPixel(306, 87));
    }

    private static Bitmap renderCard(CardBody card) {
        Bitmap frame = Bitmap.createBitmap(337, (int) Math.ceil(card.h), Bitmap.Config.ARGB_8888);
        card.draw(new Canvas(frame), 0, 0, 1, 1000);
        return frame;
    }

    @Test public void secondaryBubbleShowsTheSingleBudOrTheLowestBatteryOfThePair() {
        IslandView view = new IslandView(RuntimeEnvironment.getApplication(), IslandHost.NONE);
        view.setGeometry(360, 180, 20, 10, false);
        IslandItem item = buds(true);
        var pair = new DrawCounter();
        var left = new DrawCounter();
        var right = new DrawCounter();
        item.icon = pair;
        item.headphones = new HeadphoneCard(List.of(
                new HeadphoneCard.Battery(42, true, left),
                new HeadphoneCard.Battery(83, true, right),
                new HeadphoneCard.Battery(5, true, new DrawCounter())), List.of(), -1);
        Bitmap pairAt42 = renderBubble(view, item);
        setBatteries(item, 7, 83, 42, 10);
        assertTrue(pairAt42.sameAs(renderBubble(view, item)));
        setBatteries(item, 7, 83, 19, 42);
        assertFalse(pairAt42.sameAs(renderBubble(view, item)));
        assertEquals(3, pair.draws);
        assertEquals(0, left.draws + right.draws);

        setBatteries(item, 6, 5, 83, 10); // right and case, with an older left reading
        Bitmap rightAt83 = renderBubble(view, item);
        setBatteries(item, 6, 42, 83, 99);
        assertTrue(rightAt83.sameAs(renderBubble(view, item)));
        assertEquals(2, right.draws);

        setBatteries(item, 1, 42, 83, 99);
        Bitmap bubble = renderBubble(view, item);
        assertEquals(1, left.draws);
        assertEquals(3, pair.draws);

        item.budsIntro = false;
        CompactContent primary = new CompactContent(view, item);
        Bitmap primaryRing = Bitmap.createBitmap(30, 30, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(primaryRing);
        canvas.drawColor(Color.BLACK);
        float halfWidth = primary.desiredWidth() / 2;
        float center = 15 + view.holeD / 2 + view.dp(7 + IslandView.BUDS_RING_DP / 2);
        primary.draw(canvas, new RectF(center - halfWidth, 0, center + halfWidth, 30), 1, 1000);
        assertTrue("Primary and secondary battery rings must render identically", bubble.sameAs(primaryRing));
    }

    @Test public void theHiddenItemsCounterLeavesTheBubbleIconAndMostOfTheRingVisible() {
        Bitmap alone = renderRow(0);
        Bitmap counted = renderRow(1);
        int cx = -1; // the bubble holds the only green of the frame
        for (int x = 0, first = -1; x < alone.getWidth(); x++) {
            if (!hasGreen(alone, x, x + 1)) continue;
            if (first < 0) first = x;
            cx = (first + x) / 2;
        }
        assertTrue(cx > 0);
        assertFalse(alone.sameAs(counted));
        for (int x = cx - 11; x <= cx + 4; x++) {
            for (int y = 9; y <= 31; y++) assertEquals(x + "," + y, alone.getPixel(x, y), counted.getPixel(x, y));
        }
    }

    /** A call in the pill, the earbuds in the bubble and {@code hidden} more items. */
    private static Bitmap renderRow(int hidden) {
        var prefs = RuntimeEnvironment.getApplication().getSharedPreferences("buds-row", 0);
        prefs.edit().clear().putBoolean(ModuleSettings.KEY_I_MODE, true)
                .putBoolean(ModuleSettings.KEY_AMBIENT_GLOW, false).commit();
        ModuleSettings.configurePreview(prefs);
        ShadowChoreographer.setPaused(true);
        try (var activity = Robolectric.buildActivity(Activity.class).setup()) {
            IslandView view = new IslandView(activity.get(), IslandHost.NONE);
            activity.get().setContentView(view);
            view.setGeometry(360, 180, 20, 10, false);
            view.layout(0, 0, 360, 320);
            List<IslandItem> items = new ArrayList<>();
            IslandItem call = new IslandItem("call");
            call.kind = IslandItem.Kind.CALL;
            call.title = "Call";
            items.add(call);
            IslandItem earbuds = buds(false);
            earbuds.kind = IslandItem.Kind.EVENT;
            earbuds.icon = new ColorDrawable(Color.WHITE);
            items.add(earbuds);
            for (int i = 0; i < hidden; i++) {
                IslandItem other = new IslandItem("other" + i);
                other.title = "Other";
                items.add(other);
            }
            view.setItems(items);
            for (int i = 0; i < 100; i++) {
                ShadowSystemClock.advanceBy(Duration.ofMillis(16));
                view.doFrame(IslandView.now() * 1_000_000);
                Choreographer.getInstance().removeFrameCallback(view);
            }
            Bitmap frame = Bitmap.createBitmap(360, 60, Bitmap.Config.ARGB_8888);
            view.draw(new Canvas(frame));
            return frame;
        }
    }

    private static Bitmap renderBubble(IslandView view, IslandItem item) {
        Bitmap result = Bitmap.createBitmap(30, 30, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(result);
        canvas.drawColor(Color.BLACK);
        new BubbleContent(view, item).draw(canvas, new RectF(0, 0, 30, 30), 1, 1000);
        return result;
    }

    private static final class DrawCounter extends ColorDrawable {
        int draws;
        int lastWidth;

        DrawCounter() {
            super(Color.WHITE);
        }

        @Override public void draw(Canvas canvas) {
            draws++;
            lastWidth = getBounds().width();
            super.draw(canvas);
        }
    }

    @Test public void batteryAnimationContinuesFromItsVisibleLevelAndFreshness() {
        BatteryMotion initial = BatteryMotion.update(20, false, null, 100);
        BatteryMotion rising = BatteryMotion.update(80, true, initial, 100);
        assertEquals(50, rising.level(230), .01f);
        assertEquals(.5f, rising.freshness(230), .01f);
        assertSame(rising, BatteryMotion.update(80, true, rising, 230));
        BatteryMotion replaced = BatteryMotion.update(35, false, rising, 230);
        assertEquals(50, replaced.level(230), .01f);
        assertEquals(.5f, replaced.freshness(230), .01f);
        assertEquals(35, replaced.level(490), .01f);
        assertEquals(0, replaced.freshness(490), .01f);
        assertFalse(replaced.animating(490));
    }

    @Test public void secondaryBubbleCrossfadesWhenItsEarbudIconChanges() {
        IslandView view = new IslandView(RuntimeEnvironment.getApplication(), IslandHost.NONE);
        IslandItem pair = buds(false);
        var pairIcon = new DrawCounter();
        var leftIcon = new DrawCounter();
        pair.icon = pairIcon;
        pair.headphones = new HeadphoneCard(List.of(
                new HeadphoneCard.Battery(70, true, leftIcon),
                new HeadphoneCard.Battery(50, true, null)), List.of(), -1);
        IslandItem left = buds(false);
        left.icon = pairIcon;
        left.headphones = new HeadphoneCard(List.of(
                pair.headphoneBattery(0), new HeadphoneCard.Battery(50, false, null)), List.of(), -1);

        BubbleContent before = new BubbleContent(view, pair);
        BubbleContent fade = new BubbleContent(view, left, before);
        Canvas canvas = new Canvas(Bitmap.createBitmap(30, 30, Bitmap.Config.ARGB_8888));
        RectF bounds = new RectF(0, 0, 30, 30);
        fade.draw(canvas, bounds, 1, 1000);
        assertEquals(0, leftIcon.draws);
        assertEquals(1, pairIcon.draws);
        ShadowSystemClock.advanceBy(Duration.ofMillis(90));
        fade.draw(canvas, bounds, 1, 1000);
        assertEquals(1, leftIcon.draws);
        assertEquals(2, pairIcon.draws);
        ShadowSystemClock.advanceBy(Duration.ofMillis(260));
        fade.draw(canvas, bounds, 1, 1000);
        assertEquals(2, leftIcon.draws);
        assertEquals(2, pairIcon.draws);
        assertFalse(fade.animating(IslandView.now()));
    }

    @Test public void selectorIconRespondsToPressWithTheStandardButtonScale() {
        IslandView view = new IslandView(RuntimeEnvironment.getApplication(), IslandHost.NONE);
        IslandItem item = buds(false);
        var icon = new DrawCounter();
        item.headphones = new HeadphoneCard(item.headphones.batteries(),
                List.of(new HeadphoneCard.Mode(icon, () -> {})), 0);
        CardBody card = view.bodies().create(item, 337, false);
        renderCard(card);
        int restingWidth = icon.lastWidth;
        view.buttons().press(card.hit(306, 31), item);
        ShadowSystemClock.advanceBy(Duration.ofMillis(120));
        renderCard(card);
        assertTrue(icon.lastWidth < restingWidth);
        view.buttons().release();
        ShadowSystemClock.advanceBy(Duration.ofMillis(400));
        renderCard(card);
        assertEquals(restingWidth, icon.lastWidth);
    }

    @Test public void aTapOnTheRailChoosesTheNearestModeUpToTheCardEdge() {
        IslandView view = new IslandView(RuntimeEnvironment.getApplication(), IslandHost.NONE);
        IslandItem item = buds(false);
        List<Integer> chosen = new ArrayList<>();
        List<HeadphoneCard.Mode> modes = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            int row = i;
            modes.add(new HeadphoneCard.Mode(null, () -> chosen.add(row)));
        }
        item.headphones = new HeadphoneCard(item.headphones.batteries(), modes, 0);
        CardBody card = view.bodies().create(item, 337, false);
        card.hit(306, 47).run.run(); // the top of the second disc
        card.hit(306, 74).run.run(); // the bottom of the second disc, almost the third
        card.hit(335, 87).run.run(); // the card edge
        card.hit(282, 31).run.run(); // left of the rail
        assertEquals(List.of(1, 2, 2, 0), chosen);
        assertNull(card.hit(270, 31));
        assertNull(card.hit(306, 5));
    }

    @Test @Config(qualifiers = "it-rIT-mdpi")
    public void theModeMessagesAreNotCut() {
        IslandView view = new IslandView(RuntimeEnvironment.getApplication(), IslandHost.NONE);
        for (String key : new String[] {"island_buds_noise_failed", "island_buds_noise_unavailable"}) {
            IslandItem item = buds(false);
            setModes(item, -1);
            item.detail = IslandText.get(RuntimeEnvironment.getApplication(), key);
            CardBody card = view.bodies().create(item, 337, false);
            StaticLayout detail = ReflectionHelpers.getField(card, "detail");
            for (int line = 0; line < detail.getLineCount(); line++) {
                assertEquals(key, 0, detail.getEllipsisCount(line));
            }
        }
    }

    @Test public void headphoneCardUsesOnlyTheBatteriesAndControlsSuppliedByTheModel() {
        IslandView view = new IslandView(RuntimeEnvironment.getApplication(), IslandHost.NONE);
        IslandItem item = new IslandItem("headphones-test");
        item.title = "Headphones";
        var battery = new HeadphoneCard.Battery(65, true, new DrawCounter());
        item.headphones = new HeadphoneCard(List.of(battery), List.of(), -1);
        CardBody batteryOnly = view.bodies().create(item, 337, false);
        assertTrue(batteryOnly instanceof HeadphoneBody);
        assertEquals(Color.TRANSPARENT, renderCard(batteryOnly).getPixel(306, 31));
        assertNull(batteryOnly.hit(306, 31));

        AtomicInteger chosen = new AtomicInteger();
        HeadphoneCard.Mode readOnly = new HeadphoneCard.Mode(null, null);
        item.headphones = new HeadphoneCard(List.of(battery), List.of(readOnly, readOnly, readOnly,
                new HeadphoneCard.Mode(null, chosen::incrementAndGet)), 3);
        CardBody fourModes = view.bodies().create(item, 337, false);
        assertTrue(fourModes.h > batteryOnly.h);
        assertEquals(Color.WHITE, renderCard(fourModes).getPixel(306, 116));
        assertNull(fourModes.hit(306, 31));
        assertNotNull(fourModes.hit(306, 116));
        fourModes.hit(306, 116).run.run();
        assertEquals(1, chosen.get());
    }

    private static void setBatteries(IslandItem item, int currentMask, int... levels) {
        List<HeadphoneCard.Battery> batteries = new ArrayList<>(levels.length);
        for (int i = 0; i < levels.length; i++) {
            batteries.add(new HeadphoneCard.Battery(levels[i], (currentMask & (1 << i)) != 0,
                    item.headphoneBattery(i).icon()));
        }
        item.headphones = new HeadphoneCard(batteries, List.of(), -1);
    }

    private static void setModes(IslandItem item, int selected) {
        HeadphoneCard.Mode mode = new HeadphoneCard.Mode(null, null);
        item.headphones = new HeadphoneCard(item.headphones.batteries(), List.of(mode, mode, mode), selected);
    }

    private static IslandItem buds(boolean intro) {
        IslandItem item = new IslandItem("buds-motion");
        item.eventLayout = IslandItem.EventLayout.BUDS;
        item.title = "Pixel Buds 2a";
        setBatteries(item, 7, 100, 100, 100);
        item.budsIntro = intro;
        return item;
    }

    private static Bitmap render(CompactContent content) {
        return render(content, content.desiredWidth());
    }

    private static Bitmap render(CompactContent content, float width) {
        Bitmap frame = Bitmap.createBitmap(360, 40, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(frame);
        canvas.drawColor(Color.BLACK);
        float half = width / 2;
        content.draw(canvas, new RectF(180 - half, 5, 180 + half, 35), 1, 1000);
        return frame;
    }

    private static boolean hasGreen(Bitmap frame, int start, int end) {
        return hasColor(frame, start, end, color -> Color.green(color) > Color.red(color) + 50);
    }

    private static boolean hasGray(Bitmap frame, int start, int end) {
        return hasColor(frame, start, end, color -> Color.red(color) >= 105 && Color.red(color) <= 145
                && Color.red(color) == Color.green(color));
    }

    private static boolean hasWhite(Bitmap frame, int start, int end) {
        return hasColor(frame, start, end, color -> Color.red(color) >= 240 && Color.green(color) >= 240);
    }

    private static boolean hasColor(Bitmap frame, int start, int end, java.util.function.IntPredicate matches) {
        for (int x = start; x < end; x++) {
            for (int y = 5; y < 35; y++) {
                if (matches.test(frame.getPixel(x, y))) return true;
            }
        }
        return false;
    }
}
