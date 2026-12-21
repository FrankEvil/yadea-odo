package com.yadea.odo.core;

/**
 * A209 / Z110109 已由官方源码与真车抓包双重核实的单项开关变更。
 * 注意 TCS 与节能长续航在车况位域中 0 代表开启、1 代表关闭，其余四项 1 代表开启、0 代表关闭。
 */
final class VehicleSwitchChange extends SettingChange {
    private final VehicleSettings setting;
    private final boolean enabled;

    VehicleSwitchChange(VehicleSettings setting, boolean enabled) {
        if (setting != VehicleSettings.TCS && setting != VehicleSettings.ALARM
                && setting != VehicleSettings.RANGE && setting != VehicleSettings.WALK
                && setting != VehicleSettings.DESCENT && setting != VehicleSettings.HOLD) {
            throw new IllegalArgumentException("不支持的开关设置项: " + setting);
        }
        this.setting = setting;
        this.enabled = enabled;
    }

    @Override String title() { return setting.title; }

    @Override boolean supported(VehicleCapabilities vehicle) {
        return vehicle.supportsSetting(setting);
    }

    @Override byte[] command() {
        switch (setting) {
            case TCS: return Protocol.tcs(enabled);
            case ALARM: return Protocol.alarmSound(enabled);
            case RANGE: return Protocol.longEndurance(enabled);
            case WALK: return Protocol.walkAssist(enabled);
            case DESCENT: return Protocol.steepSlope(enabled);
            case HOLD: return Protocol.rampHold(enabled);
            default: throw new IllegalStateException("未知开关项: " + setting);
        }
    }

    @Override String success() {
        if (setting == VehicleSettings.RANGE) {
            return (sent() ? "已" : "原本已")
                    + (enabled ? "开启节能长续航" : "关闭节能长续航（性能模式）") + "，车机已确认";
        }
        return title() + (sent() ? "已" : "原本已") + (enabled ? "开启" : "关闭") + "，车机已确认";
    }

    @Override String unconfirmed() {
        return title() + "结果未确认，请刷新车况核对";
    }

    private int rawValue(byte[] frame) {
        switch (setting) {
            case TCS: return TtpParser.tcsWorkModeValue(frame);
            case ALARM: return TtpParser.alarmSoundValue(frame);
            case RANGE: return TtpParser.longEnduranceValue(frame);
            case WALK: return TtpParser.walkAssistValue(frame);
            case DESCENT: return TtpParser.steepSlopeValue(frame);
            case HOLD: return TtpParser.rampHoldValue(frame);
            default: return -1;
        }
    }

    private boolean zeroMeansEnabled() {
        return setting == VehicleSettings.TCS || setting == VehicleSettings.RANGE;
    }

    @Override Action inspect(byte[] frame, long now, TtpParser.Snap sample) {
        int current = rawValue(frame);
        int onCode = zeroMeansEnabled() ? 0 : 1;
        int offCode = zeroMeansEnabled() ? 1 : 0;
        int desired = enabled ? onCode : offCode;
        if (!sent()) {
            if (setting == VehicleSettings.RANGE && current == 2) {
                return reject("当前车辆配置暂未开放节能长续航");
            }
            if (current != onCode && current != offCode) {
                return reject("车机未上报有效的" + title() + "状态，请刷新");
            }
            if (current != desired) return requestWrite();
        }
        return confirm(current == desired, now, sample);
    }
}
