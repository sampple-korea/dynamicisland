package dev.android.dynamicisland.island.graphics;

/** A per-surface render budget. Time remains real elapsed time; skipped frames never slow down clocks or springs. */
public final class FramePacer {
    private static final long INTERACTIVE_NS = 1_000_000_000L / 60;
    private static final long CONTINUOUS_NS = 1_000_000_000L / 30;
    /** Ambient motion (waveform, glow, pulsing icons) lasts for minutes: it never needs a 120 Hz display's full rate.
     *  Just under a 60 Hz frame, so that a 60 Hz display draws every one. */
    private static final long AMBIENT_NS = 1_000_000_000L / 65;
    /** Vsync timestamps can differ by a few microseconds between refresh cycles. */
    private static final long TOLERANCE_NS = 100_000;
    private long lastRendered;

    public boolean allow(boolean limited, boolean interactive, long frameNanos) {
        long interval = interval(limited, interactive);
        if (lastRendered != 0 && frameNanos >= lastRendered && frameNanos - lastRendered + TOLERANCE_NS < interval) return false;
        lastRendered = frameNanos;
        return true;
    }

    /** Delay before requesting vsync. Floor rounding lets the display choose the next suitable frame. */
    public long delayMillis(boolean limited, boolean interactive, long nowNanos) {
        if (lastRendered == 0 || nowNanos < lastRendered) return 0;
        return Math.max(0, interval(limited, interactive) - (nowNanos - lastRendered)) / 1_000_000;
    }

    public void reset() { lastRendered = 0; }

    private static long interval(boolean limited, boolean interactive) {
        if (interactive) return limited ? INTERACTIVE_NS : 0;
        return limited ? CONTINUOUS_NS : AMBIENT_NS;
    }
}
