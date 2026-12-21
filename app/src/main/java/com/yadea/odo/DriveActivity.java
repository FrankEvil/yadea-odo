package com.yadea.odo;

import com.yadea.odo.core.SyncManager;
import com.yadea.odo.data.TtpData;
import com.yadea.odo.ui.BasePage;
import com.yadea.odo.ui.RowBuilder;

public class DriveActivity extends BasePage {

    @Override
    protected String title() { return "驾驶"; }

    @Override
    protected void build(RowBuilder rb, TtpData data) {
        rb.section("驾驶模式");
        rb.card();
        rb.row("模式", data.optionText("driveMode", "经济", "标准", "运动"));
        rb.row("档位", data.optionText("gear", "1", "2", "3", "4"));
        rb.row("档位记忆", data.switchText("gearMemory"));

        rb.section("限速");
        rb.card();
        rb.row("当前限速", unit(data, "maxSpeedCurrent", " km/h"));
        rb.row("默认限速", unit(data, "maxSpeedDefault", " km/h"));
        rb.row("限速模式", data.get("maxSpeedMode", "--"));
        rb.row("抬速 / 解限速", data.switchText("liftSpeedLimit"));
        rb.row("移除超速提示", data.switchText("removeOverSpeedPrompt"));

        rb.section("能量回收");
        rb.card();
        rb.row("滑行能量回收", data.switchText("energyRecovery"));
        rb.row("回收强度", data.optionText("energyLevel", "弱", "中", "强"));

        rb.section("车身控制");
        rb.card();
        rb.row("TCS 上次读数", SyncManager.tcsReading(this, data));
        rb.row("ABS 防抱死", data.get("abs", "--"));
        rb.row("定速巡航", data.switchText("cruise"));
        rb.row("陡坡缓降", data.switchText("steepSlope"));
        rb.row("坡道驻停", data.switchText("rampSlope"));

        rb.section("功能开关");
        rb.card();
        rb.row("长续航状态码", data.get("longEndurance"));
        rb.row("赛道模式", data.switchText("track"));
        rb.row("静音模式", data.switchText("silent"));
        rb.row("倒车功能开关", data.switchText("reversingSwitch"));
        rb.row("推行辅助开关", data.switchText("helpCarSwitch"));

        rb.section("模拟声浪");
        rb.card();
        rb.row("模拟声浪", data.switchText("soundWave"));
        rb.row("音量", data.get("soundVolume", "--"));
    }

    private static String unit(TtpData data, String key, String u) {
        String v = data.get(key);
        return v.isEmpty() || "--".equals(v) ? "--" : v + u;
    }
}
