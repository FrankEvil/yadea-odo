package com.yadea.odo.core;

import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Calendar;
import java.util.HashMap;
import java.util.Map;
import static com.yadea.odo.core.SettingChange.Action.*;

public final class MeterTimeChangeTest {
    private static byte[] template;
    private static int checks;
    private static void check(boolean ok, String message) {
        checks++;
        if (!ok) throw new AssertionError(message);
    }

    private static byte[] checked(byte[] b) {
        byte sum = 0;
        for (int i = 2; i < b.length - 3; i++) sum += b[i];
        b[b.length - 3] = sum;
        return b;
    }

    private static byte[] frame(int result, int speed) {
        byte[] b = template.clone();
        b[171] = (byte) ((b[171] & 63) | (result << 6));
        b[75] = (byte) speed;
        b[76] = (byte) (speed >>> 8);
        return checked(b);
    }

    private static MeterTimeChange ready() {
        MeterTimeChange op = new MeterTimeChange();
        op.writeCompleted();
        return op;
    }

    public static void main(String[] args) throws Exception {
        template = TtpParser.unhex(new String(Files.readAllBytes(Paths.get(
                "docs/analysis/frames/yd_1213_120730_official.txt")), "UTF-8"));
        Calendar time = Calendar.getInstance();
        for (int[] hms : new int[][] {{0,0,0},{12,7,33},{19,46,55},{23,59,59}}) {
            time.set(2026, Calendar.DECEMBER, 17, hms[0],hms[1],hms[2]);
            byte[] c = Protocol.meterTime(time);
            check(c.length == 55 && c[3] == 48 && c[49] == hms[0] && c[50] == hms[1]
                    && c[51] == hms[2] && Arrays.equals(c, checked(c.clone())), "时分秒及校验");
            boolean empty = true;
            for (int i=9; i<49; i++) empty &= c[i] == -1;
            check(empty, "不修改其他设置");
        }
        byte[] before = frame(3,0), after = frame(0,0);
        for (byte[] bad : new byte[][] {frame(0,0),frame(1,0),frame(2,0),frame(3,1),
                frame(3,65535),Arrays.copyOf(before, 99)}) {
            MeterTimeChange op = ready();
            check(op.accept(bad, 5) == REJECT && !op.sent(), "旧回执或车速无效");
        }
        MeterTimeChange op = new MeterTimeChange();
        check(op.accept(before, 0) == WAIT, "未查询不处理");
        op.writeCompleted();
        check(op.accept(before, 50) == WRITE && op.accept(after, 60) == WAIT, "只写一次，忽略提前回执");
        check(!op.pendingConfirmation() && "指令未能发出".equals(op.failureMessage("指令未能发出")),
                "系统拒绝校时写入时不提示已提交");
        op.writeSubmitted(70);
        check(op.pendingConfirmation() && op.unconfirmed().equals(op.failureMessage("超时")), "提交后才等待确认");
        op.writeCompleted();
        check(op.accept(before,100) == WAIT && op.accept(after,200) == WAIT && op.accept(after,210) == WAIT,
                "单帧和重复包不足以确认");
        check(op.accept(before,400) == WAIT && op.accept(after,900) == WAIT, "缺报打断连续确认");
        check(op.accept(after,1500) == VERIFIED && op.result() != null, "连续确认");
        check(!op.pendingConfirmation(), "已确认的校时不显示未确认");
        check(op.accept(after,2100) == WAIT, "已完成不重发");
        for (int code : new int[]{0,1,2}) {
            op=ready();
            check(op.accept(before,0)==WRITE, "允许校时");
            op.writeSubmitted(0);
            op.writeSubmitted(500);
            op.writeCompleted();
            check(op.accept(frame(code,0),code==0 ? 3100 : 600)==REJECT && op.result()==null,
                    "过期或未知响应，重复提交回调不延长时限");
            check(op.pendingConfirmation(), "回执异常仍需人工核对");
        }
        byte[] s = before.clone();
        s[26]=(byte)0xf6; s[29]=(byte)0xfe; s[37]=(byte)0xef; s[49]=(byte)0xef;
        s[50]=(byte)0xfe; s[51]=(byte)0xfb; s[110]=(byte)0xbf; s[136]=(byte)0xbf;
        Map<String,String> values = new HashMap<>();
        TtpParser.decodeExtras(checked(s),values);
        check("2".equals(values.get("alarmSound")) && "1".equals(values.get("pushModeAfterStatus"))
            && "2".equals(values.get("pushModeStatus")), "推行与报警各自独立");
        check("2".equals(values.get("alarmRingTheme")) && "3".equals(values.get("alarmWarningMode")), "报警字段");
        check("2".equals(values.get("helpCarSwitch")) && "2".equals(values.get("longEndurance"))
            && "状态 2".equals(values.get("offMode")), "保留非缺测值");
        check("2".equals(values.get("passwordUnlockSettingResult")), "解锁结果与开关分开");
        // 按 12 月 18 日的实测次序回放同版本车况，包含临时缺报和恢复。
        VehicleCapabilities bike = new VehicleCapabilities(true, "A209", "Z110109");
        int[] modes = {1, 0, 1, 7, 1, 7};
        String[] labels = {"关", "开", "关", "未上报", "关", "未上报"};
        for (int i = 0; i < modes.length; i++) {
            byte[] sample = template.clone();
            sample[170] = (byte) ((sample[170] & 0xf8) | modes[i]);
            Map<String,String> fields = new HashMap<>();
            TtpParser.decodeExtras(checked(sample), fields);
            check(labels[i].equals(bike.tcsReading(fields)), "工作模式与实车对照一致 " + i);
        }
        System.out.println("校时与扩展读数通过 " + checks + " 项检查");
    }
}
