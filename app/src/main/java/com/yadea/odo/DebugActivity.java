package com.yadea.odo;

import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Bundle;
import android.text.InputType;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.yadea.odo.core.BleClient;
import com.yadea.odo.core.LogBus;
import com.yadea.odo.core.Protocol;
import com.yadea.odo.core.SyncManager;
import com.yadea.odo.core.TtpParser;
import com.yadea.odo.data.OdoStore;
import com.yadea.odo.ui.YdSheet;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** 联调面板：扫描、连接、发指令、看回包、填协议参数。 */
public class DebugActivity extends Activity implements LogBus.Sink {

    private TextView dbgStatus, dbgTarget, dbgLog;
    private ScrollView dbgScroll;
    private final List<BluetoothDevice> devices = new ArrayList<>();
    private final List<Integer> rssis = new ArrayList<>();

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_debug);

        dbgStatus = findViewById(R.id.dbgStatus);
        dbgTarget = findViewById(R.id.dbgTarget);
        dbgLog = findViewById(R.id.dbgLog);
        dbgScroll = findViewById(R.id.dbgScroll);

        Protocol.load(this);
        LogBus.init(this);

        // 调试页显示期间保持屏幕常亮，联调时不会因为熄屏中断。
        // 另外尝试在拉起时点亮屏幕：在小米 14 上实测点不亮（息屏时系统会冻结本 App），自动化测试前仍需先亮屏。
        if (android.os.Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
        }
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        findViewById(R.id.btnScanAll).setOnClickListener(v -> scanAll());
        findViewById(R.id.btnConnect).setOnClickListener(v -> connectTarget());
        findViewById(R.id.btnStatus).setOnClickListener(v -> sendStatus());
        findViewById(R.id.btnParams).setOnClickListener(v -> editParams());
        findViewById(R.id.btnCopy).setOnClickListener(v -> copyLog());
        findViewById(R.id.btnParams).setOnLongClickListener(v -> { fillMock(); return true; });
        findViewById(R.id.btnClear).setOnClickListener(v -> {
            LogBus.clear();
            dbgLog.setText("");
        });

        LogBus.setSink(this);
        refreshHeader();
        dbgLog.setText(LogBus.dump());

        LogBus.add("UI", "调试页启动");
        LogBus.add("UI", "协议 " + Protocol.status());
        LogBus.add("UI", "日志文件 " + LogBus.filePath());
        String lastRaw = SyncManager.lastRaw(this);
        if (!lastRaw.isEmpty()) LogBus.add("UI", "上次原始回包 " + lastRaw);

        // adb 启动时带 --ez mock true 可直接注入演示数据，免点击
        if (getIntent() != null && getIntent().getBooleanExtra("mock", false)) {
            fillMock();
        }

        // 自动联调：adb shell run-as com.yadea.odo am start -n com.yadea.odo/.DebugActivity --es auto YD-SIM [--ez parse true]
        String auto = getIntent() == null ? null : getIntent().getStringExtra("auto");
        if (auto != null && !auto.isEmpty()) {
            boolean parse = getIntent().getBooleanExtra("parse", false);
            dbgScroll.postDelayed(() -> autoTest(auto, parse), 500);
        }

        // 车辆信息读取测试（不改绑定、不存数据）：--es info YD-SIM
        String infoTest = getIntent() == null ? null : getIntent().getStringExtra("info");
        if (infoTest != null && !infoTest.isEmpty()) {
            dbgScroll.postDelayed(() -> infoTest(infoTest), 500);
        }
    }

    /**
     * 车辆信息读取测试：连模拟车，读设备信息服务，把读到的每一项打进日志。
     * 只连带 FFE0 服务的设备（模拟器专用，真车用的是别的服务），不改绑定，也不往历史和车辆信息里存东西。
     * 用法：adb shell am start -n com.yadea.odo/.DebugActivity --es info YD-SIM
     */
    private void infoTest(String name) {
        LogBus.add("INFO", "车辆信息测试：扫描带 FFE0 服务的模拟车");
        BluetoothAdapter a = new BleClient(this).adapter();
        final BluetoothLeScanner sc = a == null || !a.isEnabled() ? null : a.getBluetoothLeScanner();
        if (sc == null) { LogBus.add("INFO", "INFO-RESULT 蓝牙不可用"); return; }
        final boolean[] hit = {false};
        final ScanCallback scb = new ScanCallback() {
            @Override
            public void onScanResult(int t, ScanResult r) {
                if (hit[0]) return;
                hit[0] = true;
                try { sc.stopScan(this); } catch (Exception ignored) {}
                final BluetoothDevice d = r.getDevice();
                final int rssi = r.getRssi();
                runOnUiThread(() -> {
                    LogBus.add("INFO", "找到 " + d.getAddress() + " rssi=" + rssi + "，连接并读取");
                    BleClient c = new BleClient(DebugActivity.this);
                    c.wantInfo(true);
                    c.session(d.getAddress(), new BleClient.Callback() {
                        @Override public void onLog(String msg) { LogBus.add("INFO", msg); }
                        @Override public void onData(TtpParser.Snap s) {
                            LogBus.add("INFO", "INFO-RESULT 收到车况包 valid=" + s.valid + " odo=" + s.odo + " soc=" + s.soc);
                        }
                        @Override public void onFail(String reason) { LogBus.add("INFO", "INFO-RESULT 失败：" + reason); }
                        @Override public void onDone() { LogBus.add("INFO", "INFO-RESULT 结束"); }
                        @Override public void onInfo(int uuid, String value) {
                            LogBus.add("INFO", "INFO-RESULT 车辆信息 " + com.yadea.odo.core.DeviceInfoCodec.name(uuid)
                                    + "(" + String.format(Locale.US, "%04X", uuid) + ") = " + value);
                        }
                        @Override public void onInfoDone() { LogBus.add("INFO", "INFO-RESULT 车辆信息读取阶段结束"); }
                    });
                });
            }

            @Override
            public void onScanFailed(int e) { LogBus.add("INFO", "INFO-RESULT 扫描失败 code=" + e); }
        };
        try {
            sc.startScan(java.util.Collections.singletonList(new android.bluetooth.le.ScanFilter.Builder()
                            .setServiceUuid(android.os.ParcelUuid.fromString("0000ffe0-0000-1000-8000-00805f9b34fb")).build()),
                    new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), scb);
        } catch (Exception e) { LogBus.add("INFO", "INFO-RESULT 扫描失败 " + e); return; }
        dbgScroll.postDelayed(() -> {
            if (hit[0]) return;
            hit[0] = true;
            try { sc.stopScan(scb); } catch (Exception ignored) {}
            LogBus.add("INFO", "INFO-RESULT 15 秒内没扫到模拟车");
        }, 15000);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        LogBus.setSink(null);
    }

    private void refreshHeader() {
        dbgStatus.setText("协议状态：" + Protocol.status());
        String mac = OdoStore.mac(this);
        dbgTarget.setText("目标：" + (mac.isEmpty() ? "未绑定" : OdoStore.name(this) + "  " + mac));
    }

    // ==================== 扫描 ====================

    private void scanAll() {
        devices.clear();
        rssis.clear();
        LogBus.add("UI", "开始扫描 12 秒，列出全部广播设备");
        BleClient c = new BleClient(this);

        // 先列已配对
        List<BluetoothDevice> bonded = c.bondedCandidates();
        LogBus.add("UI", "已配对候选 " + bonded.size() + " 个");

        c.scan(list -> runOnUiThread(() -> {
            devices.clear();
            devices.addAll(list);
            rssis.clear();
            for (int i = 0; i < list.size(); i++) rssis.add(0);
            StringBuilder sb = new StringBuilder();
            sb.append("扫描到 ").append(list.size()).append(" 台设备：\n");
            for (BluetoothDevice d : list) {
                String n;
                try { n = d.getName(); } catch (Exception e) { n = "?"; }
                sb.append("  ").append(d.getAddress()).append("  ").append(n)
                        .append("  bond=").append(d.getBondState()).append('\n');
            }
            LogBus.add("UI", sb.toString());
        }), 12000);

        dbgScroll.postDelayed(() -> showDevicePicker(), 12500);
    }

    private void showDevicePicker() {
        if (devices.isEmpty()) {
            LogBus.add("UI", "扫描结束，没有设备");
            return;
        }
        String[] titles = new String[devices.size()];
        String[] subs = new String[devices.size()];
        for (int i = 0; i < devices.size(); i++) {
            BluetoothDevice d = devices.get(i);
            String n;
            try { n = d.getName(); } catch (Exception e) { n = "?"; }
            titles[i] = (n == null || n.isEmpty()) ? "未命名设备" : n;
            subs[i] = d.getAddress();
        }
        new YdSheet(this)
                .title("选择要操作的设备")
                .tag("扫到 " + devices.size() + " 台", YdSheet.Tone.INFO)
                .choices(titles, subs, -1, false, which -> {
                    BluetoothDevice d = devices.get(which);
                    String n;
                    try { n = d.getName(); } catch (Exception e) { n = "设备"; }
                    OdoStore.setMac(this, d.getAddress());
                    OdoStore.setName(this, n == null ? "设备" : n);
                    LogBus.add("UI", "选中 " + d.getAddress() + " " + n);
                    refreshHeader();
                })
                .cancelButton("取消")
                .show();
    }

    // ==================== 连接与指令 ====================

    private void connectTarget() {
        String mac = OdoStore.mac(this);
        if (mac.isEmpty()) { toast("先扫描并选一个设备"); return; }
        LogBus.add("UI", "发起连接 " + mac);
        SyncManager.get().sync(this, (ok, msg, snap) -> runOnUiThread(() -> {
            LogBus.add("UI", "结果 " + (ok ? "成功" : "失败") + "：" + msg);
            if (snap != null && !snap.valid) {
                LogBus.add("UI", "原始回包 " + snap.raw);
            } else if (ok && snap != null) {
                LogBus.add("UI", String.format(Locale.US,
                        "解析 odo=%.1f soc=%.0f rng=%.0f trip=%.1f spd=%.0f",
                        snap.odo, snap.soc, snap.range, snap.trip, snap.speed));
            }
            refreshHeader();
        }));
    }

    private void sendStatus() {
        String mac = OdoStore.mac(this);
        if (mac.isEmpty()) { toast("先扫描并选一个设备"); return; }
        LogBus.add("UI", "发送车况查询 07 01 0D");
        SyncManager.get().sync(this, (ok, msg, snap) ->
                runOnUiThread(() -> LogBus.add("UI", "车况结果 " + msg)));
    }

    // ==================== 自动联调（配合 Mac 模拟车） ====================

    /**
     * 按广播名扫描设备，找到后绑定并发起一次同步。
     * parse=true 时写入模拟器的协议参数（FFE0/FFE1，指令下标 2，ODO 3，SOC 5，续航 6，本次 8，速度 10，缩放 10，大端）；
     * parse=false 时清空参数，走自动选特征 + 原始数据兜底。
     */
    private void autoTest(String name, boolean parse) {
        LogBus.add("AUTO", "自动联调：扫描 " + name + " parse=" + parse);
        if (parse) {
            String b = "-0000-1000-8000-00805f9b34fb";
            Protocol.save(this, "0000ffe0" + b, "0000ffe1" + b, "0000ffe1" + b,
                    2, 3, 5, 6, 8, 10, 10, true);
        } else {
            Protocol.save(this, "", "", "", 2, -1, -1, -1, -1, -1, 10, true);
        }
        LogBus.add("AUTO", "协议 " + Protocol.status());
        BluetoothAdapter a = new BleClient(this).adapter();
        final BluetoothLeScanner sc = a == null || !a.isEnabled() ? null : a.getBluetoothLeScanner();
        if (sc == null) { LogBus.add("AUTO", "蓝牙不可用"); return; }
        final boolean[] hit = {false};
        final int[] total = {0};
        final java.util.Set<String> seen = new java.util.HashSet<>();
        final ScanCallback scb = new ScanCallback() {
            @Override
            public void onScanResult(int t, ScanResult r) {
                if (hit[0]) return;
                total[0]++;
                android.bluetooth.le.ScanRecord rec = r.getScanRecord();
                String n = rec != null ? rec.getDeviceName() : null;
                if (n == null) { try { n = r.getDevice().getName(); } catch (Exception ignored) {} }
                boolean vendor = false;
                if (rec != null && rec.getServiceUuids() != null) {
                    for (android.os.ParcelUuid u : rec.getServiceUuids()) {
                        if (u.getUuid().toString().toLowerCase(Locale.US).startsWith("0000ffe0")) vendor = true;
                    }
                }
                String addr = r.getDevice().getAddress();
                if (seen.add(addr) && seen.size() <= 60 && (n != null || vendor || (rec != null && rec.getServiceUuids() != null && !rec.getServiceUuids().isEmpty()))) {
                    LogBus.add("AUTO", "扫到 " + addr + " name=" + n + " rssi=" + r.getRssi() + (vendor ? " [车机服务]" : "") + " svc=" + (rec == null ? null : rec.getServiceUuids()));
                }
                // macOS 不使用自定义广播名（会广播截断的电脑名），所以带 FFE0 服务即视为命中。只精确匹配模拟器用的 FFE0，不按名字前缀或 E781 前缀匹配，避免连到附近别人的雅迪车
                boolean match = name.equals(n) || vendor;
                if (!match) return;
                hit[0] = true;
                try { sc.stopScan(this); } catch (Exception ignored) {}
                final BluetoothDevice d = r.getDevice();
                final int rssi = r.getRssi();
                runOnUiThread(() -> {
                    LogBus.add("AUTO", "找到 " + d.getAddress() + " rssi=" + rssi);
                    OdoStore.setMac(DebugActivity.this, d.getAddress());
                    OdoStore.setName(DebugActivity.this, name);
                    refreshHeader();
                    connectTarget();
                });
            }

            @Override
            public void onScanFailed(int e) { LogBus.add("AUTO", "扫描失败 code=" + e); }
        };
        try {
            sc.startScan(java.util.Collections.singletonList(new android.bluetooth.le.ScanFilter.Builder().setServiceUuid(android.os.ParcelUuid.fromString("0000ffe0-0000-1000-8000-00805f9b34fb")).build()), new ScanSettings.Builder()
                    .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), scb);
        } catch (Exception e) { LogBus.add("AUTO", "扫描失败 " + e); return; }
        dbgScroll.postDelayed(() -> {
            if (hit[0]) return;
            hit[0] = true;
            try { sc.stopScan(scb); } catch (Exception ignored) {}
            LogBus.add("AUTO", "15 秒内没扫到 " + name + "（共收到 " + total[0] + " 条广播，" + seen.size() + " 个设备）");
        }, 15000);
    }

    // ==================== 参数配置 ====================

    private void editParams() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);

        EditText etSvc = field(box, "服务 UUID", Protocol.SERVICE_UUID);
        EditText etWr = field(box, "写入特征 UUID", Protocol.WRITE_UUID);
        EditText etNt = field(box, "通知特征 UUID", Protocol.NOTIFY_UUID);
        EditText etCmd = num(box, "指令字节下标（留空 = 不校验）", Protocol.OFF_CMD);
        EditText etOdo = num(box, "ODO 偏移（字节）", Protocol.OFF_ODO);
        EditText etSoc = num(box, "SOC 偏移", Protocol.OFF_SOC);
        EditText etRng = num(box, "续航偏移", Protocol.OFF_RANGE);
        EditText etTrip = num(box, "本次里程偏移", Protocol.OFF_TRIP);
        EditText etSpd = num(box, "速度偏移", Protocol.OFF_SPEED);
        EditText etScale = num(box, "缩放倍数（原始值/该数）", Protocol.SCALE);
        android.widget.CheckBox cbBe = new android.widget.CheckBox(this);
        cbBe.setText("大端字节序（取消勾选 = 小端）");
        cbBe.setTextSize(12);
        cbBe.setChecked(Protocol.BIG_ENDIAN);
        box.addView(cbBe);

        new YdSheet(this)
                .title("协议偏移参数配置")
                .tag("调试专用", YdSheet.Tone.MUTE)
                .customView(box)
                .cancelButton("取消")
                .primaryButton("保存参数", () -> {
                    Protocol.save(this,
                            text(etSvc), text(etWr), text(etNt), parse(etCmd),
                            parse(etOdo), parse(etSoc), parse(etRng),
                            parse(etTrip), parse(etSpd), parse(etScale), cbBe.isChecked());
                    refreshHeader();
                    LogBus.add("UI", "参数已保存：" + Protocol.status());
                    toast("已保存");
                })
                .show();
    }

    private EditText field(LinearLayout box, String hint, String val) {
        float density = getResources().getDisplayMetrics().density;
        int dp8 = Math.round(8 * density);
        int dp10 = Math.round(10 * density);
        TextView t = new TextView(this);
        t.setText(hint);
        t.setTextSize(11);
        t.setTextColor(getColor(R.color.text2));
        t.setPadding(0, dp8, 0, Math.round(3 * density));
        box.addView(t);
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setTextSize(12);
        e.setSingleLine(true);
        e.setBackgroundResource(R.drawable.fill_bg);
        e.setPadding(dp10, dp8, dp10, dp8);
        e.setText(val == null ? "" : val);
        box.addView(e);
        return e;
    }

    private EditText num(LinearLayout box, String hint, int val) {
        EditText e = field(box, hint, val < 0 ? "" : String.valueOf(val));
        e.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_SIGNED);
        return e;
    }

    private String text(EditText e) { return e.getText().toString().trim(); }

    private int parse(EditText e) {
        try { return Integer.parseInt(e.getText().toString().trim()); }
        catch (Exception ex) { return -1; }
    }

    // ==================== 日志 ====================

    @Override
    public void onLog(String line) {
        dbgLog.append(line + "\n");
        dbgScroll.post(() -> dbgScroll.fullScroll(android.view.View.FOCUS_DOWN));
    }

    /** 长按「填参数」注入演示数据，用于联调前预览界面 */
    private void fillMock() {
        com.yadea.odo.data.TtpData d = com.yadea.odo.core.MockData.build();
        com.yadea.odo.data.TtpStore.save(this, d);
        com.yadea.odo.data.OdoStore.Snap s = new com.yadea.odo.data.OdoStore.Snap();
        s.odo = d.num("odo");
        s.soc = d.num("soc");
        s.range = d.num("range");
        s.trip = d.num("trip");
        s.speed = d.num("speed");
        s.time = System.currentTimeMillis();
        s.socTime = s.time;
        s.valid = true;
        com.yadea.odo.data.OdoStore.save(this, s);
        com.yadea.odo.data.OdoStore.setState(this, "已连接");
        // 已绑定真车时不覆盖地址，否则之后的连接都会连到这个假地址上
        if (com.yadea.odo.data.OdoStore.mac(this).isEmpty()) {
            com.yadea.odo.data.OdoStore.setMac(this, "C1:33:64:07:24:4E");
            com.yadea.odo.data.OdoStore.setName(this, "YD6407244E");
        }

        // 造历史：今天两条（算出今日里程）+ 过去 10 天各一条
        com.yadea.odo.data.OdoDb db = com.yadea.odo.data.OdoDb.get(this);
        long now = System.currentTimeMillis();
        db.insert(1222.2, 81, 65, 12.3, 0, com.yadea.odo.data.OdoDb.todayStart() + 8 * 3600000L, "MOCK", "{}");
        db.insert(1234.5, 78, 62, 12.3, 0, now, "MOCK", "{}");
        for (int i = 1; i <= 10; i++) {
            long ts = now - i * 86400000L;
            double odo = 1234.5 - 12.3 - i * 6.4;
            db.insert(odo, 78 + i, 62 + i, 12.3, 0, ts, "MOCK", "{}");
        }

        com.yadea.odo.widget.OdoWidget.refresh(this);
        refreshHeader();
        LogBus.add("UI", "已注入演示数据 + 11 天历史");
        toast("演示数据已注入");
    }

    private void copyLog() {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        cm.setPrimaryClip(ClipData.newPlainText("yadea-log", LogBus.dump()));
        toast("日志已复制到剪贴板");
    }

    private void toast(String m) { Toast.makeText(this, m, Toast.LENGTH_SHORT).show(); }
}
