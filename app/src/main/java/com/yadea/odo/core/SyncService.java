package com.yadea.odo.core;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.widget.Toast;

import com.yadea.odo.MainActivity;
import com.yadea.odo.data.OdoStore;
import com.yadea.odo.ui.SnapshotUi;
import com.yadea.odo.widget.OdoWidget;

/**
 * 前台同步与控车服务（4 态事件驱动 + 息屏精确闹钟）：
 * 1. 开机高频：已开机且在线（容忍 1 次偶发失败）-> 按用户高频间隔（默认 30 秒，可选 30/60/120 秒）。
 * 2. 驻车守候：走近连车（ACL_CONNECTED）但暂未开机 -> 前 5 分钟每 20 秒轻探，捕获延迟拧钥匙/物理开机。
 * 3. 关机值守：超过守候窗仍关机 -> 常规低频（用户设的 15/30/60 分钟）。
 * 4. 离车休眠：启动保护期外蓝牙断开（过滤 8 秒内自身短连回声）或连续 >=2 次连接超时 -> 停高频并退避。
 *
 * 稳定性闭环：
 * - 息屏唤醒：使用精确闹钟 setExactAndAllowWhileIdle + SyncAlarmReceiver + 同步期间短暂 PARTIAL_WAKE_LOCK（完即释）。
 * - 通道冲突：遇 status=133 / 瞬断 / 写失败，不误计离车退避，自动错峰 4 秒 / 8 秒重试最多 2 次。
 * - 控车闭环：开机 3E 成功后立刻切入高频并在 2.5s / 5.5s / 8.5s 最多补刷 3 次直至拿到真实电量；关机/锁车后 2 秒确认关机停高频。
 */
public class SyncService extends Service {

    public static final String ACTION_START    = "com.yadea.odo.START";
    public static final String ACTION_STOP     = "com.yadea.odo.STOP";
    public static final String ACTION_SYNC_NOW = "com.yadea.odo.SYNC_NOW";
    public static final String ACTION_TICK     = "com.yadea.odo.TICK";
    public static final String ACTION_CMD            = "com.yadea.odo.CMD";
    public static final String ACTION_WIDGET_SETTING = "com.yadea.odo.WIDGET_SETTING";

    public static final String EXTRA_CMD_CODE      = "cmd_code";
    public static final String EXTRA_CMD_LABEL     = "cmd_label";
    public static final String EXTRA_SETTING_NAME  = "setting_name";
    public static final String EXTRA_EXPLICIT_BOOL = "explicit_bool";

    private static final String CH_ID = "yadea_sync";
    private static final int NOTI_ID = 1001;
    private static final int REQ_ALARM = 2001;

    /** 走近连车（ACL_CONNECTED）触发快刷延迟（避开小米车钥匙刚连时的鉴权窗口） */
    private static final long ACL_DELAY_MS = 3500L;
    /** 自身短连断开后的回声保护窗，防止 gatt.close() 触发的 ACL_DISCONNECTED 误停高频 */
    private static final long SELF_ACL_ECHO_MS = 8_000L;
    /** 走近连车后的驻车守候窗时长（5 分钟内每 20 秒轻探一次是否物理开机） */
    private static final long STANDBY_WINDOW_MS = 5 * 60_000L;
    /** 同步期间单次 WakeLock 最长兜底持有时间（任务结束立即释放） */
    private static final long WAKE_TIMEOUT_MS = 25_000L;

    private static final Object WL_LOCK = new Object();
    private static PowerManager.WakeLock wakeLock;
    /** 驻车守候到期时间（elapsedRealtime），静态可读便于「我的」页展示当前调度模式 */
    private static volatile long standbyUntilElapsed = 0L;

    private final Handler h = new Handler(Looper.getMainLooper());
    private enum Trigger { TIMER, ACL, MANUAL }
    private final Runnable tick = () -> doSync(Trigger.TIMER, 0);
    private final Runnable aclSync = () -> doSync(Trigger.ACL, 0);
    private Runnable pendingRetry;
    private Runnable pendingPostCmd;
    private AutoMeterTime autoMeter;
    private SyncManager.SettingSession meterSession;
    private boolean stopped, scheduled, aclRegistered;
    private long lastMotionElapsedMs;
    private double lastMotionOdo = -1;
    private final AclStartupGuard aclGuard = new AclStartupGuard();
    private String notificationText = "准备中";

    private final android.content.SharedPreferences.OnSharedPreferenceChangeListener changes =
            (prefs, key) -> {
                if (stopped) return;
                if (OdoStore.AUTO_METER_MAC.equals(key) || "mac".equals(key) || "auto".equals(key)) {
                    cancelAutoMeter();
                }
                if ("notify".equals(key) || "name".equals(key)) updateNotification(notificationText);
                if (scheduled && ("last_sync".equals(key) || "interval".equals(key)
                        || "high_freq_sec".equals(key) || "backoff".equals(key)
                        || "power_on".equals(key) || "loc_track".equals(key) || "loc_mode".equals(key))) {
                    if ("power_on".equals(key)) {
                        if (OdoStore.vehiclePowerOn(SyncService.this)) {
                            if (lastMotionElapsedMs <= 0L) lastMotionElapsedMs = SystemClock.elapsedRealtime();
                        } else {
                            lastMotionElapsedMs = 0L;
                            lastMotionOdo = -1;
                        }
                    }
                    schedule();
                }
            };

    /** 监听系统蓝牙 ACL 连接/断开事件（0 耗电硬件唤醒）：近车秒启守候，离车秒停高频。 */
    private final BroadcastReceiver aclReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (stopped || intent == null) return;
            String act = intent.getAction();
            boolean connected = BluetoothDevice.ACTION_ACL_CONNECTED.equals(act);
            boolean disconnected = BluetoothDevice.ACTION_ACL_DISCONNECTED.equals(act);
            if (!connected && !disconnected) return;

            String targetMac = OdoStore.mac(SyncService.this);
            if (targetMac.isEmpty()) return;
            BluetoothDevice dev = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
            if (dev == null || dev.getAddress() == null || !targetMac.equalsIgnoreCase(dev.getAddress())) return;

            if (SyncManager.get().isSelfBleActiveOrRecent(connected ? 6_000L : SELF_ACL_ECHO_MS)) {
                if (disconnected) LogBus.add("SYNC", "收到蓝牙断开广播（自身短连回声，保持当前调度）");
                return;
            }
            // 短时断连可以保留车况快刷，但不能沿用断开前的校时请求。
            if (disconnected) cancelAutoMeter();
            if (connected && !OdoStore.autoSync(SyncService.this)) return;
            AclStartupGuard.Action action = aclGuard.onEvent(connected, SystemClock.elapsedRealtime());
            if (action == AclStartupGuard.Action.KEEP_SCHEDULE) {
                if (disconnected) LogBus.add("SYNC", "近车 30 秒内蓝牙断开，保留车况读取计划");
                return;
            }
            if (action == AclStartupGuard.Action.START_PROBE) {
                cancelAutoMeter();
                if (OdoStore.autoMeterTime(SyncService.this)) {
                    autoMeter = new AutoMeterTime(targetMac, () -> meterAllowed(targetMac));
                }
                acquireWakeLock(SyncService.this, WAKE_TIMEOUT_MS);
                enterStandbyWindow();
                OdoStore.resetFail(SyncService.this);
                if (!OdoStore.hasParkLoc(SyncService.this)) {
                    OdoStore.Snap curSnap = OdoStore.read(SyncService.this);
                    LocationTracker.captureAnchor(SyncService.this,
                            curSnap.valid ? curSnap.odo : -1,
                            curSnap.valid ? curSnap.soc : -1,
                            0, com.yadea.odo.data.OdoDb.TrackPoint.SRC_BLE_SYNC, false);
                }
                LogBus.add("SYNC", "检测到车辆蓝牙已连接，开启 5 分钟驻车守候并于 3.5 秒后快刷");
                h.removeCallbacks(aclSync);
                h.postDelayed(aclSync, ACL_DELAY_MS);
                return;
            }

            boolean wasPowerOn = OdoStore.vehiclePowerOn(SyncService.this);
            LogBus.add("SYNC", "检测到车辆蓝牙已断开，立即停止高频同步并切入离车休眠");
            standbyUntilElapsed = 0L;
            lastMotionElapsedMs = 0L;
            lastMotionOdo = -1;
            cancelPendingTasks();
            LocationTracker.setRidingTracking(SyncService.this, false);
            if (wasPowerOn) {
                OdoStore.Snap curSnap = OdoStore.read(SyncService.this);
                LocationTracker.captureAnchor(SyncService.this,
                        curSnap.valid ? curSnap.odo : -1,
                        curSnap.valid ? curSnap.soc : -1,
                        0, com.yadea.odo.data.OdoDb.TrackPoint.SRC_PARK_STOP, true);
            }
            OdoStore.setVehiclePowerOn(SyncService.this, false);
            SyncManager.markVehicleOff(SyncService.this);
            OdoStore.setLastSync(SyncService.this, false);
            OdoStore.setState(SyncService.this, "未连接");
            OdoWidget.refresh(SyncService.this);
            if (OdoStore.autoSync(SyncService.this)) schedule();
            releaseWakeLock();
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        if (!canConnect(this)) {
            stopped = true;
            stopSelf();
            return;
        }
        Protocol.load(this);
        LogBus.init(this);
        OdoStore.ensurePlaceCacheVersion(this);
        createChannel();
        OdoStore.registerListener(this, changes);
        registerAclReceiver();
        startForeground(NOTI_ID, buildNotification("准备中"));
        SyncManager.get().reparseStored(this);
    }

    private void registerAclReceiver() {
        if (aclRegistered) return;
        try {
            IntentFilter f = new IntentFilter();
            f.addAction(BluetoothDevice.ACTION_ACL_CONNECTED);
            f.addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED);
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(aclReceiver, f, Context.RECEIVER_EXPORTED);
            else registerReceiver(aclReceiver, f);
            aclRegistered = true;
        } catch (Exception e) {
            LogBus.add("SYNC", "注册蓝牙连接监听失败：" + e.getMessage());
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null && intent.getAction() != null ? intent.getAction() : ACTION_START;
        boolean manual = ACTION_SYNC_NOW.equals(action);
        boolean isCmd = ACTION_CMD.equals(action);
        boolean isWidgetSetting = ACTION_WIDGET_SETTING.equals(action);
        boolean isTick = ACTION_TICK.equals(action);

        if (stopped || ACTION_STOP.equals(action) || !canConnect(this) || OdoStore.mac(this).isEmpty()) {
            stopped = true;
            cancelAlarm();
            cancelPendingTasks();
            releaseWakeLock();
            stopSelf();
            return START_NOT_STICKY;
        }
        if (!manual && !isCmd && !isWidgetSetting && !OdoStore.autoSync(this)) {
            stopped = true;
            cancelAlarm();
            cancelPendingTasks();
            releaseWakeLock();
            stopSelf();
            return START_NOT_STICKY;
        }

        if (isWidgetSetting) {
            String name = intent.getStringExtra(EXTRA_SETTING_NAME);
            int exp = intent.getIntExtra(EXTRA_EXPLICIT_BOOL, -1);
            Boolean explicit = exp == 1 ? Boolean.TRUE : exp == 0 ? Boolean.FALSE : null;
            doWidgetSetting(name, explicit);
            return OdoStore.autoSync(this) ? START_STICKY : START_NOT_STICKY;
        }
        if (isCmd) {
            int code = intent.getIntExtra(EXTRA_CMD_CODE, -1);
            String label = intent.getStringExtra(EXTRA_CMD_LABEL);
            doCommand(code, label == null ? "车控" : label);
            return OdoStore.autoSync(this) ? START_STICKY : START_NOT_STICKY;
        }
        if (manual) {
            doSync(Trigger.MANUAL, 0);
            return OdoStore.autoSync(this) ? START_STICKY : START_NOT_STICKY;
        }
        if (isTick) {
            doSync(Trigger.TIMER, 0);
            return START_STICKY;
        }
        schedule();
        return START_STICKY;
    }

    private void enterStandbyWindow() {
        standbyUntilElapsed = SystemClock.elapsedRealtime() + STANDBY_WINDOW_MS;
    }

    public static boolean isStandbyActive() {
        return standbyUntilElapsed > 0 && SystemClock.elapsedRealtime() < standbyUntilElapsed;
    }

    private void cancelPendingTasks() {
        cancelAutoMeter();
        h.removeCallbacks(aclSync);
        if (pendingRetry != null) { h.removeCallbacks(pendingRetry); pendingRetry = null; }
        if (pendingPostCmd != null) { h.removeCallbacks(pendingPostCmd); pendingPostCmd = null; }
    }

    private boolean meterAllowed(String vehicle) {
        return !stopped && canConnect(this) && OdoStore.autoSync(this) && OdoStore.autoMeterTime(this)
                && vehicle.equalsIgnoreCase(OdoStore.mac(this));
    }

    private void cancelAutoMeter() {
        if (autoMeter != null) autoMeter.cancel();
        autoMeter = null;
        if (meterSession != null) {
            meterSession.cancel();
            meterSession = null;
            releaseWakeLock();
        }
    }

    /** 车况已保存、下次同步已排期后才校时。独立会话失败不计入离车退避。 */
    private boolean startAutoMeter(AutoMeterTime request, TtpParser.Snap sample) {
        if (request == null || request != autoMeter || meterSession != null
                || pendingPostCmd != null || SyncManager.get().busy()) return false;
        MeterTimeChange change = request.take(sample);
        if (change == null) {
            autoMeter = null;
            return false;
        }
        acquireWakeLock(this, WAKE_TIMEOUT_MS);
        SyncManager.SettingSession started = SyncManager.get().syncMeterOnConnect(
                this, request.vehicle, change, (ok, message, ignored) -> {
                    if (autoMeter != request) return;
                    autoMeter = null;
                    meterSession = null;
                    LogBus.add("SYNC", "连车自动校时 · " + message);
                    releaseWakeLock();
                });
        // 车型校验失败可能在调用返回前同步结束。
        if (autoMeter == request) meterSession = started;
        return true;
    }

    private void schedule() {
        if (stopped) return;
        h.removeCallbacks(tick);
        cancelAlarm();
        if (!OdoStore.autoSync(this) || !canConnect(this) || OdoStore.mac(this).isEmpty()) {
            stopSelf();
            return;
        }
        boolean lastOk = OdoStore.lastSyncOk(this);
        boolean powerOn = OdoStore.vehiclePowerOn(this);
        int fails = OdoStore.failCount(this);
        if (powerOn) {
            standbyUntilElapsed = 0L; // 已开机直接走高频，不再需要守候窗
            if (lastMotionElapsedMs <= 0L) lastMotionElapsedMs = SystemClock.elapsedRealtime();
        } else {
            lastMotionElapsedMs = 0L;
            lastMotionOdo = -1;
        }
        boolean standby = isStandbyActive();

        int delaySec = OdoStore.smartDelaySec(
                OdoStore.intervalMin(this), OdoStore.highFreqSec(this),
                fails, OdoStore.backoff(this), lastOk, powerOn, standby);
        long delayMs = delaySec * 1000L;

        // 仅在「完整轨迹档 + 开机高频且未连续静止满 90 秒」时保持 GNSS 监听；长停/仅停车位档/关机立即释放卫星
        boolean listenGnss = OdoStore.shouldListenRideGnss(
                OdoStore.rideTrackEnabled(this), powerOn, lastOk, fails,
                lastMotionElapsedMs, SystemClock.elapsedRealtime());
        LocationTracker.setRidingTracking(this, listenGnss);

        // 精确闹钟（息屏准时唤醒）+ Handler 亮屏兜底
        armAlarm(delayMs);
        h.postDelayed(tick, delayMs + 8_000L);
        scheduled = true;

        updateNotification(formatScheduleNote(this, delaySec, lastOk, powerOn, fails, standby));
    }

    private static String formatScheduleNote(Context c, int delaySec, boolean lastOk,
                                             boolean powerOn, int fails, boolean standby) {
        String mode;
        if (powerOn && (lastOk || fails <= 1)) mode = "开机高频";
        else if (standby && !powerOn && (lastOk || fails <= 1)) mode = "驻车守候";
        else if (lastOk && !powerOn) mode = "关机值守";
        else mode = "离车退避";
        String span = delaySec < 60 ? (delaySec + " 秒")
                : (delaySec % 60 == 0 ? (delaySec / 60) + " 分钟" : delaySec + " 秒");
        return mode + " · " + span + "后同步";
    }

    /** 供「我的 → 智能同步」实时展示当前所处调度态 */
    public static String currentModeDesc(Context c) {
        if (!OdoStore.autoSync(c)) return "已关闭";
        boolean lastOk = OdoStore.lastSyncOk(c);
        boolean powerOn = OdoStore.vehiclePowerOn(c);
        int fails = OdoStore.failCount(c);
        boolean standby = isStandbyActive();
        int sec = OdoStore.smartDelaySec(
                OdoStore.intervalMin(c), OdoStore.highFreqSec(c),
                fails, OdoStore.backoff(c), lastOk, powerOn, standby);
        String span = sec < 60 ? (sec + " 秒") : (sec / 60) + " 分钟";
        if (powerOn && (lastOk || fails <= 1)) return "开机高频（" + span + "）";
        if (standby && !powerOn && (lastOk || fails <= 1)) return "驻车守候（" + span + "）";
        if (lastOk && !powerOn) return "关机值守（" + span + "）";
        return "离车退避（" + span + "）";
    }

    private void armAlarm(long delayMs) {
        try {
            AlarmManager am = (AlarmManager) getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            PendingIntent pi = alarmPendingIntent();
            long triggerAt = SystemClock.elapsedRealtime() + delayMs;
            if (canScheduleExactAlarms(this)) {
                am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi);
            } else {
                am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi);
            }
        } catch (SecurityException se) {
            // 系统回收精确闹钟权限时平滑回退，避免崩溃
            try {
                AlarmManager am = (AlarmManager) getSystemService(Context.ALARM_SERVICE);
                if (am != null) {
                    am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP,
                            SystemClock.elapsedRealtime() + delayMs, alarmPendingIntent());
                }
            } catch (Exception ignored) {}
        } catch (Exception e) {
            LogBus.add("SYNC", "设置息屏定时失败，回退 Handler：" + e.getMessage());
        }
    }

    private void cancelAlarm() {
        try {
            AlarmManager am = (AlarmManager) getSystemService(Context.ALARM_SERVICE);
            if (am != null) am.cancel(alarmPendingIntent());
        } catch (Exception ignored) {}
    }

    private PendingIntent alarmPendingIntent() {
        Intent i = new Intent(this, SyncAlarmReceiver.class).setAction(ACTION_TICK);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getBroadcast(this, REQ_ALARM, i, flags);
    }

    private void doSync(Trigger trigger, int conflictRetry) {
        boolean silent = trigger != Trigger.MANUAL;
        if (meterSession != null) {
            if (silent || meterSession.pendingConfirmation()) {
                if (!silent) showToast("仪表校时正在核对，请稍后再试");
                if (OdoStore.autoSync(this)) schedule();
                return;
            }
            cancelAutoMeter();
        }
        final AutoMeterTime meter = trigger == Trigger.ACL ? autoMeter : null;
        h.removeCallbacks(tick);
        if (pendingRetry != null) { h.removeCallbacks(pendingRetry); pendingRetry = null; }
        cancelAlarm();
        scheduled = false;
        if (stopped || (silent && !OdoStore.autoSync(this)) || !canConnect(this)) {
            releaseWakeLock();
            stopSelf();
            return;
        }
        if (SyncManager.get().busy()) {
            LogBus.add("SYNC", "跳过读取，蓝牙忙，来源=" + trigger);
            if (OdoStore.autoSync(this)) schedule();
            releaseWakeLock();
            return;
        }
        acquireWakeLock(this, WAKE_TIMEOUT_MS);
        updateNotification(conflictRetry > 0 ? "冲突重试中（" + conflictRetry + "/2）…" : "同步中…");

        final boolean canConflictRetry = conflictRetry < 2;
        LogBus.add("SYNC", "读取车况，来源=" + trigger + "，重试次数=" + conflictRetry);
        SyncManager.get().sync(this, canConflictRetry, (ok, msg, snap) -> {
            if (!ok && canConflictRetry && OdoStore.isConflictError(msg)) {
                long waitMs = conflictRetry == 0 ? 4_000L : 8_000L;
                int nextAttempt = conflictRetry + 1;
                LogBus.add("SYNC", "通道冲突（" + msg + "），" + (waitMs / 1000) + " 秒后错峰重试（" + nextAttempt + "/2）");
                updateNotification("通道冲突，" + (waitMs / 1000) + " 秒后重试…");
                if (ok && snap != null && snap.valid) {
                boolean moved = (snap.speedKnown() && snap.speed > 0)
                        || (lastMotionOdo > 0 && snap.odo - lastMotionOdo >= 0.05);
                if (moved || lastMotionOdo <= 0) {
                    if (moved || OdoStore.vehiclePowerOn(this)) {
                        if (moved || lastMotionElapsedMs <= 0L) {
                            lastMotionElapsedMs = SystemClock.elapsedRealtime();
                        }
                    }
                    lastMotionOdo = snap.odo;
                }
            }
            if (!silent || OdoWidget.isSyncing()) {
                    OdoWidget.showSyncing(this, "重试同步…");
                }
                acquireWakeLock(this, waitMs + WAKE_TIMEOUT_MS);
                pendingRetry = () -> {
                    pendingRetry = null;
                    doSync(trigger, nextAttempt);
                };
                h.postDelayed(pendingRetry, waitMs);
                return;
            }

            if (ok && snap != null && snap.valid) {
                boolean moved = (snap.speedKnown() && snap.speed > 0)
                        || (lastMotionOdo > 0 && snap.odo - lastMotionOdo >= 0.05);
                if (moved || lastMotionOdo <= 0) {
                    if (moved || OdoStore.vehiclePowerOn(this)) {
                        if (moved || lastMotionElapsedMs <= 0L) {
                            lastMotionElapsedMs = SystemClock.elapsedRealtime();
                        }
                    }
                    lastMotionOdo = snap.odo;
                }
            }
            if (!silent || OdoWidget.isSyncing()) {
                OdoWidget.showResult(this, ok, ok ? "已更新" : OdoWidget.shortFailLabel(msg));
            }
            if (!silent && !ok) showToast("同步失败：" + msg);
            if (OdoStore.autoSync(this)) schedule();
            else stopSelf();
            if (ok && startAutoMeter(meter, snap)) return;
            releaseWakeLock();
        });
    }

    private void doCommand(int code, String label) {
        byte[] cmd = code >= 0 ? Protocol.cmd(code) : null;
        if (cmd == null) {
            if (OdoStore.autoSync(this)) schedule();
            else stopSelf();
            return;
        }
        if (meterSession != null && !meterSession.pendingConfirmation()) cancelAutoMeter();
        if (SyncManager.get().busy()) {
            showToast("蓝牙正在使用，请稍后再试");
            return;
        }
        cancelPendingTasks();
        acquireWakeLock(this, WAKE_TIMEOUT_MS);

        if (code == 0x0E) {
            // 手动关机：先同步一次最新车况（里程/电量/停车位落库），成功与否都继续执行关机
            LogBus.add("SYNC", "手动关机前先同步一次车况");
            updateNotification("关机前同步车况…");
            OdoWidget.showSyncing(this, "关机前同步…");
            SyncManager.get().sync(this, true, (ok, msg, snap) -> {
                LogBus.add("SYNC", "关机前同步" + (ok ? "成功" : "失败：" + msg) + "，随后执行关机");
                if (stopped) { releaseWakeLock(); return; }
                sendCommandNow(cmd, code, label);
            });
            return;
        }
        sendCommandNow(cmd, code, label);
    }

    /** 处理来自桌面小部件的车辆设置快捷切换（含零速检查与连续 2 帧回读确认） */
    private void doWidgetSetting(String settingName, Boolean explicitTarget) {
        VehicleSettings setting = null;
        if (settingName != null) {
            try { setting = VehicleSettings.valueOf(settingName); } catch (IllegalArgumentException ignored) {}
        }
        if (setting == null || setting == VehicleSettings.PASSWORD || setting == VehicleSettings.SHUTDOWN) {
            if (OdoStore.autoSync(this)) schedule();
            else stopSelf();
            return;
        }
        if (meterSession != null && !meterSession.pendingConfirmation()) cancelAutoMeter();
        if (SyncManager.get().busy()) {
            showToast("蓝牙正在使用，请稍后再试");
            return;
        }
        String mac = OdoStore.mac(this);
        if (mac.isEmpty()) return;

        cancelPendingTasks();
        acquireWakeLock(this, WAKE_TIMEOUT_MS);
        String verb = setting == VehicleSettings.CLOCK ? "正在校时…"
                : explicitTarget != null ? ("正在" + (explicitTarget ? "开启" : "关闭") + setting.title + "…")
                : ("正在设置" + setting.title + "…");
        updateNotification(verb);
        OdoWidget.showSyncing(this, verb);

        final VehicleSettings targetSetting = setting;
        SyncManager.Result cb = (ok, msg, snap) -> {
            if (ok) {
                OdoWidget.showResult(this, true, compactSettingOk(targetSetting, msg));
            } else {
                OdoWidget.showResult(this, false, compactSettingFail(msg));
                showToast(msg);
            }
            if (OdoStore.autoSync(this)) schedule();
            else stopSelf();
            releaseWakeLock();
        };

        if (explicitTarget != null && setting != VehicleSettings.CLOCK
                && setting != VehicleSettings.GUARD && setting != VehicleSettings.VOLUME) {
            if (setting == VehicleSettings.LIGHT) {
                SyncManager.get().setAutoLight(this, mac, explicitTarget, cb);
            } else {
                SyncManager.get().setSwitchSetting(this, mac, setting, explicitTarget, cb);
            }
        } else {
            SyncManager.get().toggleWidgetSetting(this, mac, setting, cb);
        }
    }

    private static String compactSettingOk(VehicleSettings s, String msg) {
        if (msg == null || msg.isEmpty()) return s.title + "已更新";
        if (s == VehicleSettings.CLOCK) return "时间已同步";
        String clean = msg.replace("，车机已确认", "").replace("车机已确认，", "");
        return clean.length() <= 10 ? clean : (s.title + "已更新");
    }

    private static String compactSettingFail(String msg) {
        if (msg == null || msg.isEmpty()) return "设置失败";
        if (msg.contains("车速为零") || msg.contains("停车")) return "行驶中不可设";
        if (msg.contains("先开机") || msg.contains("未上报")) return "请先开机";
        if (msg.contains("固件") || msg.contains("型号")) return "需先刷新车型";
        if (msg.contains("未确认")) return "结果待刷新";
        return OdoWidget.shortFailLabel(msg);
    }

    /** 真正下发 3E 车控指令并处理开机补刷 / 关机确认等后续状态机 */
    private void sendCommandNow(byte[] cmd, int code, String label) {
        acquireWakeLock(this, WAKE_TIMEOUT_MS);
        updateNotification("正在执行：" + label);
        OdoWidget.showSyncing(this, "正在" + label + "…");

        final boolean isPowerOn = (code == 0x04);
        final boolean isPowerOffOrLock = (code == 0x0E || code == 0x01);

        SyncManager.get().command(this, cmd, (ok, msg, snap) -> {
            if (!ok) {
                OdoWidget.showResult(this, false, label + "失败");
                showToast(label + "失败：" + msg);
                if (OdoStore.autoSync(this)) schedule();
                else stopSelf();
                releaseWakeLock();
                return;
            }

            if (isPowerOn) {
                // 开机指令成功：立刻按高频排期，同时多重试补刷车况直到车机吐出真实电量
                standbyUntilElapsed = 0L;
                if (OdoStore.autoSync(this)) schedule();
                boolean gotSoc = snap != null && snap.valid && snap.socKnown();
                if (gotSoc) {
                    OdoWidget.showResult(this, true, "已开机");
                    releaseWakeLock();
                } else {
                    LogBus.add("SYNC", "开机指令已发送，2.5 秒后开始补刷车况（最多 3 次等待电量就绪）");
                    OdoWidget.showSyncing(this, "已开机·读电量…");
                    schedulePostPowerOnSync(1, 2500L);
                }
                return;
            }

            if (isPowerOffOrLock) {
                standbyUntilElapsed = 0L;
                OdoWidget.showResult(this, true, label + "已发送");
                if (OdoStore.autoSync(this)) schedule();
                // 关机/锁车后 2 秒静默补刷一次确认状态
                schedulePostPowerOffConfirm();
                return;
            }

            OdoWidget.showResult(this, true, label + "已发送");
            if (OdoStore.autoSync(this)) schedule();
            else stopSelf();
            releaseWakeLock();
        });
    }

    /** 开机成功后自动补刷车况（第 2.5s / 5.5s / 8.5s，最多 3 次），拿到真实电量立即结束 */
    private void schedulePostPowerOnSync(final int attempt, long delayMs) {
        if (stopped) { releaseWakeLock(); return; }
        acquireWakeLock(this, delayMs + WAKE_TIMEOUT_MS);
        pendingPostCmd = () -> {
            pendingPostCmd = null;
            if (stopped || !canConnect(this)) { releaseWakeLock(); return; }
            if (SyncManager.get().busy()) {
                if (attempt < 3) schedulePostPowerOnSync(attempt + 1, 2500L);
                else { OdoWidget.showResult(this, true, "已开机"); releaseWakeLock(); }
                return;
            }
            LogBus.add("SYNC", "开机后自动补刷车况（第 " + attempt + "/3 次）");
            updateNotification("开机补刷车况（" + attempt + "/3）…");
            SyncManager.get().sync(this, true, (ok, msg, snap) -> {
                boolean gotFull = ok && snap != null && snap.valid && snap.socKnown();
                if (gotFull) {
                    LogBus.add("SYNC", "开机后已读取到完整车况与电量");
                    OdoWidget.showResult(this, true, "已开机");
                    if (OdoStore.autoSync(this)) schedule();
                    else stopSelf();
                    releaseWakeLock();
                    return;
                }
                if (attempt < 3) {
                    LogBus.add("SYNC", "开机补刷未取齐电量（" + msg + "），3 秒后重试");
                    schedulePostPowerOnSync(attempt + 1, 3000L);
                } else {
                    OdoWidget.showResult(this, true, "已开机");
                    if (OdoStore.autoSync(this)) schedule();
                    else stopSelf();
                    releaseWakeLock();
                }
            });
        };
        h.postDelayed(pendingPostCmd, delayMs);
    }

    /** 关机/锁车后 2 秒静默确认一次车况，确保状态栏刷新为已关机并停高频 */
    private void schedulePostPowerOffConfirm() {
        if (stopped) { releaseWakeLock(); return; }
        acquireWakeLock(this, 2000L + WAKE_TIMEOUT_MS);
        pendingPostCmd = () -> {
            pendingPostCmd = null;
            if (stopped || !canConnect(this) || SyncManager.get().busy()) { releaseWakeLock(); return; }
            SyncManager.get().sync(this, true, (ok, msg, snap) -> {
                if (OdoStore.autoSync(this)) schedule();
                else stopSelf();
                releaseWakeLock();
            });
        };
        h.postDelayed(pendingPostCmd, 2000L);
    }

    private void showToast(String m) {
        h.post(() -> Toast.makeText(getApplicationContext(), m, Toast.LENGTH_SHORT).show());
    }

    public static boolean hasConnectPermission(Context c) {
        return canConnect(c);
    }

    private static boolean canConnect(Context c) {
        return Build.VERSION.SDK_INT < 31 || c.checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT)
                == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    /** 检查是否已加入系统电池优化白名单（小米需设为「无限制」才能在息屏稳跑 30 秒高频） */
    public static boolean isBatteryOptimizationIgnored(Context c) {
        try {
            PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
            return pm != null && pm.isIgnoringBatteryOptimizations(c.getPackageName());
        } catch (Exception e) {
            return false;
        }
    }

    /** 检查是否允许发送精确闹钟（Android 12+） */
    public static boolean canScheduleExactAlarms(Context c) {
        if (Build.VERSION.SDK_INT < 31) return true;
        try {
            AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            return am != null && am.canScheduleExactAlarms();
        } catch (Exception e) {
            return false;
        }
    }

    /** 申请一把带硬超时上限的非引用计数 PARTIAL_WAKE_LOCK，保证息屏 BLE 同步不被中途冻结 */
    static void acquireWakeLock(Context c, long timeoutMs) {
        synchronized (WL_LOCK) {
            try {
                if (wakeLock == null) {
                    PowerManager pm = (PowerManager) c.getApplicationContext().getSystemService(Context.POWER_SERVICE);
                    if (pm == null) return;
                    wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "yadea:sync");
                    wakeLock.setReferenceCounted(false);
                }
                wakeLock.acquire(Math.max(5_000L, Math.min(timeoutMs, 60_000L)));
            } catch (Exception ignored) {}
        }
    }

    static void releaseWakeLock() {
        synchronized (WL_LOCK) {
            try {
                if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
            } catch (Exception ignored) {}
        }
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

        String title = OdoStore.name(this);
        OdoStore.Snap s = OdoStore.read(this);
        if (OdoStore.notify(this) && s.valid) {
            String soc = SnapshotUi.hasSoc(s) ? (SnapshotUi.cachedSoc(s) ? "上次电量 " : "电量 ")
                    + SnapshotUi.soc(s) : "电量未知";
            title = String.format(java.util.Locale.US, "%s · %.1f km · %s", OdoStore.name(this), s.odo, soc);
            text = SnapshotUi.time(s.time) + " 更新 · " + text;
        }
        Notification.Builder b = new Notification.Builder(this, CH_ID);
        b.setContentTitle(title)
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setOnlyAlertOnce(true)
                .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
                .setContentIntent(pi)
                .setOngoing(true)
                .setPriority(Notification.PRIORITY_LOW);
        return b.build();
    }

    private void updateNotification(String text) {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        notificationText = text;
        nm.notify(NOTI_ID, buildNotification(text));
    }

    @Override
    public void onDestroy() {
        stopped = true;
        h.removeCallbacks(tick);
        cancelPendingTasks();
        cancelAlarm();
        LocationTracker.setRidingTracking(this, false);
        releaseWakeLock();
        OdoStore.unregisterListener(this, changes);
        if (aclRegistered) {
            try { unregisterReceiver(aclReceiver); } catch (Exception ignored) {}
            aclRegistered = false;
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    // ==================== 启动/停止/直控辅助 ====================

    public static void start(Context c) {
        if (!canConnect(c) || OdoStore.mac(c).isEmpty() || !OdoStore.autoSync(c)) return;
        startIntent(c, new Intent(c, SyncService.class).setAction(ACTION_START));
    }

    public static void stop(Context c) {
        standbyUntilElapsed = 0L;
        c.stopService(new Intent(c, SyncService.class));
    }

    static void triggerTick(Context c) {
        if (!canConnect(c) || OdoStore.mac(c).isEmpty() || !OdoStore.autoSync(c)) {
            releaseWakeLock();
            return;
        }
        if (!startIntent(c, new Intent(c, SyncService.class).setAction(ACTION_TICK))) {
            releaseWakeLock();
        }
    }

    public static boolean syncNow(Context c) {
        if (!canConnect(c) || OdoStore.mac(c).isEmpty()) return false;
        return startIntent(c, new Intent(c, SyncService.class).setAction(ACTION_SYNC_NOW));
    }

    public static boolean sendCommand(Context c, int cmdCode, String label) {
        if (!canConnect(c) || OdoStore.mac(c).isEmpty()) return false;
        Intent i = new Intent(c, SyncService.class)
                .setAction(ACTION_CMD)
                .putExtra(EXTRA_CMD_CODE, cmdCode)
                .putExtra(EXTRA_CMD_LABEL, label);
        return startIntent(c, i);
    }

    public static boolean sendWidgetSetting(Context c, VehicleSettings setting, Boolean explicitTarget) {
        if (setting == null || !canConnect(c) || OdoStore.mac(c).isEmpty()) return false;
        Intent i = new Intent(c, SyncService.class)
                .setAction(ACTION_WIDGET_SETTING)
                .putExtra(EXTRA_SETTING_NAME, setting.name())
                .putExtra(EXTRA_EXPLICIT_BOOL, explicitTarget == null ? -1 : (explicitTarget ? 1 : 0));
        return startIntent(c, i);
    }

    private static boolean startIntent(Context c, Intent i) {
        try {
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i);
            else c.startService(i);
            return true;
        } catch (Exception e) {
            LogBus.add("SYNC", "启动同步服务失败：" + e.getMessage());
            return false;
        }
    }
}
