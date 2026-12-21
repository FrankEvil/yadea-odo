package com.yadea.odo.core;

/** 绑定提交时的车辆和底层目标值，执行时不能跟随当前选车改变。 */
public final class SettingRequest {
    public final String vehicleId;
    public final String setting;
    public final String expected;

    public SettingRequest(String vehicleId, String setting, String expected) {
        if (SettingVerifier.missing(vehicleId) || SettingVerifier.missing(setting)
                || SettingVerifier.missing(expected)) {
            throw new IllegalArgumentException("车辆、设置项和目标值不能为空");
        }
        this.vehicleId = vehicleId;
        this.setting = setting;
        this.expected = expected;
    }
}
