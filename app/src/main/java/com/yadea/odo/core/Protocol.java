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
     * 车速：下标 75 起 2 字节小端，值 FFFF 表示这一帧没带，单位依版本确定。
     */
    public static final int YD_OFF_RANGE = 67, YD_LEN_RANGE = 2;
    public static final int YD_OFF_SPEED = 75, YD_LEN_SPEED = 2;

    /** 本车协议和软件版本的组合。12 月 14 日仪表 25 km/h，回包原值 25。
     * 其他版本没有行驶实测，保留 SDK 的十分之一换算。仅在完整帧校验后调用。 */
    static boolean wholeKmh(byte[] frame) { return matchesA209Version(frame); }

    static boolean matchesA209Version(byte[] frame) {
        return frame[4] == 0x1A && frame[5] == 0x02 && frame[6] == 0x09 && frame[7] == 0x01;
    }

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

    // ==================== 官方已证实的雅迪双服务 UUID ====================
    /** 服务 A：握手鉴权通道（读 14 字节挑战、写本地握手响应、收 5A 96 00 应答） */
    public static final String SVC_AUTH        = "e7810b92-73ae-499d-8c15-faa9aef0c3f2";
    public static final String CHR_AUTH_RW     = "bef8e7e0-9c21-4c9e-b632-bd58c1009f9f";
    public static final String CHR_AUTH_NOTIFY = "bef8e7e1-9c21-4c9e-b632-bd58c1009f9f";
    /** 服务 B：新协议（协议版 1）车况推送与 3E 车控通道 */
    public static final String SVC_DATA        = "e7810bd2-73ae-499d-8c15-faa9aef0c3f2";
    public static final String CHR_DATA_WRITE  = "bef8e821-9c21-4c9e-b632-bd58c1009f9f";
    public static final String CHR_DATA_NOTIFY = "bef8e820-9c21-4c9e-b632-bd58c1009f9f";

    // ==================== 新协议的指令（3E 帧） ====================
    /** 3E 指令帧的数据部分固定是 30 字节，前 4 字节固定是 01 00 01 01，没用到的位置填 FF */
    private static final int YD_CMD_LEN = 30, YD_CMD_TYPE = 0x3E;
    /** 账号权限与 App 类型字节：bit7..6=11, bit5..3=001(主账号), bit2..0=000(App) => 0xC8 */
    private static final byte YD_OWNER_FLAG = (byte) 0xC8;

    /**
     * 新协议的车况查询（commandType=52）。官方 App 连车握手后发送此帧，
     * 用无应答写发往服务 B 的写入特征（BEF8E821）。
     */
    public static byte[] ydStatusQuery() {
        return yd3E(new byte[]{YD_OWNER_FLAG, (byte) 0xFF, (byte) 0xFF, 0x0D});
    }

    /** 新协议控制帧（由官方 SDK generateBleCommand(cmdType, -1, 1) 与真车抓包双重证实） */
    public static byte[] ydPowerOn()  { return yd3E(new byte[]{YD_OWNER_FLAG, (byte) 0xFF, (byte) 0xFF, 0x02}); }
    public static byte[] ydPowerOff() { return yd3E(new byte[]{YD_OWNER_FLAG, (byte) 0xFF, (byte) 0xFF, 0x03}); }
    public static byte[] ydLock()     { return yd3E(new byte[]{YD_OWNER_FLAG, (byte) 0xFF, (byte) 0xFF, 0x00}); }
    public static byte[] ydUnlock()   { return yd3E(new byte[]{YD_OWNER_FLAG, (byte) 0xFF, (byte) 0xFF, 0x01}); }
    public static byte[] ydFind()     { return yd3E(new byte[]{YD_OWNER_FLAG, (byte) 0xFF, (byte) 0xFD}); }
    public static byte[] ydDetect()   { return yd3E(new byte[]{YD_OWNER_FLAG, (byte) 0xFF, (byte) 0xFF, 0x04}); }
    public static byte[] ydCushion()  { return yd3E(new byte[]{YD_OWNER_FLAG, (byte) 0xFF, (byte) 0xFF, 0x07}); }

    /** 仅限官方车辆音量页的低、中、高三档。其他配置保持未指定。 */
    static byte[] vehicleVolume(int level) {
        if (level < 0 || level > 2) throw new IllegalArgumentException("音量档位无效");
        return singleParam3E(YD_CMD_LEN, 14, 0xC7 | (level << 3));
    }

    /** A209 / Z110109 自动大灯功能。只设置自动模式，保留其他字段的未设置值。 */
    static byte[] autoLight(boolean enabled) {
        return singleParam3E(YD_CMD_LEN, 15, enabled ? 0xF7 : 0xF3);
    }

    /** TCS 车身稳定（官方 case 157）：0 为开启(0xF8)，1 为关闭(0xF9)，独立单参数帧。 */
    static byte[] tcs(boolean enabled) {
        return singleParam3E(41, 36, enabled ? 0xF8 : 0xF9);
    }

    /** 后装报警音开关（官方 case 98/99）：不影响设防锁电机动作。 */
    static byte[] alarmSound(boolean enabled) {
        return singleParam3E(YD_CMD_LEN, 9, enabled ? 0x7F : 0x3F);
    }

    /** 关机设防模式（官方 case 141/142）：0 关机不设防(0x3F)，1 关机自动设防(0x7F)。 */
    static byte[] guardMode(int mode) {
        if (mode != 0 && mode != 1) throw new IllegalArgumentException("设防模式无效");
        return singleParam3E(YD_CMD_LEN, 18, mode == 1 ? 0x7F : 0x3F);
    }

    /** 节能长续航（官方 case 221，sl.c(11, val, 2, 3)）：enabled=true 发 0(0xF3)，false 切性能模式发 1(0xF7)。 */
    static byte[] longEndurance(boolean enabled) {
        return singleParam3E(31, 7, enabled ? 0xF3 : 0xF7);
    }

    /** 助力推行开关（官方 case 168/169）。 */
    static byte[] walkAssist(boolean enabled) {
        return singleParam3E(42, 37, enabled ? 0xFD : 0xFC);
    }

    /** 陡坡缓降开关（官方 case 174/175）。 */
    static byte[] steepSlope(boolean enabled) {
        return singleParam3E(42, 37, enabled ? 0x7F : 0x3F);
    }

    /** 坡道驻停开关（官方 case 176/177）。 */
    static byte[] rampHold(boolean enabled) {
        return singleParam3E(42, 37, enabled ? 0xDF : 0xCF);
    }

    private static byte[] singleParam3E(int cmdLength, int paramIndex, int byteValue) {
        byte[] params = new byte[paramIndex + 1];
        java.util.Arrays.fill(params, (byte) 0xFF);
        params[0] = YD_OWNER_FLAG;
        params[paramIndex] = (byte) byteValue;
        return yd3E(params, cmdLength);
    }

    /**
     * 把经典 3 字节控制指令转换为新协议 37 字节 3E 帧；已是 3E 帧则直接返回；未知指令返回 null。
     */
    public static byte[] toYd3E(byte[] cmd) {
        if (cmd == null) return null;
        if (cmd.length >= 4 && (cmd[0] & 0xFF) == YD_HEAD0 && (cmd[1] & 0xFF) == YD_HEAD1
                && (cmd[2] & 0xFF) == YD_CMD_TYPE) return cmd;
        if (java.util.Arrays.equals(cmd, CMD_STATUS))    return ydStatusQuery();
        if (java.util.Arrays.equals(cmd, CMD_POWER_ON))  return ydPowerOn();
        if (java.util.Arrays.equals(cmd, CMD_POWER_OFF)) return ydPowerOff();
        if (java.util.Arrays.equals(cmd, CMD_LOCK))      return ydLock();
        if (java.util.Arrays.equals(cmd, CMD_UNLOCK))    return ydUnlock();
        if (java.util.Arrays.equals(cmd, CMD_FIND))      return ydFind();
        if (java.util.Arrays.equals(cmd, CMD_CUSHION))   return ydCushion();
        return null;
    }

    // ==================== 本地 BLE 握手（服务 A，无需账号与云端） ====================

    /**
     * 从服务 A 读出的 14 字节挑战里判断协议版本：true = 新协议（版 1，走服务 B 3E/2A 帧）。
     * 对齐官方 uk.P() / uk.n0() 判定逻辑。
     */
    public static boolean isYadeaProtocolV1(byte[] randKey) {
        if (randKey == null || randKey.length < 11) return false;
        int b9 = randKey[9] & 0xFF, b10 = randKey[10] & 0xFF;
        if (randKey.length >= 14 && b9 == 65 && b10 == 5) return false;
        return b9 < 255 && b10 < 255;
    }

    /**
     * 判断车机是否强制要求云端 Token 鉴权（Auth V2）。
     * 本车 randKey[13]=0x07，bit3=0，返回 false，可纯本地离线握手。
     */
    public static boolean requiresTokenAuth(byte[] randKey) {
        return randKey != null && randKey.length >= 14
                && (randKey[13] & 0x08) == 0x08
                && ((randKey[13] >> 4) & 0x03) == 1;
    }

    /** 使用当前系统本地时间构造握手响应包（发往服务 A 写特征 BEF8E7E0）。 */
    public static byte[] buildHandshake(String mac, byte[] randKey) {
        java.util.Calendar cal = java.util.Calendar.getInstance();
        return buildHandshake(mac, randKey,
                cal.get(java.util.Calendar.HOUR_OF_DAY),
                cal.get(java.util.Calendar.MINUTE),
                cal.get(java.util.Calendar.SECOND));
    }

    /**
     * 纯本地握手计算（严格对齐官方 uk.Z0 / U / V，已用 2026-12-13 真车抓包逐字节验证）：
     * - 前 3 字节：seed = randKey[0..2] | (时<<16 | 分<<8 | 秒)
     * - 第 3..5 字节：MAC 前 3 字节 ^ seed
     * - 第 6..8 字节：MAC 后 3 字节 ^ seed
     * - 协议版 1 且 randKey[13] bit0=1 时拼 7 字节尾（共 16 字节）：41 07 01 10 00 10 47
     * - 协议版 1 且 bit0=0 时拼 5 字节尾（共 14 字节）：41 05 01 10 55
     * - 老协议只发前 9 字节
     */
    public static byte[] buildHandshake(String mac, byte[] randKey, int hour, int minute, int second) {
        if (mac == null || randKey == null || randKey.length < 3) return null;
        StringBuilder hex = new StringBuilder(12);
        for (int i = 0; i < mac.length(); i++) {
            char ch = mac.charAt(i);
            if ((ch >= '0' && ch <= '9') || (ch >= 'a' && ch <= 'f') || (ch >= 'A' && ch <= 'F')) {
                hex.append(ch);
            }
        }
        if (hex.length() != 12) return null;
        int macHi, macLo;
        try {
            macHi = Integer.parseInt(hex.substring(0, 6), 16);
            macLo = Integer.parseInt(hex.substring(6, 12), 16);
        } catch (NumberFormatException e) {
            return null;
        }
        int r = ((randKey[0] & 0xFF) << 16) | ((randKey[1] & 0xFF) << 8) | (randKey[2] & 0xFF);
        int t = ((hour & 0xFF) << 16) | ((minute & 0xFF) << 8) | (second & 0xFF);
        int seed = r | t;
        int xHi = macHi ^ seed;
        int xLo = macLo ^ seed;

        boolean v1 = isYadeaProtocolV1(randKey);
        boolean ext = v1 && randKey.length >= 14 && (randKey[13] & 0x01) == 0x01;
        byte[] out = new byte[!v1 ? 9 : ext ? 16 : 14];
        out[0] = (byte) ((seed >> 16) & 0xFF);
        out[1] = (byte) ((seed >> 8) & 0xFF);
        out[2] = (byte) (seed & 0xFF);
        out[3] = (byte) ((xHi >> 16) & 0xFF);
        out[4] = (byte) ((xHi >> 8) & 0xFF);
        out[5] = (byte) (xHi & 0xFF);
        out[6] = (byte) ((xLo >> 16) & 0xFF);
        out[7] = (byte) ((xLo >> 8) & 0xFF);
        out[8] = (byte) (xLo & 0xFF);
        if (v1) {
            int role = 0x10; // 主账号权限（官方默认 this.i = "10"）
            out[9] = 0x41;
            if (ext) {
                int b13 = 0x00, b14 = 0x10;
                out[10] = 0x07;
                out[11] = 0x01;
                out[12] = (byte) role;
                out[13] = (byte) b13;
                out[14] = (byte) b14;
                out[15] = (byte) (71 ^ role ^ b13 ^ b14);
            } else {
                out[10] = 0x05;
                out[11] = 0x01;
                out[12] = (byte) role;
                out[13] = (byte) (69 ^ role);
            }
        }
        return out;
    }

    /** 服务 A 通知特征返回 5A 96 00 表示本地握手通过。 */
    public static boolean isHandshakeOk(byte[] notify) {
        return notify != null && notify.length >= 3
                && (notify[0] & 0xFF) == 0x5A
                && (notify[1] & 0xFF) == 0x96
                && (notify[2] & 0xFF) == 0x00;
    }

    /**
     * 拼一条 3E 指令帧：59 44 | 3E | 长度 30 | 01 00 01 01 | 参数 | FF 补满 30 字节 | 校验 | 4B 4A。
     * 校验是下标 2 到帧尾前一字节求和，取低 8 位。参数超过 26 字节时只取前 26 字节。
     */
    static byte[] yd3E(byte[] params) {
        return yd3E(params, YD_CMD_LEN);
    }

    /** A209 仪表只接收手机本地时分秒。扩展长度仅用于校时。 */
    static byte[] meterTime(java.util.Calendar local) {
        byte[] params = new byte[44];
        java.util.Arrays.fill(params, (byte) 0xFF);
        params[0] = YD_OWNER_FLAG;
        params[41] = (byte) local.get(java.util.Calendar.HOUR_OF_DAY);
        params[42] = (byte) local.get(java.util.Calendar.MINUTE);
        params[43] = (byte) local.get(java.util.Calendar.SECOND);
        return yd3E(params, 48);
    }

    private static byte[] yd3E(byte[] params, int length) {
        byte[] f = new byte[4 + length + 3];
        f[0] = (byte) YD_HEAD0;
        f[1] = (byte) YD_HEAD1;
        f[2] = (byte) YD_CMD_TYPE;
        f[3] = (byte) length;
        java.util.Arrays.fill(f, 4, 4 + length, (byte) 0xFF);
        f[4] = 0x01;
        f[5] = 0x00;
        f[6] = 0x01;
        f[7] = 0x01;
        for (int i = 0; i < params.length && 8 + i < 4 + length; i++) f[8 + i] = params[i];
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
