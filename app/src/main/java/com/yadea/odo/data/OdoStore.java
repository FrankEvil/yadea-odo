package com.yadea.odo.data;

import android.content.Context;
import android.content.SharedPreferences;

import com.yadea.odo.core.TtpParser;

/** 最新快照与本地设置，小部件直接读这里。 */
public final class OdoStore {

    private static final String PREF = "yadea_odo";

    public static final class Snap {
        public double odo;
        public double soc;
        /** 电量的实测时间。旧版本没有记录来源时为 0。 */
        public long socTime;
        public double range;
        public double trip;
        public double speed;
        public long time;
        public boolean valid;
    }

    private OdoStore() {}

    /** 展示可沿用旧电量，时间始终跟随实际读数，绝不回写到本次实测对象。 */
    public static Snap fromReading(TtpParser.Snap reading, Snap previous) {
        Snap s = new Snap();
        s.valid = reading.valid;
        s.time = reading.time;
        s.odo = reading.odo;
        s.trip = reading.trip;
        s.range = reading.range;
        s.speed = reading.speed;
        s.soc = reading.soc;
        if (reading.socKnown()) {
            s.socTime = reading.time;
        } else if (previous.valid && previous.time <= reading.time
                && previous.soc >= 0 && previous.soc <= 100) {
            s.soc = previous.soc;
            s.socTime = previous.socTime;
        }
        return s;
    }

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    public static void registerListener(Context c, SharedPreferences.OnSharedPreferenceChangeListener listener) {
        sp(c).registerOnSharedPreferenceChangeListener(listener);
    }

    public static void unregisterListener(Context c, SharedPreferences.OnSharedPreferenceChangeListener listener) {
        sp(c).unregisterOnSharedPreferenceChangeListener(listener);
    }

    public static void save(Context c, Snap s) {
        sp(c).edit()
                .putFloat("odo", (float) s.odo)
                .putFloat("soc", (float) s.soc)
                .putLong("soc_time", s.socTime)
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
        s.soc = p.getFloat("soc", (float) TtpParser.UNKNOWN);
        s.socTime = p.getLong("soc_time", 0L);
        s.range = p.getFloat("range", (float) TtpParser.UNKNOWN);
        s.trip = p.getFloat("trip", (float) TtpParser.UNKNOWN);
        s.speed = p.getFloat("speed", (float) TtpParser.UNKNOWN);
        s.time = p.getLong("time", 0L);
        s.valid = p.getBoolean("valid", false);
        return s;
    }

    // ---- 车辆绑定 ----
    public static String mac(Context c) { return sp(c).getString("mac", ""); }
    public static void setMac(Context c, String v) {
        String next = v == null ? "" : v;
        SharedPreferences.Editor edit = sp(c).edit().putString("mac", next);
        if (!mac(c).equalsIgnoreCase(next) || next.isEmpty()) edit.remove(AUTO_METER_MAC);
        edit.apply();
    }
    public static String name(Context c) { return sp(c).getString("name", "我的车"); }
    public static void setName(Context c, String v) { sp(c).edit().putString("name", v == null ? "我的车" : v).apply(); }

    // ---- 同步设置 ----
    public static boolean autoSync(Context c) { return sp(c).getBoolean("auto", true); }
    public static void setAutoSync(Context c, boolean v) { sp(c).edit().putBoolean("auto", v).apply(); }

    // 本机偏好，仅限用户确认时绑定的车辆，切车时清除。
    public static final String AUTO_METER_MAC = "auto_meter_mac";
    public static boolean autoMeterTime(Context c) {
        String bound = mac(c);
        return !bound.isEmpty() && bound.equalsIgnoreCase(sp(c).getString(AUTO_METER_MAC, ""));
    }
    public static boolean setAutoMeterTime(Context c, String expectedMac, boolean enabled) {
        String bound = mac(c);
        if (bound.isEmpty() || !bound.equalsIgnoreCase(expectedMac)) return false;
        SharedPreferences.Editor edit = sp(c).edit();
        if (enabled) edit.putString(AUTO_METER_MAC, bound);
        else edit.remove(AUTO_METER_MAC);
        edit.apply();
        return true;
    }

    /** 开机在线时的默认高频采样间隔（秒） */
    public static final int DEFAULT_HIGH_FREQ_SEC = 30;
    /** 走近连车后「驻车守候」轻探间隔（秒），用于捕获延迟物理开机 */
    public static final int STANDBY_PROBE_SEC = 20;
    /** 兼容旧常量的分钟值 */
    public static final int HIGH_FREQ_MIN = 2;

    public static int intervalMin(Context c) { return sp(c).getInt("interval", 30); }
    public static void setIntervalMin(Context c, int v) { sp(c).edit().putInt("interval", v).apply(); }

    /** 骑行开机态的高频采样间隔（秒，起步 30 秒，可选 30/60/120） */
    public static int highFreqSec(Context c) {
        int s = sp(c).getInt("high_freq_sec", DEFAULT_HIGH_FREQ_SEC);
        return Math.max(30, s);
    }

    public static void setHighFreqSec(Context c, int sec) {
        sp(c).edit().putInt("high_freq_sec", Math.max(30, sec)).apply();
    }

    public static int nextIntervalMin(int base, int failures, boolean backoff) {
        if (!backoff) return base;
        if (failures >= 5) return Math.max(base, 120);
        if (failures >= 3) return Math.max(base, 60);
        return base;
    }

    /** 兼容旧单测与分钟级视角 */
    public static int smartIntervalMin(int base, int failures, boolean backoff,
                                       boolean connectedOk, boolean poweredOn) {
        if (!connectedOk) return nextIntervalMin(base, failures, backoff);
        return poweredOn ? HIGH_FREQ_MIN : base;
    }

    /**
     * 4 态事件驱动智能调度间隔（秒）：
     * 1) 开机高频（已开机，且在线或仅 1 次偶发失败） -> highFreqSec（默认 30 秒）
     * 2) 驻车守候（刚连上车 5 分钟内且未开机）      -> 20 秒轻探，捕获延迟拧钥匙/物理开机
     * 3) 关机值守（上次连上且已关机）               -> 常规低频 baseMin * 60
     * 4) 离车退避（连续 >=2 次失败或蓝牙已断开）    -> 退避休眠（30 -> 60 -> 120 分钟）
     */
    public static int smartDelaySec(int baseMin, int highFreqSec, int failures, boolean backoff,
                                    boolean connectedOk, boolean poweredOn, boolean standbyActive) {
        if (poweredOn && (connectedOk || failures <= 1)) {
            return Math.max(30, highFreqSec);
        }
        if (standbyActive && !poweredOn && (connectedOk || failures <= 1)) {
            return STANDBY_PROBE_SEC;
        }
        if (connectedOk && !poweredOn) {
            return Math.max(1, baseMin) * 60;
        }
        return nextIntervalMin(Math.max(1, baseMin), failures, backoff) * 60;
    }

    /**
     * 识别 BLE 通道冲突/瞬时撞车（如撞上小米车钥匙或官方 App 引发 status=133 / 写失败 / 瞬断），
     * 这类错误说明车就在旁边，应先错峰短重试，不直接记作离车退避。
     */
    public static boolean isConflictError(String msg) {
        if (msg == null || msg.isEmpty()) return false;
        if (msg.contains("卡在：连接中") && msg.contains("超时")) return false;
        return msg.contains("133")
                || msg.contains("GATT_ERROR")
                || msg.contains("status=8")
                || msg.contains("status=19")
                || msg.contains("连接断开")
                || msg.contains("指令未能发出")
                || msg.contains("指令写入失败")
                || msg.contains("未收到车况");
    }

    /** 当前是否处于开机态（由最近一次有效 2A 帧或开机/关机指令更新） */
    public static boolean vehiclePowerOn(Context c) { return sp(c).getBoolean("power_on", false); }
    public static void setVehiclePowerOn(Context c, boolean on) { sp(c).edit().putBoolean("power_on", on).apply(); }

    public static boolean backoff(Context c) { return sp(c).getBoolean("backoff", true); }
    public static void setBackoff(Context c, boolean v) { sp(c).edit().putBoolean("backoff", v).apply(); }

    public static boolean notify(Context c) { return sp(c).getBoolean("notify", false); }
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

    // ---- 地名缓存版本（坐标系修正后需整表重建） ----
    private static final int PLACE_VER = 2;

    /** 地名缓存版本检查：旧版本缓存是按错误坐标系取到的地名，升级后一次性清空重建。 */
    public static void ensurePlaceCacheVersion(Context c) {
        SharedPreferences p = sp(c);
        if (p.getInt("place_ver", 1) >= PLACE_VER) return;
        try {
            OdoDb.get(c).clearPlaceCache();
        } catch (Exception ignored) {}
        p.edit().putInt("place_ver", PLACE_VER).apply();
    }

    // ---- 停车位置与骑行轨迹设置（GCJ-02 坐标，严格仅在真实连车时记录） ----
    private static final int PARK_LOC_VER = 2;

    /** 关闭一切定位记录 */
    public static final int LOC_MODE_OFF        = 0;
    /** 仅在开关机/驻车时抓取单点停车位置，骑行途中 0 秒持续 GPS */
    public static final int LOC_MODE_PARK_ONLY  = 1;
    /** 记录完整骑行轨迹与停车位置（开机原地静止满 90 秒自动暂停卫星） */
    public static final int LOC_MODE_FULL_TRACK = 2;

    /** 开机连续静止多久后自动暂停骑行 GNSS 硬件轮询（90 秒兼顾路口红绿灯不断星与长停省电） */
    public static final long IDLE_GNSS_PAUSE_MS = 90_000L;

    public static int locMode(Context c) {
        SharedPreferences p = sp(c);
        int m = p.getInt("loc_mode", -1);
        if (m == LOC_MODE_OFF || m == LOC_MODE_PARK_ONLY || m == LOC_MODE_FULL_TRACK) return m;
        return p.getBoolean("loc_track", true) ? LOC_MODE_FULL_TRACK : LOC_MODE_OFF;
    }

    public static void setLocMode(Context c, int mode) {
        int valid = (mode == LOC_MODE_OFF || mode == LOC_MODE_PARK_ONLY) ? mode : LOC_MODE_FULL_TRACK;
        sp(c).edit()
                .putInt("loc_mode", valid)
                .putBoolean("loc_track", valid != LOC_MODE_OFF)
                .apply();
    }

    public static String locModeLabel(int mode) {
        if (mode == LOC_MODE_OFF) return "已关闭";
        if (mode == LOC_MODE_PARK_ONLY) return "仅记停车位";
        return "完整骑行轨迹";
    }

    /** 是否允许记录停车位置（完整轨迹与仅记停车位两档均为 true） */
    public static boolean locTrackEnabled(Context c) { return locMode(c) != LOC_MODE_OFF; }

    /** 是否允许在开机骑行中开启持续轨迹打点（仅完整轨迹档为 true） */
    public static boolean rideTrackEnabled(Context c) { return locMode(c) == LOC_MODE_FULL_TRACK; }

    public static void setLocTrackEnabled(Context c, boolean v) {
        setLocMode(c, v ? LOC_MODE_FULL_TRACK : LOC_MODE_OFF);
    }

    /**
     * 纯函数判定当前是否应保持骑行轨迹 GNSS 监听：
     * - 仅在「完整轨迹档」且车辆处于开机在线高频态时可能开启；
     * - 刚开机或距上次检测到运动（车速 > 0 或里程增长）未满 90 秒时保持开启，路口等红绿灯不断星；
     * - 开机原地停靠或调设置连续静止满 90 秒后返回 false，自动休眠硬件 GNSS。
     */
    public static boolean shouldListenRideGnss(boolean rideTrackMode, boolean poweredOn,
                                               boolean connectedOk, int failures,
                                               long lastMotionElapsedMs, long nowElapsedMs) {
        if (!rideTrackMode || !poweredOn || (!connectedOk && failures > 1)) return false;
        if (lastMotionElapsedMs <= 0L) return true;
        return (nowElapsedMs - lastMotionElapsedMs) < IDLE_GNSS_PAUSE_MS;
    }

    /**
     * 纯函数判定周期同步是否需要触发单点定位：
     * - 开关机状态跳变或本地尚无停车位时必须定位；
     * - 已有停车位时，仅在车辆有行驶车速或总里程变化 >= 0.1km 时更新，杜绝停放原地周期唤醒定位。
     */
    public static boolean shouldCaptureSyncAnchor(boolean powerChanged, boolean hasParkLoc,
                                                  double prevOdo, double curOdo, double curSpeed) {
        if (powerChanged || !hasParkLoc) return true;
        if (curSpeed > 0) return true;
        return prevOdo > 0 && curOdo > 0 && Math.abs(curOdo - prevOdo) >= 0.095;
    }

    public static boolean hasParkLoc(Context c) {
        SharedPreferences p = sp(c);
        return p.getBoolean("park_valid", false) && p.getInt("park_ver", 0) >= PARK_LOC_VER;
    }
    public static double parkLat(Context c) { return Double.longBitsToDouble(sp(c).getLong("park_lat", 0L)); }
    public static double parkLng(Context c) { return Double.longBitsToDouble(sp(c).getLong("park_lng", 0L)); }
    public static float parkAcc(Context c) { return sp(c).getFloat("park_acc", 0f); }
    public static long parkTime(Context c) { return sp(c).getLong("park_ts", 0L); }
    public static String parkShort(Context c) { return hasParkLoc(c) ? sp(c).getString("park_short", "") : ""; }
    public static String parkFull(Context c) { return hasParkLoc(c) ? sp(c).getString("park_full", "") : ""; }

    /**
     * 统一的停车位展示名：App 首页位置条与桌面小部件必须用同一份文本，
     * 否则同一坐标会显示成两个不同的地方（曾经 App 用 full、小部件用 short）。
     * 优先短名（更适合小部件），短名缺失或过长时回退完整地址并做长度收敛。
     */
    public static String parkLabel(Context c) {
        if (!hasParkLoc(c)) return "";
        String shortName = parkShort(c);
        String full = parkFull(c);
        if (!shortName.isEmpty() && shortName.length() <= 14) return shortName;
        if (!full.isEmpty()) return full.length() <= 16 ? full : full.substring(0, 16);
        return shortName;
    }

    public static void clearParkLoc(Context c) {
        sp(c).edit()
                .putBoolean("park_valid", false)
                .putInt("park_ver", PARK_LOC_VER)
                .remove("park_short")
                .remove("park_full")
                .apply();
    }

    public static void saveParkLoc(Context c, double gcjLat, double gcjLng, float acc,
                                   long ts, String shortName, String fullName) {
        SharedPreferences.Editor e = sp(c).edit()
                .putBoolean("park_valid", true)
                .putInt("park_ver", PARK_LOC_VER)
                .putLong("park_lat", Double.doubleToRawLongBits(gcjLat))
                .putLong("park_lng", Double.doubleToRawLongBits(gcjLng))
                .putFloat("park_acc", acc)
                .putLong("park_ts", ts);
        if (shortName != null && !shortName.isEmpty()) e.putString("park_short", shortName);
        if (fullName != null && !fullName.isEmpty()) e.putString("park_full", fullName);
        e.apply();
    }

    /** 仅当异步反地理编码对应的坐标仍是当前最新停车点附近时更新地名，防止乱序覆盖 */
    public static boolean updateParkPlaceIfNear(Context c, double gcjLat, double gcjLng,
                                                String shortName, String fullName) {
        if (!hasParkLoc(c)) return false;
        double dLat = Math.abs(parkLat(c) - gcjLat);
        double dLng = Math.abs(parkLng(c) - gcjLng);
        if (dLat > 0.002 || dLng > 0.002) return false;
        SharedPreferences.Editor e = sp(c).edit();
        if (shortName != null && !shortName.isEmpty()) e.putString("park_short", shortName);
        if (fullName != null && !fullName.isEmpty()) e.putString("park_full", fullName);
        e.apply();
        return true;
    }
}
