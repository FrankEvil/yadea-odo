import com.yadea.odo.core.Protocol;
import com.yadea.odo.core.TtpParser;
import com.yadea.odo.core.YdFrameDecoder;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 用真车的回包测 YD 帧的解析。样本在 docs/analysis/frames/，全部取自实测日志：
 *  - yd_185540 / yd_190137 / yd_1213_113957：我们自己的 App 收到的
 *  - yd_1213_120730_official / yd_1213_120906_nosoc：官方 App 连车时收到的（系统蓝牙日志）
 *
 * 读数的依据见 docs/analysis/official_app_session_20261213.md：
 *  2026-12-13 仪表和官方 App 都显示电量 62%，官方 App 的累计里程图到 2,880 km。
 *
 * TtpParser.parse() 用到的 org.json 在电脑上只有 Android SDK 里的空壳，所以测试只碰纯计算的几个函数。
 *
 * 运行：bash tools/ttp_test/run.sh
 */
public class TtpParserTest {

    static final String DIR = "docs/analysis/frames";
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

    // 人工改字段后重算校验，确保测到的是字段检查。
    static void repairChecksum(byte[] d) {
        int sum = 0;
        for (int i = 2; i <= 173; i++) sum += d[i];
        d[174] = (byte) sum;
    }

    static byte[] join(byte[]... parts) {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        for (byte[] part : parts) out.write(part, 0, part.length);
        return out.toByteArray();
    }

    static boolean matches(List<byte[]> actual, byte[]... expected) {
        return Arrays.deepEquals(actual.toArray(), expected);
    }

    static void checkStream(byte[] noSoc, byte[] withSoc) {
        System.out.println("按通知流收取车况：");
        YdFrameDecoder decoder = new YdFrameDecoder();
        check("空输入不产生车况", decoder.feed(null).isEmpty() && decoder.feed(new byte[0]).isEmpty());
        boolean split = true, truncated = true, recovery = true;
        for (int cut = 0; cut < noSoc.length; cut++) {
            byte[] first = Arrays.copyOf(noSoc, cut);
            byte[] rest = Arrays.copyOfRange(noSoc, cut, noSoc.length);
            YdFrameDecoder partial = new YdFrameDecoder();
            split &= partial.feed(first).isEmpty() && matches(partial.feed(rest), noSoc);
            truncated &= !TtpParser.decodeYd(first, new TtpParser.Snap());
            recovery &= matches(new YdFrameDecoder().feed(join(first, withSoc)), withSoc);
        }
        check("每个切分位置都能还原同一帧", split);
        check("所有截断长度都拒绝解析", truncated);
        check("任意截断帧后都能找回下一帧", recovery);
        YdFrameDecoder other = new YdFrameDecoder();
        check("两条通知流交替分包，互不串帧", decoder.feed(Arrays.copyOf(noSoc, 88)).isEmpty()
                && other.feed(Arrays.copyOf(withSoc, 88)).isEmpty()
                && matches(decoder.feed(Arrays.copyOfRange(noSoc, 88, noSoc.length)), noSoc)
                && matches(other.feed(Arrays.copyOfRange(withSoc, 88, withSoc.length)), withSoc));
        byte[] both = join(noSoc, withSoc);
        check("两帧粘在一起不能当成一帧解析", !TtpParser.decodeYd(both, new TtpParser.Snap()));
        check("同批两帧按顺序输出，保留后到的电量", matches(decoder.feed(both), noSoc, withSoc));
        List<byte[]> oneByOne = new ArrayList<>();
        for (byte b : join(new byte[]{1, 0x59, 0x59}, Protocol.ydStatusQuery(), both)) {
            oneByOne.addAll(decoder.feed(new byte[]{b}));
        }
        check("逐字节输入，跳过噪声和 3E 帧", matches(oneByOne, noSoc, withSoc));

        boolean rejected = true;
        for (int index : new int[]{0, 1, 2, 3, 69, 174, 175, 176}) {
            byte[] bad = noSoc.clone();
            bad[index] ^= 1;
            if (index == 2 || index == 3) repairChecksum(bad);
            rejected &= !TtpParser.decodeYd(bad, new TtpParser.Snap())
                    && matches(decoder.feed(join(bad, withSoc)), withSoc);
        }
        check("帧头、类型、长度、数据、校验或帧尾损坏都能拒绝并继续", rejected);
        byte[] nested = withSoc.clone();
        System.arraycopy(noSoc, 0, nested, 15, 4);
        repairChecksum(nested);
        check("正确帧的数据区含帧头也不会误切", matches(decoder.feed(nested), nested));
        byte[] noise = new byte[1024 * 1024];
        Arrays.fill(noise, (byte) 0x59);
        check("长噪声后还能恢复", decoder.feed(noise).isEmpty() && matches(decoder.feed(withSoc), withSoc));
    }

    /** 一包的期望值：总里程、电量（-1 表示没带）、单次里程 */
    static void checkFrame(String name, byte[] d, double odo, double soc, double trip) {
        TtpParser.Snap s = new TtpParser.Snap();
        check(name + " 能解析出字段", TtpParser.decodeYd(d, s) && s.valid);
        System.out.printf("      读出：总里程 %.1f km，电量 %s，单次里程 %.1f km%n",
                s.odo, s.socKnown() ? String.format(java.util.Locale.US, "%.0f%%", s.soc) : "没带", s.trip);
        check(name + " 总里程 " + odo + " km", s.odo == odo);
        check(name + " 电量 " + (soc < 0 ? "没带" : (int) soc + "%"),
                soc < 0 ? !s.socKnown() : (s.socKnown() && s.soc == soc));
        check(name + " 单次里程 " + trip + " km", s.trip == trip);
        // 2026-12-14 反编译确认：续航在 67-68、车速在 75-76。五个样本帧都
        // 是车停着时抓的：车速已知为 0，续航这一帧没带（FFFF）。
        check(name + " 续航没带、车速已知为 0", !s.rangeKnown() && s.range == TtpParser.UNKNOWN
                && s.speedKnown() && s.speed == 0);
    }

    public static void main(String[] args) throws Exception {
        byte[] a = load("yd_185540.txt"), b = load("yd_190137.txt"), c = load("yd_1213_113957.txt");
        byte[] o = load("yd_1213_120730_official.txt"), n = load("yd_1213_120906_nosoc.txt");
        byte[][] all = {a, b, c, o, n};
        String[] names = {"yd_185540", "yd_190137", "yd_1213_113957", "yd_1213_120730_official", "yd_1213_120906_nosoc"};

        boolean len = true, head = true, sum = true;
        for (int i = 0; i < all.length; i++) {
            len &= all[i].length == 177;
            head &= TtpParser.isYdFrame(all[i]);
            sum &= TtpParser.ydChecksumOk(all[i]);
        }
        check("五包都是 177 字节", len);
        check("五包都认得出是 YD 帧", head);
        check("五包的校验都正确", sum);

        System.out.println("字段位置：");
        checkFrame("12-11 18:55（我们的 App）", a, 28654 / 10.0, 82, 0 / 10.0);
        checkFrame("12-11 19:01（我们的 App）", b, 28661 / 10.0, 81, 7 / 10.0);
        checkFrame("12-13 11:39（我们的 App）", c, 28797 / 10.0, 62, 18 / 10.0);
        checkFrame("12-13 12:07（官方 App 收到的）", o, 28797 / 10.0, 62, 0 / 10.0);
        checkFrame("12-13 12:09（官方 App 收到的，车在别的状态）", n, 28797 / 10.0, -1, 0 / 10.0);

        System.out.println("一致性：");
        check("12-11 两次会话之间，总里程的增量等于单次里程的增量（都是 0.7 km）",
                (28661 - 28654) == (7 - 0));
        check("没带电量的那一包，下标 87 是 FF", (n[Protocol.YD_OFF_SOC] & 0xFF) == 0xFF);

        System.out.println("不该当成有效数据的：");
        byte[] bad = a.clone();
        bad[69] ^= 0x01;
        check("改掉一个数据字节后校验不通过", !TtpParser.ydChecksumOk(bad));
        bad = a.clone();
        bad[174] ^= 0x01;
        check("改掉校验字节后校验不通过", !TtpParser.ydChecksumOk(bad));
        check("空数组和单字节不会越界", !TtpParser.isYdFrame(null)
                && !TtpParser.isYdFrame(new byte[0]) && !TtpParser.isYdFrame(new byte[]{0x59}));
        check("被截断的帧校验不通过", !TtpParser.ydChecksumOk(Arrays.copyOf(a, 160)));
        TtpParser.Snap s = new TtpParser.Snap();
        check("太短的帧不会被当成有效数据", !TtpParser.decodeYd(Arrays.copyOf(a, 100), s));
        bad = a.clone();
        bad[69] = bad[70] = bad[71] = bad[72] = 0;
        repairChecksum(bad);
        check("总里程是 0 的包不当作有效数据", TtpParser.decodeYd(bad, s) && !s.valid);
        bad = a.clone();
        bad[Protocol.YD_OFF_SOC] = (byte) 0xCB;   // 203 > 200，官方规则视为这一帧没带电量
        repairChecksum(bad);
        check("电量字节超过 200 视为没带，帧仍有效", TtpParser.decodeYd(bad, s) && !s.socKnown() && s.valid);
        boolean socNeverExceeds = true;
        for (int v = 0; v <= 255; v++) {
            bad = a.clone();
            bad[Protocol.YD_OFF_SOC] = (byte) v;
            repairChecksum(bad);
            TtpParser.Snap t = new TtpParser.Snap();
            if (!TtpParser.decodeYd(bad, t) || (t.socKnown() && t.soc > 100)) { socNeverExceeds = false; break; }
        }
        check("任何电量字节都解不出超过 100% 的电量", socNeverExceeds);

        checkStream(n, o);

        System.out.println("把存下来的原始回包文本还原成字节：");
        String hexText = new String(Files.readAllBytes(Paths.get(DIR, "yd_1213_113957.txt")), StandardCharsets.UTF_8);
        TtpParser.Snap fromText = new TtpParser.Snap();
        check("十六进制文本能还原成同样的 177 字节",
                TtpParser.unhex(hexText).length == 177
                && Arrays.equals(TtpParser.unhex(hexText), c));
        TtpParser.decodeYd(TtpParser.unhex(hexText), fromText);
        check("还原出来的字节读出总里程 2879.7、电量 62%", fromText.valid && fromText.odo == 28797 / 10.0
                && fromText.soc == 62);
        check("存下来的几包用竖线连在一起时，拆开后每一包都能还原",
                TtpParser.unhex((hexText.trim() + " | " + hexText.trim()).split("\\|")[1].trim()).length == 177);
        check("空文本和不是十六进制的文本不会还原出东西",
                TtpParser.unhex("").length == 0 && TtpParser.unhex(null).length == 0
                && TtpParser.unhex("MOCK").length == 0 && TtpParser.unhex("59 44 zz").length == 2);

        System.out.println("新协议的车况查询指令：");
        // 官方 App 2026-12-13 连车时发出的那一条，从系统蓝牙日志里原样存的
        byte[] official = load("official_cmd_status_20261213.txt"), built = Protocol.ydStatusQuery();
        check("自己拼出来的和官方 App 发的一模一样（37 字节）",
                built.length == 37 && Arrays.equals(built, official));
        check("帧头 59 44、类型 3E、长度 30、帧尾 4B 4A 都对",
                (built[0] & 0xFF) == 0x59 && (built[1] & 0xFF) == 0x44 && (built[2] & 0xFF) == 0x3E
                        && built.length == (built[3] & 0xFF) + 7
                        && (built[35] & 0xFF) == 0x4B && (built[36] & 0xFF) == 0x4A);
        int sum3e = 0;
        for (int i = 2; i < built.length - 3; i++) sum3e += built[i] & 0xFF;
        check("校验位等于下标 2 到帧尾前一字节求和的低 8 位", (built[34] & 0xFF) == (sum3e & 0xFF));

        byte[] legacy = {0x07, 0x0C, (byte) 0x8D, 0x30, 0x3A, 0x4E, 0x02, 0x6C, 0x00, 0x7B, 0x00, 0x00, (byte) 0xD7};
        check("07 开头的旧帧不会被当成 YD 帧", !TtpParser.isYdFrame(legacy));
        check("07 旧车况帧仍能识别", TtpParser.isStatusFrame(legacy));
        byte[] notHead = {(byte) 0xAA, (byte) 0xFE, 0x59, 0x44};
        check("YD 不在帧头时不会被当成 YD 帧", !TtpParser.isYdFrame(notHead));

        System.out.println(fails == 0 ? "全部通过" : fails + " 项失败");
        System.exit(fails == 0 ? 0 : 1);
    }
}
