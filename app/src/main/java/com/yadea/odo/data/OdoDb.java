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
    private static final int VER = 1;

    public static class Row {
        public long id;
        public double odo, soc, range, trip, speed;
        public long ts;
        public String raw, json;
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
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int o, int n) {
        // 逐版本迁移，保留历史数据。以后改表结构时按下面的写法追加：
        // if (o < 2) db.execSQL("ALTER TABLE snapshot ADD COLUMN xxx REAL");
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

    /** 删掉某一次同步的记录（按时间戳）。补读原始回包、要替换同一次同步之前存下的记录时用。 */
    public void deleteAt(long ts) {
        getWritableDatabase().delete("snapshot", "ts = ?", new String[]{String.valueOf(ts)});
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

    /** 趋势图数据：按天取最后一条 */
    public List<Row> dailyTrend(int days) {
        long now = System.currentTimeMillis();
        long since = now - days * 86400000L;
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
}
