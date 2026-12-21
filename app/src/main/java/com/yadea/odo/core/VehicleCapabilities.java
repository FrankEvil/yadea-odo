package com.yadea.odo.core;

import java.util.Map;

/** 真实车辆的写入能力按型号、固件和具体操作逐项确认；能读取状态并不授予写入能力。 */
public final class VehicleCapabilities {
    public final String model;
    public final String firmware;
    public final boolean bound;

    public VehicleCapabilities(boolean bound, String model, String firmware) {
        this.bound = bound;
        this.model = bound && model != null ? model.trim() : "";
        this.firmware = bound && firmware != null ? firmware.trim() : "";
    }

    public String description() {
        if (!bound) return "未绑定车辆";
        return (model.isEmpty() ? "型号待同步" : model) + "  ·  "
                + (firmware.isEmpty() ? "固件待同步" : firmware);
    }

    public boolean supportsAutoLight() { return matchesA209(); }
    public boolean supportsMeterTime() { return matchesA209(); }
    public boolean supportsVolume() { return matchesA209(); }
    public boolean supportsGuardMode() { return matchesA209(); }

    public boolean supportsSetting(VehicleSettings setting) {
        if (setting == null || !matchesA209()) return false;
        return setting != VehicleSettings.PASSWORD && setting != VehicleSettings.SHUTDOWN;
    }

    private boolean matchesA209() {
        return bound && "A209".equals(model) && "Z110109".equals(firmware);
    }

    private boolean matchesSample(Map<String, String> sample) {
        return sample != null && matchesA209() && "2.26".equals(sample.get("protocolVersion"))
                && "1".equals(sample.get("swPrimary")) && "9".equals(sample.get("swSecondary"));
    }

    /** 仅本车核对过的车辆音量页，不能使用模拟声浪的读数。 */
    public int volumeLevel(Map<String, String> sample) {
        if (!matchesSample(sample)) return -1;
        String code = sample.get("alarmVolumeCode");
        return "0".equals(code) ? 0 : "1".equals(code) ? 1 : "2".equals(code) ? 2 : -1;
    }

    /** 核对本车关机设防模式：0 关机不设防，1 关机自动设防，未知或版本不符返回 -1。 */
    public int guardMode(Map<String, String> sample) {
        if (!matchesSample(sample)) return -1;
        String mode = sample.get("offMode");
        return "关机不设防".equals(mode) ? 0 : "关机自动设防".equals(mode) ? 1 : -1;
    }

    /**
     * 提取已核实开关项的当前布尔状态。
     * 注意 TCS 与节能长续航在本车协议中 0 为开、1 为关；未匹配版本或缺报返回 null。
     */
    public Boolean switchState(VehicleSettings setting, Map<String, String> sample) {
        if (setting == null || !matchesSample(sample)) return null;
        String v;
        switch (setting) {
            case TCS:
                v = sample.get("tcs");
                return "0".equals(v) ? Boolean.TRUE : "1".equals(v) ? Boolean.FALSE : null;
            case RANGE:
                v = sample.get("longEndurance");
                return "0".equals(v) ? Boolean.TRUE : "1".equals(v) ? Boolean.FALSE : null;
            case ALARM:
                v = sample.get("alarmSound");
                return "1".equals(v) ? Boolean.TRUE : "0".equals(v) ? Boolean.FALSE : null;
            case LIGHT:
                v = sample.get("autoHeadlight");
                return "1".equals(v) ? Boolean.TRUE : "0".equals(v) ? Boolean.FALSE : null;
            case WALK:
                v = sample.get("helpCarSwitch");
                return "1".equals(v) ? Boolean.TRUE : "0".equals(v) ? Boolean.FALSE : null;
            case DESCENT:
                v = sample.get("steepSlope");
                return "1".equals(v) ? Boolean.TRUE : "0".equals(v) ? Boolean.FALSE : null;
            case HOLD:
                v = sample.get("rampSlope");
                return "1".equals(v) ? Boolean.TRUE : "0".equals(v) ? Boolean.FALSE : null;
            default:
                return null;
        }
    }

    /** 官方源码与 12 月 18 日实车抓包双重证实：本车工作模式 0 为开、1 为关。 */
    public String tcsReading(Map<String, String> sample) {
        if (!bound) return "未上报";
        if (matchesSample(sample)) {
            String mode = sample.get("tcs");
            if ("0".equals(mode)) return "开";
            if ("1".equals(mode)) return "关";
        }
        return VehicleSettings.TCS.reading(sample);
    }

    /** 按车型和版本解释只读态或缺报态展示文案，不跨车型套用枚举含义。 */
    public String reading(VehicleSettings setting, Map<String, String> sample) {
        if (!bound) return "未上报";
        if (setting == VehicleSettings.TCS) return tcsReading(sample);
        if (matchesSample(sample)) {
            if (setting == VehicleSettings.RANGE) {
                String v = sample.get("longEndurance");
                if ("0".equals(v)) return "开";
                if ("1".equals(v)) return "关";
                if ("2".equals(v)) return "暂未开放";
            } else if (setting == VehicleSettings.PASSWORD) {
                String v = sample.get("passwordUnlock");
                if ("状态 2".equals(v) || "2".equals(v)) return "已关闭（状态 2）";
            }
        }
        return setting.reading(sample);
    }

    public String unavailableReason(VehicleSettings setting) {
        if (!bound) return "请先在首页绑定车辆并同步车况。";
        if (supportsSetting(setting)) return "";
        if (model.isEmpty() || firmware.isEmpty()) return "未取得当前车辆的型号和固件信息，仅可查看读数。";
        if (matchesA209() && setting == VehicleSettings.PASSWORD) {
            return "密码解锁需与雅迪云端同步校验密码，本地应用保持只读以防车云状态失步。";
        }
        if (matchesA209() && setting == VehicleSettings.SHUTDOWN) {
            return "本车离车定时关机含多条云端配置分支且尚无实车写入样本，目前只读。";
        }
        return model + "（" + firmware + "）的「" + setting.title + "」写入方式尚未验证，目前只读。";
    }
}
