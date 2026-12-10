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
        db.execSQL("DROP TABLE IF EXISTS snapshot");
        onCreate(db);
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

    /** 今日里程：当日最后一条减当日第一条 */
    public double todayDelta() {
        long start = todayStart();
        Cursor c = getReadableDatabase().rawQuery(
                "SELECT MAX(odo), MIN(odo) FROM snapshot WHERE ts >= ?",
                new String[]{String.valueOf(start)});
        double d = 0;
        if (c.moveToFirst() && !c.isNull(0) && !c.isNull(1)) d = c.getDouble(0) - c.getDouble(1);
        c.close();
        return d > 0 ? d : 0;
    }

    public double deltaSince(long since) {
        Cursor c = getReadableDatabase().rawQuery(
                "SELECT MAX(odo), MIN(odo) FROM snapshot WHERE ts >= ?",
                new String[]{String.valueOf(since)});
        double d = 0;
        if (c.moveToFirst() && !c.isNull(0) && !c.isNull(1)) d = c.getDouble(0) - c.getDouble(1);
        c.close();
        return d > 0 ? d : 0;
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

    public static long weekStart() {
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.set(java.util.Calendar.DAY_OF_WEEK, c.getFirstDayOfWeek());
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
        long since = System.currentTimeMillis() - days * 86400000L;
        List<Row> out = new ArrayList<>();
        Cursor c = getReadableDatabase().rawQuery(
                "SELECT * FROM snapshot WHERE ts >= ? GROUP BY ts/86400000 ORDER BY ts ASC",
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
