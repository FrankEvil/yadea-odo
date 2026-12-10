package com.yadea.odo;

import android.widget.LinearLayout;
import android.widget.TextView;

import com.yadea.odo.data.TtpData;
import com.yadea.odo.ui.BasePage;
import com.yadea.odo.ui.RowBuilder;

public class StatusActivity extends BasePage {

    @Override
    protected String title() { return "车辆状态"; }

    @Override
    protected void build(RowBuilder rb, TtpData data) {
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
