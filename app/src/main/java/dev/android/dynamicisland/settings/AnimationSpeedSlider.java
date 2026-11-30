package dev.android.dynamicisland.settings;

import android.content.SharedPreferences;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import dev.android.dynamicisland.R;

/** How fast the island moves, 50 to 200 percent in steps of 10; the preview above replays at the new speed. */
final class AnimationSpeedSlider {
    private static final int STEP = 10;

    private final SettingsActivity activity;
    private final OneUi ui;
    private final SharedPreferences prefs;

    AnimationSpeedSlider(SettingsActivity activity, OneUi ui, SharedPreferences prefs) {
        this.activity = activity; this.ui = ui; this.prefs = prefs;
    }

    static int progressFor(int percent) {
        return (percent - ModuleSettings.ANIMATION_SPEED_MIN) / STEP;
    }

    static int percentFor(int progress) {
        return ModuleSettings.ANIMATION_SPEED_MIN + progress * STEP;
    }

    void addTo(LinearLayout group) {
        int initial = ModuleSettings.readAnimationSpeed(prefs);
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setTag(activity.getString(R.string.animation_speed));
        box.setPadding(ui.dp(22), ui.dp(14), ui.dp(22), ui.dp(8));
        TextView value = ui.text(activity.getString(R.string.animation_speed_format, initial), 17, ui.textColor);
        box.addView(value);
        SeekBar slider = new SeekBar(activity);
        slider.setMax(progressFor(ModuleSettings.ANIMATION_SPEED_MAX));
        slider.setProgress(progressFor(initial));
        slider.setContentDescription(activity.getString(R.string.animation_speed));
        box.addView(slider, new LinearLayout.LayoutParams(-1, ui.dp(48)));
        group.addView(box);
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            boolean tracking;
            public void onStartTrackingTouch(SeekBar bar) { tracking = true; }
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                value.setText(activity.getString(R.string.animation_speed_format, percentFor(progress)));
                if (fromUser) save(progress);
                if (fromUser && !tracking) activity.refreshPreview(LivePreview.RING);
            }
            public void onStopTrackingTouch(SeekBar bar) {
                tracking = false;
                save(bar.getProgress());
                activity.refreshPreview(LivePreview.RING);
            }
            private void save(int progress) {
                prefs.edit().putInt(ModuleSettings.KEY_ANIMATION_SPEED, percentFor(progress)).apply();
                ModuleSettings.applyAnimationSpeed(prefs);
            }
        });
    }
}
