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

    public static final class Snap {
        public double odo;
        public double soc;
        public double range;
        public double trip;
        public double speed;
        public long time;
        public boolean valid;
        public String raw;
        public String json;
    }

    private TtpParser() {}

    public static String hex(byte[] d) {
        if (d == null) return "";
        StringBuilder sb = new StringBuilder();
        for (byte b : d) sb.append(String.format(Locale.US, "%02X ", b));
        return sb.toString().trim();
    }

    // ==================== YD 帧 ====================

    /** 帧头是不是 ASCII 的 "YD" */
    public static boolean isYdFrame(byte[] d) {
        return d != null && (d[0] & 0xFF) == Protocol.YD_HEAD0 && (d[1] & 0xFF) == Protocol.YD_HEAD1;
    }

    /** YD 帧的校验：第 2 字节起 172 字节求和的低 8 位，应等于下标 174 的字节。帧太短时返回 false。 */
    public static boolean ydChecksumOk(byte[] d) {
        if (d == null || d.length < Protocol.YD_CHECK_START + Protocol.YD_CHECK_LEN
                || d.length <= Protocol.YD_CHECK_POS) return false;
        int sum = 0;
        for (int i = 0; i < Protocol.YD_CHECK_LEN; i++) sum += d[Protocol.YD_CHECK_START + i] & 0xFF;
        return (sum & 0xFF) == (d[Protocol.YD_CHECK_POS] & 0xFF);
    }

    /**
     * 从 YD 帧里读出已知字段，写进 s。只做计算，不依赖 Android，可以在电脑上测。
     *
     * @return 帧头不对或帧太短时返回 false（s 不变）；否则返回 true，是否可信看 s.valid。
     */
    public static boolean decodeYd(byte[] d, Snap s) {
        if (!isYdFrame(d)) return false;
        if (d.length < Protocol.YD_LEN) return false;
        int soc = d[Protocol.YD_OFF_SOC] & 0xFF;
        int odo = (d[Protocol.YD_OFF_ODO] & 0xFF)
                | (d[Protocol.YD_OFF_ODO + 1] & 0xFF) << 8
                | (d[Protocol.YD_OFF_ODO + 2] & 0xFF) << 16;
        int range = d[Protocol.YD_OFF_RANGE] & 0xFF;
        s.soc = soc;
        s.odo = odo / 10.0;
        s.range = range;
        s.trip = 0;
        s.speed = 0;
        // 数值明显不合理说明字段位置或帧的理解不对，不当有效数据
        s.valid = soc <= 100 && odo > 0 && odo < 10_000_000 && range <= 255;
        return true;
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
                if (!Protocol.YD_DECODE_ENABLED) return null;   // 位置还没核实，交给上层按原始数据返回
                if (!decodeYd(d, s)) return null;
                j.put("frame", "yd");
                j.put("checksum", ydChecksumOk(d));
                j.put("odo", s.odo);
                j.put("soc", s.soc);
                j.put("range", s.range);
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
        s.valid = (s.odo > 0 || s.soc > 0 || s.range > 0) && s.soc <= 100;
    }

    /** 解析不出字段时的原始快照：valid=false，只带原始 hex，供落库和调试页展示 */
    public static Snap raw(byte[] all, String hexJoined, int packets) {
        Snap s = new Snap();
        s.time = System.currentTimeMillis();
        s.raw = hexJoined;
        s.valid = false;
        JSONObject j = new JSONObject();
        try {
            j.put("len", all == null ? 0 : all.length);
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
