package com.yadea.odo.core;

import org.json.JSONObject;

import java.util.Locale;

/**
 * 车况回包解析。支持两种帧：
 *  - YD 帧：以 ASCII 的 "YD" 开头，177 字节，2026-12-11 在真车上实测到的就是这种。
 *  - 07 帧：以 07 开头，按调试页填的偏移读，是早期按旧版指令集猜的格式，目前没在真车上见到。
 *
 * 两级输出：
 *  1) 结构化快照（里程/电量/续航等，落库）
 *  2) 原始 hex + 字段 JSON（落库备查）
 */
public final class TtpParser {

    /** 这一帧没带的字段：电量、续航、车速都可能没有。显示成「--」，不能当成 0。 */
    public static final double UNKNOWN = -1;

    public static final class Snap {
        public double odo;
        public double soc = UNKNOWN;
        public double range = UNKNOWN;
        public double trip;
        public double speed = UNKNOWN;
        public long time;
        public boolean valid;
        public String raw;
        public String json;

        public boolean socKnown() { return soc != UNKNOWN; }
        public boolean rangeKnown() { return range != UNKNOWN; }
        public boolean speedKnown() { return speed != UNKNOWN; }
    }

    private TtpParser() {}

    public static String hex(byte[] d) {
        if (d == null) return "";
        StringBuilder sb = new StringBuilder();
        for (byte b : d) sb.append(String.format(Locale.US, "%02X ", b));
        return sb.toString().trim();
    }

    /** 把 "59 44 2A" 这样的十六进制文本还原成字节。遇到认不出的内容就停在那里。 */
    public static byte[] unhex(String s) {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        if (s == null) return out.toByteArray();
        for (String p : s.trim().split("\\s+")) {
            if (p.length() != 2) break;
            try { out.write(Integer.parseInt(p, 16)); } catch (Exception e) { break; }
        }
        return out.toByteArray();
    }

    // ==================== YD 帧 ====================

    /** 帧头是不是 ASCII 的 "YD" */
    public static boolean isYdFrame(byte[] d) {
        return d != null && d.length >= 2
                && (d[0] & 0xFF) == Protocol.YD_HEAD0 && (d[1] & 0xFF) == Protocol.YD_HEAD1;
    }

    /** 只接受一帧完整的车况回包：YD | 2A | 数据长度 | 数据 | 校验 | KJ。 */
    public static boolean ydChecksumOk(byte[] d) {
        if (!isYdFrame(d) || d.length != Protocol.YD_LEN
                || (d[2] & 0xFF) != Protocol.YD_STATUS_TYPE || (d[3] & 0xFF) + 7 != d.length
                || (d[d.length - 2] & 0xFF) != Protocol.YD_TAIL0
                || (d[d.length - 1] & 0xFF) != Protocol.YD_TAIL1) return false;
        int sum = 0;
        for (int i = 0; i < Protocol.YD_CHECK_LEN; i++) sum += d[Protocol.YD_CHECK_START + i] & 0xFF;
        return (sum & 0xFF) == (d[Protocol.YD_CHECK_POS] & 0xFF);
    }

    /**
     * 从 YD 帧里读出已知字段，写进 s。只做计算，不依赖 Android，可以在电脑上测。
     *
     * @return 帧校验失败时返回 false（s 不变）；否则返回 true，字段是否可信看 s.valid。
     */
    public static boolean decodeYd(byte[] d, Snap s) {
        if (!ydChecksumOk(d)) return false;
        int socByte = d[Protocol.YD_OFF_SOC] & 0xFF;
        long odo = uintLE(d, Protocol.YD_OFF_ODO, Protocol.YD_LEN_ODO);
        long trip = uintLE(d, Protocol.YD_OFF_TRIP, Protocol.YD_LEN_TRIP);
        long range = uintLE(d, Protocol.YD_OFF_RANGE, Protocol.YD_LEN_RANGE);
        long speed = uintLE(d, Protocol.YD_OFF_SPEED, Protocol.YD_LEN_SPEED);
        // 电量：>200 视为这一帧没带（FF 是常见情形）；有效值 ×0.5，和官方解析一致
        s.soc = socByte > Protocol.YD_SOC_INVALID_ABOVE ? UNKNOWN : socByte / (double) Protocol.YD_SOC_DIV;
        s.odo = odo / 10.0;
        // 官方把 FFFF 读作「没带」；这台车的帧里单次里程一直有值，FFFF 时按 0 处理，不当有效数据
        s.trip = trip == 0xFFFF ? 0 : trip / 10.0;
        s.range = range == 0xFFFF ? UNKNOWN : range / 10.0;
        s.speed = speed == 0xFFFF ? UNKNOWN : speed / 10.0;
        // 数值明显不合理说明字段位置或帧的理解不对，不当有效数据。
        // 总里程是主数据，必须有；电量可以没有。
        s.valid = odo > 0 && odo < 100_000_000L && trip < 100_000_000L
                && (!s.socKnown() || s.soc <= 100);
        return true;
    }

    /** 从 off 起读 len 个字节的无符号小端整数。帧太短时返回 -1。 */
    private static long uintLE(byte[] d, int off, int len) {
        if (off < 0 || d.length < off + len) return -1;
        long v = 0;
        for (int i = len - 1; i >= 0; i--) v = v << 8 | (d[off + i] & 0xFF);
        return v;
    }

    // ==================== 07 帧（旧格式，按调试页填的偏移读） ====================

    /** 是否为车况回包：帧头 0x07，且指令字节为 0x8D（OFF_CMD = -1 时跳过指令校验） */
    public static boolean isStatusFrame(byte[] d) {
        if (d == null || d.length < 4) return false;
        if ((d[0] & 0xFF) != Protocol.FRAME_HEAD) return false;
        int oc = Protocol.OFF_CMD;
        if (oc < 0) return true;
        return oc < d.length && (d[oc] & 0xFF) == Protocol.CMD_STATUS_RESP;
    }

    /**
     * 解析车况回包。认不出来或解析不出可信数据时返回 null，调用方保留旧值。
     */
    public static Snap parse(byte[] d) {
        if (d == null || d.length < 4) return null;
        Snap s = new Snap();
        JSONObject j = new JSONObject();
        try {
            if (isYdFrame(d)) {
                if (!Protocol.YD_DECODE_ENABLED) return null;   // 交给上层按原始数据返回
                if (!decodeYd(d, s)) return null;
                j.put("frame", "yd");
                j.put("checksum", true);
                j.put("odo", s.odo);
                j.put("trip", s.trip);
                if (s.socKnown()) j.put("soc", s.soc);
                if (s.rangeKnown()) j.put("range", s.range);
                if (s.speedKnown()) j.put("speed", s.speed);
                j.put("len", d.length);
            } else if (isStatusFrame(d)) {
                parseLegacy(d, s, j);
            } else {
                return null;
            }
        } catch (Exception ignored) {
            return null;
        }
        s.time = System.currentTimeMillis();
        s.raw = hex(d);
        s.json = j.toString();
        return s.valid ? s : null;
    }

    /** 07 帧：按 Protocol 里可配置的偏移读。取一次本地副本，避免解析中途参数被调试页改掉。 */
    private static void parseLegacy(byte[] d, Snap s, JSONObject j) throws Exception {
        final int offOdo = Protocol.OFF_ODO, offSoc = Protocol.OFF_SOC,
                offRng = Protocol.OFF_RANGE, offTrip = Protocol.OFF_TRIP,
                offSpd = Protocol.OFF_SPEED;
        final double scale = Protocol.SCALE > 0 ? Protocol.SCALE : 10;
        final boolean be = Protocol.BIG_ENDIAN;

        if (offOdo >= 0 && d.length > offOdo + 1) {
            s.odo = u16(d, offOdo, be) / scale;
            j.put("odo", s.odo);
        }
        if (offSoc >= 0 && d.length > offSoc) {
            s.soc = d[offSoc] & 0xFF;
            j.put("soc", s.soc);
        }
        if (offRng >= 0 && d.length > offRng + 1) {
            s.range = u16(d, offRng, be) / scale;
            j.put("range", s.range);
        }
        if (offTrip >= 0 && d.length > offTrip + 1) {
            s.trip = u16(d, offTrip, be) / scale;
            j.put("trip", s.trip);
        }
        if (offSpd >= 0 && d.length > offSpd + 1) {
            s.speed = u16(d, offSpd, be) / scale;
            j.put("speed", s.speed);
        }
        j.put("frame", "07");
        j.put("len", d.length);
        s.valid = s.odo > 0 && (!s.socKnown() || s.soc <= 100);
    }

    /** 解析不出字段时的原始快照：valid=false，只带原始 hex，供落库和调试页展示 */
    public static Snap raw(int receivedBytes, String hexJoined, int packets) {
        Snap s = new Snap();
        s.time = System.currentTimeMillis();
        s.raw = hexJoined;
        s.valid = false;
        JSONObject j = new JSONObject();
        try {
            j.put("len", receivedBytes);
            j.put("packets", packets);
            j.put("parsed", false);
        } catch (Exception ignored) {
        }
        s.json = j.toString();
        return s;
    }

    private static int u16(byte[] d, int off, boolean bigEndian) {
        int a = d[off] & 0xFF, b = d[off + 1] & 0xFF;
        return bigEndian ? (a << 8) | b : (b << 8) | a;
    }
}
