package dev.android.dynamicisland.settings;

import static org.junit.Assert.*;
import android.content.SharedPreferences;
import android.widget.SeekBar;
import dev.android.dynamicisland.R;
import dev.android.dynamicisland.island.graphics.Spring;
import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import org.robolectric.util.ReflectionHelpers;

/** #63: one animation speed for the island's motion, chosen with a slider above the live preview. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk=35,qualifiers="ko-rKR-w360dp-h800dp-night-xxhdpi")
public class AnimationSpeedTest {
    @After public void reset() { Spring.setPace(1f); }

    /** Frames until a spring from 0 to 100 settles at 120 Hz. */
    private static int framesToSettle(Spring spring) {
        spring.snapTo(0f);
        spring.animateTo(100f);
        int frames = 0;
        while (spring.step(1f / 120f) && frames < 10000) frames++;
        return frames;
    }

    @Test public void paceScalesSpringTimeButSteadySpringsKeepTheirOwn() {
        Spring.setPace(1f);
        int normal = framesToSettle(new Spring(0f, .4f, .8f));
        Spring.setPace(.5f);
        int calm = framesToSettle(new Spring(0f, .4f, .8f));
        int steady = framesToSettle(new Spring(0f, .4f, .8f).steady());
        Spring.setPace(2f);
        int fast = framesToSettle(new Spring(0f, .4f, .8f));
        assertEquals(normal * 2, calm, 2);
        assertEquals(normal / 2f, fast, 2);
        assertEquals(normal, steady);
        assertEquals(35, Spring.paced(70));
        Spring.setPace(.5f);
        assertEquals(140, Spring.paced(70));
    }

    @Test public void paceIsClamped() {
        Spring.setPace(10f);
        assertEquals(Spring.MAX_PACE, Spring.pace(), 0f);
        Spring.setPace(0f);
        assertEquals(Spring.MIN_PACE, Spring.pace(), 0f);
    }

    @Test public void sliderSavesTheSpeedAndAppliesIt() {
        try(var controller=Robolectric.buildActivity(SettingsActivity.class).setup()) {
            SettingsActivity a=controller.get();SharedPreferences prefs=ReflectionHelpers.getField(a,"prefs");
            prefs.edit().clear().commit();ModuleSettings.configurePreview(prefs);
            assertEquals(1f, Spring.pace(), 0f);
            a.openSetting(SettingsSearchCatalog.Route.APPEARANCE,R.string.anim_title,0);
            android.view.ViewGroup box=(android.view.ViewGroup)a.page().findViewWithTag(a.getString(R.string.animation_speed));
            assertNotNull(box);
            SeekBar bar=null;
            for(int i=0;i<box.getChildCount();i++) if(box.getChildAt(i) instanceof SeekBar) bar=(SeekBar)box.getChildAt(i);
            assertNotNull(bar);
            assertEquals(AnimationSpeedSlider.progressFor(100), bar.getProgress());
            assertEquals(15, bar.getMax());
            SeekBar.OnSeekBarChangeListener listener=ReflectionHelpers.getField(bar,"mOnSeekBarChangeListener");
            listener.onStartTrackingTouch(bar);
            bar.setProgress(AnimationSpeedSlider.progressFor(60));
            listener.onStopTrackingTouch(bar);
            assertEquals(60, prefs.getInt(ModuleSettings.KEY_ANIMATION_SPEED,0));
            assertEquals(.6f, Spring.pace(), 1e-4f);
            prefs.edit().putInt(ModuleSettings.KEY_ANIMATION_SPEED, 900).commit();
            assertEquals(200, ModuleSettings.readAnimationSpeed(prefs));
            prefs.edit().clear().commit();ModuleSettings.configurePreview(prefs);
            assertEquals(1f, Spring.pace(), 0f);
        }
    }

    @Test public void searchFindsTheSpeed() {
        try(var controller=Robolectric.buildActivity(SettingsActivity.class).setup()) {
            SettingsSearchCatalog catalog=new SettingsSearchCatalog(controller.get());
            boolean found=false;
            for(var row:catalog.rows.values()) if(row.title==R.string.animation_speed) found=true;
            assertTrue(found);
        }
    }
}
