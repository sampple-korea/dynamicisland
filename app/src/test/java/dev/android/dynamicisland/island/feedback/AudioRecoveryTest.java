package dev.android.dynamicisland.island.feedback;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;
import android.media.audiofx.Visualizer;
import android.os.Handler;
import dev.android.dynamicisland.settings.ModuleSettings;
import java.time.Duration;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.util.ReflectionHelpers;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=35,shadows=AudioRecoveryTest.Capture.class)
public class AudioRecoveryTest {
    @Implements(Visualizer.class)
    public static class Capture {
        static int created,released;
        static boolean fail;
        @Implementation protected void __constructor__(int session) { created++; }
        @Implementation protected static int[] getCaptureSizeRange() { return new int[]{128,1024}; }
        @Implementation protected static int getMaxCaptureRate() { return 30_000; }
        @Implementation protected int setEnabled(boolean active) { return Visualizer.SUCCESS; }
        @Implementation protected int setCaptureSize(int size) { if(fail)throw new IllegalStateException("Temporary audio service failure");return Visualizer.SUCCESS; }
        @Implementation protected int setScalingMode(int mode) { return Visualizer.SUCCESS; }
        @Implementation protected int setDataCaptureListener(Visualizer.OnDataCaptureListener listener,int rate,boolean wave,boolean fft) { return Visualizer.SUCCESS; }
        @Implementation protected void release() { released++; }
    }
    @Test public void captureAutomaticallyRetriesAndReleasesAPartiallyInitializedEffect() {
        ModuleSettings.configurePreview(ModuleSettings.openStore(RuntimeEnvironment.getApplication()));
        Capture.created=0;Capture.released=0;Capture.fail=true;
        var audio=new AudioLevels();Handler bg=ReflectionHelpers.getField(audio,"bg");
        audio.setActive(true);shadowOf(bg.getLooper()).idle();
        assertEquals(1,Capture.created);assertEquals(1,Capture.released);
        Capture.fail=false;
        shadowOf(bg.getLooper()).idleFor(Duration.ofSeconds(30));
        assertEquals("recovers without requiring pause/play",2,Capture.created);
        assertNotNull(ReflectionHelpers.getField(audio,"viz"));
        audio.setActive(false);shadowOf(bg.getLooper()).idle();
        assertEquals(2,Capture.released);
        shadowOf(bg.getLooper()).idleFor(Duration.ofSeconds(60));assertEquals(2,Capture.created);
        ((android.os.HandlerThread)bg.getLooper().getThread()).quitSafely();
    }
    @Test public void outputSoundWakesTheUiOncePerBurstEvenWithoutAPlayer() {
        ModuleSettings.configurePreview(ModuleSettings.openStore(RuntimeEnvironment.getApplication()));
        Capture.fail = false;
        AtomicInteger wakes = new AtomicInteger();
        var audio = new AudioLevels(wakes::incrementAndGet);
        Handler bg = ReflectionHelpers.getField(audio, "bg");
        try {
            audio.setActive(true);
            shadowOf(bg.getLooper()).idle();
            assertFalse(audio.isLive());

            byte[] signal = new byte[128];
            Arrays.fill(signal, (byte) 32);
            feedOutput(audio, bg, signal);
            assertTrue(audio.isLive());
            assertEquals(1, wakes.get());
            feedOutput(audio, bg, signal);
            assertEquals(1, wakes.get());

            shadowOf(bg.getLooper()).idleFor(Duration.ofMillis(501));
            assertFalse(audio.isLive());
            feedOutput(audio, bg, new byte[128]);
            assertEquals(1, wakes.get());
            feedOutput(audio, bg, signal);
            assertEquals(2, wakes.get());
        } finally {
            audio.setActive(false);
            shadowOf(bg.getLooper()).idle();
            ((android.os.HandlerThread) bg.getLooper().getThread()).quitSafely();
        }
    }

    private static void feedOutput(AudioLevels audio, Handler bg, byte[] fft) {
        bg.post(() -> ReflectionHelpers.callInstanceMethod(audio, "onFft",
                ReflectionHelpers.ClassParameter.from(byte[].class, fft),
                ReflectionHelpers.ClassParameter.from(int.class, 48_000_000)));
        shadowOf(bg.getLooper()).idle();
    }

    @Test public void inactivePlaybackCancelsPendingRecovery() {
        ModuleSettings.configurePreview(ModuleSettings.openStore(RuntimeEnvironment.getApplication()));
        Capture.created=0;Capture.released=0;Capture.fail=true;
        var audio=new AudioLevels();Handler bg=ReflectionHelpers.getField(audio,"bg");
        audio.setActive(true);shadowOf(bg.getLooper()).idle();assertEquals(1,Capture.created);
        audio.setActive(false);shadowOf(bg.getLooper()).idle();Capture.fail=false;
        shadowOf(bg.getLooper()).idleFor(Duration.ofSeconds(60));assertEquals(1,Capture.created);
        ((android.os.HandlerThread)bg.getLooper().getThread()).quitSafely();
    }
}
