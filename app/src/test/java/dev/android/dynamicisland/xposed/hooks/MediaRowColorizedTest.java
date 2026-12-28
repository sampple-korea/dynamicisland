package dev.android.dynamicisland.xposed.hooks;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

import android.app.Notification;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class MediaRowColorizedTest {
    @Test
    public void onlyAColorizedNotificationIsClearedAndHandedBack() {
        Notification n = new Notification();
        n.extras.putBoolean(Notification.EXTRA_COLORIZED, true);
        assertSame(n, MediaRowBackground.clearColorized(n));
        assertFalse(n.extras.getBoolean(Notification.EXTRA_COLORIZED));
        assertNull("already off: nothing to put back", MediaRowBackground.clearColorized(n));
        assertNull(MediaRowBackground.clearColorized(new Notification()));
    }
}
