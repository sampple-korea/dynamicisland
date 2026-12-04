package dev.android.dynamicisland.island.source;

import static org.junit.Assert.*;

import android.app.Notification;
import android.os.Process;
import android.service.notification.StatusBarNotification;
import com.android.systemui.statusbar.phone.ongoingactivity.OngoingActivityDataHelper;
import dev.android.dynamicisland.island.model.IslandItem;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

/**
 * #66: the clock app turns a running timer back into an ordinary notification about a minute after it leaves the
 * screen, and System UI drops it from its live-activity lists. The card stays while that notification counts.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class ClockOutlivesLiveActivityTest {
    static final String CLOCK = "com.sec.android.app.clockpackage";
    static final String KEY = "0|" + CLOCK + "|2147483644|null|10421";

    public static final class Activity {
        public String mNotiID = KEY;
        public String mPackageName = CLOCK;
        public String mAppName = "Clock";
        public String mPrimaryInfo = "Timer";
        public Object mNotificationEntry;
    }

    public static final class Entry {
        public Object mSbn;
        Entry(Object sbn) { mSbn = sbn; }
    }

    /** System UI still lists it but no longer promotes it. */
    public static final class DemotedEntry {
        public Object mSbn;
        DemotedEntry(Object sbn) { mSbn = sbn; }
        public boolean isPromotedState() { return false; }
    }

    @Before @After public void clearStore() {
        OngoingActivityDataHelper.mOngoingActivityLists.clear();
        OngoingActivityDataHelper.hiddenOngoingActivityDataList.clear();
        OngoingActivityDataHelper.onlyShownNowbarItemMap.clear();
    }

    private static StatusBarNotification timer(long when, boolean ongoing, Boolean counting, long postTime) {
        Notification n = new Notification.Builder(RuntimeEnvironment.getApplication(), "timer")
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm).setContentTitle("Timer").setWhen(when)
                .setOngoing(ongoing).setCategory(Notification.CATEGORY_STOPWATCH).build();
        if (counting != null) {
            n.extras.putBoolean(Notification.EXTRA_SHOW_CHRONOMETER, counting);
            n.extras.putBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN, true);
        } else {
            n.extras.remove(Notification.EXTRA_SHOW_CHRONOMETER);
        }
        return new StatusBarNotification(CLOCK, CLOCK, 2147483644, null, 10421, 0, 0, n, Process.myUserHandle(), postTime);
    }

    private static List<IslandItem> collect(OaSource source, String foreground, Set<String> hidden) {
        List<IslandItem> out = new ArrayList<>();
        source.collect(out, hidden, new HashSet<>(), foreground);
        return out;
    }

    private static IslandItem clock(List<IslandItem> items) {
        for (IslandItem it : items) if (it.key.equals("oa:" + KEY)) return it;
        return null;
    }

    private static OaSource liveThenDropped(StatusBarNotification live, StatusBarNotification after) {
        OaSource source = new OaSource(RuntimeEnvironment.getApplication(), ClockOutlivesLiveActivityTest.class.getClassLoader());
        Activity activity = new Activity();
        activity.mNotificationEntry = new Entry(live);
        OngoingActivityDataHelper.mOngoingActivityLists.add(activity);
        source.notePosted(Collections.singletonList(live));
        IslandItem card = clock(collect(source, null, new HashSet<>()));
        assertNotNull(card);
        assertEquals(IslandItem.Kind.TIMER, card.kind);
        assertTrue(card.hasChronometer());
        OngoingActivityDataHelper.mOngoingActivityLists.clear();
        source.notePosted(after == null ? Collections.emptyList() : Collections.singletonList(after));
        return source;
    }

    @Test public void aTimerStillCountingKeepsItsCardAfterSystemUiDropsTheActivity() {
        long end = System.currentTimeMillis() + 5 * 60_000;
        OaSource source = liveThenDropped(timer(end, true, true, 1), timer(end, true, true, 2));
        IslandItem kept = clock(collect(source, null, new HashSet<>()));
        assertNotNull(kept);
        assertTrue(kept.hasChronometer());
        assertTrue(kept.chronoCountDown);
        assertNotNull(clock(collect(source, null, new HashSet<>()))); // and on every refresh after
    }

    @Test public void theCardGoesWhenTheNotificationGoesOrStopsCounting() {
        long end = System.currentTimeMillis() + 5 * 60_000;
        assertNull(clock(collect(liveThenDropped(timer(end, true, true, 1), null), null, new HashSet<>())));
        clearStore();
        assertNull(clock(collect(liveThenDropped(timer(end, true, true, 1), timer(end, true, false, 2)), null, new HashSet<>())));
        clearStore();
        assertNull(clock(collect(liveThenDropped(timer(end, true, true, 1), timer(end, false, true, 2)), null, new HashSet<>())));
    }

    @Test public void aNewStartTimeMovesTheClock() {
        long end = System.currentTimeMillis() + 5 * 60_000;
        long later = end + 90_000;
        OaSource source = liveThenDropped(timer(end, true, true, 1), timer(later, true, true, 2));
        IslandItem kept = clock(collect(source, null, new HashSet<>()));
        assertNotNull(kept);
        assertEquals(later, kept.chronoBase);
        long remaining = kept.chronoElapsedBase - android.os.SystemClock.elapsedRealtime();
        assertEquals(later - System.currentTimeMillis(), remaining, 2_000);
    }

    @Test public void aCustomLayoutThatChangesAgainLetsTheCardGo() {
        long end = System.currentTimeMillis() + 5 * 60_000;
        OaSource source = liveThenDropped(timer(end, true, true, 1), timer(end, true, null, 2));
        assertNotNull(clock(collect(source, null, new HashSet<>())));
        source.notePosted(Collections.singletonList(timer(end, true, null, 3))); // paused, say: posted again
        assertNull(clock(collect(source, null, new HashSet<>())));
    }

    @Test public void theClockAppOnScreenHidesTheKeptCardLikeAnyOther() {
        long end = System.currentTimeMillis() + 5 * 60_000;
        OaSource source = liveThenDropped(timer(end, true, true, 1), timer(end, true, true, 2));
        Set<String> hidden = new HashSet<>();
        assertNull(clock(collect(source, CLOCK, hidden)));
        assertTrue(hidden.contains("oa:" + KEY));
        assertNotNull(clock(collect(source, null, new HashSet<>())));
    }

    @Test public void aTimerStillListedButNoLongerPromotedKeepsItsCardToo() {
        long end = System.currentTimeMillis() + 5 * 60_000;
        StatusBarNotification live = timer(end, true, true, 1);
        OaSource source = new OaSource(RuntimeEnvironment.getApplication(), getClass().getClassLoader());
        Activity activity = new Activity();
        activity.mNotificationEntry = new Entry(live);
        OngoingActivityDataHelper.mOngoingActivityLists.add(activity);
        source.notePosted(Collections.singletonList(live));
        assertNotNull(clock(collect(source, null, new HashSet<>())));
        StatusBarNotification demoted = timer(end, true, true, 2);
        activity.mNotificationEntry = new DemotedEntry(demoted);
        source.notePosted(Collections.singletonList(demoted));
        IslandItem kept = clock(collect(source, null, new HashSet<>()));
        assertNotNull(kept);
        assertTrue(kept.hasChronometer());
    }
}
