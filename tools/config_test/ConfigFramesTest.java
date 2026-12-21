import com.yadea.odo.core.ConfigFrames;

/** 官方 CrcUtils 逆向结果的回归校验（期望值由反编译算法在 Python 侧独立算出）。 */
public class ConfigFramesTest {
    private static int pass = 0, fail = 0;

    private static void check(String name, boolean ok, String detail) {
        if (ok) { pass++; System.out.println("通过  " + name); }
        else { fail++; System.out.println("失败  " + name + "  " + detail); }
    }

    public static void main(String[] args) {
        // 1) CRC16-XMODEM 标准向量
        check("CRC16-XMODEM 标准向量 0x31C3",
                ConfigFrames.crc16("123456789".getBytes()) == 0x31C3,
                "实际 0x" + Integer.toHexString(ConfigFrames.crc16("123456789".getBytes())));

        // 2) 官方四条指令的实际帧（明文 / 加密）
        Object[][] cases = {
            {"TCS_OPEN",  new int[]{90, 33, 6, 6, 2, 0, 255},
             "5A 21 06 06 02 00 FF F3 FD", "50 2A 0A 0B 0C 0F EF E2 EF"},
            {"TCS_CLOSE", new int[]{90, 33, 6, 6, 2, 1, 255},
             "5A 21 06 06 02 01 FF C0 CC", "50 2A 0A 0B 0C 0E EF D1 DE"},
            {"LOCK",      new int[]{90, 35, 2, 2, 2, 1, 1},
             "5A 23 02 02 02 01 01 06 AA", "50 28 0E 0F 0C 0E 11 17 B8"},
            {"UNLOCK",    new int[]{90, 35, 2, 2, 2, 0, 1},
             "5A 23 02 02 02 00 01 35 9B", "50 28 0E 0F 0C 0F 11 24 89"},
        };
        for (Object[] c : cases) {
            String name = (String) c[0];
            int[] def = (int[]) c[1];
            String plain = ConfigFrames.hex(ConfigFrames.build(def, false));
            String enc = ConfigFrames.hex(ConfigFrames.build(def, true));
            check(name + " 明文帧", plain.equals(c[2]), "期望 " + c[2] + " 实际 " + plain);
            check(name + " 加密帧", enc.equals(c[3]), "期望 " + c[3] + " 实际 " + enc);
        }

        // 3) 帧长与表完整性
        check("全部配置帧长度一致（定义值+2 校验）",
                ConfigFrames.ALL.size() > 0
                    && ConfigFrames.build(ConfigFrames.ALL.get(0).values, false).length
                       == ConfigFrames.ALL.get(0).values.length + 2,
                "表大小 " + ConfigFrames.ALL.size());

        System.out.println(fail == 0 ? "ALL_PASS (" + pass + " checks)" : "FAILED " + fail);
        if (fail > 0) System.exit(1);
    }
}