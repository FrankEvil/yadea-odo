package com.yadea.odo.core;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * 雅迪 BLE 协议参数。
 *
 * 所有会因车机固件变化的值都在这里，并且支持运行时从调试页修改，
 * 联调时不用改代码重新编译。
 *
 * 可配置字段会在 BLE 回调线程读、UI 线程写，统一用 volatile 保证可见性。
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

    // ==================== 新协议帧（YD 帧，2026-12-11 真车实测） ====================
    // 帧头是 ASCII 的 "YD"，和上面那套 07 01 xx 的旧帧不是一回事。
    // 字段位置来自真车回包、官方 App 的显示和仪表读数的对照，证据见 docs/analysis/official_app_session_20261213.md。
    // 以后对出更多字段：在这里加一个常量，再到 TtpParser.decodeYd 里读出来。
    /** 帧头两个字节 */
    public static final int YD_HEAD0 = 0x59, YD_HEAD1 = 0x44;
    public static final int YD_STATUS_TYPE = 0x2A;
    /** 校验：从第 2 字节起连续 172 字节求和，取低 8 位，放在下标 174 */
    public static final int YD_CHECK_START = 2, YD_CHECK_LEN = 172, YD_CHECK_POS = 174;
    /** 帧尾两个字节，ASCII 的 "KJ" */
    public static final int YD_TAIL0 = 0x4B, YD_TAIL1 = 0x4A;
    /**
     * 电量：下标 87 的字节乘 0.5，单位 %。字节大于 200（含 FF）表示这一帧没带电量。
     * 证据：2026-12-13 仪表和官方 App 都显示 62%，数据包里是 7C（124×0.5=62）。
     * 2026-12-14 从官方 App 反编译出的解析代码证实：判无效的阈值是 >200，×0.5。
     */
    public static final int YD_OFF_SOC = 87, YD_SOC_INVALID_ABOVE = 200, YD_SOC_DIV = 2;
    /**
     * 总里程：下标 69 起 4 字节小端，单位 0.1 km。
     * 证据：官方 App「电量与累计里程变化图」的横轴到 2,880 km，同一时刻数据包里是 28797。
     */
    public static final int YD_OFF_ODO = 69, YD_LEN_ODO = 4;
    /**
     * 单次里程：下标 73 起 2 字节小端，单位 0.1 km；值 FFFF 表示这一帧没带。
     * 证据：2026-12-11 两次会话之间总里程涨了 0.7 km，这个数也从 0 变成 7；之后它自己归过零。
     * 2026-12-14 反编译证实是 2 字节：下标 75-76 是车速，之前按 4 字节读会把车速混进里程。
     */
    public static final int YD_OFF_TRIP = 73, YD_LEN_TRIP = 2;
    /**
     * 剩余续航：下标 67 起 2 字节小端，单位 0.1 km；值 FFFF 表示这一帧没带。
     * 车速：下标 75 起 2 字节小端，单位 0.1 km/h；值 FFFF 表示这一帧没带。
     * 2026-12-14 反编译证实，官方解析和这两个位置完全一致。
     */
    public static final int YD_OFF_RANGE = 67, YD_LEN_RANGE = 2;
    public static final int YD_OFF_SPEED = 75, YD_LEN_SPEED = 2;
    /**
     * 以下位置 2026-12-14 从官方 App 反编译确认，App 暂未用，先记在这里：
     * 总电压 80-81（2 字节小端 ×0.1 V，FFFF 没带）、总电流 82-83（×0.1 再减 1000，单位 A，
     * 有符号：可表示负值）、电机温度 11（单字节减 40，单位 ℃）、电池温度 155-156（×0.1 减 100，单位 ℃）。
     */
    /** 这一帧的长度：要能读到帧尾 */
    public static final int YD_LEN = 177;
    /**
     * 是否按上面的位置解析 YD 帧。
     * 位置和读法见 docs/analysis/official_app_session_20261213.md。
     */
    public static boolean YD_DECODE_ENABLED = true;

    // ==================== 新协议的指令（3E 帧） ====================
    /** 3E 指令帧的数据部分固定是 30 字节，前 4 字节固定是 01 00 01 01，没用到的位置填 FF */
    private static final int YD_CMD_LEN = 30, YD_CMD_TYPE = 0x3E;

    /**
     * 新协议的车况查询。官方 App 发的就是这一条，2026-12-13 从系统蓝牙日志里原样抓到，
     * 用无应答写发往服务 B 的写入特征。帧的格式说明见 docs/analysis/command_format_decoded.md。
     */
    public static byte[] ydStatusQuery() {
        return yd3E(new byte[]{(byte) 0xC8, (byte) 0xFF, (byte) 0xFF, 0x0D});
    }

    /**
     * 拼一条 3E 指令帧：59 44 | 3E | 长度 30 | 01 00 01 01 | 参数 | FF 补满 30 字节 | 校验 | 4B 4A。
     * 校验是下标 2 到帧尾前一字节求和，取低 8 位。参数超过 26 字节时只取前 26 字节。
     */
    static byte[] yd3E(byte[] params) {
        byte[] f = new byte[4 + YD_CMD_LEN + 3];
        f[0] = (byte) YD_HEAD0;
        f[1] = (byte) YD_HEAD1;
        f[2] = (byte) YD_CMD_TYPE;
        f[3] = (byte) YD_CMD_LEN;
        java.util.Arrays.fill(f, 4, 4 + YD_CMD_LEN, (byte) 0xFF);
        f[4] = 0x01;
        f[5] = 0x00;
        f[6] = 0x01;
        f[7] = 0x01;
        for (int i = 0; i < params.length && 8 + i < 4 + YD_CMD_LEN; i++) f[8 + i] = params[i];
        int sum = 0;
        for (int i = 2; i < f.length - 3; i++) sum += f[i] & 0xFF;
        f[f.length - 3] = (byte) sum;
        f[f.length - 2] = (byte) YD_TAIL0;
        f[f.length - 1] = (byte) YD_TAIL1;
        return f;
    }

    // ==================== 可配置参数 ====================
    public static volatile String SERVICE_UUID = null;
    public static volatile String WRITE_UUID = null;
    public static volatile String NOTIFY_UUID = null;

    /** 回包中指令字节的下标，用来区分车况包和其他指令回执；-1 表示不校验 */
    public static volatile int OFF_CMD = 2;

    public static volatile int OFF_ODO = -1;
    public static volatile int OFF_SOC = -1;
    public static volatile int OFF_RANGE = -1;
    public static volatile int OFF_TRIP = -1;
    public static volatile int OFF_SPEED = -1;

    /** 原始值除以该数得到 km */
    public static volatile int SCALE = 10;

    /** 是否为大端（默认 true） */
    public static volatile boolean BIG_ENDIAN = true;

    // ==================== 持久化 ====================

    public static void load(Context c) {
        SharedPreferences p = c.getApplicationContext().getSharedPreferences(SP, Context.MODE_PRIVATE);
        SERVICE_UUID = emptyToNull(p.getString("svc", null));
        WRITE_UUID = emptyToNull(p.getString("wr", null));
        NOTIFY_UUID = emptyToNull(p.getString("nt", null));
        OFF_CMD = p.getInt("o_cmd", 2);
        OFF_ODO = p.getInt("o_odo", -1);
        OFF_SOC = p.getInt("o_soc", -1);
        OFF_RANGE = p.getInt("o_rng", -1);
        OFF_TRIP = p.getInt("o_trip", -1);
        OFF_SPEED = p.getInt("o_spd", -1);
        int sc = p.getInt("scale", 10);
        SCALE = sc > 0 ? sc : 10;
        BIG_ENDIAN = p.getBoolean("be", true);
    }

    public static void save(Context c, String svc, String wr, String nt, int cmdOff,
                            int odo, int soc, int rng, int trip, int spd,
                            int scale, boolean be) {
        c.getApplicationContext().getSharedPreferences(SP, Context.MODE_PRIVATE).edit()
                .putString("svc", svc).putString("wr", wr).putString("nt", nt)
                .putInt("o_cmd", cmdOff)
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
