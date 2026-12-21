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

/**
 * 同步调度：全局只允许一个会话在跑，带超时与结果落库。
 */
public class SyncManager {

    private static final long TIMEOUT_MS = 15000;
    private static final long CMD_TIMEOUT_MS = 12000;
    private static final String RAW_SP = "yadea_raw";
    /** 车况查询没有收到通知时的提示。 */
    private static final String NO_REPLY =
            "已连接并完成握手，但未收到车况，请在车旁重试";

    public interface Result {
        void onResult(boolean ok, String msg, TtpParser.Snap snap);
    }

    private static SyncManager inst;

    public static synchronized SyncManager get() {
        if (inst == null) inst = new SyncManager();
        return inst;
    }

    private final Handler ui = new Handler(Looper.getMainLooper());
    private boolean busy;
    private volatile long lastSessionEndMs;
    private Runnable timeout;

    public boolean busy() { return busy; }

    /** 判断自身是否正在执行 BLE 会话或刚结束不久，用于过滤自身短连触发的 ACL 广播回声 */
    public boolean isSelfBleActiveOrRecent(long windowMs) {
        return busy || (lastSessionEndMs > 0 && (android.os.SystemClock.elapsedRealtime() - lastSessionEndMs) < windowMs);
    }

    /** 读车况 */
    public void sync(Context ctx, Result out) { run(ctx, Protocol.CMD_STATUS, false, false, out); }

    /** 后台同步：suppressConflictFail=true 时，遇到通道冲突先不记离车失败，交由调用方错峰重试 */
    public void sync(Context ctx, boolean suppressConflictFail, Result out) {
        run(ctx, Protocol.CMD_STATUS, false, suppressConflictFail, out);
    }

    public void refreshInfo(Context ctx, Result out) { run(ctx, Protocol.CMD_STATUS, true, false, out); }

    /** 单条指令下发（寻车/座垫/开机等），按传入的指令发送 */
    public void command(Context ctx, byte[] cmd, Result out) {
        run(ctx, cmd == null ? Protocol.CMD_STATUS : cmd, false, false, out);
    }

    /** 离开页面时也能区分尚未提交和已经提交但未收到回执。 */
    public static final class SettingSession {
        private final SettingChange change;
        private final Runnable stop;
        private SettingSession(SettingChange change, Runnable stop) {
            this.change = change;
            this.stop = stop;
        }
        public boolean pendingConfirmation() { return change.pendingConfirmation(); }
        public void cancel() { stop.run(); }
    }

    /** 只接受用户确认过的目标状态。一次连接独占同步通道，不排队、不重发。 */
    public SettingSession setAutoLight(Context ctx, String expectedMac, boolean enabled, Result out) {
        return runSetting(ctx, expectedMac, new AutoLightChange(enabled), out);
    }

    public SettingSession syncMeterTime(Context ctx, String expectedMac, Result out) {
        return runSetting(ctx, expectedMac, new MeterTimeChange(), out);
    }

    SettingSession syncMeterOnConnect(Context ctx, String expectedMac, MeterTimeChange change, Result out) {
        return runSetting(ctx, expectedMac, change, out);
    }

    public SettingSession setVehicleVolume(Context ctx, String expectedMac, int previous, int target, Result out) {
        return runSetting(ctx, expectedMac, new VehicleVolumeChange(previous, target), out);
    }

    public SettingSession setSwitchSetting(Context ctx, String expectedMac, VehicleSettings setting,
                                           boolean enabled, Result out) {
        return runSetting(ctx, expectedMac, new VehicleSwitchChange(setting, enabled), out);
    }

    public SettingSession setGuardMode(Context ctx, String expectedMac, int previous, int target, Result out) {
        return runSetting(ctx, expectedMac, new GuardModeChange(previous, target), out);
    }

    /** 桌面小部件快捷设置：连车读取实时车况并确认零速后，自动翻转开关或循环切换下一档。 */
    public SettingSession toggleWidgetSetting(Context ctx, String expectedMac, VehicleSettings setting, Result out) {
        if (setting == VehicleSettings.CLOCK) {
            return syncMeterTime(ctx, expectedMac, out);
        }
        return runSetting(ctx, expectedMac, new WidgetSettingChange(setting), out);
    }

    /** 最近一次由本应用核对过的校时回执，独立于瞬时车况，切车后不沿用。 */
    public static long lastMeterSync(Context ctx) {
        String mac = OdoStore.mac(ctx);
        android.content.SharedPreferences p = ctx.getApplicationContext()
                .getSharedPreferences(RAW_SP, Context.MODE_PRIVATE);
        return !mac.isEmpty() && mac.equalsIgnoreCase(p.getString("meterSyncMac", ""))
                ? p.getLong("meterSyncTime", 0) : 0;
    }

    private SettingSession runSetting(Context ctx, String expectedMac, SettingChange change, Result out) {
        Context app = ctx.getApplicationContext();
        String mac = OdoStore.mac(app);
        VehicleCapabilities caps = new VehicleCapabilities(!mac.isEmpty(),
                DeviceInfo.forBoundVehicle(app, DeviceInfoCodec.MODEL),
                DeviceInfo.forBoundVehicle(app, DeviceInfoCodec.FIRMWARE));
        if (busy || !mac.equalsIgnoreCase(expectedMac) || !change.supported(caps)) {
            out.onResult(false, busy ? "蓝牙正在使用，请稍后再试" : "请刷新后确认绑定车辆和固件", null);
            return new SettingSession(change, () -> {});
        }
        BleClient client = new BleClient(app);
        busy = true;
        class Operation implements BleClient.Callback {
            boolean ended;
            boolean stop() {
                if (ended) return false;
                ended = true;
                clearTimeout();
                client.abort();
                busy = false;
                lastSessionEndMs = android.os.SystemClock.elapsedRealtime();
                return true;
            }
            @Override public void onLog(String msg) {}
            @Override public void onData(TtpParser.Snap s) {
                if (!stop()) return;
                if (!mac.equalsIgnoreCase(OdoStore.mac(app)) || s == null || s != change.result()) {
                    out.onResult(false, "车辆或读数已变化，请刷新后核对", null);
                    return;
                }
                if (!save(app, s)) {
                    out.onResult(false, "车机已确认，本地保存失败，请刷新", null);
                    return;
                }
                OdoWidget.refresh(app);
                if (change instanceof MeterTimeChange) {
                    app.getSharedPreferences(RAW_SP, Context.MODE_PRIVATE).edit()
                            .putString("meterSyncMac", mac).putLong("meterSyncTime", s.time).apply();
                }
                String message = change.success();
                LogBus.add("SYNC", message);
                out.onResult(true, message, s);
            }
            @Override public void onFail(String reason) {
                if (!stop()) return;
                String msg = change.failureMessage(reason);
                LogBus.add("SYNC", change.title() + " · " + reason);
                out.onResult(false, msg, null);
            }
            @Override public void onDone() { onFail("本次未收到有效车况"); }
        }
        Operation op = new Operation();
        timeout = () -> op.onFail("读取超时，请在车旁重试");
        ui.postDelayed(timeout, TIMEOUT_MS);
        try {
            client.settingSession(mac, op, change, android.os.SystemClock.elapsedRealtime() + TIMEOUT_MS);
        } catch (SecurityException e) {
            op.onFail("请先允许附近设备权限");
        }
        return new SettingSession(change, op::stop);
    }

    private void run(Context ctx, byte[] cmd, boolean forceInfo, boolean suppressConflictFail, Result out) {
        boolean isSync = java.util.Arrays.equals(cmd, Protocol.CMD_STATUS);
        final byte[] actualCmd = cmd;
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
        final boolean withInfo = isSync && (forceInfo || DeviceInfo.shouldRead(ctx));
        final BleClient c = new BleClient(ctx);
        if (withInfo) c.wantInfo(true);
        final boolean[] settled = {false};
        // 设备信息和车况是两类数据。只有真正收到设备字段才延后下一次读取。
        final boolean[] gotInfo = {false};

        BleClient.Callback callback = new BleClient.Callback() {
            @Override public void onLog(String msg) { }

            @Override
            public void onInfo(int uuid, String value) {
                if (mac.equalsIgnoreCase(OdoStore.mac(ctx))) {
                    DeviceInfo.put(ctx, uuid, value);
                    gotInfo[0] = true;
                }
            }

            @Override
            public void onInfoDone() {
                if (gotInfo[0] && mac.equalsIgnoreCase(OdoStore.mac(ctx))) DeviceInfo.markRead(ctx);
            }

            @Override
            public void onData(TtpParser.Snap s) {
                if (settled[0]) return;
                settled[0] = true;
                clearTimeout();
                if (!mac.equalsIgnoreCase(OdoStore.mac(ctx))) {
                    done(ctx, out, false, false, false, "绑定车辆已变化，本次数据未保存", null);
                    return;
                }
                if (!isSync) {
                    if (s != null && s.valid) save(ctx, s);
                    applyCommandState(ctx, actualCmd);
                    done(ctx, out, false, false, true, "已发送", s);
                    return;
                }
                boolean saved = save(ctx, s);
                String msg = !s.valid ? "收到通知，但没有有效车况，原始数据见调试页"
                        : !saved ? "车况保存失败，请检查存储空间"
                        : s.socKnown() ? "同步成功" : "里程已更新，本次未收到电量";
                done(ctx, out, true, false, saved, msg, s);
            }

            @Override
            public void onFail(String reason) {
                if (settled[0]) return;
                settled[0] = true;
                clearTimeout();
                done(ctx, out, isSync, suppressConflictFail, false, reason, null);
            }

            @Override
            public void onDone() {
                // 读车况一定先有 onData；走到这里说明指令写成功了，但车没有回包
                if (settled[0]) return;
                settled[0] = true;
                clearTimeout();
                if (!isSync) applyCommandState(ctx, actualCmd);
                done(ctx, out, isSync, suppressConflictFail, !isSync, isSync ? NO_REPLY : "已发送", null);
            }
        };
        timeout = () -> {
            if (settled[0]) return;
            TtpParser.Snap received = isSync ? c.pendingData() : null;
            String stage = c.stage();
            c.abort();
            if (received != null) callback.onData(received);
            else callback.onFail("超时（卡在：" + stage + "），请确认车辆在附近且未被其它 App 占用");
        };
        ui.postDelayed(timeout, isSync ? TIMEOUT_MS : CMD_TIMEOUT_MS);
        try {
            c.session(mac, cmd, callback);
        } catch (SecurityException e) {
            c.abort();
            callback.onFail("请先允许附近设备权限");
        }
    }

    /** 原始通知只用于诊断。只有成功写入历史的车况才能替换首页的有效快照。 */
    private boolean save(Context ctx, TtpParser.Snap s) {
        boolean saved = false;
        if (s.valid) {
            try {
                // 历史与 CSV 只记本次实测电量，缺失时写 UNKNOWN。
                saved = OdoDb.get(ctx).insert(s.odo, s.soc, s.range, s.trip, s.speed,
                        s.time, s.raw, s.json) >= 0;
            } catch (android.database.sqlite.SQLiteException e) {
                LogBus.add("SYNC", "车况写入失败 " + e.getClass().getSimpleName());
            }
        }
        ctx.getApplicationContext().getSharedPreferences(RAW_SP, Context.MODE_PRIVATE).edit()
                .putString("mac", OdoStore.mac(ctx)).putString("raw", s.raw)
                .putLong("time", s.time).putBoolean("parsed", saved).apply();
        if (!saved) return false;

        OdoStore.Snap prevSnap = OdoStore.read(ctx);
        OdoStore.Snap st = OdoStore.fromReading(s, prevSnap);
        OdoStore.save(ctx, st);
        TtpData d = new TtpData();
        d.ts(s.time);
        TtpParser.decodeExtras(TtpParser.unhex(s.raw), d.all());
        d.putNum("odo", s.odo, 1);
        if (st.soc != TtpParser.UNKNOWN) d.putNum("soc", st.soc, 1);
        if (s.rangeKnown()) d.putNum("range", s.range, 1);
        if (s.speedKnown()) d.putNum("speed", s.speed, 1);
        if (s.tripKnown()) d.putNum("trip", s.trip, 1);
        TtpStore.save(ctx, d);

        double prevOdo = prevSnap.valid ? prevSnap.odo : -1;
        double curSpd = s.speedKnown() ? s.speed : 0;
        if (d.has("onOffStatus")) {
            boolean prevOn = OdoStore.vehiclePowerOn(ctx);
            boolean nowOn = "已开机".equals(d.get("onOffStatus"));
            OdoStore.setVehiclePowerOn(ctx, nowOn);
            boolean powerChanged = prevOn != nowOn;
            if (OdoStore.shouldCaptureSyncAnchor(powerChanged, OdoStore.hasParkLoc(ctx), prevOdo, s.odo, curSpd)) {
                int src = (!prevOn && nowOn) ? OdoDb.TrackPoint.SRC_POWER_ON
                        : (prevOn && !nowOn) ? OdoDb.TrackPoint.SRC_PARK_STOP
                        : OdoDb.TrackPoint.SRC_BLE_SYNC;
                LocationTracker.captureAnchor(ctx, s.odo,
                        s.socKnown() ? s.soc : -1,
                        s.speedKnown() ? s.speed : -1,
                        src, powerChanged);
            }
        } else if (OdoStore.shouldCaptureSyncAnchor(false, OdoStore.hasParkLoc(ctx), prevOdo, s.odo, curSpd)) {
            LocationTracker.captureAnchor(ctx, s.odo,
                    s.socKnown() ? s.soc : -1,
                    s.speedKnown() ? s.speed : -1,
                    OdoDb.TrackPoint.SRC_BLE_SYNC, false);
        }
        return true;
    }

    /** 最近一次收到的原始通知，只允许当前车辆回放。 */
    public static String lastRaw(Context ctx) {
        android.content.SharedPreferences p = ctx.getApplicationContext()
                .getSharedPreferences(RAW_SP, Context.MODE_PRIVATE);
        String mac = OdoStore.mac(ctx);
        return mac.equalsIgnoreCase(p.getString("mac", mac)) ? p.getString("raw", "") : "";
    }

    /** 不使用其他车辆的缓存，也不向前查找旧的有效模式覆盖本帧的缺报。 */
    public static String tcsReading(Context ctx, TtpData sample) {
        if (sample.ts() <= 0) return "未上报";
        TtpData measured = settingsSnapshot(ctx);
        if (sample.ts() != measured.ts()) return "未上报";
        return new VehicleCapabilities(true, DeviceInfo.forBoundVehicle(ctx, DeviceInfoCodec.MODEL),
                DeviceInfo.forBoundVehicle(ctx, DeviceInfoCodec.FIRMWARE)).tcsReading(measured.all());
    }

    /** 只读本车已保存的真实快照。旧数据无车辆标记时不推定归属，演示数据也不会混入。 */
    public static TtpData settingsSnapshot(Context ctx) {
        TtpData result = new TtpData();
        android.content.SharedPreferences p = ctx.getApplicationContext()
                .getSharedPreferences(RAW_SP, Context.MODE_PRIVATE);
        String mac = OdoStore.mac(ctx);
        long time = p.getLong("time", 0L);
        if (mac.isEmpty() || !mac.equalsIgnoreCase(p.getString("mac", ""))
                || !p.getBoolean("parsed", false) || time <= 0) return result;
        TtpParser.decodeExtras(TtpParser.unhex(p.getString("raw", "")), result.all());
        if (!result.all().isEmpty()) result.ts(time);
        return result;
    }

    /** 对升级前没读懂的原始通知使用与实时会话相同的拼包规则，保留原采集时间。 */
    public boolean reparseStored(Context ctx) {
        android.content.SharedPreferences p = ctx.getApplicationContext()
                .getSharedPreferences(RAW_SP, Context.MODE_PRIVATE);
        long time = p.getLong("time", 0L);
        if (busy || time <= 0) return false;
        OdoStore.Snap cur = OdoStore.read(ctx);
        if (p.getBoolean("parsed", false)) {
            // 同一条旧快照：修正旧车速并补解析新版扩展字段，保留原时间与电量来源，不新增历史。
            if (cur.valid && cur.time == time) {
                String raw = lastRaw(ctx);
                boolean speedFixed = false;
                if (cur.speed > 0) {
                    double speed = TtpParser.recordedSpeed(raw, cur.speed);
                    if (speed != cur.speed) {
                        cur.speed = speed;
                        OdoStore.save(ctx, cur);
                        speedFixed = true;
                    }
                }
                TtpData extra = TtpStore.read(ctx);
                boolean needExtras = raw.startsWith("59 44 ") && !extra.has("protocolVersion");
                if (speedFixed || needExtras) {
                    TtpData rebuilt = new TtpData();
                    rebuilt.ts(time);
                    TtpParser.decodeExtras(TtpParser.unhex(raw), rebuilt.all());
                    rebuilt.putNum("odo", cur.odo, 1);
                    if (cur.soc != TtpParser.UNKNOWN) rebuilt.putNum("soc", cur.soc, 1);
                    if (cur.range != TtpParser.UNKNOWN) rebuilt.putNum("range", cur.range, 1);
                    if (cur.speed != TtpParser.UNKNOWN) rebuilt.putNum("speed", cur.speed, 1);
                    if (cur.trip != TtpParser.UNKNOWN) rebuilt.putNum("trip", cur.trip, 1);
                    TtpStore.save(ctx, rebuilt);
                    if (rebuilt.has("onOffStatus")) {
                        OdoStore.setVehiclePowerOn(ctx, "已开机".equals(rebuilt.get("onOffStatus")));
                    }
                } else if (extra.has("onOffStatus")) {
                    OdoStore.setVehiclePowerOn(ctx, "已开机".equals(extra.get("onOffStatus")));
                }
            }
            return false;
        }
        if (cur.valid && cur.time >= time) return false;
        TtpParser.Snap best = StatusPackets.replay(lastRaw(ctx));
        if (best == null) return false;
        best.time = time;
        if (!save(ctx, best)) return false;
        LogBus.add("SYNC", "已补读上次的车况，保留原采集时间");
        OdoWidget.refresh(ctx);
        return true;
    }

    /** 车控成功即确认车辆在身边：清零失败并按开机/关机/锁车更新电源态，防止漏推 2A 帧卡在退避态 */
    private static void applyCommandState(Context ctx, byte[] cmd) {
        OdoStore.resetFail(ctx);
        OdoStore.setLastSync(ctx, true);
        OdoStore.setState(ctx, "已连接");
        if (java.util.Arrays.equals(cmd, Protocol.CMD_POWER_ON)) {
            OdoStore.setVehiclePowerOn(ctx, true);
            OdoStore.Snap cur = OdoStore.read(ctx);
            LocationTracker.captureAnchor(ctx, cur.valid ? cur.odo : -1,
                    cur.valid ? cur.soc : -1, 0, OdoDb.TrackPoint.SRC_POWER_ON, true);
        } else if (java.util.Arrays.equals(cmd, Protocol.CMD_POWER_OFF)) {
            OdoStore.setVehiclePowerOn(ctx, false);
            markVehicleOff(ctx);
            OdoStore.Snap cur = OdoStore.read(ctx);
            LocationTracker.captureAnchor(ctx, cur.valid ? cur.odo : -1,
                    cur.valid ? cur.soc : -1, 0, OdoDb.TrackPoint.SRC_PARK_STOP, true);
        } else if (java.util.Arrays.equals(cmd, Protocol.CMD_LOCK)) {
            OdoStore.setVehiclePowerOn(ctx, false);
            OdoStore.Snap cur = OdoStore.read(ctx);
            LocationTracker.captureAnchor(ctx, cur.valid ? cur.odo : -1,
                    cur.valid ? cur.soc : -1, 0, OdoDb.TrackPoint.SRC_PARK_STOP, true);
        }
        OdoWidget.refresh(ctx);
    }

    /**
     * 关机后立即把车况快照的电源/驻车状态改成已关机：关机后车机不再回 2A 帧，
     * 若不改，首页胶囊与小部件会一直停在关机前的「已开机 · 行驶中」。
     */
    public static void markVehicleOff(Context ctx) {
        TtpData d = TtpStore.read(ctx);
        if (d.markPowerOff()) TtpStore.save(ctx, d);
    }

    private void done(Context ctx, Result out, boolean isSync, boolean suppressConflictFail,
                      boolean ok, String msg, TtpParser.Snap s) {
        busy = false;
        lastSessionEndMs = android.os.SystemClock.elapsedRealtime();
        if (isSync) {
            boolean holdForRetry = !ok && suppressConflictFail && OdoStore.isConflictError(msg);
            if (ok) {
                OdoStore.resetFail(ctx);
                OdoStore.setLastSync(ctx, true);
                OdoStore.setState(ctx, "已连接");
                OdoWidget.refresh(ctx);
            } else if (!holdForRetry) {
                OdoStore.bumpFail(ctx);
                OdoStore.setLastSync(ctx, false);
                OdoStore.setState(ctx, "未连接");
                if (OdoStore.failCount(ctx) >= 2) {
                    // 连续两次连不上（常见于车已关机）：不再把上一次「已开机·行驶中」当实时状态
                    OdoStore.setVehiclePowerOn(ctx, false);
                    markVehicleOff(ctx);
                }
                OdoWidget.refresh(ctx);
            }
        }
        LogBus.add("SYNC", (ok ? "成功：" : "失败：") + msg);
        if (out != null) out.onResult(ok, msg, s);
    }

    private void clearTimeout() {
        if (timeout != null) { ui.removeCallbacks(timeout); timeout = null; }
    }
}
