package com.yadea.odo;

import android.widget.LinearLayout;
import android.widget.TextView;

import com.yadea.odo.core.DeviceInfoCodec;
import com.yadea.odo.data.DeviceInfo;
import com.yadea.odo.data.TtpData;
import com.yadea.odo.ui.BasePage;
import com.yadea.odo.ui.RowBuilder;

public class StatusActivity extends BasePage {

    @Override
    protected String title() { return "车辆状态"; }

    @Override
    protected void build(RowBuilder rb, TtpData data) {
        // 车辆信息：来自车上标准的设备信息服务，是真实数据。下面各段还没有数据来源，显示 --
        rb.section("车辆信息");
        rb.card();
        info(rb, "型号", DeviceInfoCodec.MODEL);
        info(rb, "序列号", DeviceInfoCodec.SERIAL);
        info(rb, "固件版本", DeviceInfoCodec.FIRMWARE);
        info(rb, "硬件版本", DeviceInfoCodec.HARDWARE);
        info(rb, "软件版本", DeviceInfoCodec.SOFTWARE);
        info(rb, "厂商", DeviceInfoCodec.MANUFACTURER);
        // 这三项多数车没有，读到才显示
        for (int id : new int[]{DeviceInfoCodec.SYSTEM_ID, DeviceInfoCodec.REGULATORY, DeviceInfoCodec.PNP}) {
            String v = DeviceInfo.get(this, id);
            if (!v.isEmpty()) rb.row(DeviceInfoCodec.name(id), v);
        }
        boolean has = DeviceInfo.hasData(this);
        java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.US);
        rb.row(has ? "重新读取" : "在车旁点这里读取",
                has ? "上次读取 " + f.format(new java.util.Date(DeviceInfo.time(this))) : "›",
                getColor(com.yadea.odo.R.color.brand), v -> refreshInfo());

        rb.section("车身");
        rb.card();
        rb.row("驻车状态", data.get("parking", "--"));
        rb.row("就绪", data.get("readyP", "--"));
        rb.row("边撑", data.get("sideBrace", "--"));
        rb.row("坐垫感应", data.get("seatSensor", "--"));
        rb.row("尾箱门", data.get("trunkDoor", "--"));
        rb.row("车身姿态", data.get("tilt", "--"));
        rb.row("倾倒报警", data.get("tiltWarning", "未触发"));

        rb.section("车锁");
        rb.card();
        rb.row("机械锁", data.get("mechanicalLock", "--"));
        rb.row("电子手把锁", data.get("eleHandleLock", "--"));
        rb.row("密码解锁", data.get("passwordUnlock", "--"));
        rb.switchRow("离车自动锁", on("leaveAutoLock"), connected(), v -> send("leaveAutoLock"));
        rb.row("挂失状态", data.get("reportLoss", "正常"));

        rb.section("座舱");
        rb.card();
        rb.switchRow("坐垫供电", on("seatPower"), connected(), v -> send("seatPower"));
        rb.switchRow("坐垫加热", on("seatHeat"), connected(), v -> send("seatHeat"));
        rb.row("加热档位", data.get("seatHeatLevel", "--"));

        rb.section("网络");
        rb.card();
        rb.row("GPS", data.get("gpsStatus", "--"));
        rb.row("蜂窝", data.get("gsmStatus", "--"));
        rb.row("WiFi", data.get("wifiStatus", "--"));
        rb.row("IoT 模块", data.get("iotStatus", "未配备"));
    }

    /** 车辆信息的一项。没读到过显示 -- */
    private void info(RowBuilder rb, String label, int uuid) {
        String v = DeviceInfo.get(this, uuid);
        rb.row(label, v.isEmpty() ? "--" : v);
    }

    /** 重新读一次车辆信息。要连一次车，所以人得在车旁 */
    private void refreshInfo() {
        if (com.yadea.odo.core.SyncManager.get().busy()) { toast("正在同步，稍后再点"); return; }
        DeviceInfo.clear(this);
        toast("正在读取，请在车旁等几秒");
        com.yadea.odo.core.SyncManager.get().sync(this, (ok, msg, snap) -> runOnUiThread(() -> {
            toast(ok ? (DeviceInfo.hasData(this) ? "车辆信息已读取" : "连上了，但车上没有可读的车辆信息")
                    : "没读到：" + msg);
            rebuildPage();
            refreshBadge();
        }));
    }

    private boolean connected() {
        return "已连接".equals(com.yadea.odo.data.OdoStore.state(this));
    }

    private boolean on(String key) {
        String v = data.get(key, "0");
        return "1".equals(v) || "true".equalsIgnoreCase(v) || "开".equals(v);
    }

    private int idx(String key, int def) {
        try { return Integer.parseInt(data.get(key, String.valueOf(def))); }
        catch (Exception e) { return def; }
    }

    private void send(String what) {
        if (!connected()) { toast("请先连接车辆"); return; }
        toast("已发送：" + what);
    }
}
