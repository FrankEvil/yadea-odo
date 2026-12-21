package com.yadea.odo.ui;

import android.os.Handler;
import android.os.Looper;

import com.yadea.odo.core.SettingRequest;
import com.yadea.odo.core.VehicleSettings;
import com.yadea.odo.core.VehicleSettingsManager;

import java.util.Arrays;
import java.util.EnumMap;

/** 演示状态只存在于页面内存中，和蓝牙、偏好设置、里程数据库完全隔离。 */
public final class SettingsDemo implements VehicleSettingsManager.Transport {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final EnumMap<VehicleSettings, String> values = new EnumMap<>(VehicleSettings.class);
    private final VehicleSettingsManager manager = new VehicleSettingsManager(this);

    public SettingsDemo() {
        for (VehicleSettings setting : VehicleSettings.values()) {
            values.put(setting, setting.demoOptions()[0]);
        }
        values.put(VehicleSettings.VOLUME, "中");
        values.put(VehicleSettings.LIGHT, "开");
        values.put(VehicleSettings.TCS, "开");
    }

    public String current(VehicleSettings setting) { return values.get(setting); }

    public void select(VehicleSettings setting, String target, VehicleSettingsManager.Listener listener) {
        manager.submit(new SettingRequest(vehicleId(), setting.name(), target), listener);
    }

    public void close() {
        handler.removeCallbacksAndMessages(null);
        manager.cancelAll();
    }

    @Override public String vehicleId() { return "offline-demo"; }

    @Override public boolean supports(SettingRequest r) {
        return Arrays.asList(VehicleSettings.valueOf(r.setting).demoOptions()).contains(r.expected);
    }

    @Override public void readFresh(SettingRequest r, VehicleSettingsManager.Reply reply) {
        reply.complete(true, current(VehicleSettings.valueOf(r.setting)));
    }

    @Override public void write(SettingRequest r, VehicleSettingsManager.Reply reply) {
        values.put(VehicleSettings.valueOf(r.setting), r.expected);
        reply.complete(true, null);
    }

    @Override public boolean saveVerified(SettingRequest r, String value) {
        return value.equals(current(VehicleSettings.valueOf(r.setting)));
    }

    @Override public Runnable scheduleTimeout(long delayMs, Runnable action) {
        handler.postDelayed(action, delayMs);
        return () -> handler.removeCallbacks(action);
    }
}
