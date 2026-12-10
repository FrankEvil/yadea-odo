package com.yadea.odo.core;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * GATT 客户端。一次会话：连接 -> 发现服务 -> 订阅 -> 发指令 -> 收包 -> 断开。
 * 不做长连接，也不主动扫描（除绑定流程外），避免与小米车钥匙抢占。
 */
public class BleClient {

    private static final String TAG = "YadeaBle";
    private static final UUID CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");

    public interface Callback {
        void onLog(String msg);
        void onData(TtpParser.Snap snap);
        void onFail(String reason);
        void onDone();
    }

    private final Context ctx;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private BluetoothAdapter adapter;
    private BluetoothLeScanner scanner;
    private BluetoothGatt gatt;
    private BluetoothGattCharacteristic writeChar, notifyChar;
    private Callback cb;
    private boolean gotData;

    public BleClient(Context c) {
        this.ctx = c.getApplicationContext();
        BluetoothManager bm = (BluetoothManager) ctx.getSystemService(Context.BLUETOOTH_SERVICE);
        adapter = bm != null ? bm.getAdapter() : BluetoothAdapter.getDefaultAdapter();
        if (adapter != null) scanner = adapter.getBluetoothLeScanner();
    }

    public BluetoothAdapter adapter() { return adapter; }

    private void log(String s) {
        Log.d(TAG, s);
        LogBus.add("BLE", s);
        if (cb != null) ui.post(() -> cb.onLog(s));
    }

    /** 把 GATT 状态码翻译成人话，联调时一眼看出卡在哪 */
    private static String statusText(int st) {
        switch (st) {
            case 0: return "成功";
            case 1: return "未知错误";
            case 2: return "读不支持";
            case 3: return "写不支持";
            case 4: return "读失败";
            case 5: return "写失败";
            case 6: return "请求超时";
            case 7: return "服务不存在";
            case 8: return "设备已断开";
            case 13: return "参数无效";
            case 14: return "需要加密";
            case 15: return "需要认证";
            case 19: return "对端终止";
            case 22: return "底层栈错误";
            case 133: return "GATT_ERROR（通常为连接被拒或设备已连）";
            case 137: return "设备未找到";
            case 143: return "连接被取消";
            case 147: return "连接超时";
            default: return "码 " + st;
        }
    }

    // ==================== 扫描（仅绑定流程使用） ====================

    public interface ScanCb { void onFound(List<BluetoothDevice> list); }

    public void scan(ScanCb out, long durationMs) {
        if (adapter == null || !adapter.isEnabled() || scanner == null) {
            if (out != null) out.onFound(new ArrayList<>());
            return;
        }
        final List<BluetoothDevice> found = new ArrayList<>();
        ScanCallback scb = new ScanCallback() {
            @Override public void onScanResult(int t, ScanResult r) { add(r); }
            @Override public void onBatchScanResults(List<ScanResult> rs) { for (ScanResult r : rs) add(r); }
            private void add(ScanResult r) {
                BluetoothDevice d = r.getDevice();
                if (d == null) return;
                for (BluetoothDevice x : found) if (x.getAddress().equals(d.getAddress())) return;
                found.add(d);
                if (out != null) out.onFound(new ArrayList<>(found));
            }
        };
        ScanSettings st = new ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build();
        try { scanner.startScan(null, st, scb); } catch (Exception e) { log("扫描失败 " + e); }
        ui.postDelayed(() -> {
            try { scanner.stopScan(scb); } catch (Exception ignored) {}
        }, durationMs);
    }

    // ==================== 已配对候选 ====================

    /**
     * 已配对设备里名字像雅迪车的。
     * 车机广播名形如 YD00112233，用前缀过滤可以避开周围上百个无关设备。
     */
    public List<BluetoothDevice> bondedCandidates() {
        List<BluetoothDevice> out = new ArrayList<>();
        if (adapter == null) return out;
        try {
            for (BluetoothDevice d : adapter.getBondedDevices()) {
                String n = null;
                try { n = d.getName(); } catch (Exception ignored) {}
                if (n == null) continue;
                String u = n.toUpperCase(Locale.US);
                if (u.startsWith("YD") || u.contains("YADEA") || u.contains("雅迪")) out.add(d);
            }
        } catch (Exception e) { log("读取已配对失败 " + e); }
        return out;
    }

    /**
     * 按地址找已配对设备。车机使用可解析私有地址（RPA），
     * 直接 getRemoteDevice(旧地址) 可能拿不到正确句柄，优先走配对表。
     */
    private BluetoothDevice resolve(String mac) {
        if (adapter == null) return null;
        try {
            for (BluetoothDevice d : adapter.getBondedDevices()) {
                if (d.getAddress() != null && d.getAddress().equalsIgnoreCase(mac)) return d;
            }
        } catch (Exception ignored) {}
        try { return adapter.getRemoteDevice(mac); } catch (Exception e) { return null; }
    }

    // ==================== 一次性会话 ====================

    public void session(String mac, Callback c) {
        this.cb = c;
        this.gotData = false;
        if (adapter == null) { fail("蓝牙不可用"); return; }
        if (!adapter.isEnabled()) { fail("蓝牙未开启"); return; }
        if (mac == null || mac.isEmpty()) { fail("未绑定车辆"); return; }

        BluetoothDevice d = resolve(mac);
        if (d == null) { fail("找不到该设备，可能已从系统配对中移除"); return; }
        log("目标 " + d.getAddress() + " bond=" + d.getBondState());

        log("连接 " + mac);
        close();
        try {
            if (Build.VERSION.SDK_INT >= 23) {
                gatt = d.connectGatt(ctx, false, gattCb, BluetoothDevice.TRANSPORT_LE);
            } else {
                gatt = d.connectGatt(ctx, false, gattCb);
            }
        } catch (Exception e) { fail("连接异常 " + e.getMessage()); }
    }

    private final BluetoothGattCallback gattCb = new BluetoothGattCallback() {

        @Override
        public void onConnectionStateChange(BluetoothGatt g, int status, int newState) {
            log("连接状态 status=" + status + "(" + statusText(status) + ") state="
                    + (newState == BluetoothProfile.STATE_CONNECTED ? "已连接"
                    : newState == BluetoothProfile.STATE_DISCONNECTED ? "已断开" : String.valueOf(newState)));
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                try { g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH); } catch (Exception ignored) {}
                g.discoverServices();
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                if (!gotData) fail("连接被断开 status=" + status);
                else finish();
            }
        }

        @Override
        public void onServicesDiscovered(BluetoothGatt g, int status) {
            log("服务发现 status=" + status + "(" + statusText(status) + ")");
            if (Protocol.gattReady()) {
                BluetoothGattService svc = g.getService(UUID.fromString(Protocol.SERVICE_UUID));
                if (svc != null) {
                    writeChar = svc.getCharacteristic(UUID.fromString(Protocol.WRITE_UUID));
                    notifyChar = svc.getCharacteristic(UUID.fromString(Protocol.NOTIFY_UUID));
                }
            }
            if (writeChar == null || notifyChar == null) {
                // 参数未配置：打印全部服务与特征，供联调取值
                for (BluetoothGattService s : g.getServices()) {
                    log("SVC " + s.getUuid());
                    for (BluetoothGattCharacteristic ch : s.getCharacteristics()) {
                        int p = ch.getProperties();
                        String perm = ((p & 0x08) != 0 ? "W" : "-")
                                + ((p & 0x04) != 0 ? "w" : "-")
                                + ((p & 0x02) != 0 ? "R" : "-")
                                + ((p & 0x20) != 0 ? "I" : "-")
                                + ((p & 0x10) != 0 ? "N" : "-");
                        log("  CHR " + ch.getUuid() + " [" + perm + "]");
                        if (writeChar == null && ((p & 0x08) != 0 || (p & 0x04) != 0)) writeChar = ch;
                        if (notifyChar == null && ((p & 0x10) != 0 || (p & 0x20) != 0)) notifyChar = ch;
                    }
                }
            }
            if (writeChar == null) { fail("未找到可写特征"); return; }
            if (notifyChar != null) subscribe(g, notifyChar);
            send(Protocol.CMD_STATUS);
        }

        @Override
        public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor d, int status) {
            log("订阅 status=" + status + "(" + statusText(status) + ")");
        }

        @Override
        public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic c, int status) {
            log("写入 status=" + status + "(" + statusText(status) + ")");
        }

        @Override
        public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c) {
            byte[] v = c.getValue();
            log("回包 " + TtpParser.hex(v));
            TtpParser.Snap s = TtpParser.parse(v);
            if (s != null) {
                gotData = true;
                if (cb != null) ui.post(() -> cb.onData(s));
                finish();
            }
        }
    };

    private void subscribe(BluetoothGatt g, BluetoothGattCharacteristic c) {
        try {
            g.setCharacteristicNotification(c, true);
            BluetoothGattDescriptor d = c.getDescriptor(CCCD);
            if (d == null) return;
            if (Build.VERSION.SDK_INT >= 33) {
                g.writeDescriptor(d, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
            } else {
                d.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
                g.writeDescriptor(d);
            }
        } catch (Exception e) { log("订阅失败 " + e); }
    }

    public void send(byte[] cmd) {
        if (gatt == null || writeChar == null) return;
        log("发送 " + TtpParser.hex(cmd));
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                gatt.writeCharacteristic(writeChar, cmd, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
            } else {
                writeChar.setValue(cmd);
                gatt.writeCharacteristic(writeChar);
            }
        } catch (Exception e) { log("发送失败 " + e); }
    }

    private void fail(String reason) {
        log("失败: " + reason);
        close();
        if (cb != null) { Callback c = cb; cb = null; ui.post(() -> c.onFail(reason)); }
    }

    private void finish() {
        close();
        if (cb != null) { Callback c = cb; cb = null; ui.post(c::onDone); }
    }

    public void close() {
        if (gatt != null) {
            try { gatt.disconnect(); gatt.close(); } catch (Exception ignored) {}
            gatt = null;
        }
        writeChar = null;
        notifyChar = null;
    }

    /** 释放回调，避免泄漏 */
    public void abort() {
        cb = null;
        close();
    }
}
