package com.yadea.odo.core;

import java.nio.file.Files;
import java.nio.file.Paths;
import static com.yadea.odo.core.SettingChange.Action.*;

/** 离线模拟外部连车、首次车况和独立校时会话。 */
public final class AutoMeterTimeTest {
    private static int checks;
    private static byte[] template;

    private static void check(boolean condition, String label) {
        checks++;
        if (!condition) throw new AssertionError(label);
    }

    private static byte[] status(int speed, int result) {
        byte[] data = template.clone();
        data[75] = (byte)speed;
        data[76] = (byte)(speed >>> 8);
        data[171] = (byte)((data[171] & 63) | (result << 6));
        byte sum = 0;
        for (int i=2; i<data.length-3; i++) sum += data[i];
        data[data.length-3] = sum;
        return data;
    }

    private static AutoMeterTime request() {
        return new AutoMeterTime("bike", () -> true);
    }

    public static void main(String[] args) throws Exception {
        template = TtpParser.unhex(new String(Files.readAllBytes(Paths.get(
                "docs/analysis/frames/yd_1213_120730_official.txt")), "UTF-8"));
        byte[] idle = status(0,3), reply = status(0,0);
        TtpParser.Snap parked = TtpParser.parse(idle);
        check(request().take(null)==null && request().take(new TtpParser.Snap())==null, "首次同步必须成功");
        check(new AutoMeterTime("", () -> true).take(parked)==null, "未绑定");
        check(new AutoMeterTime("bike", () -> false).take(parked)==null, "未授权");
        AutoMeterTime cancelled = request();
        cancelled.cancel();
        check(cancelled.take(parked)==null, "离车或停止服务后取消");
        AclStartupGuard guard = new AclStartupGuard();
        check(guard.onEvent(true, 1000)==AclStartupGuard.Action.START_PROBE, "连车开始快刷");
        AutoMeterTime early = request();
        MeterTimeChange beforeWrite = early.take(parked);
        beforeWrite.writeCompleted();
        early.cancel();
        check(guard.onEvent(false, 1500)==AclStartupGuard.Action.KEEP_SCHEDULE
                && beforeWrite.accept(idle, 1600)==REJECT && !beforeWrite.sent(),
                "保护期内断连保留快刷，已取出的校时也不得提交");
        for (byte[] invalid : new byte[][] {status(2,3),status(65535,3),reply,status(0,1),status(0,2)}) {
            AutoMeterTime event = request();
            check(event.take(TtpParser.parse(invalid))==null && event.take(parked)==null,
                    "首次车况行驶、车速缺失或回执残留时跳过，不排队补发");
            MeterTimeChange attempt = request().take(parked);
            attempt.writeCompleted();
            check(attempt.accept(invalid,10)==REJECT && !attempt.sent(), "实际提交前复核");
        }
        boolean[] enabled = {true};
        AutoMeterTime pending = new AutoMeterTime("bike", () -> enabled[0]);
        MeterTimeChange stopped = pending.take(parked);
        stopped.writeCompleted();
        enabled[0] = false;
        check(stopped.accept(idle,20)==REJECT && !stopped.sent(), "临提交时撤销授权");
        AutoMeterTime event = request();
        MeterTimeChange op = event.take(parked);
        check(op!=null && event.take(parked)==null, "同一次连接仅触发一次");
        check(!op.supported(new VehicleCapabilities(true,"A209","other")), "不同固件");
        op.writeCompleted();
        check(op.accept(idle,40)==WRITE, "条件满足");
        op.writeSubmitted(50);
        op.writeCompleted();
        check(op.accept(reply,200)==WAIT && op.accept(reply,800)==VERIFIED, "两个独立回执确认");
        check(op.accept(reply,1400)==WAIT && event.take(parked)==null, "回调不重复校时");
        System.out.println("连车自动校时通过 " + checks + " 项检查");
    }
}
