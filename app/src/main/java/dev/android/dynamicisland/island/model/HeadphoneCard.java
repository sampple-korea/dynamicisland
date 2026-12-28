package dev.android.dynamicisland.island.model;

import android.graphics.drawable.Drawable;
import java.util.List;

/** Battery and listening controls supplied by a headphone source, in display order. */
public record HeadphoneCard(List<Battery> batteries, List<Mode> modes, int selectedMode) {
    public static final Battery UNKNOWN_BATTERY = new Battery(-1, false, null);

    public HeadphoneCard {
        batteries = List.copyOf(batteries);
        modes = List.copyOf(modes);
        if (selectedMode < 0 || selectedMode >= modes.size()) selectedMode = -1;
    }

    public Battery battery(int index) {
        return index >= 0 && index < batteries.size() ? batteries.get(index) : UNKNOWN_BATTERY;
    }

    /** A level of -1 is unknown. The optical offset is measured as a fraction of the icon width. */
    public record Battery(int level, boolean current, Drawable icon, float iconOffset) {
        public Battery(int level, boolean current, Drawable icon) {
            this(level, current, icon, 0);
        }
    }

    /** A null action indicates that the mode is currently read-only. */
    public record Mode(Drawable icon, Runnable action) {}
}
