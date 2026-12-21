package com.yadea.odo.core;

/**
 * 桌面小部件专用单项设置切换状态机：
 * 连接车辆收到首帧实时 2A 车况并确认零速后，根据车机当前真实值自动计算翻转/下一档目标指令，
 * 发送后同样经过间隔 100ms~3000ms 的连续 2 帧回读确认，杜绝盲发或使用过期缓存。
 */
final class WidgetSettingChange extends SettingChange {
    private final VehicleSettings setting;
    private int targetCode = -1;
    private byte[] targetCommand;
    private String successText;

    WidgetSettingChange(VehicleSettings setting) {
        if (setting == null || setting == VehicleSettings.PASSWORD
                || setting == VehicleSettings.SHUTDOWN || setting == VehicleSettings.CLOCK) {
            throw new IllegalArgumentException("不支持的小部件翻转设置项: " + setting);
        }
        this.setting = setting;
    }

    @Override String title() { return setting.title; }

    @Override boolean supported(VehicleCapabilities vehicle) {
        return vehicle.supportsSetting(setting);
    }

    @Override byte[] command() {
        if (targetCommand == null) throw new IllegalStateException("尚未根据实时车况生成指令");
        return targetCommand;
    }

    @Override String success() {
        return successText != null ? successText : (title() + "已更新");
    }

    @Override String unconfirmed() {
        return title() + "未确认，请刷新核对";
    }

    private int readCode(byte[] frame) {
        switch (setting) {
            case TCS: return TtpParser.tcsWorkModeValue(frame);
            case RANGE: return TtpParser.longEnduranceValue(frame);
            case LIGHT: return TtpParser.autoLightValue(frame);
            case WALK: return TtpParser.walkAssistValue(frame);
            case DESCENT: return TtpParser.steepSlopeValue(frame);
            case HOLD: return TtpParser.rampHoldValue(frame);
            case ALARM: return TtpParser.alarmSoundValue(frame);
            case GUARD: return TtpParser.guardModeValue(frame);
            case VOLUME: return TtpParser.alarmVolumeValue(frame);
            default: return -1;
        }
    }

    @Override Action inspect(byte[] frame, long now, TtpParser.Snap sample) {
        int current = readCode(frame);
        if (!sent()) {
            if (setting == VehicleSettings.VOLUME) {
                if (current < 0 || current > 2) return reject("未读到有效音量，请先开机再试");
                targetCode = (current + 1) % 3;
                targetCommand = Protocol.vehicleVolume(targetCode);
                successText = "音量已设" + VehicleSettings.volumeLabel(targetCode) + "档";
                return requestWrite();
            }
            if (setting == VehicleSettings.GUARD) {
                if (current < 0 || current > 1) return reject("未读到有效设防模式，请重试");
                targetCode = 1 - current;
                targetCommand = Protocol.guardMode(targetCode);
                successText = targetCode == 1 ? "已设自动设防" : "已设关机不设防";
                return requestWrite();
            }
            if (setting == VehicleSettings.RANGE && current == 2) {
                return reject("当前车辆暂未开放节能长续航");
            }
            boolean zeroIsOn = setting == VehicleSettings.TCS || setting == VehicleSettings.RANGE;
            int onCode = zeroIsOn ? 0 : 1;
            int offCode = zeroIsOn ? 1 : 0;
            if (current != onCode && current != offCode) {
                return reject("车机未上报" + title() + "，请先开机");
            }
            boolean turnOn = (current != onCode);
            targetCode = turnOn ? onCode : offCode;
            switch (setting) {
                case TCS:
                    targetCommand = Protocol.tcs(turnOn);
                    successText = turnOn ? "TCS 已开启" : "TCS 已关闭";
                    break;
                case RANGE:
                    targetCommand = Protocol.longEndurance(turnOn);
                    successText = turnOn ? "已开启长续航" : "已切性能模式";
                    break;
                case LIGHT:
                    targetCommand = Protocol.autoLight(turnOn);
                    successText = turnOn ? "自动大灯已开" : "自动大灯已关";
                    break;
                case WALK:
                    targetCommand = Protocol.walkAssist(turnOn);
                    successText = turnOn ? "助力推行已开" : "助力推行已关";
                    break;
                case DESCENT:
                    targetCommand = Protocol.steepSlope(turnOn);
                    successText = turnOn ? "陡坡缓降已开" : "陡坡缓降已关";
                    break;
                case HOLD:
                    targetCommand = Protocol.rampHold(turnOn);
                    successText = turnOn ? "坡道驻停已开" : "坡道驻停已关";
                    break;
                case ALARM:
                    targetCommand = Protocol.alarmSound(turnOn);
                    successText = turnOn ? "报警音已开启" : "报警音已关闭";
                    break;
                default:
                    return reject("不支持的设置项");
            }
            return requestWrite();
        }
        return confirm(current == targetCode, now, sample);
    }
}
