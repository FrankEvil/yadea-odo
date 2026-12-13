package com.yadea.odo.data;

import android.content.Context;
import android.content.SharedPreferences;

/** 最新快照与本地设置，小部件直接读这里。 */
public final class OdoStore {

    private static final String PREF = "yadea_odo";

    public static final class Snap {
        public double odo;
        public double soc;
        public double range;
        public double trip;
        public double speed;
        public long time;
        public boolean valid;
    }

    private OdoStore() {}

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    public static void save(Context c, Snap s) {
        sp(c).edit()
                .putFloat("odo", (float) s.odo)
                .putFloat("soc", (float) s.soc)
                .putFloat("range", (float) s.range)
                .putFloat("trip", (float) s.trip)
                .putFloat("speed", (float) s.speed)
                .putLong("time", s.time)
                .putBoolean("valid", s.valid)
                .apply();
    }

    public static Snap read(Context c) {
        SharedPreferences p = sp(c);
        Snap s = new Snap();
        s.odo = p.getFloat("odo", 0f);
        s.soc = p.getFloat("soc", 0f);
        s.range = p.getFloat("range", 0f);
        s.trip = p.getFloat("trip", 0f);
        s.speed = p.getFloat("speed", 0f);
        s.time = p.getLong("time", 0L);
        s.valid = p.getBoolean("valid", false);
        return s;
    }

    // ---- 车辆绑定 ----
    public static String mac(Context c) { return sp(c).getString("mac", ""); }
    public static void setMac(Context c, String v) { sp(c).edit().putString("mac", v == null ? "" : v).apply(); }
    public static String name(Context c) { return sp(c).getString("name", "我的车"); }
    public static void setName(Context c, String v) { sp(c).edit().putString("name", v == null ? "我的车" : v).apply(); }

    // ---- 同步设置 ----
    public static boolean autoSync(Context c) { return sp(c).getBoolean("auto", true); }
    public static void setAutoSync(Context c, boolean v) { sp(c).edit().putBoolean("auto", v).apply(); }

    public static int intervalMin(Context c) { return sp(c).getInt("interval", 30); }
    public static void setIntervalMin(Context c, int v) { sp(c).edit().putInt("interval", v).apply(); }

    public static boolean backoff(Context c) { return sp(c).getBoolean("backoff", true); }
    public static void setBackoff(Context c, boolean v) { sp(c).edit().putBoolean("backoff", v).apply(); }

    public static boolean notify(Context c) { return sp(c).getBoolean("notify", true); }
    public static void setNotify(Context c, boolean v) { sp(c).edit().putBoolean("notify", v).apply(); }

    // ---- 失败计数 ----
    public static int failCount(Context c) { return sp(c).getInt("fail", 0); }
    public static void bumpFail(Context c) { sp(c).edit().putInt("fail", failCount(c) + 1).apply(); }
    public static void resetFail(Context c) { sp(c).edit().putInt("fail", 0).apply(); }

    // ---- 最近一次同步的结果（首页用它说明现在显示的数据是不是最新的）----
    public static long lastSyncTime(Context c) { return sp(c).getLong("last_sync", 0L); }
    public static boolean lastSyncOk(Context c) { return sp(c).getBoolean("last_ok", true); }
    public static void setLastSync(Context c, boolean ok) {
        sp(c).edit().putLong("last_sync", System.currentTimeMillis()).putBoolean("last_ok", ok).apply();
    }

    // ---- 状态文案 ----
    public static String state(Context c) { return sp(c).getString("state", "未连接"); }
    public static void setState(Context c, String v) { sp(c).edit().putString("state", v).apply(); }
}
