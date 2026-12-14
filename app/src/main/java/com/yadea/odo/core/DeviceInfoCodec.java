package com.yadea.odo.core;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * 蓝牙标准服务「设备信息」（0x180A）里各个特征的读法：把读到的字节变成人能看懂的文本。
 * 纯计算，不依赖 Android，可以在电脑上测。
 *
 * 这是蓝牙标准的通用服务，不需要知道雅迪的协议。2026-12-13 官方 App 连车时读了其中两个，
 * 值是 Z110109 和 11。
 */
public final class DeviceInfoCodec {

    public static final int MODEL = 0x2A24;          // 型号
    public static final int SERIAL = 0x2A25;         // 序列号
    public static final int FIRMWARE = 0x2A26;       // 固件版本
    public static final int HARDWARE = 0x2A27;       // 硬件版本
    public static final int SOFTWARE = 0x2A28;       // 软件版本
    public static final int MANUFACTURER = 0x2A29;   // 厂商
    public static final int SYSTEM_ID = 0x2A23;      // 系统 ID（8 字节）
    public static final int REGULATORY = 0x2A2A;     // 法规认证列表（每项 4 字节）
    public static final int PNP = 0x2A50;            // 即插即用 ID（7 字节）

    /** 读取的先后顺序：最常用的在前。某一项读不了不影响后面的 */
    public static final int[] ORDER = {MODEL, SERIAL, FIRMWARE, HARDWARE, SOFTWARE, MANUFACTURER,
            SYSTEM_ID, REGULATORY, PNP};

    private static final String BASE = "0000%04x-0000-1000-8000-00805f9b34fb";

    private DeviceInfoCodec() {}

    /** 这一项的中文名 */
    public static String name(int uuid) {
        switch (uuid) {
            case MODEL: return "型号";
            case SERIAL: return "序列号";
            case FIRMWARE: return "固件版本";
            case HARDWARE: return "硬件版本";
            case SOFTWARE: return "软件版本";
            case MANUFACTURER: return "厂商";
            case SYSTEM_ID: return "系统 ID";
            case REGULATORY: return "法规认证";
            case PNP: return "即插即用 ID";
            default: return "特征 " + String.format(Locale.US, "%04X", uuid);
        }
    }

    /** 这一项的完整特征 UUID */
    public static String uuid(int id) {
        return String.format(Locale.US, BASE, id);
    }

    /**
     * 把读到的字节变成文本。不是文本的值按十六进制显示；空值返回空串。
     */
    public static String format(int uuid, byte[] v) {
        if (v == null || v.length == 0) return "";
        // 系统 ID 和法规认证按规范是二进制，但真车上这两项放的其实是文本（生产日期时间、版本号），
        // 所以和其它项一样：是文本就显示文本，不是才显示十六进制
        if (uuid == PNP && v.length == 7) {
            // 按蓝牙规范：厂商标识和产品标识各 2 字节小端；版本的低字节在前，是主版本号
            return String.format(Locale.US, "厂商标识 %04X，产品标识 %04X，版本 %X.%X",
                    (v[2] & 0xFF) << 8 | (v[1] & 0xFF), (v[4] & 0xFF) << 8 | (v[3] & 0xFF),
                    v[5] & 0xFF, v[6] & 0xFF);
        }
        String s = text(v);
        return s.isEmpty() ? hex(v) : s;
    }

    /** 按 UTF-8 解出来，去掉末尾补的空字节和控制字符。不是可读文本时返回空串。 */
    static String text(byte[] v) {
        String s = new String(v, StandardCharsets.UTF_8);
        if (s.indexOf('�') >= 0) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == 0) break;                        // 结尾补的空字节
            if (c >= 0x20 && c != 0x7F) sb.append(c);  // 去掉换行、退格这类控制字符
        }
        return sb.toString().trim();
    }

    private static String hex(byte[] v) {
        StringBuilder sb = new StringBuilder();
        for (byte b : v) sb.append(String.format(Locale.US, "%02X ", b));
        return sb.toString().trim();
    }
}
