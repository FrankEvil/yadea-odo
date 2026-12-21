package com.yadea.odo.core;

/** 关机设防模式变更：仅限关机不设防(0)与关机自动设防(1)两档。 */
final class GuardModeChange extends SettingChange {
    private final int previous;
    private final int target;

    GuardModeChange(int previous, int target) {
        if (previous < 0 || previous > 1 || target < 0 || target > 1) {
            throw new IllegalArgumentException("设防模式无效");
        }
        this.previous = previous;
        this.target = target;
    }

    @Override String title() { return "设防模式"; }
    @Override boolean supported(VehicleCapabilities vehicle) { return vehicle.supportsGuardMode(); }
    @Override byte[] command() { return Protocol.guardMode(target); }

    @Override String success() {
        return "车机已确认，设防模式" + (sent() ? "已设为" : "原本为") + VehicleSettings.guardLabel(target);
    }

    @Override String unconfirmed() { return "设防模式未确认，请刷新车况核对"; }

    @Override Action inspect(byte[] frame, long now, TtpParser.Snap sample) {
        int current = TtpParser.guardModeValue(frame);
        if (!sent()) {
            if (current < 0 || current > 1) return reject("未取得本车有效设防模式，请刷新");
            if (current != target) {
                if (current != previous) return reject("设防模式已变化，请刷新后重新确认");
                return requestWrite();
            }
        }
        return confirm(current == target, now, sample);
    }
}
