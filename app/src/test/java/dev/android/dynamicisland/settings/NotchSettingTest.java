package dev.android.dynamicisland.settings;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.SharedPreferences;
import android.view.View;
import dev.android.dynamicisland.R;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

/** The notch style (#6) and the score option (#72) can be switched on in the app, and are off until then. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, qualifiers = "ko-rKR-w360dp-h800dp-xxhdpi")
public class NotchSettingTest {
    private static void check(String page, int title, String key) {
        try (var controller = Robolectric.buildActivity(SettingsActivity.class).setup()) {
            SettingsActivity activity = controller.get();
            SharedPreferences prefs = ReflectionHelpers.getField(activity, "prefs");
            activity.open(() -> ReflectionHelpers.callInstanceMethod(activity, page));
            View row = activity.page().findViewWithTag(activity.getString(title));
            assertNotNull(row);
            assertFalse(prefs.getBoolean(key, false));
            assertTrue(row.performClick());
            assertTrue(prefs.getBoolean(key, false));
            assertTrue(row.performClick());
            assertFalse(prefs.getBoolean(key, true));
        }
    }

    @Test public void theNotchStyleIsOnTheAppearancePage() {
        check("displayPage", R.string.notch_style, ModuleSettings.KEY_NOTCH_STYLE);
    }

    @Test public void theScoreOptionIsOnTheBehaviorPage() {
        check("behaviorPage", R.string.open_on_score, ModuleSettings.KEY_OPEN_ON_SCORE);
    }

    @Test public void theOriginalNotificationLookIsOnTheBehaviorPage() {
        check("behaviorPage", R.string.stock_notifications, ModuleSettings.KEY_STOCK_NOTIFICATIONS);
    }
}
