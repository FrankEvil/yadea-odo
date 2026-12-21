package com.yadea.odo.data;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.Locale;

/**
 * 车的设备信息：型号、序列号、固件版本这些。来自车上标准的「设备信息」服务，读一次存起来。
 * 这些值很少变，所以读过后一个月内不再读，省得每次同步都多花时间。
 */
public final class DeviceInfo {

    private static final String SP = "yadea_device_info";
    private static final long MAX_AGE_MS = 30L * 24 * 3600 * 1000;

    private DeviceInfo() {}

    /**
     * 存的值是按第几版读法存的。改了读法就加一，并在 upgrade 里把旧值换成新读法的结果，
     * 这样不用重新连车，页面上显示的也是对的。
     */
    private static final int FORMAT = 2;

    private static SharedPreferences sp(Context c) {
        SharedPreferences p = c.getApplicationContext().getSharedPreferences(SP, Context.MODE_PRIVATE);
        upgrade(p);
        return p;
    }

    /**
     * 第 1 版把系统 ID 和法规认证两项一律显示成十六进制，可真车上这两项放的是文本
     * （2026-12-14 读到的是生产日期时间和一个版本号）。这里把当时存下的十六进制文本还原成字节，按新读法重存。
     */
    private static void upgrade(SharedPreferences p) {
        if (p.getInt("format", 0) >= FORMAT) return;
        SharedPreferences.Editor e = p.edit();
        for (int id : new int[]{com.yadea.odo.core.DeviceInfoCodec.SYSTEM_ID,
                com.yadea.odo.core.DeviceInfoCodec.REGULATORY}) {
            String v = p.getString(key(id), "");
            if (!v.isEmpty()) e.putString(key(id), com.yadea.odo.core.DeviceInfoCodec.format(id,
                    com.yadea.odo.core.TtpParser.unhex(v)));
        }
        e.putInt("format", FORMAT).apply();
    }

    /** App 启动时调一次：存过的值要是按旧读法存的，当场换成新读法的结果 */
    public static void upgradeStored(Context c) { sp(c); }

    private static String key(int uuid) {
        return String.format(Locale.US, "%04X", uuid);
    }

    /** 某一项的值；没读到过返回空串 */
    public static String get(Context c, int uuid) {
        return sp(c).getString(key(uuid), "");
    }

    public static void put(Context c, int uuid, String value) {
        sp(c).edit().putString(key(uuid), value)
                .putString("owner_" + key(uuid), OdoStore.mac(c)).apply();
    }

    /** 部分读取时不能把上辆车的固件版本套到新车型上。 */
    public static String forBoundVehicle(Context c, int uuid) {
        String mac = OdoStore.mac(c);
        return !mac.isEmpty() && mac.equalsIgnoreCase(sp(c).getString("owner_" + key(uuid), ""))
                ? get(c, uuid) : "";
    }

    /** 读到过几项。只数形如 2A26 的特征编号，不数「上次读取时间」「读法版本」这类内部项 */
    public static int count(Context c) {
        int n = 0;
        for (String k : sp(c).getAll().keySet()) if (k.matches("[0-9A-F]{4}")) n++;
        return n;
    }

    public static boolean hasData(Context c) { return count(c) > 0; }

    /** 上次读的时间；从没读过返回 0 */
    public static long time(Context c) { return sp(c).getLong("time", 0L); }

    public static void markRead(Context c) {
        sp(c).edit().putLong("time", System.currentTimeMillis()).putString("owner", OdoStore.mac(c)).apply();
    }

    /** 从没读过，或者上次读已经超过一个月 */
    public static boolean shouldRead(Context c) {
        long t = time(c);
        return !OdoStore.mac(c).equalsIgnoreCase(sp(c).getString("owner", ""))
                || t <= 0 || !hasData(c) || System.currentTimeMillis() - t > MAX_AGE_MS;
    }
}
