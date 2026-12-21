package com.yadea.odo;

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
        rb.row("自动大灯", data.switchText("autoHeadlight"));
        rb.row("大灯", data.switchText("headlight"));
        rb.row("位置灯", data.switchText("positionLamp"));
        rb.row("远光灯", data.switchText("highBeam"));
        rb.row("迎宾灯", data.switchText("welcomeLight"));
        rb.row("急刹爆闪", data.switchText("quickBrakeLight"));
        rb.row("转向自动回位", data.switchText("turnAutoReturn"));

        rb.section("大灯延时关闭");
        rb.card();
        rb.row("延时时间", data.optionText("headlightDelay", "关", "30s", "60s", "120s"));

        rb.section("氛围灯");
        rb.card();
        rb.row("氛围灯", data.switchText("ambient"));
        rb.row("显示模式", data.optionText("ambientMode", "单色", "呼吸", "流水"));
        rb.row("呼吸频率", data.optionText("breathFreq", "慢", "中", "快"));
        rb.row("当前颜色", data.get("ambientColor", "--"));

        rb.section("灯带");
        rb.card();
        rb.row("灯带", data.switchText("lightBelt"));
        rb.row("灯带颜色", data.get("lightBeltColor", "--"));

        rb.section("仪表");
        rb.card();
        rb.row("亮度", data.get("brightness", "--"));
    }
}
