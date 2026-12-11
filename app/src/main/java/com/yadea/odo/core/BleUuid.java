package com.yadea.odo.core;

import java.util.Locale;
import java.util.UUID;

/**
 * 服务和特征的挑选规则。参数没配置时，BleClient 按这里的评分自动选。
 *
 * 不依赖任何 Android 类，可以直接在电脑上跑 tools/ble_uuid_test/run.sh 验证。
 * 依据是 2026-12-10 小米 14 的蓝牙 HCI 日志：
 *   - 车机广播的服务是 32 位 UUID E7810BD2-0000-1000-8000-00805F9B34FB（不同车后几位不同）
 *   - 车机同时还带 GAP、GATT、HID 等标准服务，这些都不能选
 */
public final class BleUuid {

    private static final String BASE_SUFFIX = "-0000-1000-8000-00805f9b34fb";

    /** 16 位短 UUID（小写 4 位十六进制），不是蓝牙基址 UUID 时返回 null */
    public static String short16(UUID u) {
        String s = u.toString().toLowerCase(Locale.US);
        return s.startsWith("0000") && s.endsWith(BASE_SUFFIX) ? s.substring(4, 8) : null;
    }

    /**
     * 自动选择只考虑评分不低于这个值的服务。
     * 评分更低的都是「不认识的厂商服务」，往里面写指令有风险（可能是固件升级通道），
     * 宁可让用户在调试页手动配置，也不自动往里写。
     */
    public static final int MIN_AUTO_PICK = 90;

    /** 服务评分；负数表示蓝牙标准服务或固件升级类服务，不参与选择 */
    public static int serviceScore(UUID u) {
        String full = u.toString().toLowerCase(Locale.US);
        // 固件升级通道，往里写可能让模块进入升级模式，一律排除。
        // 真车的服务表里确实有 TI OAD 服务（2026-12-11 实测）。
        if (full.startsWith("f000ffc0-0451-4000-b000")) return -1;   // TI OAD
        if (full.endsWith("-8e22-4541-9d4c-21edae82ed19")) return -1; // Nordic 私有 UUID 段（含 Secure DFU）
        if (full.startsWith("e781")) return 110;            // 雅迪车机数据服务
        if (full.startsWith("6e400001")) return 90;         // Nordic UART
        String id = short16(u);
        if (id == null) return 50;                          // 其它厂商自定义的 128 位服务
        if (id.equals("ffe0") || id.equals("fff0")) return 100;   // 常见串口透传
        int v = Integer.parseInt(id, 16);
        if (v >= 0x1800 && v <= 0x18FF) return -1;          // 蓝牙标准服务
        return 40;                                           // 不认识的厂商服务：低于自动选择的门槛
    }

    /** 特征属性位：能不能写（有应答写 0x08 或无应答写 0x04） */
    public static boolean canWrite(int props) { return (props & 0x0C) != 0; }

    /** 特征属性位：能不能通知或指示（通知 0x10 或指示 0x20） */
    public static boolean canNotify(int props) { return (props & 0x30) != 0; }

    /** 特征评分，分高的优先；返回负数表示这个特征不能用于该方向 */
    public static int charScore(UUID u, int props, boolean write) {
        if (write ? !canWrite(props) : !canNotify(props)) return -1;
        String id = short16(u);
        String full = u.toString().toLowerCase(Locale.US);
        int sc = 1;
        if (write) {
            if ("ffe1".equals(id) || "fff2".equals(id) || "ffe9".equals(id) || full.startsWith("6e400002")) sc += 10;
            if ((props & 0x08) != 0) sc += 1;               // 有应答写优先
        } else {
            if ("ffe1".equals(id) || "ffe4".equals(id) || "fff1".equals(id) || full.startsWith("6e400003")) sc += 10;
            if ((props & 0x10) != 0) sc += 1;               // 通知优先于指示
        }
        return sc;
    }

    private BleUuid() {}
}
