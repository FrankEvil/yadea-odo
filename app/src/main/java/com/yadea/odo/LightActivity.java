package com.yadea.odo;

import android.widget.LinearLayout;
import android.widget.TextView;

import com.yadea.odo.data.TtpData;
import com.yadea.odo.ui.BasePage;
import com.yadea.odo.ui.RowBuilder;

public class LightActivity extends BasePage {

    @Override
    protected String title() { return "灯光"; }

    @Override
    protected void build(RowBuilder rb, TtpData data) {
        rb.section("外部灯光");
        rb.card();
        rb.switchRow("大灯", on("headlight"), connected(), v -> send("headlight"));
        rb.switchRow("位置灯", on("positionLamp"), connected(), v -> send("positionLamp"));
        rb.switchRow("远光灯", on("highBeam"), connected(), v -> send("highBeam"));
        rb.switchRow("迎宾灯", on("welcomeLight"), connected(), v -> send("welcomeLight"));
        rb.switchRow("急刹爆闪", on("quickBrakeLight"), connected(), v -> send("quickBrakeLight"));
        rb.switchRow("转向自动回位", on("turnAutoReturn"), connected(), v -> send("turnAutoReturn"));

        rb.section("大灯延时关闭");
        rb.card();
        rb.segRow("延时时间", new String[]{"关", "30s", "60s", "120s"},
                idx("headlightDelay", 1), i -> toast("需要连接车辆后设置"));

        rb.section("氛围灯");
        rb.card();
        rb.switchRow("氛围灯", on("ambient"), connected(), v -> send("ambient"));
        rb.segRow("显示模式", new String[]{"单色", "呼吸", "流水"},
                idx("ambientMode", 1), i -> toast("需要连接车辆后设置"));
        rb.segRow("呼吸频率", new String[]{"慢", "中", "快"},
                idx("breathFreq", 1), i -> toast("需要连接车辆后设置"));
        rb.row("当前颜色", data.get("ambientColor", "--"));

        rb.section("灯带");
        rb.card();
        rb.switchRow("灯带", on("lightBelt"), connected(), v -> send("lightBelt"));
        rb.row("灯带颜色", data.get("lightBeltColor", "--"));

        rb.section("仪表");
        rb.card();
        rb.row("亮度", data.get("brightness", "--"));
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
