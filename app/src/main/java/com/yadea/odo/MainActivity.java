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
    private TextView tvTrip, tvRange, tvSpeed, tvRideLine;
    private TextView tvToday, tvWeek, tvMonth, tvTotal;
    private TextView tvGps, tvBle, tvWifi, tvLocMode, tvLocation;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_main);

        com.yadea.odo.core.Protocol.load(this);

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

    private void askBind() {
        new AlertDialog.Builder(this)
                .setTitle("绑定车辆")
                .setMessage("需要先绑定一次车辆，之后才能读取车况。\n\n扫描时会短暂使用蓝牙，不影响小米车钥匙。")
                .setPositiveButton("开始扫描", (d, w) -> scanAndBind())
                .setNegativeButton("稍后", null)
                .show();
    }

    /**
     * 绑定流程：先看系统配对表里有没有雅迪车（名字 YD 开头）。
     * 只有一个就直接绑，多个让用户选，没有才去扫描。
     */
    private void scanAndBind() {
        BleClient c = new BleClient(this);

        java.util.List<BluetoothDevice> bonded = c.bondedCandidates();
        if (!bonded.isEmpty()) {
            // 即使只有一个候选也让用户确认，避免绑错车
            showDevices(bonded);
            return;
        }

        Toast.makeText(this, "正在扫描附近设备…", Toast.LENGTH_SHORT).show();
        c.scan(list -> {
            java.util.List<BluetoothDevice> filtered = new java.util.ArrayList<>();
            for (BluetoothDevice d : list) {
                String n;
                try { n = d.getName(); } catch (Exception e) { n = null; }
                if (n == null) continue;
                String u = n.toUpperCase(java.util.Locale.US);
                if (u.startsWith("YD") || u.contains("YADEA") || u.contains("雅迪")) filtered.add(d);
            }
            if (filtered.isEmpty()) {
                runOnUiThread(() -> toast("没找到名字以 YD 开头的设备。请先把车机与手机配对，或靠近车辆重试。"));
                return;
            }
            runOnUiThread(() -> showDevices(filtered));
        }, 12000);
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

    private void showDevices(List<BluetoothDevice> list) {
        String[] items = new String[list.size()];
        for (int i = 0; i < list.size(); i++) {
            BluetoothDevice d = list.get(i);
            String n;
            try { n = d.getName(); } catch (Exception e) { n = "?"; }
            items[i] = d.getAddress() + "  " + n;
        }
        new AlertDialog.Builder(this)
                .setTitle("选择你的车")
                .setItems(items, (dlg, which) -> bind(list.get(which)))
                .setNegativeButton("取消", null)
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

    private void render() {
        OdoStore.Snap s = OdoStore.read(this);
        OdoDb db = OdoDb.get(this);

        String name = OdoStore.name(this);
        tvName.setText(name);
        tvSub.setText(OdoStore.mac(this).isEmpty() ? "未绑定" : OdoStore.mac(this));

        boolean connected = "已连接".equals(OdoStore.state(this));
        tvState.setText(connected ? "● 已连接" : "● 未连接");
        tvState.setBackgroundResource(connected ? R.drawable.pill_ok : R.drawable.pill_bg);
        tvState.setTextColor(getColor(connected ? R.color.ok : R.color.brand));

        com.yadea.odo.data.TtpData ttp = com.yadea.odo.data.TtpStore.read(this);

        if (ttp.has("odo")) {
            tvOdo.setText(ttp.get("odo"));
            tvSocRing.setText(ttp.get("soc") + "%");
            tvTrip.setText(ttp.get("trip"));
            tvRange.setText(ttp.get("range"));
            tvSpeed.setText(ttp.get("speed"));
            tvRideLine.setText("本次骑行 " + ttp.get("rideMinutes", "--") + " 分钟 · 消耗 "
                    + ttp.get("calorie", "--") + " kcal");
            tvGps.setText(ttp.get("gpsStatus", "--"));
            tvWifi.setText(ttp.get("wifiStatus", "--"));
        } else if (s.valid) {
            tvOdo.setText(String.format(Locale.US, "%.1f", s.odo));
            tvSocRing.setText((int) s.soc + "%");
            tvTrip.setText(String.format(Locale.US, "%.1f", s.trip));
            tvRange.setText(String.format(Locale.US, "%.0f", s.range));
            tvSpeed.setText(String.format(Locale.US, "%.0f", s.speed));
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
