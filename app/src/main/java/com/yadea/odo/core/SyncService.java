package com.yadea.odo.core;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import com.yadea.odo.MainActivity;
import com.yadea.odo.data.OdoStore;
import com.yadea.odo.widget.OdoWidget;

/**
 * 前台服务：按间隔自动同步，失败按次数退避。
 * 通知栏常驻，滑动清除即停止。
 */
public class SyncService extends Service {

    public static final String ACTION_START = "com.yadea.odo.START";
    public static final String ACTION_STOP = "com.yadea.odo.STOP";
    public static final String ACTION_SYNC_NOW = "com.yadea.odo.SYNC_NOW";

    private static final String CH_ID = "yadea_sync";
    private static final int NOTI_ID = 1001;

    private final Handler h = new Handler(Looper.getMainLooper());
    private Runnable tick;

    @Override
    public void onCreate() {
        super.onCreate();
        createChannel();
        startForeground(NOTI_ID, buildNotification("准备中"));
        // 解析规则更新后，先把以前存下的原始回包补读出来，小部件和首页才有数据可显示
        SyncManager.get().reparseStored(this);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : ACTION_START;
        if (ACTION_STOP.equals(action)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (ACTION_SYNC_NOW.equals(action)) {
            doSync(true);
            return START_STICKY;
        }
        schedule();
        return START_STICKY;
    }

    private void schedule() {
        if (tick != null) h.removeCallbacks(tick);
        long delay = nextDelay();
        tick = () -> { doSync(false); schedule(); };
        h.postDelayed(tick, delay);
        updateNotification("下次同步 " + (delay / 60000) + " 分钟后");
    }

    /** 根据设置与失败次数计算下次间隔 */
    private long nextDelay() {
        int base = OdoStore.intervalMin(this);
        int fail = OdoStore.failCount(this);
        if (OdoStore.backoff(this)) {
            if (fail >= 5) base = Math.max(base, 120);
            else if (fail >= 3) base = Math.max(base, 60);
        }
        return base * 60000L;
    }

    private void doSync(boolean manual) {
        if (!OdoStore.autoSync(this) && !manual) return;
        if (SyncManager.get().busy()) return;
        updateNotification("同步中…");
        SyncManager.get().sync(this, (ok, msg, snap) -> {
            if (ok) {
                updateNotification("上次同步 " + hhmm() + " · 电量 "
                        + (snap != null && snap.socKnown() ? (int) snap.soc + "%" : "--"));
            } else {
                updateNotification("同步失败：" + msg);
            }
            OdoWidget.refresh(this);
        });
    }

    private String hhmm() {
        return new java.text.SimpleDateFormat("HH:mm", java.util.Locale.US)
                .format(new java.util.Date());
    }

    // ==================== 通知 ====================

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            NotificationChannel ch = new NotificationChannel(CH_ID, "车辆同步",
                    NotificationManager.IMPORTANCE_LOW);
            ch.setShowBadge(false);
            ch.enableVibration(false);
            ch.setSound(null, null);
            nm.createNotificationChannel(ch);
        }
    }

    private Notification buildNotification(String text) {
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CH_ID)
                : new Notification.Builder(this);
        b.setContentTitle("雅迪里程")
                .setContentText(text)
                .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
                .setContentIntent(pi)
                .setOngoing(true)
                .setPriority(Notification.PRIORITY_LOW);
        return b.build();
    }

    private void updateNotification(String text) {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        nm.notify(NOTI_ID, buildNotification(text));
    }

    @Override
    public void onDestroy() {
        if (tick != null) h.removeCallbacks(tick);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    // ==================== 启动/停止辅助 ====================

    public static void start(Context c) {
        Intent i = new Intent(c, SyncService.class).setAction(ACTION_START);
        if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i);
        else c.startService(i);
    }

    public static void stop(Context c) {
        c.stopService(new Intent(c, SyncService.class));
    }

    public static void syncNow(Context c) {
        Intent i = new Intent(c, SyncService.class).setAction(ACTION_SYNC_NOW);
        if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i);
        else c.startService(i);
    }
}
