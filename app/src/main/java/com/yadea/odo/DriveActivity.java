package com.yadea.odo;

import android.widget.LinearLayout;
import android.widget.TextView;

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
        rb.segRow("模式", new String[]{"经济", "标准", "运动"},
                idx("driveMode", 1), i -> toast("需要连接车辆后设置"));
        rb.segRow("档位", new String[]{"1", "2", "3", "4"},
                idx("gear", 1), i -> toast("需要连接车辆后设置"));
        rb.switchRow("档位记忆", on("gearMemory"), connected(), v -> send("gearMemory"));

        rb.section("限速");
        rb.card();
        rb.row("当前限速", data.get("maxSpeedCurrent", "--") + " km/h");
        rb.row("默认限速", data.get("maxSpeedDefault", "--") + " km/h");
        rb.row("限速模式", data.get("maxSpeedMode", "--"));

        rb.section("能量回收");
        rb.card();
        rb.switchRow("能量回收", on("energyRecovery"), connected(), v -> send("energyRecovery"));
        rb.segRow("回收强度", new String[]{"弱", "中", "强"},
                idx("energyLevel", 1), i -> toast("需要连接车辆后设置"));

        rb.section("车身控制");
        rb.card();
        rb.switchRow("TCS 牵引力控制", on("tcs"), connected(), v -> send("tcs"));
        rb.row("ABS 防抱死", data.get("abs", "--"));
        rb.switchRow("定速巡航", on("cruise"), connected(), v -> send("cruise"));
        rb.row("坡道辅助", data.get("rampAssist", "--"));

        rb.section("特殊模式");
        rb.card();
        rb.switchRow("长续航模式", on("longEndurance"), connected(), v -> send("longEndurance"));
        rb.switchRow("赛道模式", on("track"), connected(), v -> send("track"));
        rb.switchRow("静音模式", on("silent"), connected(), v -> send("silent"));
        rb.switchRow("倒车", on("reversing"), connected(), v -> send("reversing"));

        rb.section("模拟声浪");
        rb.card();
        rb.switchRow("模拟声浪", on("soundWave"), connected(), v -> send("soundWave"));
        rb.row("音量", data.get("soundVolume", "--"));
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
