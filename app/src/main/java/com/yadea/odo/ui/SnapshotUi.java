package com.yadea.odo.ui;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.widget.TextView;

import com.yadea.odo.R;
import com.yadea.odo.core.SyncManager;
import com.yadea.odo.data.OdoStore;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** 首页、二级页和桌面小部件共用的车况显示规则。 */
public final class SnapshotUi {
    private SnapshotUi() {}

    public enum Status {
        UNBOUND("未绑定", "点此绑定车辆"),
        SYNCING("同步中", "同步中"),
        FAILED("上次失败", "上次失败 · 重试"),
        EMPTY("暂无数据", "点此同步"),
        SYNCED("已同步", "已同步 ↻");

        public final String label, action;

        Status(String label, String action) {
            this.label = label;
            this.action = action;
        }
    }

    public static Status status(Context c, OdoStore.Snap s) {
        if (OdoStore.mac(c).isEmpty()) return Status.UNBOUND;
        // 进程重启后缓存可能还写着「同步中」，而其他蓝牙操作也会占用会话。
        if (SyncManager.get().busy() && "同步中".equals(OdoStore.state(c))) return Status.SYNCING;
        long last = OdoStore.lastSyncTime(c);
        if (!OdoStore.lastSyncOk(c) && last > 0 && (!s.valid || last >= s.time)) return Status.FAILED;
        return s.valid ? Status.SYNCED : Status.EMPTY;
    }

    public static void badge(TextView view, Status status, String label) {
        boolean ok = status == Status.SYNCED;
        view.setText("● " + label);
        view.setBackgroundResource(ok ? R.drawable.pill_ok : R.drawable.pill_bg);
        view.setTextColor(view.getContext().getColor(ok ? R.color.ok : R.color.brand));
    }

    public static boolean hasSoc(OdoStore.Snap s) {
        return s.valid && s.soc >= 0 && s.soc <= 100;
    }

    public static boolean cachedSoc(OdoStore.Snap s) {
        return hasSoc(s) && (s.socTime <= 0 || s.socTime != s.time);
    }

    public static String soc(OdoStore.Snap s) {
        return s.valid ? soc(s.soc) : "--";
    }

    public static String soc(double value) {
        if (!(value >= 0 && value <= 100)) return "--";
        return value == (int) value ? (int) value + "%" : String.format(Locale.US, "%.1f%%", value);
    }

    public static String measurement(boolean valid, double value, String unit) {
        return valid && value >= 0 ? String.format(Locale.US, "%.1f %s", value, unit) : "--";
    }

    public static String time(long timestamp) {
        if (timestamp <= 0) return "--";
        return new SimpleDateFormat("MM-dd HH:mm", Locale.US).format(new Date(timestamp));
    }

    /** 一次同步会连续写入多个字段，合并到主线程下一轮刷新，离开页面时取消。 */
    public static final class Observer implements SharedPreferences.OnSharedPreferenceChangeListener {
        private final Handler handler = new Handler(Looper.getMainLooper());
        private final Runnable refresh;
        private boolean active;

        public Observer(Runnable refresh) { this.refresh = refresh; }

        public void start(Context c) {
            active = true;
            OdoStore.registerListener(c, this);
            refresh.run();
        }

        public void stop(Context c) {
            active = false;
            OdoStore.unregisterListener(c, this);
            handler.removeCallbacks(refresh);
        }

        @Override
        public void onSharedPreferenceChanged(SharedPreferences prefs, String key) {
            if (!active) return;
            handler.removeCallbacks(refresh);
            handler.post(refresh);
        }
    }
}
