package com.yadea.odo.core;

import java.nio.file.Files;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.Map;

import static com.yadea.odo.core.SettingChange.Action.ALREADY;
import static com.yadea.odo.core.SettingChange.Action.REJECT;
import static com.yadea.odo.core.SettingChange.Action.VERIFIED;
import static com.yadea.odo.core.SettingChange.Action.WAIT;
import static com.yadea.odo.core.SettingChange.Action.WRITE;

/**
 * 覆盖 TCS、报警音、设防模式、节能长续航、助力推行、陡坡缓降与坡道驻停的整帧摘要、
 * 单参数隔离性、零速与版本门禁、延迟一帧旧值容忍及连续双帧确认。
 */
public final class RemainingSettingsChangeTest {
    private static int checks;
    private static byte[] template;

    private static void check(boolean ok, String label) {
        checks++;
        if (!ok) throw new AssertionError(label);
    }

    private static byte[] checksum(byte[] frame) {
        byte sum = 0;
        for (int i = 2; i < frame.length - 3; i++) sum += frame[i];
        frame[frame.length - 3] = sum;
        return frame;
    }

    private static byte[] frameWithField(int off, int shift, int width, int value, int speed) {
        byte[] f = template.clone();
        int mask = ((1 << width) - 1) << shift;
        f[off] = (byte) ((f[off] & ~mask) | ((value << shift) & mask));
        f[75] = (byte) speed;
        f[76] = (byte) (speed >>> 8);
        return checksum(f);
    }

    private static String sha256(byte[] data) throws Exception {
        return TtpParser.hex(MessageDigest.getInstance("SHA-256").digest(data))
                .replace(" ", "").toLowerCase();
    }

    private static void assertSingleParamFrame(byte[] frame, int totalLen, int paramIdx, int expectedByte,
                                               String expectedSha256) throws Exception {
        check(frame.length == totalLen, "整帧长度 " + totalLen);
        check((frame[0] & 0xFF) == 0x59 && (frame[1] & 0xFF) == 0x44 && (frame[2] & 0xFF) == 0x3E, "帧头");
        check((frame[3] & 0xFF) == totalLen - 7, "声明长度");
        check(frame[4] == 1 && frame[5] == 0 && frame[6] == 1 && frame[7] == 1, "协议头版本");
        check((frame[8] & 0xFF) == 0xC8, "主账号标识");
        int targetPos = 8 + paramIdx;
        check((frame[targetPos] & 0xFF) == expectedByte, "目标参数字节");
        for (int i = 9; i < totalLen - 3; i++) {
            if (i != targetPos) check((frame[i] & 0xFF) == 0xFF, "非目标位置必须保持 0xFF: off=" + i);
        }
        check((frame[totalLen - 2] & 0xFF) == 0x4B && (frame[totalLen - 1] & 0xFF) == 0x4A, "帧尾 KJ");
        byte[] copy = frame.clone();
        check(java.util.Arrays.equals(frame, checksum(copy)), "校验和正确");
        check(expectedSha256.equals(sha256(frame)), "与 12-18 实车抓包整帧 SHA-256 一致");
    }

    private static void verifySwitchFlow(VehicleSettings setting, int off, int shift, int width,
                                         int onCode, int offCode, int totalLen, int paramIdx,
                                         int onByte, int offByte, String shaOn, String shaOff) throws Exception {
        VehicleCapabilities a209 = new VehicleCapabilities(true, "A209", "Z110109");
        VehicleCapabilities other = new VehicleCapabilities(true, "A209", "Z110110");
        int missingCode = (1 << width) - 1;

        for (boolean enable : new boolean[]{true, false}) {
            int beforeCode = enable ? offCode : onCode;
            int afterCode = enable ? onCode : offCode;
            byte[] before = frameWithField(off, shift, width, beforeCode, 0);
            byte[] after = frameWithField(off, shift, width, afterCode, 0);
            byte[] missing = frameWithField(off, shift, width, missingCode, 0);

            VehicleSwitchChange op = new VehicleSwitchChange(setting, enable);
            check(op.supported(a209) && !op.supported(other), setting.title + " 车型固件门禁");
            assertSingleParamFrame(op.command(), totalLen, paramIdx, enable ? onByte : offByte,
                    enable ? shaOn : shaOff);

            check(op.accept(before, 0) == WAIT, "查询写完前不采纳");
            op.writeCompleted();
            check(op.accept(before, 100) == WRITE && !op.sent(), "写前单次请求写入");
            op.writeSubmitted(120);
            check(op.pendingConfirmation() && op.unconfirmed().equals(op.failureMessage("蓝牙断开")),
                    "提交后断连提示待核对");
            check(op.accept(after, 150) == WAIT && op.result() == null, "写回调完成前忽略残留通知");
            op.writeCompleted();

            // 模拟 12-18 真车现象：提交后约 0.4s 先收到一帧周期旧值，1.0s 首帧新值，1.6s 第二帧新值确认。
            check(op.accept(before, 520) == WAIT, "写后延迟到达的一帧旧值不触发重发或失败");
            check(op.accept(after, 1120) == WAIT, "首帧新值等待二次独立确认");
            check(op.accept(after, 1150) == WAIT, "小于 100ms 的紧邻帧不作独立确认");
            check(op.accept(missing, 1400) == WAIT, "中间缺报重置连续计数");
            check(op.accept(after, 1700) == WAIT, "缺报后重新计第一帧");
            check(op.accept(after, 2300) == VERIFIED && op.result() != null && !op.pendingConfirmation(),
                    "连续两帧独立回读确认生效");
            check(op.success().contains("车机已确认"), "确认文案");

            VehicleSwitchChange already = new VehicleSwitchChange(setting, enable);
            already.writeCompleted();
            check(already.accept(after, 0) == WAIT && already.accept(after, 600) == ALREADY && !already.sent(),
                    "原本已是目标值时不重复写入");

            // 异常拒绝：缺报、未知枚举码 2、车速非零、车速未知、固件版本不符、校验失败
            for (byte[] invalid : new byte[][]{
                    missing,
                    frameWithField(off, shift, width, 2, 0),
                    frameWithField(off, shift, width, beforeCode, 1),
                    frameWithField(off, shift, width, beforeCode, 0xFFFF)
            }) {
                VehicleSwitchChange bad = new VehicleSwitchChange(setting, enable);
                bad.writeCompleted();
                check(bad.accept(invalid, 10) == REJECT && !bad.sent(), setting.title + " 写前异常拒绝");
            }
            byte[] wrongVer = before.clone();
            wrongVer[7]++;
            checksum(wrongVer);
            VehicleSwitchChange verOp = new VehicleSwitchChange(setting, enable);
            verOp.writeCompleted();
            check(verOp.accept(wrongVer, 10) == REJECT, "版本不符拒绝");

            Map<String, String> decoded = new HashMap<>();
            TtpParser.decodeExtras(after, decoded);
            check(Boolean.valueOf(enable).equals(a209.switchState(setting, decoded)),
                    setting.title + " 解码状态与目标一致");
        }
    }

    private static void verifyGuardMode() throws Exception {
        VehicleCapabilities a209 = new VehicleCapabilities(true, "A209", "Z110109");
        String[] shas = {
                "2d77baec6e4072bc6673e4e1613d2dbb1ace1af780a0a2e00863b5e0ddc0b3ac",
                "02b2767b80e6b59affcc59542f2baee43041ea5d2e4cc920f71c5ddf5c0864d0"
        };
        int[] bytes = {0x3F, 0x7F};
        for (int target = 0; target <= 1; target++) {
            int previous = 1 - target;
            byte[] before = frameWithField(29, 0, 2, previous, 0);
            byte[] after = frameWithField(29, 0, 2, target, 0);
            GuardModeChange op = new GuardModeChange(previous, target);
            check(op.supported(a209) && !op.supported(new VehicleCapabilities(true, "A210", "Z110109")),
                    "设防模式固件门禁");
            assertSingleParamFrame(op.command(), 37, 18, bytes[target], shas[target]);
            op.writeCompleted();
            check(op.accept(before, 0) == WRITE, "设防模式写入");
            op.writeSubmitted(20);
            op.writeCompleted();
            check(op.accept(after, 400) == WAIT && op.accept(after, 1000) == VERIFIED, "设防模式双帧确认");
            Map<String, String> sample = new HashMap<>();
            TtpParser.decodeExtras(after, sample);
            check(a209.guardMode(sample) == target, "设防模式回读一致");

            GuardModeChange stale = new GuardModeChange(previous, previous);
            stale.writeCompleted();
            check(stale.accept(before, 0) == WAIT && stale.accept(before, 600) == ALREADY && !stale.sent(),
                    "设防模式已是目标值");

            // 若弹窗确认前车机已变为另一状态（如用 previous=target 构造但车机实际是 1-target 且 target!=current）
            GuardModeChange mismatch = new GuardModeChange(target, target);
            mismatch.writeCompleted();
            byte[] unknown = frameWithField(29, 0, 2, 2, 0);
            check(mismatch.accept(unknown, 0) == REJECT, "设防模式未知状态码拒绝");
        }
        for (int bad : new int[]{-1, 2, 7}) {
            boolean refused = false;
            try { Protocol.guardMode(bad); } catch (IllegalArgumentException e) { refused = true; }
            check(refused, "非法设防模式拒绝构造");
        }
    }

    public static void main(String[] args) throws Exception {
        template = TtpParser.unhex(new String(Files.readAllBytes(Paths.get(
                "docs/analysis/frames/yd_1213_120730_official.txt")), "UTF-8"));
        check(TtpParser.ydChecksumOk(template) && Protocol.matchesA209Version(template), "基准车况帧有效");

        verifySwitchFlow(VehicleSettings.TCS, 170, 0, 3, 0, 1, 48, 36, 0xF8, 0xF9,
                "60c1facab0caf3c5f3f50db1c3183d1b0e0d71809b991962d18f2005bae90a96",
                "abd9eea4015b57522cfae8c40730c4ded020b643193232a350248ebfe7a73473");
        verifySwitchFlow(VehicleSettings.ALARM, 26, 0, 2, 1, 0, 37, 9, 0x7F, 0x3F,
                "7e190118879863b51ae220643709bcfbdec62779ce67cbc55a6524f9d6008ce9",
                "5556c09e9e41d33f16fcce2f8cd7e42459ebb45fc051c7f118ca4128b53f383d");
        verifySwitchFlow(VehicleSettings.RANGE, 136, 6, 2, 0, 1, 38, 7, 0xF3, 0xF7,
                "096276eef003e2f46ecf8823b90d00150d93fcbd43713f2d6b338b7510e0e062",
                "2292f6cb9edf4ca9a687cfa19e612086c2763c5ffd4e00abcb920c6259d9431f");
        verifySwitchFlow(VehicleSettings.WALK, 110, 6, 2, 1, 0, 49, 37, 0xFD, 0xFC,
                "c93c5faf3f872c820e85eb57731ae8314f5504e0742566c1935dfbe0eae97ccb",
                "0b2441f5abcc50c4f43d2d000d9f81bda7fd5a334444d98fd8e433fe05b358d3");
        verifySwitchFlow(VehicleSettings.DESCENT, 171, 2, 2, 1, 0, 49, 37, 0x7F, 0x3F,
                "9093145b57607be766d2d6da5cf10288c96ab34222b5a504622f942018967280",
                "9813f718f6f492f7fc3407de09af219dd134a660fed24f77bceaa80101f8891e");
        verifySwitchFlow(VehicleSettings.HOLD, 171, 4, 2, 1, 0, 49, 37, 0xDF, 0xCF,
                "d4d5d53c0a9a55a1b096c6dc5fb9e6bb9827ec0f0984df3b1c0c4484dc5564e9",
                "e98baa509aab604bf0dda023753be881e0586d12daaca11abdb37bb006dcba23");

        verifyGuardMode();

        for (VehicleSettings unsupported : new VehicleSettings[]{
                VehicleSettings.PASSWORD, VehicleSettings.SHUTDOWN, VehicleSettings.CLOCK, VehicleSettings.VOLUME
        }) {
            boolean refused = false;
            try { new VehicleSwitchChange(unsupported, true); } catch (IllegalArgumentException e) { refused = true; }
            check(refused, "非开关设置禁止走 VehicleSwitchChange: " + unsupported);
        }

        System.out.println("新增 7 项车辆设置通过 " + checks + " 项检查");
    }
}
