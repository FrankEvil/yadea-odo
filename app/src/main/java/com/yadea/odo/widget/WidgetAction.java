package com.yadea.odo.widget;

import android.content.Context;
import android.content.SharedPreferences;

import com.yadea.odo.R;
import com.yadea.odo.core.VehicleCapabilities;
import com.yadea.odo.core.VehicleSettings;

import java.util.Map;

/**
 * 桌面小部件底部 4 个快捷按钮的可选功能目录与本地持久化（6 项基础控车 + 10 项已核验车辆设置）。
 * 默认保持「开机 | 锁车 | 座垫 | 寻车」，与旧版视觉及行为 100% 兼容。
 */
public enum WidgetAction {
    // ── 基础控车（6 项） ──
    POWER_ON("开机", "开机（上电解锁）", R.drawable.ic_power_dark, 0x04, null),
    POWER_OFF("关机", "关机（下电）", R.drawable.ic_power_off_dark, 0x0E, null),
    LOCK("锁车", "锁车（设防落锁）", R.drawable.ic_lock_dark, 0x01, null),
    UNLOCK("解锁", "解锁（撤防）", R.drawable.ic_unlock_dark, 0x02, null),
    SEAT("座垫", "开座垫（座桶锁）", R.drawable.ic_seat_dark, 0x09, null),
    FIND("寻车", "寻车（鸣笛闪灯）", R.drawable.ic_find_dark, 0x03, null),

    // ── 车辆设置（10 项） ──
    TCS("TCS", "TCS 车身稳定（开/关）", R.drawable.ic_tcs_dark, -1, VehicleSettings.TCS),
    RANGE("长续航", "节能长续航 / 性能切换", R.drawable.ic_eco_dark, -1, VehicleSettings.RANGE),
    LIGHT("大灯", "自动感应大灯（开/关）", R.drawable.ic_light_dark, -1, VehicleSettings.LIGHT),
    WALK("推行", "助力推行（开/关）", R.drawable.ic_walk_dark, -1, VehicleSettings.WALK),
    DESCENT("缓降", "陡坡缓降（开/关）", R.drawable.ic_descent_dark, -1, VehicleSettings.DESCENT),
    HOLD("驻停", "坡道驻停（开/关）", R.drawable.ic_hold_dark, -1, VehicleSettings.HOLD),
    ALARM("报警音", "防盗报警音（开/关）", R.drawable.ic_alarm_dark, -1, VehicleSettings.ALARM),
    GUARD("设防", "关机自动设防（切换）", R.drawable.ic_shield_dark, -1, VehicleSettings.GUARD),
    VOLUME("音量", "车辆音量（低/中/高循环）", R.drawable.ic_volume_dark, -1, VehicleSettings.VOLUME),
    CLOCK("校时", "仪表时间同步", R.drawable.ic_clock_dark, -1, VehicleSettings.CLOCK);

    public static final int SLOT_COUNT = 4;
    private static final String PREFERENCES = "widget_appearance";
    private static final String KEY_SLOTS = "control_slots";
    private static final String KEY_CONFIRM_CLOSE_TCS = "confirm_close_tcs";

    public final String shortLabel;
    public final String fullTitle;
    public final int iconRes;
    public final int commandCode;
    public final VehicleSettings setting;

    WidgetAction(String shortLabel, String fullTitle, int iconRes, int commandCode, VehicleSettings setting) {
        this.shortLabel = shortLabel;
        this.fullTitle = fullTitle;
        this.iconRes = iconRes;
        this.commandCode = commandCode;
        this.setting = setting;
    }

    public boolean isSetting() {
        return setting != null;
    }

    public static WidgetAction[] defaults() {
        return new WidgetAction[]{POWER_ON, LOCK, SEAT, FIND};
    }

    public static WidgetAction fromName(String raw, WidgetAction fallback) {
        if (raw == null || raw.isEmpty()) return fallback;
        for (WidgetAction a : values()) {
            if (a.name().equalsIgnoreCase(raw.trim())) return a;
        }
        return fallback;
    }

    /** 解析逗号分隔的 4 槽位字符串，缺失或未知项自动回退对应默认项。 */
    public static WidgetAction[] parseSlots(String csv) {
        WidgetAction[] def = defaults();
        if (csv == null || csv.trim().isEmpty()) return def;
        String[] parts = csv.split(",", -1);
        WidgetAction[] out = new WidgetAction[SLOT_COUNT];
        for (int i = 0; i < SLOT_COUNT; i++) {
            String token = i < parts.length ? parts[i] : "";
            out[i] = fromName(token, def[i]);
        }
        return out;
    }

    public static String formatSlots(WidgetAction[] slots) {
        WidgetAction[] def = defaults();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < SLOT_COUNT; i++) {
            if (i > 0) sb.append(',');
            WidgetAction a = (slots != null && i < slots.length && slots[i] != null) ? slots[i] : def[i];
            sb.append(a.name());
        }
        return sb.toString();
    }

    public static boolean isDefaultSlots(WidgetAction[] slots) {
        WidgetAction[] def = defaults();
        if (slots == null || slots.length != SLOT_COUNT) return false;
        for (int i = 0; i < SLOT_COUNT; i++) {
            if (slots[i] != def[i]) return false;
        }
        return true;
    }

    /** 根据当前车况返回小部件按钮短文案（例如音量档位动态显示 低音/中音/高音）。 */
    public String displayLabel(VehicleCapabilities caps, Map<String, String> extra) {
        if (this == VOLUME && caps != null && extra != null && caps.supportsVolume()) {
            int lv = caps.volumeLevel(extra);
            if (lv == 0) return "低音";
            if (lv == 1) return "中音";
            if (lv == 2) return "高音";
        }
        return shortLabel;
    }

    /**
     * 判断小部件按钮是否应使用主题高亮强调色：
     * - 基础「开机」按钮保持主题主控高亮（与默认版视觉完全一致）；
     * - 开关类与设防模式设置项在车况明确为「开启 / 自动设防」时点亮高亮色，关闭或未知时用常规色。
     */
    public boolean isHighlighted(VehicleCapabilities caps, Map<String, String> extra) {
        if (this == POWER_ON) return true;
        if (!isSetting() || caps == null || extra == null || extra.isEmpty()) return false;
        if (this == GUARD) {
            return caps.guardMode(extra) == 1;
        }
        if (this == VOLUME || this == CLOCK) return false;
        return Boolean.TRUE.equals(caps.switchState(setting, extra));
    }

    /** 读取本地缓存中开关型设置的当前布尔值（未知返回 null）。 */
    public Boolean cachedSwitchState(VehicleCapabilities caps, Map<String, String> extra) {
        if (!isSetting() || caps == null || extra == null || extra.isEmpty()) return null;
        return caps.switchState(setting, extra);
    }

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE);
    }

    public static WidgetAction[] loadSlots(Context c) {
        return parseSlots(prefs(c).getString(KEY_SLOTS, null));
    }

    public static void saveSlot(Context c, int slotIndex, WidgetAction action) {
        if (slotIndex < 0 || slotIndex >= SLOT_COUNT || action == null) return;
        WidgetAction[] cur = loadSlots(c);
        cur[slotIndex] = action;
        prefs(c).edit().putString(KEY_SLOTS, formatSlots(cur)).apply();
    }

    public static void resetSlots(Context c) {
        prefs(c).edit().putString(KEY_SLOTS, formatSlots(defaults())).apply();
    }

    public static boolean confirmCloseTcs(Context c) {
        return prefs(c).getBoolean(KEY_CONFIRM_CLOSE_TCS, true);
    }

    public static void setConfirmCloseTcs(Context c, boolean enabled) {
        prefs(c).edit().putBoolean(KEY_CONFIRM_CLOSE_TCS, enabled).apply();
    }
}
