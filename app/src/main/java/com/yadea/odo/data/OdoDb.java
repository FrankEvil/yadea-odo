package com.yadea.odo.data;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.ArrayList;
import java.util.List;

/** 里程与车况历史。每次同步写一条，含原始回包与全量字段 JSON。 */
public class OdoDb extends SQLiteOpenHelper {

    private static final String NAME = "odo.db";
    private static final int VER = 2;

    public static class Row {
        public long id;
        public double odo, soc, range, trip, speed;
        public long ts;
        public String raw, json;
    }

    /** 骑行轨迹打点记录（使用 GCJ-02 坐标系便于与国内路网瓦片和导航零偏移贴合） */
    public static final class TrackPoint {
        public static final int SRC_RIDE_GPS   = 0;
        public static final int SRC_BLE_SYNC   = 1;
        public static final int SRC_PARK_STOP  = 2;
        public static final int SRC_POWER_ON   = 3;

        public long id;
        public long ts;
        public double lat;
        public double lng;
        public float acc;
        public double spd;
        public double soc;
        public double odo;
        public int src;

        public TrackPoint() {}

        public TrackPoint(long ts, double lat, double lng, float acc,
                          double spd, double soc, double odo, int src) {
            this.ts = ts;
            this.lat = lat;
            this.lng = lng;
            this.acc = acc;
            this.spd = spd;
            this.soc = soc;
            this.odo = odo;
            this.src = src;
        }
    }

    /** 地名缓存条目 */
    public static final class PlaceItem {
        public final String shortName;
        public final String fullName;
        public final long updatedAt;

        public PlaceItem(String shortName, String fullName, long updatedAt) {
            this.shortName = shortName;
            this.fullName = fullName;
            this.updatedAt = updatedAt;
        }
    }

    private static OdoDb inst;

    public static synchronized OdoDb get(Context c) {
        if (inst == null) inst = new OdoDb(c.getApplicationContext());
        return inst;
    }

    private OdoDb(Context c) { super(c, NAME, null, VER); }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE snapshot(" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "odo REAL, soc REAL, rng REAL, trip REAL, speed REAL," +
                "ts INTEGER, raw TEXT, js TEXT)");
        db.execSQL("CREATE INDEX idx_ts ON snapshot(ts DESC)");
        createV2Tables(db);
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int o, int n) {
        // 无损逐版本迁移，完整保留用户既有 snapshot 全部历史记录
        if (o < 2) {
            createV2Tables(db);
        }
    }

    private static void createV2Tables(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS track_point(" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "ts INTEGER NOT NULL," +
                "lat REAL NOT NULL," +
                "lng REAL NOT NULL," +
                "acc REAL DEFAULT 0," +
                "spd REAL DEFAULT -1," +
                "soc REAL DEFAULT -1," +
                "odo REAL DEFAULT -1," +
                "src INTEGER DEFAULT 0)");
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_tp_ts ON track_point(ts DESC)");
        db.execSQL("CREATE TABLE IF NOT EXISTS place_cache(" +
                "grid_key TEXT PRIMARY KEY," +
                "short_name TEXT," +
                "full_name TEXT," +
                "updated_at INTEGER)");
    }

    public long insert(double odo, double soc, double range, double trip, double speed,
                       long ts, String raw, String json) {
        ContentValues v = new ContentValues();
        v.put("odo", odo);
        v.put("soc", soc);
        v.put("rng", range);
        v.put("trip", trip);
        v.put("speed", speed);
        v.put("ts", ts);
        v.put("raw", raw);
        v.put("js", json);
        return getWritableDatabase().insert("snapshot", null, v);
    }

    public List<Row> latest(int limit) {
        List<Row> out = new ArrayList<>();
        Cursor c = getReadableDatabase().query("snapshot", null, null, null,
                null, null, "ts DESC", String.valueOf(limit));
        while (c.moveToNext()) {
            Row r = new Row();
            r.id = c.getLong(c.getColumnIndexOrThrow("id"));
            r.odo = c.getDouble(c.getColumnIndexOrThrow("odo"));
            r.soc = c.getDouble(c.getColumnIndexOrThrow("soc"));
            r.range = c.getDouble(c.getColumnIndexOrThrow("rng"));
            r.trip = c.getDouble(c.getColumnIndexOrThrow("trip"));
            r.speed = c.getDouble(c.getColumnIndexOrThrow("speed"));
            r.ts = c.getLong(c.getColumnIndexOrThrow("ts"));
            r.raw = c.getString(c.getColumnIndexOrThrow("raw"));
            r.json = c.getString(c.getColumnIndexOrThrow("js"));
            out.add(r);
        }
        c.close();
        return out;
    }

    public int count() {
        Cursor c = getReadableDatabase().rawQuery("SELECT COUNT(*) FROM snapshot", null);
        int n = c.moveToFirst() ? c.getInt(0) : 0;
        c.close();
        return n;
    }

    /** 相邻两条记录之间可信的最大里程增量（km），超过视为坏数据 */
    public static final double MAX_STEP = 200;

    /** 今日里程 */
    public double todayDelta() { return deltaSince(todayStart()); }

    /**
     * 区间里程：按时间顺序累加相邻记录的正向增量。
     * 不用 MAX-MIN：里程清零或单条坏数据都会把结果整体拉偏。
     */
    public double deltaSince(long since) {
        Cursor c = getReadableDatabase().rawQuery(
                "SELECT odo FROM snapshot WHERE ts >= ? AND odo > 0 ORDER BY ts ASC",
                new String[]{String.valueOf(since)});
        double sum = 0, prev = -1;
        while (c.moveToNext()) {
            double v = c.getDouble(0);
            if (prev >= 0) {
                double step = v - prev;
                if (step > 0 && step <= MAX_STEP) sum += step;
            }
            prev = v;
        }
        c.close();
        return sum;
    }

    public double weekDelta() { return deltaSince(weekStart()); }
    public double monthDelta() { return deltaSince(monthStart()); }

    public static long todayStart() {
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.set(java.util.Calendar.HOUR_OF_DAY, 0);
        c.set(java.util.Calendar.MINUTE, 0);
        c.set(java.util.Calendar.SECOND, 0);
        c.set(java.util.Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }

    /** 本周起点：固定按周一算，不随系统区域设置变化 */
    public static long weekStart() {
        java.util.Calendar c = java.util.Calendar.getInstance();
        int dow = c.get(java.util.Calendar.DAY_OF_WEEK);   // 周日=1 … 周六=7
        c.add(java.util.Calendar.DAY_OF_MONTH, -((dow + 5) % 7));
        c.set(java.util.Calendar.HOUR_OF_DAY, 0);
        c.set(java.util.Calendar.MINUTE, 0);
        c.set(java.util.Calendar.SECOND, 0);
        c.set(java.util.Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }

    public static long monthStart() {
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.set(java.util.Calendar.DAY_OF_MONTH, 1);
        c.set(java.util.Calendar.HOUR_OF_DAY, 0);
        c.set(java.util.Calendar.MINUTE, 0);
        c.set(java.util.Calendar.SECOND, 0);
        c.set(java.util.Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }

    /** 按时间范围取记录 */
    public List<Row> range(long since, int limit) {
        List<Row> out = new ArrayList<>();
        Cursor c = getReadableDatabase().query("snapshot", null,
                "ts >= ?", new String[]{String.valueOf(since)},
                null, null, "ts DESC", String.valueOf(limit));
        while (c.moveToNext()) {
            Row r = new Row();
            r.id = c.getLong(c.getColumnIndexOrThrow("id"));
            r.odo = c.getDouble(c.getColumnIndexOrThrow("odo"));
            r.soc = c.getDouble(c.getColumnIndexOrThrow("soc"));
            r.range = c.getDouble(c.getColumnIndexOrThrow("rng"));
            r.trip = c.getDouble(c.getColumnIndexOrThrow("trip"));
            r.speed = c.getDouble(c.getColumnIndexOrThrow("speed"));
            r.ts = c.getLong(c.getColumnIndexOrThrow("ts"));
            r.raw = c.getString(c.getColumnIndexOrThrow("raw"));
            r.json = c.getString(c.getColumnIndexOrThrow("js"));
            out.add(r);
        }
        c.close();
        return out;
    }

    /** 趋势图数据：按天取最后一条（days <= 0 表示全部历史） */
    public List<Row> dailyTrend(int days) {
        long now = System.currentTimeMillis();
        long since = days > 0 ? now - days * 86400000L : 0L;
        // 按本地时区分天（直接 ts/86400000 是 UTC 日，北京时间早上 8 点才换日）
        long tz = java.util.TimeZone.getDefault().getOffset(now);
        List<Row> out = new ArrayList<>();
        // SQLite 中 MAX(ts) 配合裸列时，odo 取自 ts 最大的那一行，即当天最后一条
        Cursor c = getReadableDatabase().rawQuery(
                "SELECT odo, MAX(ts) AS ts FROM snapshot WHERE ts >= ? AND odo > 0"
                        + " GROUP BY (ts + " + tz + ") / 86400000 ORDER BY ts ASC",
                new String[]{String.valueOf(since)});
        while (c.moveToNext()) {
            Row r = new Row();
            r.odo = c.getDouble(c.getColumnIndexOrThrow("odo"));
            r.ts = c.getLong(c.getColumnIndexOrThrow("ts"));
            out.add(r);
        }
        c.close();
        return out;
    }

    /**
     * 按时间窗流式读取带有效里程与电量的采样点（时间升序）：
     * 扫游标时即时合并连续静止重复行，不再受限于原始行条数，避免停放同步顶掉历史充电周期。
     */
    public List<com.yadea.odo.core.EnergyStats.Sample> samplesWithSocSince(long since) {
        List<com.yadea.odo.core.EnergyStats.Sample> out = new ArrayList<>();
        Cursor c = getReadableDatabase().query("snapshot",
                new String[]{"ts", "odo", "soc", "speed", "raw"},
                "ts >= ? AND odo > 0 AND soc >= 0 AND soc <= 100",
                new String[]{String.valueOf(since)},
                null, null, "ts ASC", null);
        while (c.moveToNext()) {
            long ts = c.getLong(0);
            double odo = c.getDouble(1);
            double soc = c.getDouble(2);
            double spd = c.getDouble(3);
            String raw = c.getString(4);
            double fixedSpd = spd > 0 ? com.yadea.odo.core.TtpParser.recordedSpeed(raw, spd) : 0;
            if (!out.isEmpty()) {
                com.yadea.odo.core.EnergyStats.Sample last = out.get(out.size() - 1);
                if (Math.abs(odo - last.odo) < 0.05 && Math.abs(soc - last.soc) < 0.5
                        && fixedSpd <= 0.5 && last.speed <= 0.5) {
                    out.set(out.size() - 1, new com.yadea.odo.core.EnergyStats.Sample(ts, odo, soc, last.speed));
                    continue;
                }
            }
            out.add(new com.yadea.odo.core.EnergyStats.Sample(ts, odo, soc, fixedSpd));
        }
        c.close();
        return out;
    }

    /** 兼容旧调用：limit <= 0 时自动走无上限流式去重 */
    public List<com.yadea.odo.core.EnergyStats.Sample> samplesWithSoc(long since, int limit) {
        List<com.yadea.odo.core.EnergyStats.Sample> all = samplesWithSocSince(since);
        if (limit > 0 && all.size() > limit) {
            return new ArrayList<>(all.subList(all.size() - limit, all.size()));
        }
        return all;
    }

    /** 范围内原始同步总条数 */
    public int countSince(long since) {
        Cursor c = getReadableDatabase().rawQuery(
                "SELECT COUNT(*) FROM snapshot WHERE ts >= ?",
                new String[]{String.valueOf(since)});
        int n = c.moveToFirst() ? c.getInt(0) : 0;
        c.close();
        return n;
    }

    /** 明细分页结果（含真实总数、按天里程汇总与分页标志） */
    public static final class HistoryPage {
        public final List<com.yadea.odo.core.EnergyStats.HistoryEntry> entries;
        public final java.util.Map<String, Double> dayDeltas;
        public final int totalRaw;
        public final int totalEntries;
        public final boolean hasMore;

        public HistoryPage(List<com.yadea.odo.core.EnergyStats.HistoryEntry> entries,
                           java.util.Map<String, Double> dayDeltas,
                           int totalRaw, int totalEntries, boolean hasMore) {
            this.entries = entries;
            this.dayDeltas = dayDeltas;
            this.totalRaw = totalRaw;
            this.totalEntries = totalEntries;
            this.hasMore = hasMore;
        }
    }

    /**
     * 查询记录页同步明细（只读轻量列，不拉 js 大字段）：
     * - compact=true：游标流式合并连续静止行，返回前 pageLimit 条与全范围按天增量；
     * - compact=false：SQL 真 LIMIT 分页，十万条也能瞬开。
     */
    public HistoryPage queryHistory(long since, boolean compact, int pageLimit) {
        int lim = Math.max(10, pageLimit);
        SQLiteDatabase db = getReadableDatabase();
        if (compact) {
            com.yadea.odo.core.EnergyStats.HistoryReducer reducer =
                    new com.yadea.odo.core.EnergyStats.HistoryReducer(true);
            if (since > 0) seedBaselineBefore(db, since, reducer);
            Cursor c = db.query("snapshot",
                    new String[]{"ts", "odo", "soc", "speed", "raw"},
                    "ts >= ?", new String[]{String.valueOf(since)},
                    null, null, "ts ASC", null);
            while (c.moveToNext()) {
                long ts = c.getLong(0);
                double odo = c.getDouble(1);
                double soc = c.getDouble(2);
                double spd = c.getDouble(3);
                String raw = c.getString(4);
                double fixedSpd = spd > 0 ? com.yadea.odo.core.TtpParser.recordedSpeed(raw, spd) : 0;
                reducer.accept(ts, odo, soc, fixedSpd);
            }
            c.close();
            List<com.yadea.odo.core.EnergyStats.HistoryEntry> all = reducer.finishDesc();
            java.util.Map<String, Double> dayDeltas = com.yadea.odo.core.EnergyStats.dayDeltas(all);
            boolean hasMore = all.size() > lim;
            List<com.yadea.odo.core.EnergyStats.HistoryEntry> page = hasMore
                    ? new ArrayList<>(all.subList(0, lim)) : all;
            return new HistoryPage(page, dayDeltas, reducer.totalAccepted(), all.size(), hasMore);
        } else {
            int totalRaw = countSince(since);
            List<com.yadea.odo.core.EnergyStats.Sample> desc = new ArrayList<>();
            Cursor c = db.query("snapshot",
                    new String[]{"ts", "odo", "soc", "speed", "raw"},
                    "ts >= ?", new String[]{String.valueOf(since)},
                    null, null, "ts DESC", String.valueOf(lim));
            while (c.moveToNext()) {
                long ts = c.getLong(0);
                double odo = c.getDouble(1);
                double soc = c.getDouble(2);
                double spd = c.getDouble(3);
                String raw = c.getString(4);
                double fixedSpd = spd > 0 ? com.yadea.odo.core.TtpParser.recordedSpeed(raw, spd) : 0;
                desc.add(new com.yadea.odo.core.EnergyStats.Sample(ts, odo, soc, fixedSpd));
            }
            c.close();
            com.yadea.odo.core.EnergyStats.HistoryReducer reducer =
                    new com.yadea.odo.core.EnergyStats.HistoryReducer(false);
            if (!desc.isEmpty()) {
                seedBaselineBefore(db, desc.get(desc.size() - 1).ts, reducer);
                for (int i = desc.size() - 1; i >= 0; i--) {
                    com.yadea.odo.core.EnergyStats.Sample s = desc.get(i);
                    reducer.accept(s.ts, s.odo, s.soc, s.speed);
                }
            }
            List<com.yadea.odo.core.EnergyStats.HistoryEntry> page = reducer.finishDesc();
            java.util.Map<String, Double> dayDeltas = desc.isEmpty()
                    ? new java.util.LinkedHashMap<String, Double>()
                    : dayDeltasBetween(db, dayStartOf(desc.get(desc.size() - 1).ts), desc.get(0).ts);
            return new HistoryPage(page, dayDeltas, totalRaw, totalRaw, totalRaw > page.size());
        }
    }

    private static void seedBaselineBefore(SQLiteDatabase db, long beforeTs,
                                           com.yadea.odo.core.EnergyStats.HistoryReducer reducer) {
        // 取最近一条有效里程与最近一条有效电量，避免前一条丢电量导致漏检夜间充电
        double baseOdo = -1, baseSoc = -1;
        Cursor co = db.query("snapshot", new String[]{"odo"},
                "ts < ? AND odo > 0", new String[]{String.valueOf(beforeTs)},
                null, null, "ts DESC", "1");
        if (co.moveToFirst()) baseOdo = co.getDouble(0);
        co.close();
        Cursor cs = db.query("snapshot", new String[]{"soc"},
                "ts < ? AND soc >= 0 AND soc <= 100", new String[]{String.valueOf(beforeTs)},
                null, null, "ts DESC", "1");
        if (cs.moveToFirst()) baseSoc = cs.getDouble(0);
        cs.close();
        reducer.seedBaseline(baseOdo, baseSoc);
    }

    private static long dayStartOf(long ts) {
        java.util.Calendar cal = java.util.Calendar.getInstance();
        cal.setTimeInMillis(ts);
        cal.set(java.util.Calendar.HOUR_OF_DAY, 0);
        cal.set(java.util.Calendar.MINUTE, 0);
        cal.set(java.util.Calendar.SECOND, 0);
        cal.set(java.util.Calendar.MILLISECOND, 0);
        return cal.getTimeInMillis();
    }

    private static java.util.Map<String, Double> dayDeltasBetween(SQLiteDatabase db, long fromTs, long toTs) {
        java.util.Map<String, Double> out = new java.util.LinkedHashMap<>();
        java.text.SimpleDateFormat df = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US);
        double prev = -1;
        Cursor cb = db.query("snapshot", new String[]{"odo"},
                "ts < ? AND odo > 0", new String[]{String.valueOf(fromTs)},
                null, null, "ts DESC", "1");
        if (cb.moveToFirst()) prev = cb.getDouble(0);
        cb.close();

        Cursor c = db.rawQuery(
                "SELECT ts, odo FROM snapshot WHERE ts >= ? AND ts <= ? AND odo > 0 ORDER BY ts ASC",
                new String[]{String.valueOf(fromTs), String.valueOf(toTs)});
        while (c.moveToNext()) {
            long ts = c.getLong(0);
            double odo = c.getDouble(1);
            if (prev > 0) {
                double step = odo - prev;
                if (step > 0.05 && step <= MAX_STEP) {
                    String key = df.format(new java.util.Date(ts));
                    Double old = out.get(key);
                    out.put(key, (old == null ? 0.0 : old) + step);
                }
            }
            prev = odo;
        }
        c.close();
        return out;
    }

    /** 今日实测最高车速（自动修正老版本除 10 记录） */
    public double todayMaxSpeed() {
        double max = 0;
        Cursor c = getReadableDatabase().query("snapshot",
                new String[]{"speed", "raw"},
                "ts >= ? AND speed > 0",
                new String[]{String.valueOf(todayStart())},
                null, null, null);
        while (c.moveToNext()) {
            double fixed = com.yadea.odo.core.TtpParser.recordedSpeed(c.getString(1), c.getDouble(0));
            if (fixed > max) max = fixed;
        }
        c.close();
        return max;
    }

    // ==================== 轨迹点与地名缓存（v2 新增） ====================

    public long insertTrackPoint(long ts, double lat, double lng, float acc,
                                 double spd, double soc, double odo, int src) {
        ContentValues v = new ContentValues();
        v.put("ts", ts);
        v.put("lat", lat);
        v.put("lng", lng);
        v.put("acc", acc);
        v.put("spd", spd);
        v.put("soc", soc);
        v.put("odo", odo);
        v.put("src", src);
        return getWritableDatabase().insert("track_point", null, v);
    }

    /** 按时间升序读取轨迹点 */
    public List<TrackPoint> trackPointsBetween(long fromTs, long toTs) {
        List<TrackPoint> out = new ArrayList<>();
        Cursor c = getReadableDatabase().query("track_point",
                new String[]{"id", "ts", "lat", "lng", "acc", "spd", "soc", "odo", "src"},
                "ts >= ? AND ts <= ?",
                new String[]{String.valueOf(fromTs), String.valueOf(toTs)},
                null, null, "ts ASC", null);
        while (c.moveToNext()) {
            TrackPoint p = new TrackPoint(
                    c.getLong(1), c.getDouble(2), c.getDouble(3), c.getFloat(4),
                    c.getDouble(5), c.getDouble(6), c.getDouble(7), c.getInt(8));
            p.id = c.getLong(0);
            out.add(p);
        }
        c.close();
        return out;
    }

    public List<TrackPoint> trackPointsSince(long since) {
        return trackPointsBetween(since, Long.MAX_VALUE);
    }

    public int trackPointCount() {
        Cursor c = getReadableDatabase().rawQuery("SELECT COUNT(*) FROM track_point", null);
        int n = c.moveToFirst() ? c.getInt(0) : 0;
        c.close();
        return n;
    }

    /** 充电后的区间要跨过图表时间窗，保留首次到达峰值的时间，不读取蓝牙报文和轨迹。 */
    public List<com.yadea.odo.core.EnergyStats.Sample> chargeSamples() {
        List<com.yadea.odo.core.EnergyStats.Sample> out = new ArrayList<>();
        try (Cursor c = getReadableDatabase().query("snapshot", new String[]{"ts", "odo", "soc"},
                "odo > 0 AND soc BETWEEN 0 AND 100", null, null, null, "ts ASC, id ASC")) {
            while (c.moveToNext()) {
                out.add(new com.yadea.odo.core.EnergyStats.Sample(c.getLong(0), c.getDouble(1), c.getDouble(2), 0));
            }
        }
        return out;
    }

    /** 读取指定时间以来的全部轻量快照（按时间升序，不拉 js 大字段，供行程切分使用） */
    public List<com.yadea.odo.core.EnergyStats.Sample> snapshotsLiteSince(long since) {
        List<com.yadea.odo.core.EnergyStats.Sample> out = new ArrayList<>();
        Cursor c = getReadableDatabase().query("snapshot",
                new String[]{"ts", "odo", "soc", "speed", "raw"},
                "ts >= ? AND odo > 0",
                new String[]{String.valueOf(since)},
                null, null, "ts ASC", null);
        while (c.moveToNext()) {
            long ts = c.getLong(0);
            double odo = c.getDouble(1);
            double soc = c.getDouble(2);
            double spd = c.getDouble(3);
            String raw = c.getString(4);
            double fixedSpd = spd > 0 ? com.yadea.odo.core.TtpParser.recordedSpeed(raw, spd) : 0;
            out.add(new com.yadea.odo.core.EnergyStats.Sample(ts, odo, soc, fixedSpd));
        }
        c.close();
        return out;
    }

    public PlaceItem getPlaceCache(String gridKey) {
        if (gridKey == null || gridKey.isEmpty()) return null;
        Cursor c = getReadableDatabase().query("place_cache",
                new String[]{"short_name", "full_name", "updated_at"},
                "grid_key = ?", new String[]{gridKey}, null, null, null, "1");
        PlaceItem item = null;
        if (c.moveToFirst()) {
            item = new PlaceItem(c.getString(0), c.getString(1), c.getLong(2));
        }
        c.close();
        return item;
    }

    public void putPlaceCache(String gridKey, String shortName, String fullName) {
        if (gridKey == null || gridKey.isEmpty()) return;
        ContentValues v = new ContentValues();
        v.put("grid_key", gridKey);
        v.put("short_name", shortName == null ? "" : shortName);
        v.put("full_name", fullName == null ? "" : fullName);
        v.put("updated_at", System.currentTimeMillis());
        getWritableDatabase().insertWithOnConflict("place_cache", null, v, SQLiteDatabase.CONFLICT_REPLACE);
    }

    /**
     * 清空地名缓存。坐标系修正后（Geocoder 改用 WGS-84 输入），旧缓存里的地名
     * 都是按错误坐标取到的，必须整表丢弃重新解析，否则旧错名会一直被命中。
     */
    public int clearPlaceCache() {
        return getWritableDatabase().delete("place_cache", null, null);
    }
}
