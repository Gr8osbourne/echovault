package my.echovault.recorder;

import android.content.Context;
import android.content.res.Configuration;
import android.os.Build;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * The phone's Material You colours (from the wallpaper, Android 12+) for the web layer, so
 * EchoVault matches the rest of the phone. Android 14+ gives the Material 3 roles directly; on
 * 12 and 13 they're read from the tonal palettes.
 */
final class ThemeColors {
    private ThemeColors() {
    }

    static boolean isDark(Context c) {
        return (c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
    }

    private static String hex(Context c, int res) {
        return String.format("#%06X", c.getColor(res) & 0xFFFFFF);
    }

    static JSONObject get(Context c) {
        JSONObject o = new JSONObject();
        try {
            o.put("dark", isDark(c));
            if (Build.VERSION.SDK_INT >= 34) {
                o.put("light", roles34(c, false));
                o.put("darkScheme", roles34(c, true));
            } else if (Build.VERSION.SDK_INT >= 31) {
                o.put("light", roles31(c, false));
                o.put("darkScheme", roles31(c, true));
            }
        } catch (JSONException ignored) {
        }
        return o;
    }

    private static JSONObject roles34(Context c, boolean dark) throws JSONException {
        JSONObject r = new JSONObject();
        if (dark) {
            r.put("primary", hex(c, android.R.color.system_primary_dark));
            r.put("onPrimary", hex(c, android.R.color.system_on_primary_dark));
            r.put("primaryContainer", hex(c, android.R.color.system_primary_container_dark));
            r.put("onPrimaryContainer", hex(c, android.R.color.system_on_primary_container_dark));
            r.put("secondary", hex(c, android.R.color.system_secondary_dark));
            r.put("secondaryContainer", hex(c, android.R.color.system_secondary_container_dark));
            r.put("onSecondaryContainer", hex(c, android.R.color.system_on_secondary_container_dark));
            r.put("tertiary", hex(c, android.R.color.system_tertiary_dark));
            r.put("error", hex(c, android.R.color.system_error_dark));
            r.put("surface", hex(c, android.R.color.system_surface_dark));
            r.put("surfaceContainer", hex(c, android.R.color.system_surface_container_dark));
            r.put("surfaceContainerHigh", hex(c, android.R.color.system_surface_container_high_dark));
            r.put("surfaceContainerHighest", hex(c, android.R.color.system_surface_container_highest_dark));
            r.put("onSurface", hex(c, android.R.color.system_on_surface_dark));
            r.put("onSurfaceVariant", hex(c, android.R.color.system_on_surface_variant_dark));
            r.put("outlineVariant", hex(c, android.R.color.system_outline_variant_dark));
        } else {
            r.put("primary", hex(c, android.R.color.system_primary_light));
            r.put("onPrimary", hex(c, android.R.color.system_on_primary_light));
            r.put("primaryContainer", hex(c, android.R.color.system_primary_container_light));
            r.put("onPrimaryContainer", hex(c, android.R.color.system_on_primary_container_light));
            r.put("secondary", hex(c, android.R.color.system_secondary_light));
            r.put("secondaryContainer", hex(c, android.R.color.system_secondary_container_light));
            r.put("onSecondaryContainer", hex(c, android.R.color.system_on_secondary_container_light));
            r.put("tertiary", hex(c, android.R.color.system_tertiary_light));
            r.put("error", hex(c, android.R.color.system_error_light));
            r.put("surface", hex(c, android.R.color.system_surface_light));
            r.put("surfaceContainer", hex(c, android.R.color.system_surface_container_light));
            r.put("surfaceContainerHigh", hex(c, android.R.color.system_surface_container_high_light));
            r.put("surfaceContainerHighest", hex(c, android.R.color.system_surface_container_highest_light));
            r.put("onSurface", hex(c, android.R.color.system_on_surface_light));
            r.put("onSurfaceVariant", hex(c, android.R.color.system_on_surface_variant_light));
            r.put("outlineVariant", hex(c, android.R.color.system_outline_variant_light));
        }
        return r;
    }

    /** Android 12 and 13: Material 3 roles from the tonal palettes (shade N is tone 100 - N/10). */
    private static JSONObject roles31(Context c, boolean dark) throws JSONException {
        JSONObject r = new JSONObject();
        if (dark) {
            r.put("primary", hex(c, android.R.color.system_accent1_200));
            r.put("onPrimary", hex(c, android.R.color.system_accent1_800));
            r.put("primaryContainer", hex(c, android.R.color.system_accent1_700));
            r.put("onPrimaryContainer", hex(c, android.R.color.system_accent1_100));
            r.put("secondary", hex(c, android.R.color.system_accent2_200));
            r.put("secondaryContainer", hex(c, android.R.color.system_accent2_700));
            r.put("onSecondaryContainer", hex(c, android.R.color.system_accent2_100));
            r.put("tertiary", hex(c, android.R.color.system_accent3_200));
            r.put("surface", hex(c, android.R.color.system_neutral1_900));
            r.put("surfaceContainer", hex(c, android.R.color.system_neutral1_800));
            r.put("surfaceContainerHigh", hex(c, android.R.color.system_neutral2_800));
            r.put("surfaceContainerHighest", hex(c, android.R.color.system_neutral2_700));
            r.put("onSurface", hex(c, android.R.color.system_neutral1_100));
            r.put("onSurfaceVariant", hex(c, android.R.color.system_neutral2_200));
            r.put("outlineVariant", hex(c, android.R.color.system_neutral2_700));
        } else {
            r.put("primary", hex(c, android.R.color.system_accent1_600));
            r.put("onPrimary", hex(c, android.R.color.system_accent1_0));
            r.put("primaryContainer", hex(c, android.R.color.system_accent1_100));
            r.put("onPrimaryContainer", hex(c, android.R.color.system_accent1_900));
            r.put("secondary", hex(c, android.R.color.system_accent2_600));
            r.put("secondaryContainer", hex(c, android.R.color.system_accent2_100));
            r.put("onSecondaryContainer", hex(c, android.R.color.system_accent2_900));
            r.put("tertiary", hex(c, android.R.color.system_accent3_600));
            r.put("surface", hex(c, android.R.color.system_neutral1_10));
            r.put("surfaceContainer", hex(c, android.R.color.system_neutral1_50));
            r.put("surfaceContainerHigh", hex(c, android.R.color.system_neutral2_50));
            r.put("surfaceContainerHighest", hex(c, android.R.color.system_neutral2_100));
            r.put("onSurface", hex(c, android.R.color.system_neutral1_900));
            r.put("onSurfaceVariant", hex(c, android.R.color.system_neutral2_700));
            r.put("outlineVariant", hex(c, android.R.color.system_neutral2_200));
        }
        return r;
    }
}
