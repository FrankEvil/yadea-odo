package com.yadea.odo.widget;

import android.content.Context;
import android.util.TypedValue;
import android.widget.RemoteViews;

import com.yadea.odo.R;
import com.yadea.odo.core.VehicleCapabilities;

import java.util.Map;

/** 更新控车栏的外观、自定义图标、文案与开关高亮状态，预览和桌面共用。 */
final class WidgetControls {
    static final int[] BUTTONS = {
            R.id.wBtnPower, R.id.wBtnLock, R.id.wBtnSeat, R.id.wBtnFind
    };
    private static final int[] ICONS = {
            R.id.wCtrlPowerIcon, R.id.wCtrlLockIcon, R.id.wCtrlSeatIcon, R.id.wCtrlFindIcon
    };
    private static final int[] LABELS = {
            R.id.wCtrlPowerText, R.id.wCtrlLockText, R.id.wCtrlSeatText, R.id.wCtrlFindText
    };

    private WidgetControls() {}

    static void apply(Context c, RemoteViews v, int style, WidgetTheme theme,
                      WidgetAction[] slots, VehicleCapabilities caps, Map<String, String> extra) {
        boolean tall = style == OdoWidget.STYLE_TALL;
        boolean night = style == OdoWidget.STYLE_NIGHT;
        boolean ink = theme == WidgetTheme.INK;
        boolean blue = theme == WidgetTheme.RANGE;
        int power = theme.highlight(style);
        int other = ink ? 0xFFF7FAFC : night ? 0xFFF7FBFF : blue ? 0xFF102A46 : 0xFF162334;
        int background = theme.dark(style)
                ? R.drawable.widget_controls_dark_press : R.drawable.widget_controls_light_press;
        int powerBackground = background;

        if (style == OdoWidget.STYLE_CREAM) {
            // 续航款的独立圆角按钮不使用分隔线，蓝色高亮键使用反白文字。
            if (ink) {
                power = other = 0xFFFFFFFF;
                powerBackground = background = R.drawable.widget_controls_ink_button;
            } else if (blue) {
                power = 0xFFFFFFFF;
                other = 0xFF243449;
                powerBackground = R.drawable.widget_controls_range_power;
                background = R.drawable.widget_controls_range_button;
            } else {
                other = 0xFF453B32;
                powerBackground = R.drawable.widget_controls_trip_power;
                background = R.drawable.widget_wide_cream_button;
            }
        } else {
            int rule = ink ? R.drawable.widget_controls_ink_rule
                    : night ? R.drawable.widget_wide_night_rule
                    : tall ? R.drawable.widget_controls_tall_rule : R.drawable.widget_wide_rule;
            v.setInt(R.id.wCtrlRow, "setBackgroundResource", rule);
        }

        WidgetAction[] activeSlots = (slots != null && slots.length == BUTTONS.length)
                ? slots : WidgetAction.defaults();
        for (int i = 0; i < BUTTONS.length; i++) {
            WidgetAction act = activeSlots[i] != null ? activeSlots[i] : WidgetAction.defaults()[i];
            boolean highlight = act.isHighlighted(caps, extra);
            int color = highlight ? power : other;
            v.setInt(BUTTONS[i], "setBackgroundResource", highlight ? powerBackground : background);
            v.setContentDescription(BUTTONS[i], act.fullTitle);
            if (tall) {
                v.setImageViewResource(BUTTONS[i], act.iconRes);
                v.setInt(BUTTONS[i], "setColorFilter", color);
            } else {
                v.setImageViewResource(ICONS[i], act.iconRes);
                v.setInt(ICONS[i], "setColorFilter", color);
                String text = act.displayLabel(caps, extra);
                v.setTextViewText(LABELS[i], text);
                v.setTextViewTextSize(LABELS[i], TypedValue.COMPLEX_UNIT_DIP, text.length() >= 3 ? 11.2f : 12f);
                v.setTextColor(LABELS[i], color);
            }
        }
    }
}
