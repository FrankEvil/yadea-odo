package com.yadea.odo.core;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import com.yadea.odo.data.OdoDb;
import com.yadea.odo.data.OdoStore;
import com.yadea.odo.widget.OdoWidget;

/**
 * 同步调度：全局只允许一个会话在跑，带超时与结果落库。
 */
public class SyncManager {

    private static final long TIMEOUT_MS = 12000;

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

    public void sync(Context ctx, Result out) {
        if (busy) { if (out != null) out.onResult(false, "上一次同步未完成", null); return; }
        String mac = OdoStore.mac(ctx);
        if (mac.isEmpty()) { if (out != null) out.onResult(false, "未绑定车辆", null); return; }

        busy = true;
        OdoStore.setState(ctx, "同步中");
        OdoWidget.refresh(ctx);

        client = new BleClient(ctx);
        final boolean[] settled = {false};

        timeout = () -> {
            if (settled[0]) return;
            settled[0] = true;
            if (client != null) client.abort();
            finish(ctx, out, false, "超时，请确认车辆在附近", null);
        };
        ui.postDelayed(timeout, TIMEOUT_MS);

        client.session(mac, new BleClient.Callback() {
            @Override public void onLog(String msg) { }

            @Override
            public void onData(TtpParser.Snap s) {
                if (settled[0]) return;
                settled[0] = true;
                clearTimeout();
                save(ctx, s);
                finish(ctx, out, true, "同步成功", s);
            }

            @Override
            public void onFail(String reason) {
                if (settled[0]) return;
                settled[0] = true;
                clearTimeout();
                finish(ctx, out, false, reason, null);
            }

            @Override
            public void onDone() { }
        });
    }

    private void save(Context ctx, TtpParser.Snap s) {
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
        OdoStore.resetFail(ctx);
    }

    private void finish(Context ctx, Result out, boolean ok, String msg, TtpParser.Snap s) {
        busy = false;
        if (!ok) OdoStore.bumpFail(ctx);
        OdoStore.setState(ctx, ok ? "已连接" : "未连接");
        OdoWidget.refresh(ctx);
        if (out != null) out.onResult(ok, msg, s);
    }

    private void clearTimeout() {
        if (timeout != null) { ui.removeCallbacks(timeout); timeout = null; }
    }

    /** 单条指令下发（不读数据） */
    public void command(Context ctx, byte[] cmd, Result out) {
        if (busy) { if (out != null) out.onResult(false, "正在同步，稍后再试", null); return; }
        String mac = OdoStore.mac(ctx);
        if (mac.isEmpty()) { if (out != null) out.onResult(false, "未绑定车辆", null); return; }

        busy = true;
        client = new BleClient(ctx);
        final boolean[] settled = {false};

        timeout = () -> {
            if (settled[0]) return;
            settled[0] = true;
            if (client != null) client.abort();
            busy = false;
            if (out != null) out.onResult(false, "超时", null);
        };
        ui.postDelayed(timeout, 8000);

        client.session(mac, new BleClient.Callback() {
            @Override public void onLog(String msg) { }

            @Override public void onData(TtpParser.Snap s) {
                if (settled[0]) return;
                settled[0] = true;
                clearTimeout();
                save(ctx, s);
                busy = false;
                if (out != null) out.onResult(true, "已执行", s);
            }

            @Override
            public void onFail(String reason) {
                if (settled[0]) return;
                settled[0] = true;
                clearTimeout();
                busy = false;
                if (out != null) out.onResult(false, reason, null);
            }

            @Override public void onDone() { }
        });
    }
}
