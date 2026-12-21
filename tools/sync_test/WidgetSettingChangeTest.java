package com.yadea.odo.core;

import com.yadea.odo.widget.WidgetAction;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

import static com.yadea.odo.core.SettingChange.Action.REJECT;
import static com.yadea.odo.core.SettingChange.Action.VERIFIED;
import static com.yadea.odo.core.SettingChange.Action.WAIT;
import static com.yadea.odo.core.SettingChange.Action.WRITE;

/** 桌面小部件自定义 4 键与实时翻转/循环状态机回归测试。 */
public final class WidgetSettingChangeTest {
    private static int checks;
    private static byte[] template;

    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError("检查失败: " + label);
        checks++;
    }

    private static void fixChecksum(byte[] f) {
        int sum = 0;
        for (int i = 2; i < f.length - 3; i++) sum += f[i] & 0xFF;
        f[f.length - 3] = (byte) (sum & 0xFF);
    }

    private static byte[] frameWith(int off, int bit, int width, int val, int speed) {
        byte[] f = template.clone();
        int mask = (1 << width) - 1;
        f[off] = (byte) ((f[off] & ~(mask << bit)) | ((val & mask) << bit));
        f[Protocol.YD_OFF_SPEED] = (byte) (speed & 0xFF);
        f[Protocol.YD_OFF_SPEED + 1] = (byte) ((speed >> 8) & 0xFF);
        fixChecksum(f);
        return f;
    }

    private static void verifyToggleSwitch(VehicleSettings s, int off, int bit, int width,
                                           int onCode, int offCode, int invalidCode,
                                           byte[] expectedTurnOn, byte[] expectedTurnOff) {
        VehicleCapabilities a209 = new VehicleCapabilities(true, "A209", "Z110109");

        // 1. 当前为关 -> 自动翻转开启，容忍写后首帧旧值，连续双帧确认
        byte[] fOff = frameWith(off, bit, width, offCode, 0);
        byte[] fOn  = frameWith(off, bit, width, onCode, 0);
        WidgetSettingChange toOn = new WidgetSettingChange(s);
        check(toOn.supported(a209), s + " 支持 A209");
        toOn.writeCompleted();
        check(toOn.accept(fOff, 0) == WRITE, s + " 关->开 请求写入");
        check(Arrays.equals(toOn.command(), expectedTurnOn), s + " 关->开 指令一致");
        toOn.writeSubmitted(100);
        toOn.writeCompleted();
        check(toOn.accept(fOff, 400) == WAIT, s + " 容忍写后周期旧帧");
        check(toOn.accept(fOn, 1000) == WAIT, s + " 首帧新值等待复核");
        check(toOn.accept(fOn, 1600) == VERIFIED, s + " 第二帧新值确认");

        // 2. 当前为开 -> 自动翻转关闭
        WidgetSettingChange toOff = new WidgetSettingChange(s);
        toOff.writeCompleted();
        check(toOff.accept(fOn, 0) == WRITE, s + " 开->关 请求写入");
        check(Arrays.equals(toOff.command(), expectedTurnOff), s + " 开->关 指令一致");
        toOff.writeSubmitted(100);
        toOff.writeCompleted();
        check(toOff.accept(fOff, 1000) == WAIT && toOff.accept(fOff, 1600) == VERIFIED, s + " 开->关 双帧确认");

        // 3. 行驶中拦截与未上报拦截
        WidgetSettingChange moving = new WidgetSettingChange(s);
        moving.writeCompleted();
        check(moving.accept(frameWith(off, bit, width, onCode, 12), 0) == REJECT && !moving.sent(), s + " 行驶中拒绝");

        WidgetSettingChange missing = new WidgetSettingChange(s);
        missing.writeCompleted();
        check(missing.accept(frameWith(off, bit, width, invalidCode, 0), 0) == REJECT && !missing.sent(), s + " 未上报拒绝");
    }

    private static void verifyGuardAndVolume() {
        // 设防模式 0 <-> 1 切换
        for (int cur = 0; cur <= 1; cur++) {
            int next = 1 - cur;
            WidgetSettingChange g = new WidgetSettingChange(VehicleSettings.GUARD);
            g.writeCompleted();
            check(g.accept(frameWith(29, 0, 2, cur, 0), 0) == WRITE, "设防切换请求写入 " + cur);
            check(Arrays.equals(g.command(), Protocol.guardMode(next)), "设防指令一致 " + next);
            g.writeSubmitted(50);
            g.writeCompleted();
            byte[] after = frameWith(29, 0, 2, next, 0);
            check(g.accept(after, 500) == WAIT && g.accept(after, 1100) == VERIFIED, "设防双帧确认 " + next);
        }

        // 车辆音量 0 -> 1 -> 2 -> 0 循环切换
        for (int cur = 0; cur <= 2; cur++) {
            int next = (cur + 1) % 3;
            WidgetSettingChange v = new WidgetSettingChange(VehicleSettings.VOLUME);
            v.writeCompleted();
            check(v.accept(frameWith(51, 3, 3, cur, 0), 0) == WRITE, "音量循环请求写入 " + cur);
            check(Arrays.equals(v.command(), Protocol.vehicleVolume(next)), "音量指令一致 " + next);
            v.writeSubmitted(50);
            v.writeCompleted();
            byte[] after = frameWith(51, 3, 3, next, 0);
            check(v.accept(after, 500) == WAIT && v.accept(after, 1100) == VERIFIED, "音量双帧确认 " + next);
        }
    }

    private static void verifyWidgetActionModel() {
        check(WidgetAction.values().length == 16, "共提供 16 项可选快捷功能");
        WidgetAction[] def = WidgetAction.parseSlots(null);
        check(WidgetAction.isDefaultSlots(def)
                && def[0] == WidgetAction.POWER_ON && def[1] == WidgetAction.LOCK
                && def[2] == WidgetAction.SEAT && def[3] == WidgetAction.FIND, "默认 4 键匹配旧版");

        WidgetAction[] custom = {WidgetAction.TCS, WidgetAction.RANGE, WidgetAction.VOLUME, WidgetAction.CLOCK};
        String saved = WidgetAction.formatSlots(custom);
        WidgetAction[] loaded = WidgetAction.parseSlots(saved);
        check(Arrays.equals(custom, loaded) && !WidgetAction.isDefaultSlots(loaded), "自定义 4 键往返序列化一致");

        WidgetAction[] fallback = WidgetAction.parseSlots("TCS,BAD_KEY");
        check(fallback[0] == WidgetAction.TCS && fallback[1] == WidgetAction.LOCK
                && fallback[2] == WidgetAction.SEAT && fallback[3] == WidgetAction.FIND, "损坏配置安全回退对应槽位默认值");

        VehicleCapabilities caps = new VehicleCapabilities(true, "A209", "Z110109");
        Map<String, String> extra = new HashMap<>();
        TtpParser.decodeExtras(frameWith(170, 0, 3, 0, 0), extra); // TCS=0 (开)
        extra.put("protocolVersion", "2.26");
        extra.put("swPrimary", "1");
        extra.put("swSecondary", "9");
        extra.put("longEndurance", "0"); // 0=长续航开
        extra.put("autoHeadlight", "1");
        extra.put("offMode", "关机自动设防");
        extra.put("alarmVolumeCode", "2");

        check(WidgetAction.POWER_ON.isHighlighted(caps, extra) && !WidgetAction.LOCK.isHighlighted(caps, extra), "控车高亮规则");
        check(WidgetAction.TCS.isHighlighted(caps, extra)
                && Boolean.TRUE.equals(WidgetAction.TCS.cachedSwitchState(caps, extra)), "TCS=0 识别为开启高亮");
        check(WidgetAction.RANGE.isHighlighted(caps, extra), "长续航=0 识别为开启高亮");
        check(WidgetAction.LIGHT.isHighlighted(caps, extra), "自动大灯=1 识别为开启高亮");
        check(WidgetAction.GUARD.isHighlighted(caps, extra), "自动设防识别为高亮");
        check("高音".equals(WidgetAction.VOLUME.displayLabel(caps, extra)), "音量动态显示高音");

        extra.put("tcs", "1"); // 1=关
        extra.put("longEndurance", "1"); // 1=性能模式(关)
        check(!WidgetAction.TCS.isHighlighted(caps, extra)
                && Boolean.FALSE.equals(WidgetAction.TCS.cachedSwitchState(caps, extra)), "TCS=1 识别为关闭常规色");
        check(!WidgetAction.RANGE.isHighlighted(caps, extra), "长续航=1 识别为关闭常规色");
    }

    public static void main(String[] args) throws Exception {
        template = TtpParser.unhex(new String(Files.readAllBytes(Paths.get(
                "docs/analysis/frames/yd_1213_120730_official.txt")), StandardCharsets.UTF_8));
        verifyToggleSwitch(VehicleSettings.TCS, 170, 0, 3, 0, 1, 7, Protocol.tcs(true), Protocol.tcs(false));
        verifyToggleSwitch(VehicleSettings.RANGE, 136, 6, 2, 0, 1, 3, Protocol.longEndurance(true), Protocol.longEndurance(false));
        verifyToggleSwitch(VehicleSettings.LIGHT, 52, 0, 2, 1, 0, 3, Protocol.autoLight(true), Protocol.autoLight(false));
        verifyToggleSwitch(VehicleSettings.WALK, 110, 6, 2, 1, 0, 3, Protocol.walkAssist(true), Protocol.walkAssist(false));
        verifyToggleSwitch(VehicleSettings.DESCENT, 171, 2, 2, 1, 0, 3, Protocol.steepSlope(true), Protocol.steepSlope(false));
        verifyToggleSwitch(VehicleSettings.HOLD, 171, 4, 2, 1, 0, 3, Protocol.rampHold(true), Protocol.rampHold(false));
        verifyToggleSwitch(VehicleSettings.ALARM, 26, 0, 2, 1, 0, 3, Protocol.alarmSound(true), Protocol.alarmSound(false));

        // RANGE == 2 暂未开放拦截
        WidgetSettingChange rangeLocked = new WidgetSettingChange(VehicleSettings.RANGE);
        rangeLocked.writeCompleted();
        check(rangeLocked.accept(frameWith(136, 6, 2, 2, 0), 0) == REJECT, "长续航状态 2 拦截");

        verifyGuardAndVolume();
        verifyWidgetActionModel();

        for (VehicleSettings bad : new VehicleSettings[]{VehicleSettings.CLOCK, VehicleSettings.PASSWORD, VehicleSettings.SHUTDOWN}) {
            boolean refused = false;
            try { new WidgetSettingChange(bad); } catch (IllegalArgumentException e) { refused = true; }
            check(refused, "禁止传入非翻转设置项: " + bad);
        }

        System.out.println("小部件自定义 4 键与设置切换通过 " + checks + " 项检查");
    }
}
