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

    /**
     * 解析车况回包。协议参数未填时返回 null，调用方保留旧值。
     */
    public static Snap parse(byte[] d) {
        if (d == null || d.length < 4) return null;
        if ((d[0] & 0xFF) != Protocol.FRAME_HEAD) return null;

        Snap s = new Snap();
        s.time = System.currentTimeMillis();
        s.raw = hex(d);

        JSONObject j = new JSONObject();
        try {
            if (Protocol.OFF_ODO >= 0 && d.length > Protocol.OFF_ODO + 1) {
                s.odo = u16(d, Protocol.OFF_ODO) / (double) Protocol.SCALE;
                j.put("odo", s.odo);
            }
            if (Protocol.OFF_SOC >= 0 && d.length > Protocol.OFF_SOC) {
                s.soc = d[Protocol.OFF_SOC] & 0xFF;
                j.put("soc", s.soc);
            }
            if (Protocol.OFF_RANGE >= 0 && d.length > Protocol.OFF_RANGE + 1) {
                s.range = u16(d, Protocol.OFF_RANGE) / (double) Protocol.SCALE;
                j.put("range", s.range);
            }
            if (Protocol.OFF_TRIP >= 0 && d.length > Protocol.OFF_TRIP + 1) {
                s.trip = u16(d, Protocol.OFF_TRIP) / (double) Protocol.SCALE;
                j.put("trip", s.trip);
            }
            if (Protocol.OFF_SPEED >= 0 && d.length > Protocol.OFF_SPEED + 1) {
                s.speed = u16(d, Protocol.OFF_SPEED) / (double) Protocol.SCALE;
                j.put("speed", s.speed);
            }
            j.put("len", d.length);
        } catch (Exception ignored) {
        }
        s.json = j.toString();
        s.valid = s.odo > 0 || s.soc > 0 || s.range > 0;
        return s.valid ? s : null;
    }

    private static int u16(byte[] d, int off) {
        return ((d[off] & 0xFF) << 8) | (d[off + 1] & 0xFF);
    }

    private static int u32(byte[] d, int off) {
        return ((d[off] & 0xFF) << 24) | ((d[off + 1] & 0xFF) << 16)
                | ((d[off + 2] & 0xFF) << 8) | (d[off + 3] & 0xFF);
    }
}
