package com.benny.openlauncher.util;

import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;

/** Six lightweight, offline KidsHome wallpaper palettes. */
public final class KidsHomeThemes {
    public static final String PREFS = "kid_home_appearance";
    public static final String KEY_THEME = "wallpaper_theme";
    public static final String[] NAMES = {
            "Лагуна", "Радужный закат", "Лесная поляна",
            "Космос", "Ягодное настроение", "Облачное небо"
    };
    private static final int[][] COLORS = {
            {0xffb8f1ed, 0xffd5e7ff},
            {0xffffd1a8, 0xffffb9d1},
            {0xffd8f2c0, 0xffb5dfc8},
            {0xffc9c8ff, 0xffd9c8f2},
            {0xffffd4e5, 0xffffe7b5},
            {0xffd8edff, 0xfff1f7ff}
    };
    private static final int[] HEADER = {
            0xff287f91, 0xffb85c79, 0xff477d59,
            0xff625a9e, 0xffa64e78, 0xff5686ad
    };

    private KidsHomeThemes() { }

    public static int normalize(int theme) {
        return theme < 0 || theme >= NAMES.length ? 0 : theme;
    }

    public static int headerColor(int theme) {
        return HEADER[normalize(theme)];
    }

    public static GradientDrawable wallpaper(int theme) {
        int index = normalize(theme);
        GradientDrawable drawable = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{COLORS[index][0], COLORS[index][1]});
        drawable.setGradientType(GradientDrawable.LINEAR_GRADIENT);
        return drawable;
    }
}
