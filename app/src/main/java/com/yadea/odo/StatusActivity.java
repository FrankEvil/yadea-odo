package com.yadea.odo;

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
        // 车辆信息来自标准设备信息服务；下方车身、钥匙、报警等字段来自 2A 车况回包，未上报的项显示 --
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
                has && DeviceInfo.time(this) > 0 ? "上次读取 " + f.format(new java.util.Date(DeviceInfo.time(this))) : "›",
                getColor(com.yadea.odo.R.color.brand), v -> refreshInfo());

        rb.section("车身");
        rb.card();
        rb.row("电源状态", data.get("onOffStatus", "--"));
        rb.row("驻车状态", data.get("parking", "--"));
        rb.row("寻车状态", data.get("whistleStatus", "--"));
        rb.row("边撑感应开关", data.switchText("sideBraceSwitch"));
        rb.row("边撑状态", data.get("sideBrace", "--"));
        rb.row("坐垫感应", data.get("seatSensor", "--"));
        rb.row("尾箱门", data.get("trunkDoor", "--"));
        rb.row("倾倒报警", data.get("tiltWarning"));
        rb.row("时间同步", data.get("syncTimeResult", "--"));

        rb.section("钥匙与车锁");
        rb.card();
        rb.row("蓝牙靠近解锁", data.switchText("bleKey"));
        rb.row("近场解锁档位", data.get("bleKeyDistance", "--"));
        rb.row("关机模式", data.get("offMode", "--"));
        rb.row("自动下电", data.switchText("autoPowerDown"));
        rb.row("自动下电延时", data.get("autoPowerDownTime", "--"));
        rb.row("离车自动落锁", data.switchText("leaveAutoLock"));
        rb.row("离车落锁延时", data.get("leaveAutoLockTime", "--"));
        rb.row("密码解锁", data.get("passwordUnlock", "--"));
        rb.row("机械钥匙", data.get("realKey", "--"));
        rb.row("机械锁", data.get("mechanicalLock", "--"));
        rb.row("电子手把锁", data.get("eleHandleLock", "--"));
        rb.row("挂失状态", data.get("reportLoss"));

        rb.section("报警");
        rb.card();
        rb.row("后装报警音", data.switchText("alarmSound"));
        rb.row("报警灵敏度", data.get("alarmSensitivity", "--"));
        rb.row("报警音量", data.get("alarmVolume", "--"));
        rb.row("防拆报警", data.switchText("iotRemoveAlarm"));

        rb.section("座舱");
        rb.card();
        rb.row("坐垫供电", data.switchText("seatPower"));
        rb.row("坐垫加热", data.switchText("seatHeat"));
        rb.row("加热档位", data.get("seatHeatLevel", "--"));

        rb.section("网络");
        rb.card();
        rb.row("GPS", data.get("gpsStatus", "--"));
        rb.row("蜂窝", data.get("gsmStatus", "--"));
        rb.row("WiFi", data.get("wifiStatus", "--"));
        rb.row("IoT 模块", data.get("iotStatus"));
    }

    /** 车辆信息的一项。没读到过显示 -- */
    private void info(RowBuilder rb, String label, int uuid) {
        String v = DeviceInfo.get(this, uuid);
        rb.row(label, v.isEmpty() ? "--" : v);
    }

    /** 重新读一次车辆信息。要连一次车，所以人得在车旁 */
    private void refreshInfo() {
        if (com.yadea.odo.core.SyncManager.get().busy()) { toast("正在同步，稍后再点"); return; }
        long previous = DeviceInfo.time(this);
        toast("正在读取，请在车旁等几秒");
        com.yadea.odo.core.SyncManager.get().refreshInfo(this, (ok, msg, snap) -> runOnUiThread(() -> {
            boolean updated = DeviceInfo.time(this) != previous;
            String info = updated ? "车辆信息已更新" : "未读到新的车辆信息";
            toast(info + (ok ? "" : "，车况同步失败"));
            rebuildPage();
            refreshBadge();
        }));
    }
}
