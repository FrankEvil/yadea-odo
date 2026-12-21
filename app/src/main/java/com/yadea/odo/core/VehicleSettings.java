package com.yadea.odo.core;

import java.util.Map;

/** 真实读数与离线演示的选项分开。未验证的枚举只显示原始值。 */
public enum VehicleSettings {
    TCS("安全守护", "TCS 车身稳定", "tcs", "控制湿滑或松软路面的牵引力稳定辅助。工作模式与自定义驾驶配置分开上报。"),
    ALARM("安全守护", "报警音", "alarmSound", "控制后装报警器提示音。关闭声音后触发报警仍有锁电机动作，与设防模式独立。"),
    GUARD("安全守护", "设防模式", "offMode", "设置关机后的设防偏好。车辆当前是否设防请看驻车状态。", "关机不设防", "关机自动设防"),
    LIGHT("灯光音效", "自动大灯", "autoHeadlight", "根据环境光自动控制大灯。自动开关与灯光亮灭分开上报。"),
    VOLUME("灯光音效", "车辆音量", null, "本车的车辆音量页对应报警音量读数，模拟声浪音量单独上报。", "低", "中", "高"),
    PASSWORD("感应解锁", "密码解锁", "passwordUnlock", "仅展示车机上报状态（本车状态 0 与 2 均为已关闭）。密码校验依赖雅迪云端，本地不读取或修改密码。"),
    SHUTDOWN("感应解锁", "离车定时关机", null, "车况分别上报静止自动下电与离车自动落锁两套参数，具体控制分支随车型配置变化。"),
    RANGE("骑行控制", "节能长续航", "longEndurance", "切换节能长续航与性能模式。本车状态 0 为开启节能长续航，1 为性能模式，2 为暂未开放。"),
    WALK("骑行控制", "助力推行", "helpCarSwitch", "开启后满足零速换档条件可进入推行辅助。开关状态与推行模式码分开上报。"),
    DESCENT("骑行控制", "陡坡缓降", "steepSlope", "控制下坡辅助限速功能开关。此处显示开关状态，不代表功能此刻正在介入。"),
    HOLD("骑行控制", "坡道驻停", "rampSlope", "控制坡道驻车防溜车功能开关。此处显示开关状态，不代表功能此刻正在介入。"),
    CLOCK("智能仪表", "仪表校时", null, "仅校准一次。近期校时结果和校时状态码均不代表自动同步开关。");

    public final String group;
    public final String title;
    public final String explanation;
    private final String field;
    private final String[] choices;
    private static final String UNKNOWN = "未上报";

    VehicleSettings(String group, String title, String field, String explanation, String... choices) {
        this.group = group;
        this.title = title;
        this.field = field;
        this.explanation = explanation;
        this.choices = choices.length == 0 ? new String[]{"关", "开"} : choices;
    }

    public String[] demoOptions() { return choices.clone(); }

    public static String[] volumeLabels() { return VOLUME.choices.clone(); }
    public static String volumeLabel(int level) {
        if (level < 0 || level >= VOLUME.choices.length) throw new IllegalArgumentException("音量档位无效");
        return VOLUME.choices[level];
    }

    public static String[] guardLabels() { return GUARD.choices.clone(); }
    public static String guardLabel(int mode) {
        if (mode < 0 || mode >= GUARD.choices.length) throw new IllegalArgumentException("设防模式无效");
        return GUARD.choices[mode];
    }

    private static String get(Map<String, String> values, String key) {
        String v = values.get(key);
        return v == null || v.isEmpty() || "--".equals(v) ? UNKNOWN : v;
    }

    private static String state(String value) {
        return UNKNOWN.equals(value) || value.startsWith("状态 ") ? value : "状态 " + value;
    }

    static String switchValue(String value) {
        if ("1".equals(value)) return "开";
        if ("0".equals(value)) return "关";
        return "2".equals(value) ? "状态 2" : UNKNOWN;
    }

    public String reading(Map<String, String> values) {
        switch (this) {
            case VOLUME: return "整车待确认";
            case SHUTDOWN:
                String power = switchValue(get(values, "autoPowerDown"));
                return UNKNOWN.equals(power) ? "下电未上报" : "下电 " + power;
            case CLOCK: return get(values, "syncTimeResult");
            default: break;
        }
        String value = get(values, field);
        if (UNKNOWN.equals(value)) return value;
        switch (this) {
            case TCS: return value.startsWith("模式 ") ? value : "模式 " + value;
            case RANGE: return state(value);
            case ALARM: return "后装 " + switchValue(value);
            case GUARD:
            case PASSWORD: return value;
            default: return switchValue(value);
        }
    }

    public String details(Map<String, String> v) {
        String extra;
        switch (this) {
            case TCS: extra = "工作模式码  " + get(v,"tcs").replace("模式 ", "")
                    + "\n自定义 TCS 配置码  " + get(v,"customizeTcs"); break;
            case CLOCK: extra = "校时结果  " + get(v,"syncTimeResult")
                    + "\n校时状态码  " + get(v,"syncTimeResultStatus"); break;
            case SHUTDOWN: extra = "自动下电  " + switchValue(get(v,"autoPowerDown"))
                    + "\n下电延时编码  " + get(v,"autoPowerDownTime")
                    + "\n离车落锁  " + switchValue(get(v,"leaveAutoLock"))
                    + "\n落锁延时编码  " + get(v,"leaveAutoLockTime"); break;
            case ALARM: extra = "报警灵敏度  " + get(v,"alarmSensitivity")
                    + "\n报警模式码  " + get(v,"alarmWarningMode")
                    + "\n报警铃声主题码  " + get(v,"alarmRingTheme"); break;
            case VOLUME: extra = "报警音量  " + get(v,"alarmVolume")
                    + "\n模拟声浪  " + switchValue(get(v,"soundWave"))
                    + "\n模拟声浪音量  " + get(v,"soundVolume"); break;
            case GUARD: extra = "当前驻车状态  " + get(v,"parking"); break;
            case PASSWORD: extra = "设置结果码  " + get(v,"passwordUnlockSettingResult"); break;
            case WALK: extra = "推行模式码  " + get(v,"pushModeStatus")
                    + "\n后装推行模式码  " + get(v,"pushModeAfterStatus"); break;
            case LIGHT: extra = "大灯亮灯状态  " + switchValue(get(v,"headlight")); break;
            default: return explanation;
        }
        return explanation + "\n\n" + extra;
    }
}
