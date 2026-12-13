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

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(SP, Context.MODE_PRIVATE);
    }

    private static String key(int uuid) {
        return String.format(Locale.US, "%04X", uuid);
    }

    /** 某一项的值；没读到过返回空串 */
    public static String get(Context c, int uuid) {
        return sp(c).getString(key(uuid), "");
    }

    public static void put(Context c, int uuid, String value) {
        sp(c).edit().putString(key(uuid), value).apply();
    }

    /** 读到过几项 */
    public static int count(Context c) {
        int n = 0;
        for (String k : sp(c).getAll().keySet()) if (!"time".equals(k)) n++;
        return n;
    }

    public static boolean hasData(Context c) { return count(c) > 0; }

    /** 上次读的时间；从没读过返回 0 */
    public static long time(Context c) { return sp(c).getLong("time", 0L); }

    public static void markRead(Context c) { sp(c).edit().putLong("time", System.currentTimeMillis()).apply(); }

    /** 从没读过，或者上次读已经超过一个月 */
    public static boolean shouldRead(Context c) {
        long t = time(c);
        return t <= 0 || System.currentTimeMillis() - t > MAX_AGE_MS;
    }

    public static void clear(Context c) { sp(c).edit().clear().commit(); }
}
