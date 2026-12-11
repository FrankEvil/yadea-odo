import com.yadea.odo.core.Protocol;
import com.yadea.odo.core.TtpParser;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Arrays;

/**
 * 用 2026-12-11 真车回的两包数据，测 YD 帧的解析。样本在 docs/analysis/frames/，直接取自 App 的日志。
 *
 * 读数只来自车主口述（电量 70 多、总里程 3000 左右），只吻合过这一组数，没有做对照实验，
 * 所以 Protocol.YD_DECODE_ENABLED 默认是关的。这个测试只说明「如果位置是对的，读出来就是这些值」，
 * 不代表位置已经被确认。
 *
 * 运行：bash tools/ttp_test/run.sh
 */
public class TtpParserTest {

    static final String DIR = "docs/analysis/frames";
    static final String FRAME_A = "yd_185540.txt", FRAME_B = "yd_190137.txt";
    static int fails = 0;

    static byte[] load(String name) throws Exception {
        String hex = new String(Files.readAllBytes(Paths.get(DIR, name)), StandardCharsets.UTF_8).trim();
        String[] parts = hex.split("\\s+");
        byte[] b = new byte[parts.length];
        for (int i = 0; i < parts.length; i++) b[i] = (byte) Integer.parseInt(parts[i], 16);
        return b;
    }

    static void check(String what, boolean ok) {
        System.out.println((ok ? "  通过  " : "  失败  ") + what);
        if (!ok) fails++;
    }

    public static void main(String[] args) throws Exception {
        byte[] a = load(FRAME_A), b = load(FRAME_B);
        check("两包都是 177 字节", a.length == 177 && b.length == 177);
        int diff = 0;
        for (int i = 0; i < 177; i++) if (a[i] != b[i]) diff++;
        check("两包只有 4 个字节不同", diff == 4);
        check("认得出是 YD 帧", TtpParser.isYdFrame(a) && TtpParser.isYdFrame(b));
        check("两包的校验都正确", TtpParser.ydChecksumOk(a) && TtpParser.ydChecksumOk(b));

        TtpParser.Snap s = new TtpParser.Snap(), t = new TtpParser.Snap();
        check("能从两包里读出字段", TtpParser.decodeYd(a, s) && TtpParser.decodeYd(b, t));
        System.out.printf("  读出：18:55 总里程 %.1f km，电量 %.0f%%，续航 %.0f km；19:01 总里程 %.1f km，电量 %.0f%%，续航 %.0f km%n",
                s.odo, s.soc, s.range, t.odo, t.soc, t.range);
        check("总里程 3027.1 km（和车主说的 3000 左右吻合，未经对照实验）", s.odo == 3027.1 && t.odo == 3027.1);
        check("电量 73（和车主说的 70 多吻合）", s.soc == 73 && t.soc == 73);
        check("续航 60 km（未确认）", s.range == 60 && t.range == 60);
        check("读出的数据被判定为有效", s.valid && t.valid);

        byte[] bad = a.clone();
        bad[133] ^= 0x01;
        check("改掉一个数据字节后校验不通过", !TtpParser.ydChecksumOk(bad));
        bad = a.clone();
        bad[174] ^= 0x01;
        check("改掉校验字节后校验不通过", !TtpParser.ydChecksumOk(bad));
        check("太短的帧不会被当成有效数据", !TtpParser.decodeYd(Arrays.copyOf(a, 100), new TtpParser.Snap()));
        check("被截断的帧校验不通过", !TtpParser.ydChecksumOk(Arrays.copyOf(a, 160)));

        byte[] legacy = {0x07, 0x0C, (byte) 0x8D, 0x30, 0x3A, 0x4E, 0x02, 0x6C, 0x00, 0x7B, 0x00, 0x00, (byte) 0xD7};
        check("07 开头的旧帧不会被当成 YD 帧", !TtpParser.isYdFrame(legacy));
        byte[] notHead = {(byte) 0xAA, (byte) 0xFE, 0x59, 0x44};
        check("YD 不在帧头时不会被当成 YD 帧", !TtpParser.isYdFrame(notHead));

        System.out.println(fails == 0 ? "全部通过" : fails + " 项失败");
        System.exit(fails == 0 ? 0 : 1);
    }
}
