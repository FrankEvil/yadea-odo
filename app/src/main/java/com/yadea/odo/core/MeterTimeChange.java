package com.yadea.odo.core;

import java.util.Calendar;
import java.util.function.BooleanSupplier;

/** 主动校时是一次动作。校时结果短暂出现，不能当成持久开关或仪表时间。 */
final class MeterTimeChange extends SettingChange {
    private final BooleanSupplier allowed;

    MeterTimeChange() { this(() -> true); }
    MeterTimeChange(BooleanSupplier allowed) { this.allowed = allowed; }

    @Override String title() { return "仪表校时"; }
    @Override boolean supported(VehicleCapabilities vehicle) { return vehicle.supportsMeterTime(); }
    @Override byte[] command() {
        // 取实际写入时刻的本地时间，避免把连接、握手耗时带给仪表。
        return Protocol.meterTime(Calendar.getInstance());
    }
    @Override String success() { return "已收到校时回执，请对照仪表时间"; }
    @Override String unconfirmed() { return "未确认本次校时，请查看仪表时间"; }

    @Override Action inspect(byte[] frame, long now, TtpParser.Snap sample) {
        int code = TtpParser.meterTimeResult(frame);
        if (!sent()) {
            if (!allowed.getAsBoolean()) return reject("自动校时已取消");
            if (code != -1) return reject("车机仍有上次校时结果，请稍后再试");
            return requestWrite();
        }
        // 两次官方记录均从未上报变为短暂的 0，随后恢复未上报。
        if (elapsedSinceWrite(now) > 3000 || code > 0) return reject(unconfirmed());
        return confirm(code == 0, now, sample);
    }
}
