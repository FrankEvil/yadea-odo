package com.yadea.odo.core;

import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Arrays;
import static com.yadea.odo.core.SettingChange.Action.*;

public final class AutoLightChangeTest {
    private static int checks;
    private static byte[] template;
    private static void check(boolean ok, String why) {
        checks++;
        if (!ok) throw new AssertionError(why);
    }
    private static byte[] checked(byte[] b) {
        byte sum = 0;
        for (int i = 2; i < b.length - 3; i++) sum += b[i];
        b[b.length - 3] = sum;
        return b;
    }
    private static byte[] frame(int value, int speed) {
        byte[] b = template.clone();
        b[52] = (byte) ((b[52] & 0xfc) | value);
        b[75] = (byte) speed;
        b[76] = (byte) (speed >>> 8);
        return checked(b);
    }
    private static AutoLightChange start(boolean on) {
        AutoLightChange change = new AutoLightChange(on);
        change.writeCompleted();
        return change;
    }
    public static void main(String[] args) throws Exception {
        template = TtpParser.unhex(new String(Files.readAllBytes(Paths.get(
                "docs/analysis/frames/yd_1213_120730_official.txt")), "UTF-8"));
        check(TtpParser.ydChecksumOk(template) && Protocol.wholeKmh(template), "测试样本版本");
        for (int value = 0; value <= 1; value++) {
            boolean on = value == 1;
            byte[] before = frame(1-value, 0), after = frame(value, 0);
            AutoLightChange change = new AutoLightChange(on);
            check(change.accept(before, 0) == WAIT, "查询完成前不采纳");
            change.writeCompleted();
            check(change.accept(before, 100) == WRITE, "单次写入");
            String refused = "蓝牙传输长度不足，未发送设置";
            check(!change.sent() && !change.pendingConfirmation()
                    && refused.equals(change.failureMessage(refused)), "尚未提交时保留原始失败原因");
            change.writeCompleted();
            check(change.accept(after, 160) == WAIT && !change.sent(), "迟到的查询回调不能代替提交");
            change.writeSubmitted(180);
            check(change.pendingConfirmation() && change.unconfirmed().equals(change.failureMessage("断开")),
                    "提交后断连必须提示核对");
            check(change.accept(after, 200) == WAIT && change.result() == null, "不接受写入前残留");
            change.writeCompleted();
            check(change.accept(before, 300) == WAIT, "车况未变不重发");
            check(change.accept(after, 500) == WAIT, "单帧不确认");
            check(change.accept(after, 510) == WAIT, "同一批重复帧");
            check(change.accept(frame(3, 0), 900) == WAIT, "缺值打断连续确认");
            check(change.accept(after, 1300) == WAIT, "重新计数");
            check(change.accept(after, 5000) == WAIT, "间隔过长重新计数");
            check(change.accept(after, 5600) == VERIFIED && change.result() != null, "连续两帧才确认");
            check(!change.pendingConfirmation(), "收到两帧回执后不再提示未确认");
            check(change.accept(before, 6100) == WAIT, "旧回调无效");
            AutoLightChange same = start(on);
            check(same.accept(after, 1) == WAIT && same.accept(after, 600) == ALREADY && !same.sent(),
                    "已经是目标值时不写入");
            AutoLightChange unstable = start(on);
            check(unstable.accept(after, 1) == WAIT && unstable.accept(before, 600) == REJECT, "前置读数不稳定");
            for (byte[] bad : new byte[][] {frame(2,0), frame(3,0), frame(1-value,1),
                    frame(1-value,65535), Arrays.copyOf(before,100)}) {
                check(start(on).accept(bad, 0) == REJECT, "不可信读数或行驶中");
            }
            byte[] wrong = before.clone();
            wrong[7]++;
            check(start(on).accept(checked(wrong), 0) == REJECT, "固件不符");
            byte[] invalid = before.clone();
            invalid[53]++;
            check(start(on).accept(invalid, 0) == REJECT, "校验失败");
            byte[] ordinary = before.clone();
            ordinary[64] = (byte)((ordinary[64] & 0xfc) | value);
            check(start(on).accept(checked(ordinary), 0) == WRITE, "实际亮灭与自动开关独立");
            byte[] command = Protocol.autoLight(on);
            check(command.length == 37 && command[23] == (byte)(on ? 0xf7 : 0xf3)
                    && Arrays.equals(command, checked(command.clone())), "自动大灯选项和校验");
            for (int i = 9; i < 34; i++) if (i != 23) check(command[i] == -1, "其他配置保持未指定");
        }
        System.out.println("自动大灯通过 " + checks + " 项检查");
    }
}
