package com.yadea.odo.core;

import org.json.JSONObject;

import java.util.Locale;

/**
 * 车况回包解析。
 *
 * 两级输出：
 *  1) 结构化快照（里程/电量/续航等常用项，落库提列）
 *  2) 原始 hex + 全量字段 JSON（落库备查，后续想用任何字段都能取）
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

    /** 是否为车况回包：帧头 0x07，且指令字节为 0x8D（OFF_CMD = -1 时跳过指令校验） */
    public static boolean isStatusFrame(byte[] d) {
        if (d == null || d.length < 4) return false;
        if ((d[0] & 0xFF) != Protocol.FRAME_HEAD) return false;
        int oc = Protocol.OFF_CMD;
        if (oc < 0) return true;
        return oc < d.length && (d[oc] & 0xFF) == Protocol.CMD_STATUS_RESP;
    }

    /**
     * 解析车况回包。非车况包或协议参数未填时返回 null，调用方保留旧值。
     */
    public static Snap parse(byte[] d) {
        if (!isStatusFrame(d)) return null;

        // 取一次本地副本，避免解析中途参数被调试页改掉
        final int offOdo = Protocol.OFF_ODO, offSoc = Protocol.OFF_SOC,
                offRng = Protocol.OFF_RANGE, offTrip = Protocol.OFF_TRIP,
                offSpd = Protocol.OFF_SPEED;
        final double scale = Protocol.SCALE > 0 ? Protocol.SCALE : 10;
        final boolean be = Protocol.BIG_ENDIAN;

        Snap s = new Snap();
        s.time = System.currentTimeMillis();
        s.raw = hex(d);

        JSONObject j = new JSONObject();
        try {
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
            j.put("len", d.length);
        } catch (Exception ignored) {
        }
        s.json = j.toString();
        // SOC 超过 100 说明偏移/帧结构不对，不当有效数据
        s.valid = (s.odo > 0 || s.soc > 0 || s.range > 0) && s.soc <= 100;
        return s.valid ? s : null;
    }

    private static int u16(byte[] d, int off, boolean bigEndian) {
        int a = d[off] & 0xFF, b = d[off + 1] & 0xFF;
        return bigEndian ? (a << 8) | b : (b << 8) | a;
    }
}
