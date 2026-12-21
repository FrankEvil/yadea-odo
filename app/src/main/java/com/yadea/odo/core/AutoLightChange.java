package com.yadea.odo.core;

final class AutoLightChange extends SettingChange {
    private final boolean enabled;
    AutoLightChange(boolean enabled) { this.enabled = enabled; }
    @Override String title() { return "自动大灯"; }
    @Override boolean supported(VehicleCapabilities vehicle) { return vehicle.supportsAutoLight(); }
    @Override byte[] command() { return Protocol.autoLight(enabled); }
    @Override String success() {
        return title() + (sent() ? "已" : "原本已") + (enabled ? "开启" : "关闭") + "，车机已确认";
    }
    @Override String unconfirmed() { return "未确认设置结果，请刷新车况核对"; }

    @Override Action inspect(byte[] frame, long now, TtpParser.Snap sample) {
        int value = TtpParser.autoLightValue(frame);
        boolean matches = value == (enabled ? 1 : 0);
        if (!sent()) {
            if (value < 0 || value > 1) return reject("车机未上报自动大灯开关");
            if (!matches) return requestWrite();
        }
        return confirm(matches, now, sample);
    }
}
