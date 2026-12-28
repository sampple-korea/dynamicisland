package dev.android.dynamicisland.island.source;

import static org.junit.Assert.*;

import android.bluetooth.BluetoothDevice;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import dev.android.dynamicisland.island.model.IslandItem;
import dev.android.dynamicisland.settings.ModuleSettings;
import dev.android.dynamicisland.xposed.Refl;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowBluetoothDevice;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class PixelBudsSourceTest {
    private static final int UNCHANGED = PixelBudsBatteryBridge.UNCHANGED;
    /** Card order: transparency, off, noise cancellation. */
    private static final int TRANSPARENCY = 0, OFF = 1, CANCELLATION = 2;
    private final Handler main = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;
    private BluetoothDevice device;
    private PixelBudsSource source;
    private int changes;

    @Before public void connect() {
        prefs = RuntimeEnvironment.getApplication().getSharedPreferences("pixel-buds-source", 0);
        prefs.edit().clear().putBoolean(ModuleSettings.KEY_EVENT_BLUETOOTH, true).commit();
        ModuleSettings.configurePreview(prefs);
        device = ShadowBluetoothDevice.newInstance("00:11:22:33:44:55");
        Shadows.shadowOf(device).setName("Pixel Buds 2a");
        Shadows.shadowOf(device).setBondState(BluetoothDevice.BOND_BONDED);
        source = new PixelBudsSource(RuntimeEnvironment.getApplication(), main, () -> changes++);
        source.connect(device);
    }

    @After public void restore() {
        source.clear();
        main.removeCallbacksAndMessages(null);
        prefs.edit().clear().commit();
        ModuleSettings.configurePreview(prefs);
    }

    private IslandItem card() {
        List<IslandItem> cards = new ArrayList<>();
        source.collect(cards);
        return cards.get(0);
    }

    private void report(int left, int right, int box, int mode) {
        source.onBatteryRelay(device.getAddress(), new int[] {left, right, box}, mode, false);
    }

    private void mode(int mode) {
        source.onBatteryRelay(device.getAddress(), null, mode, false);
    }

    private void choose(int row) {
        card().headphones.modes().get(row).action().run();
    }

    private void idle(long ms) {
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms));
    }

    @Test public void theSelectorFollowsTheTapAndReturnsWhenTheChangeIsNotConfirmed() {
        report(80, 80, -1, 1);
        assertEquals(OFF, card().headphones.selectedMode());
        int before = changes;
        choose(CANCELLATION);
        assertEquals(CANCELLATION, card().headphones.selectedMode());
        assertTrue("the card is redrawn at once", changes > before);
        assertNull(card().detail);

        idle(2_000);
        assertEquals(OFF, card().headphones.selectedMode());
        assertNotNull(card().detail);
    }

    @Test public void aRejectedChangeReturnsToTheConfirmedMode() {
        report(80, 80, -1, 1);
        choose(TRANSPARENCY);
        source.onBatteryRelay(device.getAddress(), null, 1, true);
        assertEquals(OFF, card().headphones.selectedMode());
        assertNotNull(card().detail);
    }

    @Test public void aLateReportOfTheNewModeRemovesTheFailure() {
        report(80, 80, -1, 1);
        choose(CANCELLATION);
        idle(2_000);
        assertNotNull(card().detail);
        mode(1);
        assertNotNull("the old mode does not contradict the failure", card().detail);
        mode(2);
        assertEquals(CANCELLATION, card().headphones.selectedMode());
        assertNull(card().detail);
    }

    @Test public void theFailureDoesNotStayOnTheCard() {
        report(80, 80, -1, 1);
        idle(5_000); // past the intro, which ends with a refresh of its own
        choose(CANCELLATION);
        idle(2_000);
        assertNotNull(card().detail);
        int before = changes;
        idle(6_000);
        assertNull(card().detail);
        assertEquals(before + 1, changes);
    }

    @Test public void aNewAttemptRemovesThePreviousFailure() {
        report(80, 80, -1, 1);
        choose(CANCELLATION);
        idle(2_000);
        choose(TRANSPARENCY);
        assertNull(card().detail);
        idle(1_999);
        assertNull(card().detail);
    }

    @Test public void repeatedReportsDoNotRefreshTheIsland() {
        report(80, 79, 52, 2);
        idle(5_000);
        int before = changes;
        report(80, 79, 52, 2);
        report(80, 79, 52, UNCHANGED);
        mode(2);
        assertEquals(before, changes);
        report(80, 78, 52, UNCHANGED);
        mode(3);
        report(80, -1, 52, UNCHANGED); // only the freshness of one earbud
        assertEquals(before + 3, changes);
    }

    @Test public void anUnknownModeIsUnavailableButTheAdaptiveModeIsNot() {
        report(80, 80, -1, 0);
        assertNotNull(card().detail);
        mode(4);
        assertEquals(-1, card().headphones.selectedMode());
        assertNull(card().detail);
    }

    @Test public void aNewerSystemReadingReplacesARememberedLevelButNotALiveOne() {
        metadata("90");
        source.refreshBatteryMetadata(device);
        assertEquals(90, card().headphoneBattery(0).level());

        report(70, 70, -1, 1);
        metadata("71");
        source.refreshBatteryMetadata(device);
        assertEquals("a live reading wins", 70, card().headphoneBattery(0).level());

        report(-1, 70, -1, 1); // the left earbud is remembered from now on
        source.refreshBatteryMetadata(device);
        assertEquals("the system reading is no newer than before", 70, card().headphoneBattery(0).level());
        metadata("100");
        source.refreshBatteryMetadata(device);
        assertEquals(100, card().headphoneBattery(0).level());
        assertFalse(card().headphoneBattery(0).current());
    }

    @Test public void aReconnectionTakesTheLevelWrittenInTheMeantime() {
        metadata("40");
        source.refreshBatteryMetadata(device);
        source.clear();
        metadata("100");
        source.connect(device);
        assertEquals(100, card().headphoneBattery(0).level());
    }

    @Test public void theCardUsesTheNameGivenInTheBluetoothSettings() {
        source.clear();
        Shadows.shadowOf(device).setAlias("Test alias");
        source.connect(device);
        assertEquals("Test alias", card().title.toString());
    }

    @Test public void aFirstPairingGetsItsCardWhenTheBatteryIsReported() {
        BluetoothDevice fresh = ShadowBluetoothDevice.newInstance("00:11:22:33:44:66");
        Shadows.shadowOf(fresh).setName("Pixel Buds 2a");
        Shadows.shadowOf(fresh).setBondState(BluetoothDevice.BOND_BONDING);
        Shadows.shadowOf(fresh).setConnected(true);
        EventSource events = new EventSource(RuntimeEnvironment.getApplication(), main, () -> {});
        List<IslandItem> cards = new ArrayList<>();
        try {
            events.onBluetooth(new Intent(BluetoothDevice.ACTION_ACL_CONNECTED).putExtra(BluetoothDevice.EXTRA_DEVICE, fresh));
            events.collect(cards);
            assertTrue(cards.isEmpty());
            Shadows.shadowOf(fresh).setBondState(BluetoothDevice.BOND_BONDED);
            events.onBluetooth(new Intent(EventSource.BT_BATTERY_ACTION).putExtra(BluetoothDevice.EXTRA_DEVICE, fresh)
                    .putExtra(EventSource.BT_BATTERY_EXTRA, 80));
            events.collect(cards);
            assertEquals(1, cards.size());
            assertEquals(IslandItem.EventLayout.BUDS, cards.get(0).eventLayout);
        } finally {
            Shadows.shadowOf(fresh).setConnected(false);
            events.onBluetooth(new Intent(BluetoothDevice.ACTION_ACL_DISCONNECTED).putExtra(BluetoothDevice.EXTRA_DEVICE, fresh));
        }
    }

    /** What the system stores for the left earbud. */
    private void metadata(String level) {
        assertEquals(Boolean.TRUE, Refl.call(device, "setMetadata", 10, level.getBytes(StandardCharsets.US_ASCII)));
    }
}
