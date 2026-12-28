package dev.android.dynamicisland.island.graphics;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class FramePacerTest {
    private static int framesInOneSecond(boolean limited, boolean interactive) {
        FramePacer pacer = new FramePacer();
        int drawn = 0;
        for (int i = 1; i <= 120; i++) if (pacer.allow(limited, interactive, i * 1_000_000_000L / 120)) drawn++;
        return drawn;
    }

    @Test public void onlyMovementTheUserMakesGetsTheFullRate() {
        assertEquals(120, framesInOneSecond(false, true));
        assertEquals(60, framesInOneSecond(false, false));
        assertEquals(60, framesInOneSecond(true, true));
        assertEquals(30, framesInOneSecond(true, false));
    }
}
