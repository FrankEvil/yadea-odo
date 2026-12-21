package com.yadea.odo.core;

import java.nio.file.Files;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import static com.yadea.odo.core.SettingChange.Action.*;

public final class VehicleVolumeChangeTest {
    private static int checks;
    private static byte[] template;

    private static void check(boolean ok, String label) {
        checks++;
        if (!ok) throw new AssertionError(label);
    }

    private static byte[] status(int level, int speed) {
        byte[] f = template.clone();
        f[51] = (byte)((f[51] & 0xc7) | (level << 3));
        f[75] = (byte)speed;
        f[76] = (byte)(speed >>> 8);
        checksum(f);
        return f;
    }

    private static void checksum(byte[] frame) {
        byte sum = 0;
        for (int i=2; i<frame.length-3; i++) sum += frame[i];
        frame[frame.length-3] = sum;
    }

    private static VehicleVolumeChange ready(int before, int target) {
        VehicleVolumeChange op = new VehicleVolumeChange(before, target);
        op.writeCompleted();
        return op;
    }

    public static void main(String[] args) throws Exception {
        template = TtpParser.unhex(new String(Files.readAllBytes(Paths.get(
                "docs/analysis/frames/yd_1213_120730_official.txt")), "UTF-8"));
        VehicleCapabilities bike = new VehicleCapabilities(true, "A209", "Z110109");
        for (int target=0; target<=2; target++) {
            int before = (target+1)%3;
            byte[] current = status(before,0), desired = status(target,0);
            VehicleVolumeChange op = ready(before, target);
            check(op.supported(bike) && !op.supported(new VehicleCapabilities(true,"A209","Z110110")),
                    "固件范围");
            check(op.accept(current,0) == WRITE && !op.sent(), "准备写入");
            check(op.accept(desired,10) == WAIT, "提前回执无效");
            op.writeSubmitted(15);
            check(op.accept(desired,50) == WAIT && op.pendingConfirmation(), "等待写回调");
            op.writeCompleted();
            check(op.accept(current,200) == WAIT && op.accept(desired,400) == WAIT
                    && op.accept(desired,425) == WAIT, "不重试，不将重复回调算作确认");
            check(op.accept(status(7,0),600) == WAIT && op.accept(desired,800) == WAIT,
                    "缺值打断连续确认");
            check(op.accept(desired,1400) == VERIFIED && op.result()!=null && !op.pendingConfirmation(),
                    "两个独立读数确认");
            check(op.accept(current,2000) == WAIT, "完成后不再下发");
            VehicleVolumeChange same = ready(before,target);
            check(same.accept(desired,0) == WAIT && same.accept(desired,600) == ALREADY && !same.sent(),
                    "已有目标档位不写");
            check(ready(before,target).accept(status((target+2)%3,0),0) == REJECT, "原档位已变化");
            Map<String,String> sample = new HashMap<>();
            TtpParser.decodeExtras(desired,sample);
            check(bike.volumeLevel(sample)==target, "解码值和档位一致");
        }
        for (int invalid : new int[]{-1,3,7,255}) {
            boolean refused = false;
            try { Protocol.vehicleVolume(invalid); } catch (IllegalArgumentException e) { refused = true; }
            check(refused,"拒绝三档以外的输入");
        }
        byte[] wrong = status(1,0), bad = status(1,0);
        wrong[7]++; checksum(wrong); bad[48]++;
        for (byte[] value : new byte[][] {wrong, bad, status(3,0),status(7,0),status(1,1),status(1,65535)}) {
            VehicleVolumeChange op = ready(1,2);
            check(op.accept(value,1)==REJECT && !op.sent(), "版本、校验、原值、车速异常时拒绝");
        }
        // 本地可选复核，不把车主的原始系统报告放入仓库。
        if (args.length == 1) {
            List<String> hashes = Files.readAllLines(Paths.get(args[0]));
            int[] targets = {2,1,0,1};
            check(hashes.size()==targets.length, "四次音量记录");
            for (int i=0; i<targets.length; i++) {
                byte[] packet = ready(i==0 ? 1 : targets[i-1], targets[i]).command();
                String digest = TtpParser.hex(MessageDigest.getInstance("SHA-256").digest(packet)).replace(" ","");
                check(digest.equalsIgnoreCase(hashes.get(i)), "四次官方调档记录之 " + (i+1));
            }
            System.out.println("四次车辆音量记录的整帧摘要均相符");
        }
        System.out.println("车辆音量通过 " + checks + " 项检查");
    }
}
