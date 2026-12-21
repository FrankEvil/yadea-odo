package com.yadea.odo.core;

import java.util.ArrayList;
import java.util.List;

/**
 * 官方配置指令帧构造器（对齐 BleScooterControlCommands + CrcUtils 反编译实现）。
 *
 * 帧格式：{90, 命令组, startSite, endSite, 字节数, 值...}
 * 构造：每个值转两位 hex 拼接 → CRC16-XMODEM 追加 2 字节 →（可选）每字节 ^ (10 + 下标)。
 *
 * 与现有 3E 帧的关系：3E 帧（59 44 3E ...）是本项目从抓包逆出的控制帧，
 * 这批 5A 帧是官方 SDK 里的配置帧，两者都发往服务 B（e7810bd2 的写入特征）。
 */
public final class ConfigFrames {

    private ConfigFrames() {}

    /** 一条配置指令的定义 */
    public static final class Def {
        public final String key;
        public final String label;
        public final int[] values;

        Def(String key, String label, int[] values) {
            this.key = key;
            this.label = label;
            this.values = values;
        }
    }

    private static Def def(String key, String label, int... values) {
        return new Def(key, label, values);
    }

    /** 官方指令表（键名与 BleScooterControlCommands 一致） */
    public static final List<Def> ALL = new ArrayList<>();

    static {
        add("TCS 开",             90, 33, 6, 6, 2, 0, 255);
        add("TCS 关",             90, 33, 6, 6, 2, 1, 255);
        add("能量回收 弱",        90, 33, 26, 26, 1, 1);
        add("能量回收 中",        90, 33, 26, 26, 1, 2);
        add("能量回收 强",        90, 33, 26, 26, 1, 3);
        add("巡航 开",            90, 35, 2, 2, 2, 4, 4);
        add("巡航 关",            90, 35, 2, 2, 2, 0, 4);
        add("大灯 开",            90, 35, 4, 4, 2, 32, 32);
        add("大灯 关",            90, 35, 4, 4, 2, 0, 32);
        add("档位 1",             90, 35, 5, 5, 2, 33, 1);
        add("档位 2",             90, 35, 5, 5, 2, 34, 1);
        add("档位 3",             90, 35, 5, 5, 2, 35, 1);
        add("单位 公里",          90, 35, 2, 2, 2, 0, 127);
        add("单位 英里",          90, 35, 2, 2, 2, 127, 127);
        add("锁车(5A)",           90, 35, 2, 2, 2, 1, 1);
        add("解锁(5A)",           90, 35, 2, 2, 2, 0, 1);
        add("蓝牙连车",           90, 35, 2, 2, 2, 64, 64);
    }

    private static void add(String label, int... values) {
        ALL.add(new Def(String.valueOf(ALL.size()), label, values));
    }

    /** CRC16-XMODEM（poly 0x1021，init 0）。标准向量 "123456789" -> 0x31C3。 */
    public static int crc16(byte[] data) {
        int crc = 0;
        for (byte b : data) {
            for (int k = 0; k < 8; k++) {
                boolean in = ((b >> (7 - k)) & 1) == 1;
                boolean top = ((crc >> 15) & 1) == 1;
                crc <<= 1;
                if (in ^ top) crc ^= 4129;
            }
        }
        return crc & 0xFFFF;
    }

    /** 按官方 CrcUtils 构造帧；encrypt=true 走 dencry（每字节 ^ (10+i)） */
    public static byte[] build(int[] values, boolean encrypt) {
        // 1) 每个值转两位 hex（官方 Integer.toHexString 不足两位补 0）
        StringBuilder sb = new StringBuilder();
        for (int v : values) sb.append(String.format(java.util.Locale.US, "%02x", v & 0xFF));
        byte[] body = hexToBytes(sb.toString());
        // 2) CRC16 追加 2 字节
        int crc = crc16(body);
        byte[] withCrc = new byte[body.length + 2];
        System.arraycopy(body, 0, withCrc, 0, body.length);
        withCrc[body.length] = (byte) (crc >> 8);
        withCrc[body.length + 1] = (byte) crc;
        // 3) 可选混淆
        if (!encrypt) return withCrc;
        byte[] enc = new byte[withCrc.length];
        for (int i = 0; i < withCrc.length; i++) enc[i] = (byte) ((withCrc[i] ^ (10 + i)) & 0xFF);
        return enc;
    }

    private static byte[] hexToBytes(String hex) {
        int n = hex.length() / 2;
        byte[] out = new byte[n];
        for (int i = 0; i < n; i++) {
            out[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
        }
        return out;
    }

    public static String hex(byte[] data) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < data.length; i++) {
            if (i > 0) sb.append(' ');
            sb.append(String.format(java.util.Locale.US, "%02X", data[i] & 0xFF));
        }
        return sb.toString();
    }
}