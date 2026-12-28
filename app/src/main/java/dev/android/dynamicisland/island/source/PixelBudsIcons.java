package dev.android.dynamicisland.island.source;

import android.content.Context;
import android.content.pm.PackageManager;
import android.content.res.Resources;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import dev.android.dynamicisland.xposed.XLog;

/** Google artwork stays in the companion APK. */
final class PixelBudsIcons {
    private static final String[] COMPONENTS = {
            "gs_tws_left_bud_vd_theme_24", "gs_tws_right_bud_vd_theme_24", "gs_tws_case_vd_theme_24"
    };
    /** Rail order: transparency, off, noise cancellation. */
    private static final String[] MODES = {
            "gs_noise_aware_vd_theme_24", "gs_noise_control_off_vd_theme_24", "gs_noise_control_on_vd_theme_24"
    };
    final Drawable pair;
    final Drawable[] components = new Drawable[COMPONENTS.length];
    final Drawable[] modes = new Drawable[MODES.length];

    PixelBudsIcons(Context context) {
        Resources resources;
        try {
            resources = context.getPackageManager().getResourcesForApplication(PixelBudsBatteryBridge.COMPANION);
        } catch (PackageManager.NameNotFoundException | RuntimeException ignored) {
            pair = null;
            return;
        }
        pair = load(resources, "gs_tws_buds_vd_theme_24");
        int size = Math.round(16 * context.getResources().getDisplayMetrics().density);
        int loaded = pair == null ? 0 : 1;
        for (int i = 0; i < COMPONENTS.length; i++) {
            Drawable icon = load(resources, COMPONENTS[i]);
            if (icon != null) {
                icon.setBounds(0, 0, size, size);
                loaded++;
            }
            components[i] = icon;
        }
        for (int i = 0; i < MODES.length; i++) {
            modes[i] = load(resources, MODES[i]);
            if (modes[i] != null) loaded++;
        }
        XLog.d("Pixel Buds 2a: Google icons loaded " + loaded);
    }

    private static Drawable load(Resources resources, String name) {
        try {
            int id = resources.getIdentifier(name, "drawable", PixelBudsBatteryBridge.COMPANION);
            if (id == 0) return null;
            Drawable icon = resources.getDrawable(id, null).mutate();
            icon.setTint(Color.WHITE);
            return icon;
        } catch (RuntimeException ignored) {
            return null;
        }
    }
}
