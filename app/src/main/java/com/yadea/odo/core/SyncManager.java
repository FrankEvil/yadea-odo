package com.yadea.odo.core;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import com.yadea.odo.data.OdoDb;
import com.yadea.odo.data.OdoStore;
import com.yadea.odo.data.TtpData;
import com.yadea.odo.data.TtpStore;
import com.yadea.odo.widget.OdoWidget;

/**
 * 同步调度：全局只允许一个会话在跑，带超时与结果落库。
 */
public class SyncManager {

    private static final long TIMEOUT_MS = 12000;
    private static final long CMD_TIMEOUT_MS = 10000;
    private static final String RAW_SP = "yadea_raw";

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

        final BleClient c = new BleClient(ctx);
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
                // 读车况一定先有 onData；走到这里说明是车控指令写成功但车没有回执
                if (settled[0]) return;
                settled[0] = true;
                clearTimeout();
                done(ctx, out, isSync, !isSync, isSync ? "连接结束但未收到回包" : "已执行", null);
            }
        });
    }

    private void save(Context ctx, TtpParser.Snap s) {
        ctx.getApplicationContext().getSharedPreferences(RAW_SP, Context.MODE_PRIVATE).edit()
                .putString("raw", s.raw).putLong("time", s.time).putBoolean("parsed", s.valid).apply();
        OdoStore.resetFail(ctx);
        // 解析不出字段的包不写历史，避免里程 0 污染统计
        if (!s.valid) return;
        OdoStore.Snap st = new OdoStore.Snap();
        st.odo = s.odo;
        st.soc = s.soc;
        st.range = s.range;
        st.trip = s.trip;
        st.speed = s.speed;
        st.time = s.time;
        st.valid = true;
        OdoStore.save(ctx, st);
        OdoDb.get(ctx).insert(s.odo, s.soc, s.range, s.trip, s.speed, s.time, s.raw, s.json);
        // 二级页读的是这份全量数据，同步后用真实值覆盖，没解析出来的字段显示 --
        TtpData d = new TtpData();
        d.ts(s.time);
        d.putNum("odo", s.odo, 1);
        d.putNum("soc", s.soc, 0);
        d.putNum("range", s.range, 1);
        d.putNum("trip", s.trip, 1);
        d.putNum("speed", s.speed, 0);
        TtpStore.save(ctx, d);
    }

    /** 最近一次收到的原始回包 hex，联调填偏移用 */
    public static String lastRaw(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(RAW_SP, Context.MODE_PRIVATE).getString("raw", "");
    }

    private void done(Context ctx, Result out, boolean isSync, boolean ok, String msg, TtpParser.Snap s) {
        busy = false;
        client = null;
        if (isSync) {
            if (!ok) OdoStore.bumpFail(ctx);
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
