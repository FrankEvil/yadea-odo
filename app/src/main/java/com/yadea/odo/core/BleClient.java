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
import android.bluetooth.BluetoothStatusCodes;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * GATT 客户端。一次会话：连接 -> 发现服务 -> 订阅 -> 发指令 -> 收包 -> 断开。
 * 不做长连接，也不主动扫描（除绑定流程外），避免与小米车钥匙抢占。
 *
 * 设计要点：
 * 1. 所有 GATT 回调统一切到主线程处理，状态字段不跨线程。
 * 2. 投递回调前先把 cb 拷到局部变量，避免 fail()/finish() 置空后 NPE。
 * 3. GATT 同一时刻只能有一个未完成操作：写 CCCD 后等 onDescriptorWrite 再写指令。
 * 4. 收到任何回包都算通信成功；解析不出字段时按原始数据返回，不再静默丢弃。
 * 5. stage 记录当前卡在哪一步，超时/失败时一并报出。
 * 6. 自动模式下候选服务不止一个时，读车况会逐个试探，谁回包用谁。
 */
public class BleClient {

    private static final UUID CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");
    private static final String BASE_SUFFIX = "-0000-1000-8000-00805f9b34fb";
    /** 收到解析不了的回包后，再等这么久收集分包，然后按原始数据返回 */
    private static final long RAW_WAIT_MS = 1500;
    /** 车控指令写成功后，等这么久看车有没有回执 */
    private static final long CMD_WAIT_MS = 1000;
    /** 逐个服务试探时，两次写入之间隔这么久，给前一个服务留出回包时间 */
    private static final long PROBE_GAP_MS = 1200;
    /** 读车辆信息整体最多等这么久，超时就跳过去继续读车况，不让它拖垮一次同步 */
    private static final long INFO_TIMEOUT_MS = 4000;
    /** 蓝牙标准的「设备信息」服务，车型、序列号、版本都在里面 */
    private static final UUID DEVICE_INFO_SVC = UUID.fromString("0000180a-0000-1000-8000-00805f9b34fb");

    public interface Callback {
        void onLog(String msg);
        void onData(TtpParser.Snap snap);
        void onFail(String reason);
        void onDone();
        /** 读到一项车辆信息。只有会话前调用过 wantInfo(true) 才会回调 */
        default void onInfo(int uuid, String value) { }
        /** 车辆信息读完了（读完、车上没有、或者超时都算），之后不会再有 onInfo */
        default void onInfoDone() { }
    }

    private final Context ctx;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private BluetoothAdapter adapter;
    private BluetoothLeScanner scanner;
    private BluetoothGatt gatt;
    private BluetoothGattCharacteristic writeChar, notifyChar;
    private Callback cb;

    /** 会话序号，延迟任务据此判断是否已过期 */
    private int sid;
    private byte[] sessionCmd;
    /** true = 读车况（必须等回包）；false = 车控指令（写成功即可） */
    private boolean isQuery;
    /** 订阅完成后要发送的指令 */
    private byte[] pendingCmd;
    private boolean writeOk, delivered, waitArmed;
    private int rawCount;
    /** 最近一包解析成功的结果。车在部分状态下发的包不带电量，所以先留着的包，等后面带电量的 */
    private TtpParser.Snap lastSnap;
    private final ByteArrayOutputStream rawBuf = new ByteArrayOutputStream();
    private final StringBuilder rawHex = new StringBuilder();
    private volatile String stage = "空闲";

    /**
     * 自动模式（协议参数没配置）下车上有好几个候选服务时，不赌哪一个：
     * 把候选的通知特征全部订阅，再逐个往写入特征里发查询，谁回包用谁。
     * 只在读车况时这样做；车控指令只发往排在第一的候选服务。
     */
    private boolean multi;
    /** 旧指令都没人应答之后，官方 App 的那条车况查询指令发过没有。一次会话只发一次 */
    private boolean ydProbeDone;
    private final List<BluetoothGattCharacteristic> subQueue = new ArrayList<>();
    private final List<BluetoothGattCharacteristic> probeWrite = new ArrayList<>();
    private int probeIdx;

    /**
     * 这次会话要不要顺带读车辆信息（型号、序列号、版本）。默认不读。
     * 读完的结果通过 Callback.onInfo 一项一项交回去，这里不存。读不到或超时都不影响后面读车况。
     */
    private boolean wantInfo;
    private final List<BluetoothGattCharacteristic> infoQueue = new ArrayList<>();
    private int infoIdx, infoCount;
    private boolean infoPending, infoAwaiting;

    public BleClient(Context c) {
        this.ctx = c.getApplicationContext();
        LogBus.init(ctx);
        BluetoothManager bm = (BluetoothManager) ctx.getSystemService(Context.BLUETOOTH_SERVICE);
        adapter = bm != null ? bm.getAdapter() : BluetoothAdapter.getDefaultAdapter();
        if (adapter != null) scanner = adapter.getBluetoothLeScanner();
    }

    public BluetoothAdapter adapter() { return adapter; }

    /** 当前会话进行到哪一步，超时提示用 */
    public String stage() { return stage; }

    private void log(String s) {
        LogBus.add("BLE", s);
        final Callback c = cb;
        if (c != null) ui.post(() -> c.onLog(s));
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
     * 系统里已配对的全部设备：名字像雅迪车的排在最前面，其余按名字排序。
     * 绑定车辆只从这里选，不做扫描：车机只和配对过的手机保持连接，
     * 扫描反而会把附近别人的雅迪车列出来。
     */
    public List<BluetoothDevice> bondedDevices() {
        List<BluetoothDevice> all = new ArrayList<>();
        if (adapter == null) return all;
        try {
            all.addAll(adapter.getBondedDevices());
        } catch (Exception e) { log("读取已配对失败 " + e); }
        all.sort((a, b) -> {
            int s = Boolean.compare(looksLikeYadea(a), looksLikeYadea(b));
            return s != 0 ? s : String.valueOf(safeName(a)).compareToIgnoreCase(String.valueOf(safeName(b)));
        });
        return all;
    }

    /** 已配对设备里名字像雅迪车的（广播名以 YD 开头） */
    public List<BluetoothDevice> bondedCandidates() {
        List<BluetoothDevice> out = new ArrayList<>();
        for (BluetoothDevice d : bondedDevices()) if (looksLikeYadea(d)) out.add(d);
        return out;
    }

    public static boolean looksLikeYadea(BluetoothDevice d) {
        String n = safeName(d);
        if (n == null) return false;
        String u = n.toUpperCase(Locale.US);
        return u.startsWith("YD") || u.contains("YADEA") || u.contains("雅迪");
    }

    /** 设备名；没有权限或读不到时返回 null，不抛异常 */
    public static String safeName(BluetoothDevice d) {
        try { return d.getName(); } catch (Exception ignored) { return null; }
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

    /** 这次会话要不要顺带读车辆信息。要在 session() 之前调用 */
    public void wantInfo(boolean v) { wantInfo = v; }

    /** 读车况 */
    public void session(String mac, Callback c) { session(mac, Protocol.CMD_STATUS, c); }

    /** 发任意指令；指令为车况查询时按读车况处理，必须等到回包 */
    public void session(String mac, byte[] cmd, Callback c) {
        close();
        sid++;
        cb = c;
        sessionCmd = cmd != null ? cmd : Protocol.CMD_STATUS;
        isQuery = Arrays.equals(sessionCmd, Protocol.CMD_STATUS);
        pendingCmd = null;
        writeOk = false;
        delivered = false;
        waitArmed = false;
        multi = false;
        ydProbeDone = false;
        subQueue.clear();
        probeWrite.clear();
        probeIdx = 0;
        infoQueue.clear();
        infoIdx = 0;
        infoCount = 0;
        infoPending = false;
        infoAwaiting = false;
        rawCount = 0;
        lastSnap = null;
        rawBuf.reset();
        rawHex.setLength(0);
        stage = "准备";
        log("会话 #" + sid + " " + (isQuery ? "读车况" : "车控") + " 指令 " + TtpParser.hex(sessionCmd)
                + " 协议 " + Protocol.status());

        if (adapter == null) { fail("蓝牙不可用"); return; }
        if (!adapter.isEnabled()) { fail("蓝牙未开启"); return; }
        if (mac == null || mac.isEmpty()) { fail("未绑定车辆"); return; }

        BluetoothDevice d = resolve(mac);
        if (d == null) { fail("找不到该设备，可能已从系统配对中移除"); return; }
        log("目标 " + d.getAddress() + " bond=" + d.getBondState());

        stage = "连接中";
        log("连接 " + mac);
        try {
            gatt = d.connectGatt(ctx, false, gattCb, BluetoothDevice.TRANSPORT_LE);
            if (gatt == null) fail("connectGatt 返回空");
        } catch (Exception e) { fail("连接异常 " + e.getMessage()); }
    }

    /** 系统回调全部切到主线程，避免与超时/延迟任务并发改状态 */
    private final BluetoothGattCallback gattCb = new BluetoothGattCallback() {
        @Override
        public void onConnectionStateChange(BluetoothGatt g, int status, int newState) {
            ui.post(() -> onConn(g, status, newState));
        }

        @Override
        public void onServicesDiscovered(BluetoothGatt g, int status) {
            ui.post(() -> onServices(g, status));
        }

        @Override
        public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor d, int status) {
            ui.post(() -> onDescWrite(g, status));
        }

        @Override
        public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic c, int status) {
            ui.post(() -> onCharWrite(g, status));
        }

        /** Android 13+ */
        @Override
        public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c, byte[] value) {
            final byte[] v = value == null ? new byte[0] : value.clone();
            final String from = "…" + tail4(c.getUuid());
            ui.post(() -> onNotify(g, v, from));
        }

        /** Android 12 及以下。13+ 系统会两个重载都调，这里跳过避免重复处理 */
        @Override
        @SuppressWarnings("deprecation")
        public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c) {
            if (Build.VERSION.SDK_INT >= 33) return;
            byte[] raw = c.getValue();
            final byte[] v = raw == null ? new byte[0] : raw.clone();
            final String from = "…" + tail4(c.getUuid());
            ui.post(() -> onNotify(g, v, from));
        }

        /** Android 13+ */
        @Override
        public void onCharacteristicRead(BluetoothGatt g, BluetoothGattCharacteristic c, byte[] value, int status) {
            final byte[] v = value == null ? new byte[0] : value.clone();
            ui.post(() -> onCharRead(g, c, v, status));
        }

        /** Android 12 及以下。13+ 系统只会调上面那个重载，和通知的处理方式一样 */
        @Override
        @SuppressWarnings("deprecation")
        public void onCharacteristicRead(BluetoothGatt g, BluetoothGattCharacteristic c, int status) {
            if (Build.VERSION.SDK_INT >= 33) return;
            byte[] raw = null;
            try { raw = c.getValue(); } catch (Exception ignored) {}
            final byte[] v = raw == null ? new byte[0] : raw.clone();
            ui.post(() -> onCharRead(g, c, v, status));
        }
    };

    /** 旧会话残留的回调直接丢弃，避免串到新会话里 */
    private boolean stale(BluetoothGatt g) {
        if (g == gatt && g != null) return false;
        try { if (g != null) g.close(); } catch (Exception ignored) {}
        return true;
    }

    private void onConn(BluetoothGatt g, int status, int newState) {
        if (stale(g)) return;
        log("连接状态 status=" + status + "(" + statusText(status) + ") state="
                + (newState == BluetoothProfile.STATE_CONNECTED ? "已连接"
                : newState == BluetoothProfile.STATE_DISCONNECTED ? "已断开" : String.valueOf(newState)));
        if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
            stage = "发现服务";
            try { g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH); } catch (Exception ignored) {}
            if (!g.discoverServices()) fail("发起服务发现失败");
            return;
        }
        // 断开或出错：已经收到的回包先交付
        if (rawCount > 0 && !delivered) deliverWhatWeHave();
        if (delivered || (!isQuery && writeOk)) finish();
        else fail("连接断开（卡在：" + stage + "）status=" + status + "(" + statusText(status) + ")");
    }

    private void onServices(BluetoothGatt g, int status) {
        if (stale(g)) return;
        log("服务发现 status=" + status + "(" + statusText(status) + ")");
        if (status != BluetoothGatt.GATT_SUCCESS) { fail("服务发现失败 status=" + status); return; }
        dumpServices(g);

        // 要读车辆信息时先读，读完再往下走。GATT 同一时刻只能有一个操作，不能和订阅、发指令交叉。
        if (wantInfo && startInfo(g)) return;
        afterServices(g);
    }

    /**
     * 读车上的「设备信息」服务。返回 true 表示已经开始读，读完（或超时）会自己接着走后面的步骤。
     * 车上没有这个服务、或者里面没有可读的特征时返回 false。读不到不影响后面读车况。
     */
    private boolean startInfo(BluetoothGatt g) {
        infoQueue.clear();
        BluetoothGattService svc = null;
        try { svc = g.getService(DEVICE_INFO_SVC); } catch (Exception ignored) {}
        if (svc != null) {
            for (int id : DeviceInfoCodec.ORDER) {
                try {
                    BluetoothGattCharacteristic ch = svc.getCharacteristic(UUID.fromString(DeviceInfoCodec.uuid(id)));
                    if (ch != null && (ch.getProperties() & BluetoothGattCharacteristic.PROPERTY_READ) != 0) {
                        infoQueue.add(ch);
                    }
                } catch (Exception ignored) {}
            }
        }
        if (infoQueue.isEmpty()) {
            log("车上没有可读的车辆信息（设备信息服务" + (svc == null ? "不存在" : "里没有可读的特征") + "）");
            infoDone();
            return false;
        }
        log("读取车辆信息，共 " + infoQueue.size() + " 项");
        stage = "读取车辆信息";
        infoIdx = 0;
        infoCount = 0;
        infoPending = true;
        final int my = sid;
        ui.postDelayed(() -> {
            if (my != sid || !infoPending || cb == null || gatt == null) return;
            log("读取车辆信息超时，不等了，继续读车况");
            infoPending = false;
            infoDone();
            afterServices(gatt);
        }, INFO_TIMEOUT_MS);
        readNextInfo();
        return true;
    }

    /** 一项一项地读，每读完一项再读下一项 */
    private void readNextInfo() {
        if (!infoPending || gatt == null) return;
        if (infoIdx >= infoQueue.size()) {
            infoPending = false;
            log("车辆信息读完，读到 " + infoCount + " 项");
            infoDone();
            afterServices(gatt);
            return;
        }
        boolean ok;
        try { ok = gatt.readCharacteristic(infoQueue.get(infoIdx)); } catch (Exception e) { ok = false; }
        if (!ok) {
            log("读 " + DeviceInfoCodec.name(shortId(infoQueue.get(infoIdx))) + " 没能发起，跳过");
            infoIdx++;
            readNextInfo();
            return;
        }
        infoAwaiting = true;
    }

    private void onCharRead(BluetoothGatt g, BluetoothGattCharacteristic c, byte[] v, int status) {
        if (stale(g)) return;
        if (!infoPending || !infoAwaiting) return;
        infoAwaiting = false;
        int id = shortId(c);
        String text = status == BluetoothGatt.GATT_SUCCESS ? DeviceInfoCodec.format(id, v) : "";
        if (status != BluetoothGatt.GATT_SUCCESS) {
            log("读 " + DeviceInfoCodec.name(id) + " 失败 status=" + status + "(" + statusText(status) + ")");
        } else if (text.isEmpty()) {
            log("读 " + DeviceInfoCodec.name(id) + "：空值");
        } else {
            infoCount++;
            log("车辆信息 " + DeviceInfoCodec.name(id) + " = " + text);
            final Callback c0 = cb;
            if (c0 != null) c0.onInfo(id, text);
        }
        infoIdx++;
        readNextInfo();
    }

    private void infoDone() {
        final Callback c0 = cb;
        if (c0 != null) c0.onInfoDone();
    }

    /** 特征的 16 位编号（如 2A26）。不是蓝牙基址 UUID 时返回 -1 */
    private static int shortId(BluetoothGattCharacteristic c) {
        String s = BleUuid.short16(c.getUuid());
        return s == null ? -1 : Integer.parseInt(s, 16);
    }

    /** 选写入和通知特征、订阅、发指令 */
    private void afterServices(BluetoothGatt g) {
        writeChar = null;
        notifyChar = null;
        if (Protocol.gattReady()) {
            try {
                BluetoothGattService svc = g.getService(UUID.fromString(Protocol.SERVICE_UUID));
                if (svc != null) {
                    writeChar = svc.getCharacteristic(UUID.fromString(Protocol.WRITE_UUID));
                    notifyChar = svc.getCharacteristic(UUID.fromString(Protocol.NOTIFY_UUID));
                }
            } catch (Exception e) { log("配置的 UUID 格式有误 " + e.getMessage()); }
            if (writeChar == null || notifyChar == null) {
                log("配置的服务/特征在车上不存在，改为自动选择");
                writeChar = null;
                notifyChar = null;
            }
        }
        if (writeChar == null) autoPick(g);
        if (writeChar == null) { fail("未找到可写特征"); return; }
        log("选用 服务=" + writeChar.getService().getUuid() + " 写=" + writeChar.getUuid()
                + " 通知=" + (notifyChar == null ? "无" : notifyChar.getUuid()));
        if (notifyChar == null && isQuery) log("警告：没有可通知特征，车况回包收不到");

        if (multi) {
            // 候选不止一个：先把所有候选的通知特征订阅上，再逐个试探
            stage = "订阅中";
            subscribeNext();
        } else if (notifyChar != null && subscribe(g, notifyChar)) {
            stage = "订阅中";
            pendingCmd = sessionCmd;
        } else {
            send(sessionCmd);
        }
    }

    /** 依次订阅候选的通知特征。GATT 一次只能做一个操作，每个都要等 onDescriptorWrite 回来再订阅下一个 */
    private void subscribeNext() {
        while (!subQueue.isEmpty()) {
            if (subscribe(gatt, subQueue.remove(0))) return;       // 已发起，等回调
        }
        startProbes();
    }

    private void startProbes() {
        if (probeWrite.isEmpty()) { fail("没有可写的特征"); return; }
        probeIdx = 0;
        log("候选服务有 " + probeWrite.size() + " 个，开始逐个试探");
        sendProbe();
    }

    private void sendProbe() {
        writeChar = probeWrite.get(probeIdx);
        stage = "试探第 " + (probeIdx + 1) + " 个服务";
        log("试探 " + (probeIdx + 1) + "/" + probeWrite.size() + "：服务 "
                + writeChar.getService().getUuid() + " 写特征 " + writeChar.getUuid());
        send(Protocol.CMD_STATUS);
    }

    private void nextProbe() {
        if (probeIdx + 1 < probeWrite.size()) {
            probeIdx++;
            sendProbe();
            return;
        }
        if (sendYdQuery()) return;
        log(probeWrite.size() + " 个服务都写入成功，旧指令和新指令都没有回包");
        stage = "等待回包";
        armWait(RAW_WAIT_MS);
    }

    /**
     * 旧指令没有回包时，改发官方 App 的车况查询（一条 3E 指令）。
     * 官方 App 是用无应答写发往支持无应答写的那个写入特征，真车上是服务 B 的。
     * 一次会话只发一次。返回 false 表示已经发过，或者候选里没有支持无应答写的特征。
     */
    private boolean sendYdQuery() {
        if (ydProbeDone) return false;
        ydProbeDone = true;
        BluetoothGattCharacteristic c = null;
        for (BluetoothGattCharacteristic x : probeWrite) {
            if ((x.getProperties() & BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0) { c = x; break; }
        }
        if (c == null) return false;
        writeChar = c;
        stage = "官方车况查询";
        log("旧指令没有回包，改发官方 App 的车况查询：服务 " + c.getService().getUuid()
                + " 写特征 " + c.getUuid());
        send(Protocol.ydStatusQuery(), true);
        return true;
    }

    private void onDescWrite(BluetoothGatt g, int status) {
        if (stale(g)) return;
        log("订阅 status=" + status + "(" + statusText(status) + ")");
        if (status != BluetoothGatt.GATT_SUCCESS) log("订阅未成功，车机可能要求先配对/加密，仍尝试发送指令");
        if (multi) {
            subscribeNext();
            return;
        }
        byte[] cmd = pendingCmd;
        pendingCmd = null;
        if (cmd != null) send(cmd);
    }

    private void onCharWrite(BluetoothGatt g, int status) {
        if (stale(g)) return;
        log("写入 status=" + status + "(" + statusText(status) + ")");
        if (status != BluetoothGatt.GATT_SUCCESS) {
            fail("指令写入失败 status=" + status + "(" + statusText(status) + ")");
            return;
        }
        writeOk = true;
        if (multi) {
            final int my = sid;
            // 等一等看这个服务回不回包，不回再试下一个
            ui.postDelayed(() -> {
                if (my != sid || cb == null || delivered || rawCount > 0) return;
                nextProbe();
            }, PROBE_GAP_MS);
            return;
        }
        if (isQuery) {
            stage = "等待回包";
        } else {
            stage = "等待回执";
            armWait(CMD_WAIT_MS);
        }
    }

    private void onNotify(BluetoothGatt g, byte[] v, String from) {
        if (stale(g)) return;
        if (delivered) { log("回包(已交付后) " + TtpParser.hex(v)); return; }
        rawCount++;
        log("回包 #" + rawCount + " 来自特征 " + from + " len=" + v.length + "  " + TtpParser.hex(v));
        rawBuf.write(v, 0, v.length);
        if (rawHex.length() > 0) rawHex.append(" | ");
        rawHex.append(TtpParser.hex(v));

        TtpParser.Snap s = TtpParser.parse(v);
        // 车况包可能被拆成多个通知，单包解析不了时试试拼接后的整包
        if (s == null && rawCount > 1) s = TtpParser.parse(rawBuf.toByteArray());
        if (s != null) {
            lastSnap = s;
            if (s.socKnown()) {
                log(String.format(Locale.US, "解析成功 odo=%.1f soc=%.0f trip=%.1f", s.odo, s.soc, s.trip));
                deliver(s);
                finish();
                return;
            }
            // 车在部分状态下发的包不带电量（下标 87 是 FF），再等一等后面的包
            log(String.format(Locale.US, "解析成功 odo=%.1f trip=%.1f，这一包没带电量，等后面的包", s.odo, s.trip));
        }
        stage = "收集回包";
        armWait(RAW_WAIT_MS);
    }

    /** 延迟收尾：期间收到的包一起交付 */
    private void armWait(long ms) {
        if (waitArmed) return;
        waitArmed = true;
        final int my = sid;
        ui.postDelayed(() -> {
            if (my != sid || cb == null) return;
            if (rawCount > 0 && !delivered) deliverWhatWeHave();
            finish();
        }, ms);
    }

    /** 手上有什么就交付什么：解析成功的包优先，否则按原始数据交付 */
    private void deliverWhatWeHave() {
        if (lastSnap != null) {
            log("等到最后也没有带电量的包，按已有的包返回");
            deliver(lastSnap);
        } else {
            deliverRaw();
        }
    }

    private void deliver(TtpParser.Snap s) {
        delivered = true;
        final Callback c = cb;
        if (c != null) ui.post(() -> c.onData(s));
    }

    private void deliverRaw() {
        log("未解析出字段（偏移未配置或帧格式不符），按原始数据返回，共 " + rawCount + " 包");
        deliver(TtpParser.raw(rawBuf.toByteArray(), rawHex.toString(), rawCount));
    }

    // ==================== 特征选择 ====================

    private void dumpServices(BluetoothGatt g) {
        for (BluetoothGattService s : g.getServices()) {
            log("SVC " + s.getUuid() + " 评分 " + svcScore(s.getUuid()));
            for (BluetoothGattCharacteristic ch : s.getCharacteristics()) {
                int p = ch.getProperties();
                String perm = ((p & 0x08) != 0 ? "W" : "-")
                        + ((p & 0x04) != 0 ? "w" : "-")
                        + ((p & 0x02) != 0 ? "R" : "-")
                        + ((p & 0x20) != 0 ? "I" : "-")
                        + ((p & 0x10) != 0 ? "N" : "-");
                log("  CHR " + ch.getUuid() + " [" + perm + "]");
            }
        }
    }

    /**
     * 自动选择（协议参数没配置时）：只在认识的车辆数据服务里挑，评分高的排在前面，评分相同保持服务表里的顺序。
     * 读车况且有好几个候选时，不赌哪一个，改成全部订阅后逐个试探（见 multi）。
     */
    private void autoPick(BluetoothGatt g) {
        List<BluetoothGattService> picked = new ArrayList<>();
        List<Integer> scores = new ArrayList<>();
        for (BluetoothGattService s : g.getServices()) {
            int sc = svcScore(s.getUuid());
            if (sc < BleUuid.MIN_AUTO_PICK) continue;      // 不认识的服务不碰，可能是固件升级通道
            if (pickChar(s, true) == null) continue;
            if (pickChar(s, false) != null) sc += 20;
            int i = 0;
            while (i < picked.size() && scores.get(i) >= sc) i++;
            picked.add(i, s);
            scores.add(i, sc);
        }
        if (picked.isEmpty()) { fail("车上有服务，但没有认识的车辆数据服务。不往未知服务里写（可能是固件升级通道），请在调试页手动配置服务 UUID"); return; }
        BluetoothGattService best = picked.get(0);
        writeChar = pickChar(best, true);
        notifyChar = pickChar(best, false);
        if (notifyChar == null) {
            // 通知特征可能放在另一个认识的厂商服务里
            for (BluetoothGattService s : g.getServices()) {
                if (svcScore(s.getUuid()) < BleUuid.MIN_AUTO_PICK) continue;
                BluetoothGattCharacteristic c = pickChar(s, false);
                if (c != null) { notifyChar = c; break; }
            }
        }
        log("自动选择 服务 " + best.getUuid() + " 评分 " + scores.get(0) + "，候选共 " + picked.size() + " 个");
        if (isQuery && picked.size() > 1) {
            for (BluetoothGattService s : picked) {
                BluetoothGattCharacteristic n = pickChar(s, false);
                if (n != null) subQueue.add(n);
                probeWrite.add(pickChar(s, true));
            }
            multi = true;
        }
    }

    /**
     * 特征的短标识，日志里用它标明回包来自哪个特征。
     * 蓝牙基址 UUID（0000xxxx-…-00805f9b34fb）取 xxxx 那一段（如 FFE1）；
     * 其它 UUID 取开头 8 位（如 BEF8E7E1、BEF8E820），因为它们的末尾几位往往相同，分不出来。
     */
    private static String tail4(UUID u) {
        String s = u.toString().toLowerCase(Locale.US);
        return (s.startsWith("0000") && s.endsWith(BASE_SUFFIX) ? s.substring(4, 8) : s.substring(0, 8))
                .toUpperCase(Locale.US);
    }

    private static BluetoothGattCharacteristic pickChar(BluetoothGattService s, boolean write) {
        BluetoothGattCharacteristic best = null;
        int bestScore = -1;
        for (BluetoothGattCharacteristic ch : s.getCharacteristics()) {
            int sc = BleUuid.charScore(ch.getUuid(), ch.getProperties(), write);
            if (sc <= 0 || sc <= bestScore) continue;
            bestScore = sc;
            best = ch;
        }
        return best;
    }

    private static boolean canWrite(int p) { return BleUuid.canWrite(p); }

    private static boolean canNotify(int p) { return BleUuid.canNotify(p); }

    /** 挑选规则都在 BleUuid 里（纯 Java，可在电脑上测试） */
    static int svcScore(UUID u) { return BleUuid.serviceScore(u); }

    // ==================== 底层操作 ====================

    /** @return 是否成功发起了 CCCD 写入（成功才会有 onDescriptorWrite 回调） */
    @SuppressWarnings("deprecation")
    private boolean subscribe(BluetoothGatt g, BluetoothGattCharacteristic c) {
        try {
            if (!g.setCharacteristicNotification(c, true)) log("setCharacteristicNotification 返回 false");
            BluetoothGattDescriptor d = c.getDescriptor(CCCD);
            if (d == null) { log("通知特征无 CCCD，跳过订阅"); return false; }
            byte[] val = (c.getProperties() & 0x10) != 0
                    ? BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                    : BluetoothGattDescriptor.ENABLE_INDICATION_VALUE;
            boolean ok;
            if (Build.VERSION.SDK_INT >= 33) {
                int r = g.writeDescriptor(d, val);
                ok = r == BluetoothStatusCodes.SUCCESS;
                if (!ok) log("写 CCCD 未发起 code=" + r);
            } else {
                d.setValue(val);
                ok = g.writeDescriptor(d);
                if (!ok) log("写 CCCD 未发起");
            }
            return ok;
        } catch (Exception e) { log("订阅失败 " + e); return false; }
    }

    @SuppressWarnings("deprecation")
    private void send(byte[] cmd) { send(cmd, false); }

    /**
     * @param noResponse true = 强制用无应答写（官方 App 发 3E 指令就是这种写法）。
     *                   特征只支持无应答写时，不管这个参数都是无应答写。
     */
    private void send(byte[] cmd, boolean noResponse) {
        if (gatt == null || writeChar == null) { fail("发送时连接已失效"); return; }
        stage = "发送指令";
        // 只支持无应答写的特征必须用 NO_RESPONSE，否则会被栈拒绝
        int type = noResponse || (writeChar.getProperties() & 0x08) == 0
                ? BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                : BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT;
        log("发送 " + TtpParser.hex(cmd) + (type == BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE ? "（无应答写）" : ""));
        boolean ok;
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                int r = gatt.writeCharacteristic(writeChar, cmd, type);
                ok = r == BluetoothStatusCodes.SUCCESS;
                if (!ok) log("发送未发起 code=" + r);
            } else {
                writeChar.setWriteType(type);
                writeChar.setValue(cmd);
                ok = gatt.writeCharacteristic(writeChar);
            }
        } catch (Exception e) { log("发送异常 " + e); ok = false; }
        if (!ok) fail("指令未能发出");
    }

    private void fail(String reason) {
        log("失败: " + reason);
        close();
        final Callback c = cb;
        cb = null;
        if (c != null) ui.post(() -> c.onFail(reason));
    }

    private void finish() {
        stage = "完成";
        close();
        final Callback c = cb;
        cb = null;
        if (c != null) ui.post(c::onDone);
    }

    public void close() {
        pendingCmd = null;
        if (gatt != null) {
            BluetoothGatt g = gatt;
            gatt = null;
            try { g.disconnect(); g.close(); } catch (Exception ignored) {}
        }
        writeChar = null;
        notifyChar = null;
        multi = false;
        subQueue.clear();
        probeWrite.clear();
    }

    /** 释放回调，避免泄漏 */
    public void abort() {
        cb = null;
        close();
    }
}
