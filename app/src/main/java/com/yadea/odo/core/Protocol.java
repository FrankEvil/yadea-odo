package com.yadea.odo.core;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * 雅迪 BLE 协议参数。
 *
 * 所有会因车机固件变化的值都在这里，并且支持运行时从调试页修改，
 * 联调时不用改代码重新编译。
 */
public final class Protocol {

    private static final String SP = "yadea_proto";

    // ==================== 指令（已实测，固定） ====================
    public static final byte[] CMD_LOCK      = {0x07, 0x01, 0x01};
    public static final byte[] CMD_UNLOCK    = {0x07, 0x01, 0x02};
    public static final byte[] CMD_FIND      = {0x07, 0x01, 0x03};
    public static final byte[] CMD_POWER_ON  = {0x07, 0x01, 0x04};
    public static final byte[] CMD_CUSHION   = {0x07, 0x01, 0x09};
    public static final byte[] CMD_ODO_RESET = {0x07, 0x01, 0x0A};
    public static final byte[] CMD_STATUS    = {0x07, 0x01, 0x0D};
    public static final byte[] CMD_POWER_OFF = {0x07, 0x01, 0x0E};

    public static byte[] cmd(int code) {
        return new byte[]{0x07, 0x01, (byte) code};
    }

    // ==================== 帧结构 ====================
    public static final int FRAME_HEAD = 0x07;
    public static final int CMD_STATUS_RESP = 0x8D;

    // ==================== 可配置参数 ====================
    public static String SERVICE_UUID = null;
    public static String WRITE_UUID = null;
    public static String NOTIFY_UUID = null;

    public static int OFF_ODO = -1;
    public static int OFF_SOC = -1;
    public static int OFF_RANGE = -1;
    public static int OFF_TRIP = -1;
    public static int OFF_SPEED = -1;

    /** 原始值除以该数得到 km */
    public static int SCALE = 10;

    /** 是否为大端（默认 true） */
    public static boolean BIG_ENDIAN = true;

    // ==================== 持久化 ====================

    public static void load(Context c) {
        SharedPreferences p = c.getApplicationContext().getSharedPreferences(SP, Context.MODE_PRIVATE);
        SERVICE_UUID = emptyToNull(p.getString("svc", null));
        WRITE_UUID = emptyToNull(p.getString("wr", null));
        NOTIFY_UUID = emptyToNull(p.getString("nt", null));
        OFF_ODO = p.getInt("o_odo", -1);
        OFF_SOC = p.getInt("o_soc", -1);
        OFF_RANGE = p.getInt("o_rng", -1);
        OFF_TRIP = p.getInt("o_trip", -1);
        OFF_SPEED = p.getInt("o_spd", -1);
        SCALE = p.getInt("scale", 10);
        BIG_ENDIAN = p.getBoolean("be", true);
    }

    public static void save(Context c, String svc, String wr, String nt,
                            int odo, int soc, int rng, int trip, int spd,
                            int scale, boolean be) {
        c.getApplicationContext().getSharedPreferences(SP, Context.MODE_PRIVATE).edit()
                .putString("svc", svc).putString("wr", wr).putString("nt", nt)
                .putInt("o_odo", odo).putInt("o_soc", soc).putInt("o_rng", rng)
                .putInt("o_trip", trip).putInt("o_spd", spd)
                .putInt("scale", scale).putBoolean("be", be).apply();
        load(c);
    }

    private static String emptyToNull(String s) {
        return (s == null || s.trim().isEmpty()) ? null : s.trim();
    }

    // ==================== 状态判断 ====================

    public static boolean gattReady() {
        return SERVICE_UUID != null && WRITE_UUID != null && NOTIFY_UUID != null;
    }

    public static boolean parseReady() {
        return OFF_ODO >= 0;
    }

    /** 参数完整度描述，给调试页显示 */
    public static String status() {
        if (!gattReady() && !parseReady()) return "未配置（自动探测模式）";
        if (!parseReady()) return "GATT 已配，字段偏移未配";
        if (!gattReady()) return "字段已配，GATT 未配";
        return "全部就绪";
    }

    private Protocol() {}
}
