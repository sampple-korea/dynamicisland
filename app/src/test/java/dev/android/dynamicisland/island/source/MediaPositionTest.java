package dev.android.dynamicisland.island.source;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.media.session.PlaybackState;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class MediaPositionTest {
    private static PlaybackState at(int state, long position, long time, String action) {
        PlaybackState.Builder b = new PlaybackState.Builder().setState(state, position, 1f, time);
        if (action != null) b.addCustomAction(action, action, 7);
        return b.build();
    }

    @Test public void onlyThePassingOfTimeIsIgnored() {
        PlaybackState before = at(PlaybackState.STATE_PLAYING, 10_000, 1_000, "like");
        assertTrue(MediaSource.onlyTimePassed(before, at(PlaybackState.STATE_PLAYING, 11_050, 2_000, "like")));
        assertFalse("seek", MediaSource.onlyTimePassed(before, at(PlaybackState.STATE_PLAYING, 60_000, 2_000, "like")));
        assertFalse("pause", MediaSource.onlyTimePassed(before, at(PlaybackState.STATE_PAUSED, 11_000, 2_000, "like")));
        assertFalse("button", MediaSource.onlyTimePassed(before, at(PlaybackState.STATE_PLAYING, 11_000, 2_000, "unlike")));
        assertFalse(MediaSource.onlyTimePassed(null, before));
    }
}
