package com.yadea.odo.core;

/** 一次连接只处理一个用户确认的设置。写入前后使用同一辆车的新通知。 */
abstract class SettingChange {
    enum Action { WAIT, WRITE, VERIFIED, ALREADY, REJECT }
    private enum Phase { QUERY, BEFORE, PREPARED, WRITING, AFTER, END }
    private Phase phase = Phase.QUERY;
    private long firstMatch = -1;
    private long writeTime = -1;
    private String reason;
    private TtpParser.Snap result;

    abstract String title();
    abstract boolean supported(VehicleCapabilities vehicle);
    abstract byte[] command();
    abstract String success();
    abstract String unconfirmed();
    abstract Action inspect(byte[] frame, long now, TtpParser.Snap sample);

    final void writeCompleted() {
        if (phase == Phase.QUERY) phase = Phase.BEFORE;
        else if (phase == Phase.WRITING) phase = Phase.AFTER;
    }

    final boolean sent() { return writeTime >= 0; }
    final boolean pendingConfirmation() { return sent() && result == null; }
    final String failureMessage(String cause) { return pendingConfirmation() ? unconfirmed() : cause; }
    final long elapsedSinceWrite(long now) { return now - writeTime; }
    final String reason() { return reason; }
    final TtpParser.Snap result() { return result; }

    final Action reject(String message) {
        phase = Phase.END;
        reason = message;
        return Action.REJECT;
    }

    final Action requestWrite() {
        if (phase != Phase.BEFORE || firstMatch >= 0) return reject("设置读数不稳定，请刷新后重试");
        phase = Phase.PREPARED;
        return Action.WRITE;
    }

    // 只有系统蓝牙栈接受设置写入后，才需要防范车机已执行而回执丢失。
    final void writeSubmitted(long now) {
        if (phase != Phase.PREPARED) return;
        writeTime = now;
        phase = Phase.WRITING;
    }

    final Action confirm(boolean matches, long now, TtpParser.Snap sample) {
        if (!matches) {
            firstMatch = -1;
            return Action.WAIT;
        }
        // 同一次通知里的多帧和紧邻重复回调不能算作独立确认。
        if (firstMatch < 0 || now - firstMatch > 3000) {
            firstMatch = now;
            return Action.WAIT;
        }
        if (now - firstMatch < 100) return Action.WAIT;
        phase = Phase.END;
        result = sample;
        return sent() ? Action.VERIFIED : Action.ALREADY;
    }

    final Action accept(byte[] frame, long now) {
        if (phase != Phase.BEFORE && phase != Phase.AFTER) return Action.WAIT;
        if (!TtpParser.ydChecksumOk(frame) || !Protocol.matchesA209Version(frame))
            return reject("未取得当前版本的有效车况");
        TtpParser.Snap sample = TtpParser.parse(frame);
        if (sample == null) return reject("本次车况无效");
        if (phase == Phase.BEFORE && (!sample.speedKnown() || sample.speed != 0))
            return reject("请停车并确认车速为零后再设置");
        return inspect(frame, now, sample);
    }
}
