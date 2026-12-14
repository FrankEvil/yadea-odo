package com.yadea.odo;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothDevice;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import com.yadea.odo.core.BleClient;
import com.yadea.odo.core.Protocol;
import com.yadea.odo.core.SyncManager;
import com.yadea.odo.core.SyncService;
import com.yadea.odo.data.OdoDb;
import com.yadea.odo.data.OdoStore;
import com.yadea.odo.widget.OdoWidget;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity {

    private TextView tvName, tvSub, tvState, tvOdo, tvDelta, tvSocRing;
    private TextView tvTrip, tvRange, tvSpeed, tvRideLine, tvSyncTime;
    private TextView tvToday, tvWeek, tvMonth, tvTotal;
    private TextView tvGps, tvBle, tvWifi, tvLocMode, tvLocation;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_main);

        com.yadea.odo.core.Protocol.load(this);
        // 从 App 一启动就把日志写进文件，不然启动时做的事（比如下面这一步）日志里看不到
        com.yadea.odo.core.LogBus.init(this);
        // 车辆信息的读法更新过的话，先把以前存的值换成新读法的结果
        com.yadea.odo.data.DeviceInfo.upgradeStored(this);
        // 解析规则更新后，先把以前存下、当时没解析出来的原始回包补读出来，首页才有数据可显示
        com.yadea.odo.core.SyncManager.get().reparseStored(this);

        tvName = findViewById(R.id.tvName);
        tvSub = findViewById(R.id.tvSub);
        tvState = findViewById(R.id.tvState);
        tvOdo = findViewById(R.id.tvOdo);
        tvDelta = findViewById(R.id.tvDelta);
        tvSocRing = findViewById(R.id.tvSocRing);
        tvTrip = findViewById(R.id.tvTrip);
        tvRange = findViewById(R.id.tvRange);
        tvSpeed = findViewById(R.id.tvSpeed);
        tvRideLine = findViewById(R.id.tvRideLine);
        tvSyncTime = findViewById(R.id.tvSyncTime);
        tvToday = findViewById(R.id.tvToday);
        tvWeek = findViewById(R.id.tvWeek);
        tvMonth = findViewById(R.id.tvMonth);
        tvTotal = findViewById(R.id.tvTotal);
        tvGps = findViewById(R.id.tvGps);
        tvBle = findViewById(R.id.tvBle);
        tvWifi = findViewById(R.id.tvWifi);
        tvLocMode = findViewById(R.id.tvLocMode);
        tvLocation = findViewById(R.id.tvLocation);

        // 点状态条手动同步
        tvState.setOnClickListener(v -> doSync());

        // 长按车辆名进调试面板
        tvName.setOnLongClickListener(v -> {
            startActivity(new Intent(this, DebugActivity.class));
            return true;
        });

        // 快捷控制
        findViewById(R.id.btnFind).setOnClickListener(v -> sendCmd(Protocol.CMD_FIND, "寻车"));
        findViewById(R.id.btnCushion).setOnClickListener(v -> sendCmd(Protocol.CMD_CUSHION, "开座垫"));
        findViewById(R.id.btnPower).setOnClickListener(v -> sendCmd(Protocol.CMD_POWER_ON, "开机"));

        // 二级入口
        findViewById(R.id.itemBattery).setOnClickListener(v -> go(BatteryActivity.class));
        findViewById(R.id.itemLight).setOnClickListener(v -> go(LightActivity.class));
        findViewById(R.id.itemFault).setOnClickListener(v -> go(FaultActivity.class));

        // 位置
        findViewById(R.id.rowLocation).setOnClickListener(v -> openMap());

        // 底部导航
        findViewById(R.id.tab1).setOnClickListener(v -> { });
        findViewById(R.id.tab2).setOnClickListener(v -> go(StatusActivity.class));
        findViewById(R.id.tab3).setOnClickListener(v -> go(HistoryActivity.class));
        findViewById(R.id.tab4).setOnClickListener(v -> go(MineActivity.class));

        requestPerms();

        String mac = OdoStore.mac(this);
        if (mac.isEmpty()) {
            tvState.postDelayed(this::askBind, 600);
        } else if (OdoStore.autoSync(this)) {
            SyncService.start(this);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        render();
    }

    // ==================== 权限 ====================

    private void requestPerms() {
        List<String> need = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 31) {
            if (checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED)
                need.add(Manifest.permission.BLUETOOTH_SCAN);
            if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED)
                need.add(Manifest.permission.BLUETOOTH_CONNECT);
        } else {
            if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED)
                need.add(Manifest.permission.ACCESS_FINE_LOCATION);
        }
        if (!need.isEmpty()) requestPermissions(need.toArray(new String[0]), 1);
    }

    // ==================== 绑定车辆 ====================

    /**
     * 绑定车辆：只在系统「已配对设备」里选，不扫描。
     * 车机只和配对过的手机保持连接，没配对的即使连上也会在几秒内被车机断开；
     * 而且附近可能有别人的雅迪车，扫描会把它们也列出来。
     */
    private void askBind() {
        List<BluetoothDevice> all = new BleClient(this).bondedDevices();
        List<BluetoothDevice> yadea = new ArrayList<>();
        for (BluetoothDevice d : all) if (BleClient.looksLikeYadea(d)) yadea.add(d);
        com.yadea.odo.core.LogBus.add("UI", "绑定候选：已配对 " + all.size() + " 台，其中名字像雅迪的 " + yadea.size() + " 台");

        if (all.isEmpty()) {
            new AlertDialog.Builder(this)
                    .setTitle("还没有已配对设备")
                    .setMessage("请先在手机的蓝牙设置里和车机配对（或先用雅迪官方 App、小米车钥匙连接一次），配对后再回来选车。")
                    .setPositiveButton("去蓝牙设置", (d, w) -> openBtSettings())
                    .setNegativeButton("取消", null)
                    .show();
        } else if (!yadea.isEmpty()) {
            showDevices(yadea, null);
        } else {
            showDevices(all, "已配对设备里没有名字以 YD 开头的。下面是全部已配对设备，请选你的车。");
        }
    }

    private void openBtSettings() {
        try {
            startActivity(new Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS));
        } catch (Exception e) {
            toast("打不开蓝牙设置");
        }
    }

    private void bind(BluetoothDevice d) {
        String n;
        try { n = d.getName(); } catch (Exception e) { n = "我的车"; }
        OdoStore.setMac(this, d.getAddress());
        OdoStore.setName(this, n == null ? "我的车" : n);
        toast("已绑定 " + n);
        render();
        doSync();
    }

    private void showDevices(List<BluetoothDevice> list, String message) {
        String[] items = new String[list.size()];
        for (int i = 0; i < list.size(); i++) {
            BluetoothDevice d = list.get(i);
            String n = BleClient.safeName(d);
            items[i] = d.getAddress() + "  " + (n == null ? "（没有名字）" : n);
        }
        new AlertDialog.Builder(this)
                .setTitle("选择你的车（已配对设备）")
                .setMessage(message)
                .setItems(items, (dlg, which) -> bind(list.get(which)))
                .setNegativeButton("稍后", null)
                .show();
    }

    // ==================== 同步 ====================

    private void doSync() {
        if (OdoStore.mac(this).isEmpty()) { askBind(); return; }
        if (SyncManager.get().busy()) { toast("正在同步…"); return; }
        tvState.setText("● 同步中");
        SyncManager.get().sync(this, (ok, msg, snap) -> runOnUiThread(() -> {
            toast(msg);
            render();
            OdoWidget.refresh(this);
        }));
    }

    private void sendCmd(byte[] cmd, String name) {
        if (OdoStore.mac(this).isEmpty()) { askBind(); return; }
        toast("正在执行：" + name);
        SyncManager.get().command(this, cmd, (ok, msg, snap) -> runOnUiThread(() -> {
            toast(name + (ok ? " 已发送" : " 失败：" + msg));
            render();
        }));
    }

    // ==================== 渲染 ====================

    /**
     * 「最近同步」这一行。同步失败时页面保留上一次同步到的数据，所以要写明这些数据是哪一次的，
     * 以及之后有没有同步失败过。
     */
    private String syncTimeText(OdoStore.Snap s) {
        boolean laterFailed = OdoStore.lastSyncTime(this) > s.time && !OdoStore.lastSyncOk(this);
        String tail = laterFailed ? "，之后的同步没成功" : "";
        if (!s.valid || s.time <= 0) return "还没同步到数据" + tail;
        long day = OdoDb.todayStart();
        java.text.SimpleDateFormat hm = new java.text.SimpleDateFormat("HH:mm", Locale.US);
        String t = s.time >= day ? "今天 " + hm.format(new java.util.Date(s.time))
                : s.time >= day - 86400000L ? "昨天 " + hm.format(new java.util.Date(s.time))
                : new java.text.SimpleDateFormat("MM-dd HH:mm", Locale.US).format(new java.util.Date(s.time));
        return "最近同步 " + t + tail;
    }

    private void render() {
        OdoStore.Snap s = OdoStore.read(this);
        OdoDb db = OdoDb.get(this);

        String name = OdoStore.name(this);
        tvName.setText(name);
        tvSub.setText(OdoStore.mac(this).isEmpty() ? "未绑定" : OdoStore.mac(this));

        boolean connected = "已连接".equals(OdoStore.state(this));
        tvState.setText(OdoStore.mac(this).isEmpty() ? "● 点这里绑定车辆"
                : connected ? "● 已连接" : "● 未连接");
        tvState.setBackgroundResource(connected ? R.drawable.pill_ok : R.drawable.pill_bg);
        tvState.setTextColor(getColor(connected ? R.color.ok : R.color.brand));

        com.yadea.odo.data.TtpData ttp = com.yadea.odo.data.TtpStore.read(this);

        if (ttp.has("odo")) {
            tvOdo.setText(ttp.get("odo"));
            String soc = ttp.get("soc");
            tvSocRing.setText("--".equals(soc) ? soc : soc + "%");
            tvTrip.setText(ttp.get("trip", "--"));
            tvRange.setText(ttp.get("range", "--"));
            tvSpeed.setText(ttp.get("speed", "--"));
            tvRideLine.setText("本次骑行 " + ttp.get("rideMinutes", "--") + " 分钟 · 消耗 "
                    + ttp.get("calorie", "--") + " kcal");
            tvGps.setText(ttp.get("gpsStatus", "--"));
            tvWifi.setText(ttp.get("wifiStatus", "--"));
        } else if (s.valid) {
            tvOdo.setText(String.format(Locale.US, "%.1f", s.odo));
            tvSocRing.setText(s.soc == com.yadea.odo.core.TtpParser.UNKNOWN ? "--" : (int) s.soc + "%");
            tvTrip.setText(String.format(Locale.US, "%.1f", s.trip));
            // 续航和车速的位置还没找到，显示 --
            tvRange.setText("--");
            tvSpeed.setText("--");
            tvGps.setText("--");
            tvWifi.setText("○ 关闭");
        } else {
            tvOdo.setText("--");
            tvSocRing.setText("--");
            tvTrip.setText("--");
            tvRange.setText("--");
            tvSpeed.setText("--");
            tvRideLine.setText("本次骑行 -- 分钟");
            tvGps.setText("--");
            tvWifi.setText("○ 关闭");
        }

        double today = db.todayDelta();
        tvDelta.setText(String.format(Locale.US, "↗ 今日 +%.1f km", today));
        tvToday.setText(String.format(Locale.US, "%.1f", today));
        tvWeek.setText(String.format(Locale.US, "%.1f", db.weekDelta()));
        tvMonth.setText(String.format(Locale.US, "%.1f", db.monthDelta()));
        tvTotal.setText(s.valid ? String.format(Locale.US, "%.1f", s.odo) : "0.0");
        tvSyncTime.setText(syncTimeText(s));

        tvRideLine.setText("本次骑行 -- 分钟");

        tvBle.setText(connected ? "● 已连接" : "○ 未连接");
        tvLocMode.setText("连接时更新");
    }

    private void go(Class<?> cls) {
        startActivity(new Intent(this, cls));
    }

    private void openMap() {
        OdoStore.Snap s = OdoStore.read(this);
        if (!s.valid) { toast("暂无位置"); return; }
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=我的车")));
        } catch (Exception e) { toast("未安装地图"); }
    }

    private void toast(String m) {
        Toast.makeText(this, m, Toast.LENGTH_SHORT).show();
    }
}
