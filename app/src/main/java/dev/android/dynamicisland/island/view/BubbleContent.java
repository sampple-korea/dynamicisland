package dev.android.dynamicisland.island.view;

import android.graphics.Canvas;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import dev.android.dynamicisland.island.graphics.Easing;
import dev.android.dynamicisland.island.model.IslandItem;
import dev.android.dynamicisland.settings.ModuleSettings;

/**
 * Content of the round side bubble: the item's leading icon, shrunk inside a progress ring when the
 * item reports determinate progress.
 */
public final class BubbleContent extends Content {
    private static final float ICON_RATIO = 0.56f;
    private static final float ICON_RATIO_WITH_RING = 0.44f;

    private static final int PAIR_ICON = 2;
    private static final long ICON_FADE_MS = 180;
    private final int iconIndex;
    private final BatteryMotion battery;
    private final IconFade iconFade;

    private record IconFade(float[] from, long start) {}

    BubbleContent(IslandView owner, IslandItem item) {
        this(owner, item, null);
    }

    BubbleContent(IslandView owner, IslandItem item, Content previous) {
        super(owner, item);
        int side = item.budsConnectedSide();
        iconIndex = side >= 0 && item.headphoneBattery(side).icon() != null ? side : PAIR_ICON;
        BubbleContent prior = previous instanceof BubbleContent bubble && item.key.equals(bubble.item.key)
                ? bubble : null;
        long now = IslandView.now();
        if (item.eventLayout == IslandItem.EventLayout.BUDS) {
            boolean live = item.headphoneBattery(0).current() || item.headphoneBattery(1).current();
            battery = BatteryMotion.update(budsBatteryLevel(side), live, prior == null ? null : prior.battery, now);
            iconFade = fadeFrom(prior, now);
        } else {
            battery = null;
            iconFade = null;
        }
    }

    private IconFade fadeFrom(BubbleContent previous, long now) {
        if (previous == null || previous.battery == null || ModuleSettings.lowPerformance()) return null;
        if (previous.iconIndex == iconIndex) return previous.iconFade;
        float[] from = new float[PAIR_ICON + 1];
        for (int i = 0; i < from.length; i++) from[i] = previous.iconAlpha(i, now);
        return new IconFade(from, now);
    }

    private float iconAlpha(int index, long now) {
        float target = iconIndex == index ? 1 : 0;
        if (iconFade == null) return target;
        float t = Easing.easeInOut((now - iconFade.start()) / (float) ICON_FADE_MS);
        return Easing.lerp(iconFade.from()[index], target, t);
    }

    @Override
    boolean animating(long now) {
        return battery != null && battery.animating(now)
                || iconFade != null && now - iconFade.start() < ICON_FADE_MS;
    }

    boolean captureBatteryRing(RectF bubble, BatteryHandoff.Ring[] rings) {
        if (battery == null || rings.length == 0) return false;
        int side = item.budsConnectedSide();
        if (side < 0) {
            int left = level(0);
            int right = level(1);
            side = left < 0 || right >= 0 && right < left ? 1 : 0;
        }
        if (side >= rings.length) return false;
        Drawable icon = iconIndex == PAIR_ICON ? item.icon : item.headphoneBattery(iconIndex).icon();
        rings[side] = new BatteryHandoff.Ring(bubble.centerX(), bubble.centerY(), batteryDiameter(bubble), 1, icon);
        return true;
    }

    private float batteryDiameter(RectF bubble) {
        return Math.min(owner.dp(IslandView.BUDS_RING_DP), Math.min(bubble.width(), bubble.height()));
    }

    private int budsBatteryLevel(int side) {
        if (side >= 0) return level(side);
        int left = level(0);
        int right = level(1);
        return left < 0 || right < 0 ? Math.max(left, right) : Math.min(left, right);
    }

    private int level(int index) {
        return item.headphoneBattery(index).level();
    }

    @Override
    float desiredWidth() {
        return owner.bubbleR * 2.0f;
    }

    @Override
    void draw(Canvas c, RectF bubble, float alpha, long elapsedIn) {
        if (item.eventLayout == IslandItem.EventLayout.BUDS) {
            drawBuds(c, bubble, alpha);
            return;
        }
        float iconSize;
        if (item.progress >= 0.0f && !item.isMedia) {
            owner.drawRing(c, bubble.centerX(), bubble.centerY(), (bubble.width() / 2.0f) - owner.dp(2.5f), item.progress, -1, alpha);
            iconSize = bubble.width() * ICON_RATIO_WITH_RING;
        } else {
            iconSize = bubble.width() * ICON_RATIO;
        }
        owner.drawLeadingMono(c, item, bubble.centerX() - (iconSize / 2.0f), bubble.centerY(), iconSize, alpha);
    }

    private void drawBuds(Canvas c, RectF bubble, float alpha) {
        float diameter = batteryDiameter(bubble);
        long now = IslandView.now();
        float cx = bubble.centerX();
        float cy = bubble.centerY();
        float freshness = battery.freshness(now);
        owner.drawHeadphoneBatteryGauge(c, cx, cy, diameter, battery.level(now), freshness, alpha);
        for (int i = 0; i <= PAIR_ICON; i++) {
            Drawable icon = i == PAIR_ICON ? item.icon : item.headphoneBattery(i).icon();
            owner.drawBudsIcon(c, icon, cx, cy, diameter, freshness, alpha * iconAlpha(i, now));
        }
    }
}
