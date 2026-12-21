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
        java.util.Map<String, String> extras = new java.util.LinkedHashMap<>();
        TtpParser.decodeExtras(d, extras);
        check(name + " 未上报自定义驾驶配置，仅带校时状态码 1",
                !extras.containsKey("customizeEnergyState") && !extras.containsKey("customizeEnergyLevel")
                        && !extras.containsKey("customizeThrottleSensitivity") && !extras.containsKey("customizeTcs")
                        && !extras.containsKey("syncTimeResult") && "1".equals(extras.get("syncTimeResultStatus")));
    }

    static void checkSettings(byte[] sample) {
        byte[] d = sample.clone();
        java.util.Map<String, String> extras = new java.util.LinkedHashMap<>();
        d[137] = (1 << 6) | (6 << 3) | 4;
        d[138] = (byte) 0xCF; // 自定义 TCS 关，其他位全 1
        d[171] = 0x03;
        d[172] = (byte) 0xFE;
        repairChecksum(d);
        TtpParser.decodeExtras(d, extras);
        check("自定义回收、转把和 TCS 配置与当前驾驶状态独立",
                "1".equals(extras.get("customizeEnergyState")) && "6".equals(extras.get("customizeEnergyLevel"))
                        && "4".equals(extras.get("customizeThrottleSensitivity")) && "0".equals(extras.get("customizeTcs"))
                        && "0".equals(extras.get("energyRecovery")) && "2".equals(extras.get("energyLevel"))
                        && "1".equals(extras.get("tcs")));
        check("校时状态码 2 原样保留，不覆盖校时结果",
                "2".equals(extras.get("syncTimeResultStatus")) && "已同步".equals(extras.get("syncTimeResult")));

        extras.clear();
        d[137] = (byte) ((2 << 6) | (7 << 3));
        d[171] = (byte) 0x83;
        d[172] = (byte) 0xFF;
        repairChecksum(d);
        TtpParser.decodeExtras(d, extras);
        check("自定义开关 2 和档位 7 缺失，转把 0 保留",
                !extras.containsKey("customizeEnergyState") && !extras.containsKey("customizeEnergyLevel")
                        && "0".equals(extras.get("customizeThrottleSensitivity")));
        check("校时结果 2 仍为同步失败，未上报的状态码保持缺失",
                "同步失败".equals(extras.get("syncTimeResult")) && !extras.containsKey("syncTimeResultStatus"));

        extras.clear();
        d[137] = 0x07;
        d[172] = (byte) 0xFC;
        repairChecksum(d);
        TtpParser.decodeExtras(d, extras);
        check("自定义开关、档位及校时状态码的零值保留，转把 7 缺失",
                "0".equals(extras.get("customizeEnergyState")) && "0".equals(extras.get("customizeEnergyLevel"))
                        && !extras.containsKey("customizeThrottleSensitivity") && "0".equals(extras.get("syncTimeResultStatus")));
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
        bad[Protocol.YD_OFF_TRIP] = bad[Protocol.YD_OFF_TRIP + 1] = (byte) 0xFF;
        repairChecksum(bad);
        check("单次里程缺失时保留有效总里程，不显示成零", TtpParser.decodeYd(bad, s)
                && s.valid && !s.tripKnown() && s.trip == TtpParser.UNKNOWN && s.odo == 2865.4);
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

        System.out.println("新协议的 3E 控制指令与本地握手：");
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

        check("3E 开机指令校验与参数吻合官方",
                Arrays.equals(Protocol.toYd3E(Protocol.CMD_POWER_ON), Protocol.ydPowerOn())
                        && (Protocol.ydPowerOn()[8] & 0xFF) == 0xC8 && (Protocol.ydPowerOn()[11] & 0xFF) == 0x02
                        && (Protocol.ydPowerOn()[34] & 0xFF) == 0x11);
        check("3E 关机/锁车/解锁/寻车/开座垫校验位全吻合官方",
                (Protocol.toYd3E(Protocol.CMD_POWER_OFF)[34] & 0xFF) == 0x12
                        && (Protocol.toYd3E(Protocol.CMD_LOCK)[34] & 0xFF) == 0x0F
                        && (Protocol.toYd3E(Protocol.CMD_UNLOCK)[34] & 0xFF) == 0x10
                        && (Protocol.toYd3E(Protocol.CMD_FIND)[10] & 0xFF) == 0xFD
                        && (Protocol.toYd3E(Protocol.CMD_FIND)[34] & 0xFF) == 0x0C
                        && (Protocol.toYd3E(Protocol.CMD_CUSHION)[11] & 0xFF) == 0x07
                        && (Protocol.toYd3E(Protocol.CMD_CUSHION)[34] & 0xFF) == 0x16
                        && Protocol.toYd3E(Protocol.CMD_ODO_RESET) == null
                        && Arrays.equals(Protocol.toYd3E(built), built));

        byte[] randV1Ext = TtpParser.unhex("CE 45 C1 00 00 00 00 00 00 1A 02 00 00 07");
        check("挑战判定：协议 V1、无需云端 Token",
                Protocol.isYadeaProtocolV1(randV1Ext) && !Protocol.requiresTokenAuth(randV1Ext));
        byte[] randToken = randV1Ext.clone();
        randToken[13] = 0x18;
        check("挑战判定：要求云端 Token 的车型能正确识别", Protocol.requiresTokenAuth(randToken));
        byte[] randLegacy = randV1Ext.clone();
        randLegacy[9] = 65;
        randLegacy[10] = 5;
        check("挑战判定：老协议识别正确", !Protocol.isYadeaProtocolV1(randLegacy));

        // 合成 MAC 验算：seed = 0xCE45C1 | 0x0C071E = 0xCE47DF
        // AA BB CC ^ CE 47 DF = 64 FC 13; 11 22 33 ^ CE 47 DF = DF 65 EC
        byte[] hs16 = Protocol.buildHandshake("AA:BB:CC:11:22:33", randV1Ext, 12, 7, 30);
        check("本地握手 16 字节扩展格式逐字节精确",
                Arrays.equals(hs16, TtpParser.unhex("CE 47 DF 64 FC 13 DF 65 EC 41 07 01 10 00 10 47")));
        byte[] randV1Std = randV1Ext.clone();
        randV1Std[13] = 0x06;
        byte[] hs14 = Protocol.buildHandshake("AA:BB:CC:11:22:33", randV1Std, 12, 7, 30);
        check("本地握手 14 字节标准 V1 格式逐字节精确",
                Arrays.equals(hs14, TtpParser.unhex("CE 47 DF 64 FC 13 DF 65 EC 41 05 01 10 55")));
        byte[] hs9 = Protocol.buildHandshake("AA:BB:CC:11:22:33", randLegacy, 12, 7, 30);
        check("本地握手 9 字节老协议格式逐字节精确",
                Arrays.equals(hs9, TtpParser.unhex("CE 47 DF 64 FC 13 DF 65 EC")));
        check("非法 MAC 返回空，5A 96 00 识别为握手成功",
                Protocol.buildHandshake("bad", randV1Ext, 12, 7, 30) == null
                        && Protocol.isHandshakeOk(new byte[]{0x5A, (byte) 0x96, 0x00})
                        && !Protocol.isHandshakeOk(new byte[]{0x5A, (byte) 0x96, 0x01}));

        System.out.println("2A 帧扩展字段解码：");
        checkSettings(o);
        java.util.Map<String, String> exOn = new java.util.LinkedHashMap<>();
        TtpParser.decodeExtras(o, exOn);
        check("真车开机帧：版本、供应商码与 OTA 码正确",
                "2.26".equals(exOn.get("protocolVersion"))
                        && "1".equals(exOn.get("swPrimary")) && "9".equals(exOn.get("swSecondary"))
                        && "30883".equals(exOn.get("supplierCode")) && "1387".equals(exOn.get("otaCode")));
        check("真车开机帧：电源、驻车、钥匙、灯光与驾驶配置正确",
                "已开机".equals(exOn.get("onOffStatus"))
                        && "行驶就绪".equals(exOn.get("parking"))
                        && "空闲".equals(exOn.get("whistleStatus"))
                        && "1".equals(exOn.get("sideBraceSwitch"))
                        && "1".equals(exOn.get("bleKey"))
                        && "2 档".equals(exOn.get("bleKeyDistance"))
                        && "1".equals(exOn.get("leaveAutoLock"))
                        && "1".equals(exOn.get("autoHeadlight"))
                        && "0".equals(exOn.get("energyRecovery"))
                        && "2".equals(exOn.get("energyLevel"))
                        && "1".equals(exOn.get("tcs"))
                        && "1".equals(exOn.get("reversingSwitch"))
                        && "1".equals(exOn.get("helpCarSwitch")));
        check("真车开机帧：未上报的电气/故障/氛围灯字段保持缺失，无位复用误读",
                !exOn.containsKey("voltage") && !exOn.containsKey("batteryTemperature")
                        && !exOn.containsKey("faultCount") && !exOn.containsKey("ambient")
                        && !exOn.containsKey("breathFreq") && !exOn.containsKey("headlight")
                        && !exOn.containsKey("sideBrace"));

        java.util.Map<String, String> exOff = new java.util.LinkedHashMap<>();
        TtpParser.decodeExtras(n, exOff);
        check("真车关机无电量帧：识别为已关机/撤防且不写入主电池电量",
                "已关机".equals(exOff.get("onOffStatus"))
                        && "已关机 / 撤防".equals(exOff.get("parking"))
                        && !exOff.containsKey("socPB"));

        boolean onOffRangesOk = true;
        for (int code = 0; code <= 31; code++) {
            byte[] f = n.clone();
            f[78] = (byte) ((f[78] & 0xE0) | code);
            repairChecksum(f);
            java.util.Map<String, String> m = new java.util.LinkedHashMap<>();
            TtpParser.decodeExtras(f, m);
            String got = m.get("onOffStatus");
            String exp = code <= 7 ? "已开机" : code <= 16 ? "已关机" : code < 31 ? ("状态 " + code) : null;
            if (!java.util.Objects.equals(exp, got)) {
                onOffRangesOk = false;
                break;
            }
        }
        check("电源状态码全区间映射：0..7 已开机、8..16（含状态 8/14）已关机、31 未上报", onOffRangesOk);

        byte[] syn = o.clone();
        syn[8] = (byte) 0xC2; // 驻车 (P 档)
        syn[80] = (byte) 0xD0; syn[81] = 0x02; // 720 -> 72.0 V
        syn[82] = (byte) 0x74; syn[83] = 0x27; // 10100 -> +10.0 A
        syn[155] = (byte) 0xE2; syn[156] = 0x04; // 1250 -> 25.0 C
        syn[89] = (byte) 0xE1; // faultCount = 1
        syn[90] = (byte) 0xF2; // F2 双字节协议
        syn[91] = 0x2C; syn[92] = 0x22; // 0x2C22
        repairChecksum(syn);
        java.util.Map<String, String> exSyn = new java.util.LinkedHashMap<>();
        TtpParser.decodeExtras(syn, exSyn);
        check("合成驻车、电气与 F2 故障帧换算准确",
                "驻车 (P 档)".equals(exSyn.get("parking"))
                        && "72.0".equals(exSyn.get("voltage")) && "10.0".equals(exSyn.get("current"))
                        && "25.0".equals(exSyn.get("batteryTemperature"))
                        && "1".equals(exSyn.get("faultCount")) && "0x2C22".equals(exSyn.get("faultCode0")));

        byte[] legacy = {0x07, 0x0C, (byte) 0x8D, 0x30, 0x3A, 0x4E, 0x02, 0x6C, 0x00, 0x7B, 0x00, 0x00, (byte) 0xD7};
        check("07 开头的旧帧不会被当成 YD 帧", !TtpParser.isYdFrame(legacy));
        check("07 旧车况帧仍能识别", TtpParser.isStatusFrame(legacy));
        byte[] notHead = {(byte) 0xAA, (byte) 0xFE, 0x59, 0x44};
        check("YD 不在帧头时不会被当成 YD 帧", !TtpParser.isYdFrame(notHead));

        System.out.println(fails == 0 ? "全部通过" : fails + " 项失败");
        System.exit(fails == 0 ? 0 : 1);
    }
}
