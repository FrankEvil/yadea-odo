package com.yadea.odo.widget;

import android.content.Context;
import com.yadea.odo.R;

/** 配色独立于布局，应用内、系统钉选和桌面刷新共用同一份设置。 */
public enum WidgetTheme {
    TRIP("trip", "通勤橙", 0xFFB54408, 0xFFFFAD73, R.drawable.widget_bg_trip),
    RANGE("range", "续航蓝", 0xFF0759B3, 0xFF8CC7FF, R.drawable.widget_bg_range),
    INK("ink", "石墨黑", 0xFFF6F9FC, 0xFFF6F9FC, R.drawable.widget_bg_ink);

    private static final String PREFS = "widget_appearance";
    private static final String KEY = "theme";
    private final String id;
    public final String label;
    public final int accent;
    private final int darkAccent;
    private final int background;

    WidgetTheme(String id, String label, int accent, int darkAccent, int background) {
        this.id = id;
        this.label = label;
        this.accent = accent;
        this.darkAccent = darkAccent;
        this.background = background;
    }

    public static WidgetTheme load(Context context) {
        String value = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null);
        for (WidgetTheme theme : values()) if (theme.id.equals(value)) return theme;
        return TRIP;
    }

    public void save(Context context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, id).apply();
    }

    public int swatch() {
        return this == INK ? 0xFF233347 : accent;
    }

    boolean dark(int style) {
        return this == INK || style == OdoWidget.STYLE_NIGHT;
    }

    int background(int style) {
        if (style == OdoWidget.STYLE_NIGHT && this != INK) return R.drawable.widget_wide_night;
        if (style == OdoWidget.STYLE_CREAM && this == TRIP) return R.drawable.widget_wide_cream;
        return background;
    }

    int highlight(int style) {
        return dark(style) ? darkAccent : accent;
    }

    int secondary(int style) {
        if (dark(style)) return 0xFFC4D0DE;
        return style == OdoWidget.STYLE_CREAM && this == TRIP ? 0xFF68513E : 0xFF526173;
    }

    int tripColor(int style) {
        if (this == TRIP) return highlight(style);
        return dark(style) ? 0xFFD2DBE7 : 0xFF435569;
    }

    int rangeColor(int style) {
        if (this == RANGE) return highlight(style);
        return dark(style) ? 0xFFF6F9FC : 0xFF243449;
    }
}
