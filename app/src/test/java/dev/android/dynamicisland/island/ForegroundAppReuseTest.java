package dev.android.dynamicisland.island;

import static org.junit.Assert.assertEquals;

import java.time.Duration;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowSystemClock;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class ForegroundAppReuseTest {
    private int asked;
    private String front = "a";
    private final ForegroundApp app = new ForegroundApp(() -> {
        asked++;
        return List.of(new ForegroundApp.Task(front, true, true, false));
    }, () -> null);

    @Test public void asksEveryTimeUntilTheSystemReportsChanges() {
        app.read();
        front = "b";
        assertEquals("b", app.read().packageName);
    }

    @Test public void reusesTheAnswerUntilTheNextChangeOrOneSecond() {
        app.invalidate();
        app.read();
        app.read();
        assertEquals(1, asked);
        front = "b";
        app.invalidate();
        assertEquals("b", app.read().packageName);
        ShadowSystemClock.advanceBy(Duration.ofSeconds(2));
        app.read();
        assertEquals(3, asked);
    }
}
