package dev.android.dynamicisland.island.view;

import dev.android.dynamicisland.island.graphics.Easing;
import dev.android.dynamicisland.island.model.HeadphoneCard;
import dev.android.dynamicisland.settings.ModuleSettings;

/** Displayed battery arc and freshness tint. A new report starts from the current frame. */
public final class BatteryMotion {
    private static final long DURATION_MS = 260;
    private static final BatteryMotion[] EMPTY = {};
    private final float fromLevel, fromFreshness;
    private final int level;
    private final boolean current;
    private final long start;

    public static BatteryMotion[] update(HeadphoneCard data, BatteryMotion[] previous, long now) {
        int count = data == null ? 0 : data.batteries().size();
        if (count == 0) return EMPTY;
        BatteryMotion[] result = new BatteryMotion[count];
        for (int i = 0; i < count; i++) {
            var battery = data.battery(i);
            BatteryMotion old = previous != null && i < previous.length ? previous[i] : null;
            result[i] = update(battery.level(), battery.current(), old, now);
        }
        return result;
    }

    public static BatteryMotion update(int level, boolean current, BatteryMotion previous, long now) {
        int target = Math.max(0, level);
        if (previous != null && target == previous.level && current == previous.current) return previous;
        return new BatteryMotion(target, current, ModuleSettings.lowPerformance() ? null : previous, now);
    }

    private BatteryMotion(int level, boolean current, BatteryMotion previous, long now) {
        this.level = level;
        this.current = current;
        fromLevel = previous == null ? level : previous.level(now);
        fromFreshness = previous == null ? targetFreshness() : previous.freshness(now);
        start = now;
    }

    private float targetFreshness() {
        return current ? 1 : 0;
    }

    private float progress(long now) {
        return Easing.easeInOut((now - start) / (float) DURATION_MS);
    }

    public float level(long now) {
        return Easing.lerp(fromLevel, level, progress(now));
    }

    public float freshness(long now) {
        return Easing.lerp(fromFreshness, targetFreshness(), progress(now));
    }

    public boolean animating(long now) {
        return now - start < DURATION_MS && (fromLevel != level || fromFreshness != targetFreshness());
    }

    public static boolean animating(BatteryMotion[] batteries, long now) {
        for (BatteryMotion battery : batteries) {
            if (battery.animating(now)) return true;
        }
        return false;
    }
}
