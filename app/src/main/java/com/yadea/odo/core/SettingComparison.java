package com.yadea.odo.core;

import java.util.LinkedHashMap;
import java.util.Map;

/** 只在设置页存活期间比较同车的两份设置读数。未上报与实际的“关”严格分开。 */
public final class SettingComparison {
    private final String vehicle;
    public final long time;
    private final Map<String, String> values;

    public SettingComparison(String vehicle, long time, Map<String, String> sample) {
        this.vehicle = vehicle;
        this.time = time;
        values = select(sample);
    }

    public boolean belongsTo(String mac) {
        return vehicle != null && !vehicle.isEmpty() && vehicle.equalsIgnoreCase(mac);
    }

    public String compare(String mac, long newTime, Map<String, String> sample) {
        if (!belongsTo(mac) || newTime <= time) return null;
        Map<String,String> next = select(sample);
        int available = 0;
        StringBuilder changes = new StringBuilder();
        for (Map.Entry<String, String> entry : values.entrySet()) {
            String before = entry.getValue(), after = next.get(entry.getKey());
            if (missing(before) || missing(after)) continue;
            available++;
            if (!before.equals(after)) changes.append(entry.getKey()).append("  ")
                    .append(before).append(" → ").append(after).append('\n');
        }
        if (available == 0) return "两次没有共同上报的设置，暂时无法比较。";
        if (changes.length() == 0) changes.append("共同上报的设置读数未变化。\n");
        return changes + "\n共对比 " + available + " 项读数，缺少任一侧读数的项目已跳过。";
    }

    private static boolean missing(String v) {
        return v == null || v.isEmpty() || "--".equals(v) || "未上报".equals(v);
    }

    private static Map<String, String> select(Map<String,String> v) {
        Map<String,String> m = new LinkedHashMap<>();
        m.put("自动大灯", VehicleSettings.LIGHT.reading(v));
        m.put("TCS 工作模式", VehicleSettings.TCS.reading(v));
        m.put("自定义 TCS 配置码", v.get("customizeTcs"));
        m.put("后装报警音", VehicleSettings.switchValue(v.get("alarmSound")));
        m.put("报警灵敏度", v.get("alarmSensitivity"));
        m.put("报警模式码", v.get("alarmWarningMode"));
        m.put("报警主题码", v.get("alarmRingTheme"));
        m.put("报警音量", v.get("alarmVolume"));
        m.put("模拟声浪音量", v.get("soundVolume"));
        m.put("设防模式", v.get("offMode"));
        m.put("密码解锁状态", v.get("passwordUnlock"));
        m.put("自动下电", VehicleSettings.switchValue(v.get("autoPowerDown")));
        m.put("下电延时编码", v.get("autoPowerDownTime"));
        m.put("离车落锁", VehicleSettings.switchValue(v.get("leaveAutoLock")));
        m.put("落锁延时编码", v.get("leaveAutoLockTime"));
        m.put("长续航", VehicleSettings.RANGE.reading(v));
        m.put("推行辅助", VehicleSettings.WALK.reading(v));
        m.put("推行模式码", v.get("pushModeStatus"));
        m.put("后装推行模式码", v.get("pushModeAfterStatus"));
        m.put("陡坡缓降", VehicleSettings.DESCENT.reading(v));
        m.put("坡道驻停", VehicleSettings.HOLD.reading(v));
        return m;
    }
}
