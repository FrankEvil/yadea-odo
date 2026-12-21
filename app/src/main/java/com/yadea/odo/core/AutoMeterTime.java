package com.yadea.odo.core;

import java.util.function.BooleanSupplier;

/** 一次外部连车事件只允许一次校时。普通同步及应用自己的蓝牙连接不创建此请求。 */
final class AutoMeterTime {
    final String vehicle;
    private final BooleanSupplier allowed;
    private boolean consumed;
    private boolean cancelled;

    AutoMeterTime(String vehicle, BooleanSupplier allowed) {
        this.vehicle = vehicle;
        this.allowed = allowed;
    }

    void cancel() { cancelled = true; }

    private boolean active() {
        return !cancelled && !vehicle.isEmpty() && allowed.getAsBoolean();
    }

    MeterTimeChange take(TtpParser.Snap fresh) {
        if (consumed) return null;
        consumed = true;
        if (!active() || fresh == null || !fresh.valid || !fresh.speedKnown() || fresh.speed != 0
                || fresh.raw == null) return null;
        byte[] frame = TtpParser.unhex(fresh.raw);
        if (!TtpParser.ydChecksumOk(frame) || !Protocol.matchesA209Version(frame)
                || TtpParser.meterTimeResult(frame) != -1) return null;
        return new MeterTimeChange(this::active);
    }
}
