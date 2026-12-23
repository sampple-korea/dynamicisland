package dev.android.dynamicisland.xposed.hooks;

import static org.junit.Assert.*;
import static org.robolectric.util.ReflectionHelpers.ClassParameter.from;

import android.app.Notification;
import android.content.Context;
import android.service.notification.StatusBarNotification;
import android.view.View;
import com.android.systemui.statusbar.phone.ongoingactivity.OngoingActivityDataHelper;
import dev.android.dynamicisland.island.IslandController;
import dev.android.dynamicisland.settings.ModuleSettings;
import dev.android.dynamicisland.settings.RuntimeRegressionTest;
import dev.android.dynamicisland.settings.SettingsProvider;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

/** With "Keep notifications' original look" on, the shade shows live notifications as their app made them (#61). */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, shadows = RuntimeRegressionTest.EmptyXPrefs.class)
public class StockNotificationsTest {
    public static class ListEntry {
        public StatusBarNotification mSbn;
    }

    private final Context context = RuntimeEnvironment.getApplication();
    private android.content.SharedPreferences store;
    private final java.util.Map<String, Object> before = new java.util.HashMap<>();
    private int switchesChanged;

    /** The settings come through the module's provider, as in System UI. */
    @Before public void readSettingsAsSystemUiDoes() {
        for (String field : new String[]{"started", "prefs", "loaded", "viaProvider", "lastRemote", "onSwitchesChanged"}) {
            before.put(field, ReflectionHelpers.getStaticField(ModuleSettings.class, field));
        }
        Robolectric.buildContentProvider(SettingsProvider.class).create(SettingsProvider.AUTHORITY);
        store = ModuleSettings.openStore(context);
        store.edit().clear().commit();
        ReflectionHelpers.setStaticField(ModuleSettings.class, "started", true);
        ReflectionHelpers.setStaticField(ModuleSettings.class, "prefs", null);
        ReflectionHelpers.setStaticField(ModuleSettings.class, "loaded", false);
        ReflectionHelpers.setStaticField(ModuleSettings.class, "viaProvider", false);
        ReflectionHelpers.setStaticField(ModuleSettings.class, "lastRemote", null);
        ReflectionHelpers.callStaticMethod(ModuleSettings.class, "refresh");
        ModuleSettings.setOnSwitchesChanged(() -> switchesChanged++);
    }

    @After public void restoreSettings() {
        store.edit().clear().commit();
        ReflectionHelpers.callStaticMethod(ModuleSettings.class, "refresh");
        before.forEach((field, value) -> ReflectionHelpers.setStaticField(ModuleSettings.class, field, value));
    }

    private void keepOriginals(boolean on) {
        int changes = switchesChanged;
        boolean differs = ModuleSettings.stockNotifications() != on;
        store.edit().putBoolean(ModuleSettings.KEY_STOCK_NOTIFICATIONS, on).commit();
        ReflectionHelpers.callStaticMethod(ModuleSettings.class, "refresh");
        assertEquals(on, ModuleSettings.stockNotifications());
        assertEquals("the shade hears about it without a restart", changes + (differs ? 1 : 0), switchesChanged);
    }

    private void bind(Object row) {
        ReflectionHelpers.callStaticMethod(ShadeLiveCards.class, "bind", from(Object.class, row));
    }

    @Test public void theRowKeepsItsOwnViewsWhileTheIslandStillHasTheItem() {
        Object previous = ReflectionHelpers.getStaticField(IslandController.class, "instance");
        var store = OngoingActivityDataHelper.mOngoingActivityLists;
        store.clear(); store.add(new QuickPanelGateTest.Data());
        var row = new QuickPanelGateTest.ProbeExpandableNotificationRow(context);
        row.layout(0, 0, 360, 180); row.mPrivateLayout.layout(0, 0, 360, 180);
        View original = row.mPrivateLayout.mContractedChild;
        try {
            ReflectionHelpers.setStaticField(IslandController.class, "instance",
                    ReflectionHelpers.callConstructor(IslandController.class,
                            from(Context.class, context), from(ClassLoader.class, getClass().getClassLoader())));
            keepOriginals(true);
            bind(row);
            assertNotNull("the island still shows it", ShadeLiveCards.item("quick-panel-probe"));
            assertSame(original, row.mPrivateLayout.mContractedChild);
            assertFalse(ShadeLiveCards.isCardRow(row));
            assertTrue(row.mExpandable);

            keepOriginals(false);
            ShadeLiveCards.refreshVisibleCards(true); // what a settings change does
            assertTrue(row.mPrivateLayout.mContractedChild instanceof LiveCardView);
            assertFalse(row.mExpandable);

            keepOriginals(true);
            ShadeLiveCards.refreshVisibleCards(true);
            assertSame("switching it on puts the app's views back", original, row.mPrivateLayout.mContractedChild);
            assertSame(row.mPrivateLayout, original.getParent());
            assertEquals("no card is left behind", 1, row.mPrivateLayout.getChildCount());
            assertTrue("and the row can be expanded again", row.mExpandable && row.mPrivateLayout.mExpandable);
        } finally {
            CardRowState state = CardRowState.installedIn(row.mPrivateLayout);
            if (state != null) state.restore();
            store.clear();
            ReflectionHelpers.setStaticField(IslandController.class, "instance", previous);
        }
    }

    @Test @SuppressWarnings("deprecation") public void theStackOfLiveCardsIsLeftToSystemUi() {
        Notification summary = new Notification();
        summary.flags |= Notification.FLAG_GROUP_SUMMARY;
        summary.extras.putInt("android.ongoingActivityNoti.style", 1);
        ListEntry entry = new ListEntry();
        entry.mSbn = new StatusBarNotification("example.stocks", "example.stocks", 7, null, 10001, 1, 0, summary,
                android.os.Process.myUserHandle(), 1L);
        assertTrue(hidden(entry));
        keepOriginals(true);
        assertFalse(hidden(entry));
        keepOriginals(false);
        assertTrue(hidden(entry));
    }

    private static boolean hidden(ListEntry entry) {
        return ReflectionHelpers.callStaticMethod(HideDuplicated.class, "shouldHide", from(Object.class, entry));
    }
}
