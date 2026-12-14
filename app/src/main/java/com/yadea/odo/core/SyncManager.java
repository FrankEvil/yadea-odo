package com.yadea.odo.core;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import com.yadea.odo.data.DeviceInfo;
import com.yadea.odo.data.OdoDb;
import com.yadea.odo.data.OdoStore;
import com.yadea.odo.data.TtpData;
import com.yadea.odo.data.TtpStore;
import com.yadea.odo.widget.OdoWidget;

import java.util.Locale;

/**
 * 同步调度：全局只允许一个会话在跑，带超时与结果落库。
 */
public class SyncManager {

    private static final long TIMEOUT_MS = 12000;
    private static final long CMD_TIMEOUT_MS = 10000;
    private static final String RAW_SP = "yadea_raw";
    /** 指令写进去了但车一包都没回时的提示 */
    private static final String NO_REPLY =
            "车没有回应查询。如果车停放了一段时间，先开一下车的电源，或用官方 App 连一次车，再同步";

    public interface Result {
        void onResult(boolean ok, String msg, TtpParser.Snap snap);
    }

    private static SyncManager inst;

    public static synchronized SyncManager get() {
        if (inst == null) inst = new SyncManager();
        return inst;
    }

    private final Handler ui = new Handler(Looper.getMainLooper());
    private BleClient client;
    private boolean busy;
    private Runnable timeout;

    public boolean busy() { return busy; }

    /** 读车况 */
    public void sync(Context ctx, Result out) { run(ctx, Protocol.CMD_STATUS, true, out); }

    /** 单条指令下发（寻车/座垫/开机等），按传入的指令发送 */
    public void command(Context ctx, byte[] cmd, Result out) { run(ctx, cmd, false, out); }

    private void run(Context ctx, byte[] cmd, boolean isSync, Result out) {
        if (busy) {
            if (out != null) out.onResult(false, isSync ? "上一次同步未完成" : "正在同步，稍后再试", null);
            return;
        }
        String mac = OdoStore.mac(ctx);
        if (mac.isEmpty()) { if (out != null) out.onResult(false, "未绑定车辆", null); return; }

        busy = true;
        if (isSync) {
            OdoStore.setState(ctx, "同步中");
            OdoWidget.refresh(ctx);
        }

        // 车辆信息（型号、序列号、版本）很少变，从没读过或者超过一个月才顺带读一次
        final boolean withInfo = isSync && DeviceInfo.shouldRead(ctx);
        final BleClient c = new BleClient(ctx);
        if (withInfo) c.wantInfo(true);
        client = c;
        final boolean[] settled = {false};

        timeout = () -> {
            if (settled[0]) return;
            settled[0] = true;
            String st = c.stage();
            c.abort();
            done(ctx, out, isSync, false, "超时（卡在：" + st + "），请确认车辆在附近且未被其它 App 占用", null);
        };
        ui.postDelayed(timeout, isSync ? TIMEOUT_MS : CMD_TIMEOUT_MS);

        c.session(mac, cmd, new BleClient.Callback() {
            @Override public void onLog(String msg) { }

            @Override
            public void onInfo(int uuid, String value) { DeviceInfo.put(ctx, uuid, value); }

            // 读过一次就记下时间，一个月内不再读。只有真的连上车、走完了这一步才会回调
            @Override
            public void onInfoDone() { DeviceInfo.markRead(ctx); }

            @Override
            public void onData(TtpParser.Snap s) {
                if (settled[0]) return;
                settled[0] = true;
                clearTimeout();
                save(ctx, s);
                String msg = s.valid ? (isSync ? "同步成功" : "已执行")
                        : "已收到车辆回包，但字段未解析（原始数据见调试页）";
                done(ctx, out, isSync, true, msg, s);
            }

            @Override
            public void onFail(String reason) {
                if (settled[0]) return;
                settled[0] = true;
                clearTimeout();
                done(ctx, out, isSync, false, reason, null);
            }

            @Override
            public void onDone() {
                // 读车况一定先有 onData；走到这里说明指令写成功了，但车没有回包
                if (settled[0]) return;
                settled[0] = true;
                clearTimeout();
                // 是车况查询就不能报成功，哪怕是从调试页当普通指令发出来的
                boolean query = isSync || java.util.Arrays.equals(cmd, Protocol.CMD_STATUS);
                done(ctx, out, isSync, !query, query ? NO_REPLY : "已执行", null);
            }
        });
    }

    private void save(Context ctx, TtpParser.Snap s) {
        ctx.getApplicationContext().getSharedPreferences(RAW_SP, Context.MODE_PRIVATE).edit()
                .putString("raw", s.raw).putLong("time", s.time).putBoolean("parsed", s.valid).apply();
        OdoStore.resetFail(ctx);
        // 解析不出字段的包不写历史，避免里程 0 污染统计
        if (!s.valid) return;
        // 这一包没带电量时，沿用上次的电量；从来没有过就记成「未知」，不能当成 0
        OdoStore.Snap prev = OdoStore.read(ctx);
        double soc = s.socKnown() ? s.soc
                : (prev.valid && prev.soc != TtpParser.UNKNOWN ? prev.soc : TtpParser.UNKNOWN);
        OdoStore.Snap st = new OdoStore.Snap();
        st.odo = s.odo;
        st.soc = soc;
        st.range = s.range;
        st.trip = s.trip;
        st.speed = s.speed;
        st.time = s.time;
        st.valid = true;
        OdoStore.save(ctx, st);
        OdoDb.get(ctx).insert(s.odo, soc, s.range, s.trip, s.speed, s.time, s.raw, s.json);
        // 二级页读的是这份全量数据，同步后用真实值覆盖。没读出来的字段不放进去，页面显示 --
        TtpData d = new TtpData();
        d.ts(s.time);
        d.putNum("odo", s.odo, 1);
        if (soc != TtpParser.UNKNOWN) d.putNum("soc", soc, 0);
        d.putNum("trip", s.trip, 1);
        TtpStore.save(ctx, d);
    }

    /** 最近一次收到的原始回包 hex，联调填偏移用 */
    public static String lastRaw(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(RAW_SP, Context.MODE_PRIVATE).getString("raw", "");
    }

    /**
     * 收到回包但解析不出字段时，App 只存了原始数据。这里用现在的解析规则把它重新读一遍，
     * 读得出来就当成那次同步的记录存下来。解析规则更新后（比如刚装了新版本），不用重新连车，首页就有数据显示。
     *
     * @return true = 补出了一条记录
     */
    public boolean reparseStored(Context ctx) {
        android.content.SharedPreferences p = ctx.getApplicationContext()
                .getSharedPreferences(RAW_SP, Context.MODE_PRIVATE);
        String raw = p.getString("raw", "");
        long time = p.getLong("time", 0L);
        if (raw.isEmpty() || time <= 0) return false;
        OdoStore.Snap cur = OdoStore.read(ctx);
        // 两种情况要补读：这条回包从来没解析过；或者补读过但没读出电量，而那时还没有「到日志里找回电量」这一步
        boolean never = !p.getBoolean("parsed", false);
        boolean noSoc = cur.valid && cur.time == time && cur.soc == TtpParser.UNKNOWN;
        if (!never && !noSoc) return false;
        // 当时可能连收了几包，优先用带电量的那一包
        TtpParser.Snap best = null;
        for (String one : raw.split("\\|")) {
            TtpParser.Snap s = TtpParser.parse(TtpParser.unhex(one));
            if (s != null && (best == null || (s.socKnown() && !best.socKnown()))) best = s;
        }
        if (best == null) return false;
        best.time = time;   // 算作当时那一次同步，不是现在
        // 这一包没带电量时，和实时同步一样沿用更早一包的电量
        if (!best.socKnown()) best.soc = earlierSocInLog(ctx, best.odo);
        if (!best.socKnown() && noSoc) return false;
        LogBus.add("SYNC", String.format(Locale.US,
                "用现在的解析规则补读了上次的原始回包：总里程 %.1f km，电量 %s，单次里程 %.1f km",
                best.odo, best.socKnown() ? String.format(Locale.US, "%.0f%%", best.soc) : "--", best.trip));
        if (!never) OdoDb.get(ctx).deleteAt(time);   // 替换上一次补读出来的同一条记录
        save(ctx, best);
        OdoWidget.refresh(ctx);
        return true;
    }

    /**
     * 补读的那一包没带电量时，到 App 自己的日志里找更早收到的车况包，取最近一包带的电量。
     * 日志里只有从调试页发起、当时没解析出来的那几次同步存了完整的数据包，所以只是尽量找，找不到就算了。
     */
    private static double earlierSocInLog(Context ctx, double odo) {
        try {
            java.io.File f = new java.io.File(LogBus.filePath());
            if (!f.isFile() || f.length() > 4L * 1024 * 1024) return TtpParser.UNKNOWN;
            java.util.List<String> lines = java.nio.file.Files.readAllLines(f.toPath(), java.nio.charset.StandardCharsets.UTF_8);
            for (int i = lines.size() - 1; i >= 0; i--) {
                String line = lines.get(i);
                int at = line.indexOf("原始回包 ");
                if (at < 0) continue;
                for (String part : line.substring(at + 5).split("\\|")) {
                    TtpParser.Snap s = TtpParser.parse(TtpParser.unhex(part));
                    // 总里程不会倒退，比现在还大的说明不是同一辆车的记录，不采用
                    if (s != null && s.socKnown() && s.odo <= odo) return s.soc;
                }
            }
        } catch (Exception ignored) {
        }
        return TtpParser.UNKNOWN;
    }

    private void done(Context ctx, Result out, boolean isSync, boolean ok, String msg, TtpParser.Snap s) {
        busy = false;
        client = null;
        if (isSync) {
            if (!ok) OdoStore.bumpFail(ctx);
            OdoStore.setLastSync(ctx, ok);
            OdoStore.setState(ctx, ok ? "已连接" : "未连接");
            OdoWidget.refresh(ctx);
        }
        LogBus.add("SYNC", (ok ? "成功：" : "失败：") + msg);
        if (out != null) out.onResult(ok, msg, s);
    }

    private void clearTimeout() {
        if (timeout != null) { ui.removeCallbacks(timeout); timeout = null; }
    }
}
