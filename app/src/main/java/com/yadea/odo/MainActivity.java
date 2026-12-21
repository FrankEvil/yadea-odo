package com.yadea.odo;

import android.Manifest;
import android.app.Activity;
import android.bluetooth.BluetoothDevice;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.yadea.odo.core.BleClient;
import com.yadea.odo.core.DeviceInfoCodec;
import com.yadea.odo.core.LocationTracker;
import com.yadea.odo.core.LogBus;
import com.yadea.odo.core.Protocol;
import com.yadea.odo.core.SyncManager;
import com.yadea.odo.core.SyncService;
import com.yadea.odo.core.TtpParser;
import com.yadea.odo.data.BikeImageStore;
import com.yadea.odo.data.DeviceInfo;
import com.yadea.odo.data.OdoDb;
import com.yadea.odo.data.OdoStore;
import com.yadea.odo.data.TtpData;
import com.yadea.odo.data.TtpStore;
import com.yadea.odo.ui.SnapshotUi;
import com.yadea.odo.ui.TabsRenderer;
import com.yadea.odo.ui.YdSheet;
import com.yadea.odo.widget.OdoWidget;

import java.io.File;
import java.io.FileWriter;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 主界面：4 个同级底部 Tab（概览 / 车辆 / 记录 / 我的）常驻切换。
 */
public class MainActivity extends Activity implements TabsRenderer.Host {

    private static final int REQUEST_START = 1;
    private static final int REQUEST_SYNC = 2;
    private static final int REQUEST_NOTIFICATIONS = 7;
    private static final int REQUEST_LOCATION = 8;
    private static final int REQUEST_BG_LOCATION = 9;
    private static final int REQUEST_PICK_IMAGE = 10;
    /** 回前台距离上次同步超过该时长时自动静默快刷 */
    private static final long RESUME_SYNC_GAP_MS = 2 * 60_000L;

    private static final String[] BLUETOOTH_PERMISSIONS = Build.VERSION.SDK_INT >= 31
            ? new String[]{Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT}
            : new String[]{Manifest.permission.ACCESS_FINE_LOCATION};

    private TextView tvTitle, tvSub, tvStatusPill, tvSyncBtn;
    private ImageView ivEditName;
    private View titleRow;
    private ScrollView mainScroll;
    private LinearLayout tabContainer;

    private final ImageView[] navIcons = new ImageView[4];
    private final TextView[] navTexts = new TextView[4];

    private int currentTab = 0;
    private final TabsRenderer.UiState uiState = new TabsRenderer.UiState();
    private final SnapshotUi.Observer observer = new SnapshotUi.Observer(this::render);
    private boolean initialized;
    private long lastResumeSyncTryMs;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_main);
        applyLightSystemBars();

        Protocol.load(this);
        LogBus.init(this);
        DeviceInfo.upgradeStored(this);
        SyncManager.get().reparseStored(this);

        tvTitle = findViewById(R.id.tvTitle);
        tvSub = findViewById(R.id.tvSub);
        tvStatusPill = findViewById(R.id.tvStatusPill);
        tvSyncBtn = findViewById(R.id.tvSyncBtn);
        ivEditName = findViewById(R.id.ivEditName);
        titleRow = findViewById(R.id.titleRow);
        mainScroll = findViewById(R.id.mainScroll);
        tabContainer = findViewById(R.id.tabContainer);

        navIcons[0] = findViewById(R.id.icTabHome);
        navIcons[1] = findViewById(R.id.icTabVehicle);
        navIcons[2] = findViewById(R.id.icTabHistory);
        navIcons[3] = findViewById(R.id.icTabMine);
        navTexts[0] = findViewById(R.id.txTabHome);
        navTexts[1] = findViewById(R.id.txTabVehicle);
        navTexts[2] = findViewById(R.id.txTabHistory);
        navTexts[3] = findViewById(R.id.txTabMine);

        findViewById(R.id.tabHome).setOnClickListener(v -> onSwitchTab(0));
        findViewById(R.id.tabVehicle).setOnClickListener(v -> onSwitchTab(1));
        findViewById(R.id.tabHistory).setOnClickListener(v -> onSwitchTab(2));
        findViewById(R.id.tabMine).setOnClickListener(v -> onSwitchTab(3));

        tvSyncBtn.setOnClickListener(v -> doSync(false));

        // 概览页点击车名改名，长按车名进调试面板
        titleRow.setOnClickListener(v -> {
            if (currentTab == 0) onEditName();
        });
        titleRow.setOnLongClickListener(v -> {
            onOpenDebug();
            return true;
        });

        ensurePermissions(REQUEST_START);
        render();
    }

    @Override
    protected void onResume() {
        super.onResume();
        observer.start(this);
        render();
        if (hasPermissions()) {
            initializeOnce();
            if (OdoStore.autoSync(this) && !OdoStore.mac(this).isEmpty()) SyncService.start(this);
            maybeResumeSync();
        } else {
            initialized = false;
        }
    }

    @Override
    protected void onPause() {
        observer.stop(this);
        super.onPause();
    }

    /** 打开 App 距上次同步超过 2 分钟时自动静默尝试快刷一次 */
    private void maybeResumeSync() {
        if (OdoStore.mac(this).isEmpty() || SyncManager.get().busy()) return;
        long now = System.currentTimeMillis();
        if (now - lastResumeSyncTryMs < RESUME_SYNC_GAP_MS) return;
        if (now - OdoStore.lastSyncTime(this) < RESUME_SYNC_GAP_MS) return;
        lastResumeSyncTryMs = now;
        doSync(true);
    }

    // ==================== 权限 ====================

    private boolean hasPermissions() {
        for (String permission : BLUETOOTH_PERMISSIONS) {
            if (checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) return false;
        }
        return true;
    }

    private boolean ensurePermissions(int request) {
        if (hasPermissions()) return true;
        initialized = false;
        requestPermissions(BLUETOOTH_PERMISSIONS, request);
        return false;
    }

    private boolean notificationsAllowed() {
        return Build.VERSION.SDK_INT < 33
                || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code == REQUEST_NOTIFICATIONS) {
            boolean allowed = notificationsAllowed();
            OdoStore.setNotify(this, allowed);
            if (!allowed) toast("通知未授权，仍可在应用内查看车况");
            render();
            return;
        }
        if (code == REQUEST_LOCATION || code == REQUEST_BG_LOCATION) {
            if (LocationTracker.hasLocationPermission(this)) {
                OdoStore.setLocTrackEnabled(this, true);
                if (code == REQUEST_LOCATION && !LocationTracker.hasBackgroundLocation(this)) {
                    toast("定位权限已开启，下次靠近车辆连接后将自动记录停车位置");
                } else {
                    toast("后台定位已开启，靠近连车及骑行时将自动记录位置与轨迹");
                }
            } else {
                toast("未授予定位权限，已跳过位置记录");
            }
            render();
            return;
        }
        if (code != REQUEST_START && code != REQUEST_SYNC) return;
        if (!hasPermissions()) {
            toast("未授权，无法绑定或同步车辆。可在系统设置中开启权限");
            return;
        }
        initializeOnce();
        if (code == REQUEST_SYNC && !OdoStore.mac(this).isEmpty()) doSync(false);
    }

    private void initializeOnce() {
        if (initialized) return;
        initialized = true;
        if (OdoStore.mac(this).isEmpty()) askBind();
        else startAutoSync();
    }

    private void startAutoSync() {
        if (OdoStore.autoSync(this)) SyncService.start(this);
    }

    // ==================== 绑定与改名 ====================

    private void askBind() {
        List<BluetoothDevice> all = new BleClient(this).bondedDevices();
        List<BluetoothDevice> yadea = new ArrayList<>();
        for (BluetoothDevice d : all) if (BleClient.looksLikeYadea(d)) yadea.add(d);
        LogBus.add("UI", "绑定候选：已配对 " + all.size() + " 台，其中名字像雅迪的 " + yadea.size() + " 台");

        if (all.isEmpty()) {
            new YdSheet(this)
                    .icon(R.drawable.ic_bt_dark, YdSheet.Tone.INFO)
                    .title("还没有已配对车辆")
                    .message("请先在系统蓝牙设置中与车机配对（或先用雅迪官方 App、小米车钥匙连接一次），配对成功后再回来选车。")
                    .cancelButton("取消")
                    .primaryButton("去蓝牙设置", this::openBtSettings)
                    .show();
        } else if (!yadea.isEmpty()) {
            showDevices(yadea, null, 0);
        } else {
            showDevices(all, "未识别到 YD 车机，请从已配对设备选择", -1);
        }
    }

    private void openBtSettings() {
        try {
            startActivity(new Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS));
            initialized = false;
        } catch (Exception e) {
            toast("打不开蓝牙设置");
        }
    }

    private void bind(BluetoothDevice d) {
        if (!ensurePermissions(REQUEST_START)) return;
        String name = BleClient.safeName(d);
        if (name == null || name.isEmpty()) name = "我的车";
        OdoStore.setMac(this, d.getAddress());
        OdoStore.setName(this, name);
        toast("已绑定 " + name);
        startAutoSync();
        doSync(false);
    }

    private void showDevices(List<BluetoothDevice> list, String subtitle, int recIdx) {
        String[] titles = new String[list.size()];
        String[] subs = new String[list.size()];
        for (int i = 0; i < list.size(); i++) {
            BluetoothDevice d = list.get(i);
            String n = BleClient.safeName(d);
            titles[i] = (n == null || n.isEmpty()) ? "未命名蓝牙设备" : n;
            subs[i] = d.getAddress() + (BleClient.looksLikeYadea(d) ? " · 雅迪蓝牙车机" : "");
        }
        new YdSheet(this)
                .title("选择你的爱车")
                .tag("已配对 " + list.size() + " 台", YdSheet.Tone.OK)
                .message(subtitle == null ? "点击车辆即可完成本地绑定并立即读取车况：" : subtitle)
                .choices(titles, subs, recIdx, false, which -> bind(list.get(which)))
                .cancelButton("稍后")
                .show();
    }

    @Override
    public void onEditName() {
        String current = OdoStore.name(this);
        YdSheet sheet = new YdSheet(this)
                .title("自定义车辆名称")
                .message("将同步展示在首页概览、常驻通知与桌面小部件上。");
        final EditText input = sheet.addInput(current, "例如：电马儿 或 G26II-M");
        sheet.cancelButton("取消")
                .primaryButton("保存名称", () -> {
                    String name = input.getText().toString().trim();
                    if (name.isEmpty()) name = "我的车";
                    OdoStore.setName(this, name);
                    OdoWidget.refresh(this);
                    render();
                    toast("已更新车名为 " + name);
                })
                .show();
    }

    // ==================== 同步与车控 ====================

    private void doSync(boolean silent) {
        if (!ensurePermissions(REQUEST_SYNC)) return;
        if (OdoStore.mac(this).isEmpty()) { if (!silent) askBind(); return; }
        if (SyncManager.get().busy()) { if (!silent) toast("蓝牙正在使用，请稍后再试"); return; }
        LogBus.add("SYNC", "读取车况，来源=" + (silent ? "APP_RESUME" : "APP_MANUAL"));
        SyncManager.get().sync(this, (ok, msg, snap) -> runOnUiThread(() -> {
            if (!silent) toast(msg);
            render();
        }));
    }

    @Override
    public void onSendCmd(byte[] cmd, String name) {
        if (!ensurePermissions(REQUEST_START)) return;
        if (OdoStore.mac(this).isEmpty()) { askBind(); return; }
        if (SyncManager.get().busy()) { toast("蓝牙正在使用，请稍后再试"); return; }
        if (cmd != null && cmd.length >= 3 && SyncService.sendCommand(this, cmd[2] & 0xFF, name)) {
            toast("正在执行：" + name);
            return;
        }
        toast("正在执行：" + name);
        SyncManager.get().command(this, cmd, (ok, msg, snap) -> runOnUiThread(() -> {
            toast(name + (ok ? " 已发送" : " 失败：" + msg));
            render();
        }));
    }

    @Override
    public void onRefreshInfo() {
        if (!ensurePermissions(REQUEST_SYNC)) return;
        if (SyncManager.get().busy()) { toast("正在同步，稍后再点"); return; }
        long prev = DeviceInfo.time(this);
        toast("正在读取硬件信息，请在车旁等几秒");
        SyncManager.get().refreshInfo(this, (ok, msg, snap) -> runOnUiThread(() -> {
            boolean updated = DeviceInfo.time(this) != prev;
            toast((updated ? "车辆信息已更新" : "未读到新的车辆信息") + (ok ? "" : "，车况同步失败"));
            render();
        }));
    }

    // ==================== Tab 与设置交互 ====================

    @Override
    public void onSwitchTab(int tabIndex) {
        if (currentTab == tabIndex) return;
        currentTab = tabIndex;
        render();
        mainScroll.scrollTo(0, 0);
    }

    @Override
    public void onPickBikeImage() {
        if (!BikeImageStore.hasCustom(this)) {
            openImagePicker();
            return;
        }
        String[] opts = {"从相册重新选择", "恢复默认车图（G26II-M）"};
        String[] subs = {"支持透明底 PNG 或实拍爱车照片", "还原内置高清矢量车型图"};
        new YdSheet(this)
                .icon(R.drawable.ic_photo_dark, YdSheet.Tone.BRAND)
                .title("更换车辆图片")
                .choices(opts, subs, -1, false, which -> {
                    if (which == 0) {
                        openImagePicker();
                    } else {
                        BikeImageStore.clear(this);
                        OdoWidget.refresh(this);
                        render();
                        toast("已恢复默认车图");
                    }
                })
                .cancelButton("取消")
                .show();
    }

    private void openImagePicker() {
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("image/*");
            startActivityForResult(i, REQUEST_PICK_IMAGE);
        } catch (Exception e) {
            try {
                Intent i = new Intent(Intent.ACTION_GET_CONTENT).setType("image/*");
                startActivityForResult(i, REQUEST_PICK_IMAGE);
            } catch (Exception ex) {
                toast("无法打开系统相册");
            }
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQUEST_PICK_IMAGE && res == RESULT_OK && data != null && data.getData() != null) {
            boolean ok = BikeImageStore.saveFromUri(this, data.getData());
            if (ok) {
                OdoWidget.refresh(this);
                render();
                toast("已更换车辆图片并同步到桌面小部件");
            } else {
                toast("图片读取失败，请换一张图片重试");
            }
        }
    }

    @Override
    public void onPickWidget() {
        startActivity(new Intent(this, WidgetPickerActivity.class));
    }

    @Override
    public void onExportCsv() {
        List<OdoDb.Row> rows = OdoDb.get(this).latest(10000);
        if (rows.isEmpty()) { toast("暂无数据"); return; }
        StringBuilder sb = new StringBuilder();
        sb.append("时间,总里程km,电量%,续航km,本次里程km,速度km/h\n");
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US);
        for (int i = rows.size() - 1; i >= 0; i--) {
            OdoDb.Row r = rows.get(i);
            sb.append(f.format(new Date(r.ts))).append(',')
                    .append(String.format(Locale.US, "%.1f", r.odo)).append(',')
                    .append(csvNum(r.soc)).append(',')
                    .append(csvNum(r.range)).append(',')
                    .append(csvNum(r.trip)).append(',')
                    .append(csvNum(TtpParser.recordedSpeed(r.raw, r.speed))).append('\n');
        }
        try {
            File dir = getExternalFilesDir(null);
            if (dir == null) dir = getFilesDir();
            File out = new File(dir, "yadea_odo.csv");
            FileWriter w = new FileWriter(out);
            w.write(sb.toString());
            w.close();
            toast("已导出 " + rows.size() + " 条到\n" + out.getAbsolutePath());
        } catch (Exception e) {
            toast("导出失败：" + e.getMessage());
        }
    }

    @Override
    public void onClearHistory() {
        new YdSheet(this)
                .icon(R.drawable.ic_trash_dark, YdSheet.Tone.DANGER)
                .title("清空全部历史记录？")
                .message("将永久删除本地数据库保存的全部 " + OdoDb.get(this).count() + " 条里程快照、能耗周期与骑行轨迹，此操作不可恢复。")
                .cancelButton("取消")
                .dangerButton("确认清空", () -> {
                    getApplicationContext().deleteDatabase("odo.db");
                    toast("已清空");
                    render();
                })
                .show();
    }

    @Override
    public void onToggleAutoSync() {
        boolean next = !OdoStore.autoSync(this);
        OdoStore.setAutoSync(this, next);
        if (next) SyncService.start(this);
        else SyncService.stop(this);
        render();
    }

    @Override
    public void onPickHighFreq() {
        final int[] opts = {30, 60, 120};
        String[] labels = {"30 秒（推荐）", "1 分钟", "2 分钟"};
        String[] descs = {
                "里程、车速与掉电曲线最细腻，仅开机骑行生效",
                "均衡采样粒度与蓝牙连接频次",
                "长途骑行低频记录"
        };
        int cur = 0;
        for (int i = 0; i < opts.length; i++) if (opts[i] == OdoStore.highFreqSec(this)) cur = i;
        new YdSheet(this)
                .title("开机骑行高频同步间隔")
                .choices(labels, descs, cur, true, which -> {
                    OdoStore.setHighFreqSec(this, opts[which]);
                    render();
                })
                .cancelButton("取消")
                .show();
    }

    @Override
    public void onPickInterval() {
        final int[] opts = {15, 30, 60};
        String[] labels = {"15 分钟", "30 分钟（默认）", "60 分钟"};
        String[] descs = {
                "驻车期间较快感知电量变化",
                "日常停放省电均衡档位",
                "长时间停放极低功耗值守"
        };
        int cur = 1;
        for (int i = 0; i < opts.length; i++) if (opts[i] == OdoStore.intervalMin(this)) cur = i;
        new YdSheet(this)
                .title("关机状态常规同步间隔")
                .choices(labels, descs, cur, true, which -> {
                    OdoStore.setIntervalMin(this, opts[which]);
                    render();
                })
                .cancelButton("取消")
                .show();
    }

    @Override
    public void onRequestBatteryIgnore() {
        if (SyncService.isBatteryOptimizationIgnored(this)) {
            toast("已设为电池无限制，息屏同步正常");
            return;
        }
        try {
            Intent i = new Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    android.net.Uri.parse("package:" + getPackageName()));
            startActivity(i);
        } catch (Exception e) {
            try {
                startActivity(new Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            } catch (Exception ex) {
                toast("请在系统设置 → 应用省电策略中将本应用设为「无限制」");
            }
        }
    }

    @Override
    public void onRequestExactAlarm() {
        if (SyncService.canScheduleExactAlarms(this)) {
            toast("已允许精确闹钟");
            return;
        }
        if (Build.VERSION.SDK_INT >= 31) {
            try {
                Intent i = new Intent(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                        android.net.Uri.parse("package:" + getPackageName()));
                startActivity(i);
                return;
            } catch (Exception ignored) {}
        }
        toast("请在系统设置 → 应用权限中开启「闹钟和提醒」");
    }

    @Override
    public void onToggleBackoff() {
        OdoStore.setBackoff(this, !OdoStore.backoff(this));
        render();
    }

    @Override
    public void onToggleNotify() {
        boolean visible = OdoStore.notify(this) && notificationsAllowed();
        if (!visible && Build.VERSION.SDK_INT >= 33 && !notificationsAllowed()) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQUEST_NOTIFICATIONS);
            return;
        }
        OdoStore.setNotify(this, !visible);
        render();
    }

    @Override
    public void onToggleLocTrack() {
        final int[] modes = {
                OdoStore.LOC_MODE_FULL_TRACK,
                OdoStore.LOC_MODE_PARK_ONLY,
                OdoStore.LOC_MODE_OFF
        };
        String[] titles = {
                "完整骑行轨迹（默认）",
                "仅记停车位（极致省电）",
                "关闭定位记录"
        };
        String[] descs = {
                "记录骑行路线与停车位，开机长停满 90 秒自动暂停卫星",
                "仅在开关机时抓取停车点，骑行全程 0 秒持续 GPS",
                "完全不使用位置服务"
        };
        int curMode = OdoStore.locMode(this);
        int curIdx = curMode == OdoStore.LOC_MODE_PARK_ONLY ? 1
                : curMode == OdoStore.LOC_MODE_OFF ? 2 : 0;
        new YdSheet(this)
                .icon(R.drawable.ic_pin_slate, YdSheet.Tone.BRAND)
                .title("停车位置与骑行轨迹")
                .choices(titles, descs, curIdx, true, which -> {
                    int next = modes[which];
                    if (next != OdoStore.LOC_MODE_OFF && !LocationTracker.hasLocationPermission(this)) {
                        OdoStore.setLocMode(this, next);
                        onRequestLocationPermission();
                        return;
                    }
                    OdoStore.setLocMode(this, next);
                    if (next != OdoStore.LOC_MODE_FULL_TRACK) {
                        LocationTracker.setRidingTracking(this, false);
                    }
                    OdoWidget.refresh(this);
                    render();
                })
                .cancelButton("取消")
                .show();
    }

    @Override
    public void onRequestLocationPermission() {
        if (!LocationTracker.hasLocationPermission(this)) {
            requestPermissions(new String[]{
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
            }, REQUEST_LOCATION);
            return;
        }
        if (Build.VERSION.SDK_INT >= 29 && !LocationTracker.hasBackgroundLocation(this)) {
            new YdSheet(this)
                    .icon(R.drawable.ic_pin_slate, YdSheet.Tone.INFO)
                    .title("升级后台定位权限")
                    .message("开启位置「始终允许」后，锁屏骑行时仅在车辆开机期间按位移 25 米顺手打点记录轨迹与停车位；关机或离开车辆立刻停止 GPS，零静态耗电。")
                    .cancelButton("暂不")
                    .primaryButton("去开启", () -> {
                        if (Build.VERSION.SDK_INT >= 30) {
                            requestPermissions(new String[]{Manifest.permission.ACCESS_BACKGROUND_LOCATION},
                                    REQUEST_BG_LOCATION);
                        } else {
                            openAppDetails();
                        }
                    })
                    .show();
            return;
        }
        toast("已获得后台位置权限，停车位置与骑行轨迹已就绪");
    }

    private void openAppDetails() {
        try {
            Intent i = new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    android.net.Uri.parse("package:" + getPackageName()));
            startActivity(i);
        } catch (Exception e) {
            toast("请在系统设置 → 应用权限中开启位置「始终允许」");
        }
    }

    @Override
    public void onCaptureLocationNow() {
        if (!LocationTracker.hasLocationPermission(this)) {
            onRequestLocationPermission();
            return;
        }
        // 严禁在未连车时把手机位置冒充车位；点此触发一次真实的车机蓝牙同步，连上车后自动记录车位
        toast("正在连接车辆同步位置（需在车旁）…");
        doSync(false);
    }

    @Override
    public void onOpenTrack(long startTs, long endTs) {
        if (startTs > 0 && endTs > 0) TrackDetailActivity.openTrip(this, startTs, endTs);
        else TrackDetailActivity.openLatest(this);
    }

    @Override
    public void onOpenNavigation() {
        if (!OdoStore.hasParkLoc(this)) {
            toast("暂无停车坐标，请先开启定位并同步一次");
            return;
        }
        String label = OdoStore.parkFull(this);
        if (label.isEmpty()) label = OdoStore.parkShort(this);
        LocationTracker.openExternalNavigation(this, OdoStore.parkLat(this), OdoStore.parkLng(this), label);
    }

    @Override
    public void onOpenDebug() {
        startActivity(new Intent(this, DebugActivity.class));
    }

    @Override
    public void onOpenVehicleSettings() {
        startActivity(new Intent(this, VehicleSettingsActivity.class));
    }

    @Override
    public void onRerender() {
        render();
    }

    // ==================== 渲染 ====================

    private void render() {
        OdoStore.Snap s = OdoStore.read(this);
        TtpData extra = s.valid ? TtpStore.read(this) : new TtpData();
        SnapshotUi.Status status = SnapshotUi.status(this, s);
        SnapshotUi.badge(tvSyncBtn, status, status.action);

        // 顶栏随 Tab 适配
        if (currentTab == 0) {
            tvTitle.setText(OdoStore.name(this));
            ivEditName.setVisibility(View.VISIBLE);
            String model = DeviceInfo.get(this, DeviceInfoCodec.MODEL);
            String sub = status == SnapshotUi.Status.UNBOUND ? "未绑定车辆"
                    : (!model.isEmpty() ? model + " · " : "")
                    + (s.valid ? "最近同步 " + SnapshotUi.time(s.time) : "点右上角同步车况");
            tvSub.setText(sub);
            tvSub.setVisibility(View.VISIBLE);

            // 车辆实时状态胶囊
            String onOff = extra.get("onOffStatus", "");
            String park = extra.get("parking", "");
            if (s.valid && !onOff.isEmpty() && !"--".equals(onOff)) {
                String shortPark = "驻车 (P 档)".equals(park) ? " · P 档"
                        : "行驶就绪".equals(park) ? " · 行驶中"
                        : "设防落锁".equals(park) ? " · 已设防" : "";
                tvStatusPill.setText(onOff + shortPark);
                boolean on = "已开机".equals(onOff);
                boolean riding = "行驶就绪".equals(park);
                tvStatusPill.setBackgroundResource(riding ? R.drawable.pill_bg : on ? R.drawable.pill_ok : R.drawable.pill_mute);
                tvStatusPill.setTextColor(getColor(riding ? R.color.brand : on ? R.color.ok : R.color.text2));
                tvStatusPill.setVisibility(View.VISIBLE);
            } else {
                tvStatusPill.setVisibility(View.GONE);
            }
        } else {
            String[] titles = {"概览", "车辆", "记录", "我的"};
            tvTitle.setText(titles[currentTab]);
            ivEditName.setVisibility(View.GONE);
            tvStatusPill.setVisibility(View.GONE);
            tvSub.setVisibility(View.GONE);
        }

        // 底栏高亮
        int cBrand = getColor(R.color.brand);
        int cMute = getColor(R.color.text3);
        for (int i = 0; i < 4; i++) {
            boolean active = i == currentTab;
            navIcons[i].setColorFilter(active ? cBrand : cMute);
            navTexts[i].setTextColor(active ? cBrand : cMute);
            navTexts[i].setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        }

        // 构建当前 Tab 内容
        tabContainer.removeAllViews();
        if (currentTab == 0) {
            TabsRenderer.buildHome(this, tabContainer, s, extra, uiState, this);
        } else if (currentTab == 1) {
            TabsRenderer.buildVehicle(this, tabContainer, s, extra, uiState, this);
        } else if (currentTab == 2) {
            TabsRenderer.buildHistory(this, tabContainer, s, uiState, this);
        } else {
            TabsRenderer.buildMine(this, tabContainer, extra, this, OdoStore.notify(this) && notificationsAllowed());
        }
    }

    private static String csvNum(double v) {
        if (v == TtpParser.UNKNOWN) return "";
        return String.format(Locale.US, "%.1f", v);
    }

    private void toast(String m) {
        Toast.makeText(this, m, Toast.LENGTH_SHORT).show();
    }

    @SuppressWarnings("deprecation")
    private void applyLightSystemBars() {
        try {
            getWindow().setStatusBarColor(getColor(R.color.bg));
            getWindow().setNavigationBarColor(getColor(R.color.card));
            int flags = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            if (Build.VERSION.SDK_INT >= 27) flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            getWindow().getDecorView().setSystemUiVisibility(flags);
        } catch (Exception ignored) {}
    }
}
