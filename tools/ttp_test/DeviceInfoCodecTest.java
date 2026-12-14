import com.yadea.odo.core.DeviceInfoCodec;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * 测「设备信息」服务各个特征的读法（型号、序列号、版本这些文本怎么从字节变过来）。
 * 其中 Z110109 和 11 是 2026-12-13 官方 App 在真车上读到的两个值。
 *
 * 运行：bash tools/ttp_test/run.sh
 */
public class DeviceInfoCodecTest {

    static int fails = 0;

    static byte[] bytes(String s) { return s.getBytes(StandardCharsets.UTF_8); }

    static String f(int uuid, byte[] v) { return DeviceInfoCodec.format(uuid, v); }

    static void check(String what, boolean ok) {
        System.out.println((ok ? "  通过  " : "  失败  ") + what);
        if (!ok) fails++;
    }

    public static void main(String[] args) {
        int M = DeviceInfoCodec.MODEL, S = DeviceInfoCodec.SERIAL, FW = DeviceInfoCodec.FIRMWARE,
                HW = DeviceInfoCodec.HARDWARE, PNP = DeviceInfoCodec.PNP, SYS = DeviceInfoCodec.SYSTEM_ID,
                REG = DeviceInfoCodec.REGULATORY;

        System.out.println("文本类的值（下面这组是 2026-12-14 早上我们自己的 App 从真车上读到的）：");
        check("型号 A209", "A209".equals(f(M, bytes("A209"))));
        check("固件版本 Z110109（官方 App 那天读到的也是它）",
                "Z110109".equals(f(FW, bytes("Z110109"))) && "Z110109".equals(f(FW, bytes("Z110109\0\0"))));
        check("硬件版本 I-808、软件版本 1.2.1、厂商 blector",
                "I-808".equals(f(HW, bytes("I-808"))) && "1.2.1".equals(f(DeviceInfoCodec.SOFTWARE, bytes("1.2.1")))
                        && "blector".equals(f(DeviceInfoCodec.MANUFACTURER, bytes("blector"))));
        check("系统 ID 这项真车上放的是生产日期时间，按文本显示",
                "2025-08-21/11:19:57".equals(f(SYS, new byte[]{0x32, 0x30, 0x32, 0x35, 0x2D, 0x30, 0x38, 0x2D,
                        0x32, 0x31, 0x2F, 0x31, 0x31, 0x3A, 0x31, 0x39, 0x3A, 0x35, 0x37})));
        check("法规认证这项真车上是 11（官方 App 那天读到的另一个值），按文本显示",
                "11".equals(f(REG, new byte[]{0x31, 0x31})));
        check("去掉控制字符和首尾空格", "ABC".equals(f(S, bytes(" AB\r\nC\t\0"))));
        check("中文能显示", "雅迪".equals(f(DeviceInfoCodec.MANUFACTURER, bytes("雅迪"))));

        System.out.println("不是文本的值：");
        check("不是 UTF-8 的值按十六进制显示", "01 FF 7F".equals(f(M, new byte[]{1, (byte) 0xFF, 0x7F})));
        check("两个字节都认不出时也按十六进制显示", "FF FE".equals(f(S, new byte[]{(byte) 0xFF, (byte) 0xFE})));
        check("系统 ID 是规范的 8 字节二进制时按十六进制显示", "00 11 22 33 44 55 66 77".equals(f(SYS,
                new byte[]{0, 0x11, 0x22, 0x33, 0x44, 0x55, 0x66, 0x77})));
        check("法规认证列表是规范的二进制时按十六进制显示", "00 00 00 00".equals(f(REG, new byte[4])));

        System.out.println("即插即用 ID：");
        check("标准的 7 字节拆成厂商标识、产品标识、版本",
                "厂商标识 005A，产品标识 0002，版本 1.0".equals(f(PNP,
                        new byte[]{0x01, 0x5A, 0x00, 0x02, 0x00, 0x01, 0x00})));
        check("长度不是 7 字节时按普通值处理（真车上这项读到的就是两个字节）", "11".equals(f(PNP, bytes("11"))));

        System.out.println("其它：");
        check("空值返回空串", "".equals(f(M, new byte[0])) && "".equals(f(M, null)));
        boolean names = true, order = true;
        for (int id : DeviceInfoCodec.ORDER) {
            names &= !DeviceInfoCodec.name(id).isEmpty() && !DeviceInfoCodec.name(id).startsWith("特征");
            order &= DeviceInfoCodec.uuid(id).toLowerCase(java.util.Locale.US)
                    .equals(String.format(java.util.Locale.US, "0000%04x-0000-1000-8000-00805f9b34fb", id));
        }
        check("九项都有中文名", names);
        check("九项的特征 UUID 都是蓝牙基址格式", order);
        check("读取顺序从型号开始，以即插即用 ID 结束",
                DeviceInfoCodec.ORDER[0] == M && DeviceInfoCodec.ORDER[DeviceInfoCodec.ORDER.length - 1] == PNP
                        && Arrays.stream(DeviceInfoCodec.ORDER).distinct().count() == DeviceInfoCodec.ORDER.length);
        check("不认识的编号也有名字，不会崩", DeviceInfoCodec.name(0x2AB0).equals("特征 2AB0"));

        System.out.println(fails == 0 ? "全部通过" : fails + " 项失败");
        System.exit(fails == 0 ? 0 : 1);
    }
}
