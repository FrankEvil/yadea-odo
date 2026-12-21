package com.yadea.odo.core;

/** 只处理车主在三档选择框中确认的绝对音量，不切换报警开关。 */
final class VehicleVolumeChange extends SettingChange {
    private final int previous;
    private final int target;

    VehicleVolumeChange(int previous, int target) {
        if (previous < 0 || previous > 2 || target < 0 || target > 2)
            throw new IllegalArgumentException("音量档位无效");
        this.previous = previous;
        this.target = target;
    }

    @Override String title() { return "车辆音量"; }
    @Override boolean supported(VehicleCapabilities vehicle) { return vehicle.supportsVolume(); }
    @Override byte[] command() { return Protocol.vehicleVolume(target); }
    @Override String success() {
        return "车机已确认，车辆音量" + (sent() ? "已调至" : "原本为") + VehicleSettings.volumeLabel(target) + "档";
    }
    @Override String unconfirmed() { return "车辆音量未确认，请刷新车况核对"; }

    @Override Action inspect(byte[] frame, long now, TtpParser.Snap sample) {
        int current = TtpParser.alarmVolumeValue(frame);
        if (!sent()) {
            if (current < 0 || current > 2) return reject("未取得本车有效音量，请刷新");
            if (current != target) {
                if (current != previous) return reject("车辆音量已变化，请刷新后重新确认");
                return requestWrite();
            }
        }
        return confirm(current == target, now, sample);
    }
}
