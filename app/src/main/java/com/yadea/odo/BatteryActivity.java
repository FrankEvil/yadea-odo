package com.yadea.odo;

import android.widget.LinearLayout;
import android.widget.TextView;

import com.yadea.odo.data.TtpData;
import com.yadea.odo.ui.BasePage;
import com.yadea.odo.ui.RowBuilder;

public class BatteryActivity extends BasePage {

    @Override
    protected String title() { return "电池"; }

    @Override
    protected void build(RowBuilder rb, TtpData data) {
        rb.section("总览");
        LinearLayout c1 = rb.card();
        c1.setPadding(20, 20, 20, 20);
        TextView big = new TextView(this);
        big.setText(data.get("soc", "--") + "%");
        big.setTextSize(40);
        big.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        big.setTextColor(getColor(R.color.text));
        c1.addView(big);
        TextView sub = new TextView(this);
        sub.setText("总电量　主 " + data.get("socPB", "--") + "%　副 " + data.get("socSB", "--") + "%");
        sub.setTextSize(12);
        sub.setTextColor(getColor(R.color.text3));
        c1.addView(sub);

        rb.section("电气参数");
        rb.card();
        rb.row("总电压", data.get("voltage", "--") + " V");
        rb.row("总电流", data.get("current", "--") + " A");
        rb.row("母线电压", data.get("busbarVoltage", "--") + " V");
        rb.row("母线电流", data.get("busbarCurrent", "--") + " A");
        rb.row("电池数量", data.get("batteryCount", "--"));

        rb.section("健康");
        rb.card();
        rb.row("电池温度", data.get("batteryTemperature", "--") + " ℃");
        rb.row("健康度", data.get("batteryHealth", "--") + "%");
        rb.row("电池互认", data.get("batteryMutual", "--"));
        rb.row("电池绑定", data.get("batteryBind", "--"));

        rb.section("充电");
        rb.card();
        rb.row("充电状态", data.get("charging", "未充电"));
        rb.row("充电功率", data.get("chargingPower", "--"));
        rb.row("充电上限", data.get("chargingLimit", "--"));
        rb.row("充满剩余", data.get("fullChargeMin", "--"));

        rb.section("保护状态");
        rb.card();
        String[][] ps = {
                {"过压保护", "protectOverVoltage"},
                {"欠压保护", "protectUnderVoltage"},
                {"过流保护", "protectOverCurrent"},
                {"过温保护", "protectOverTemp"},
                {"低温保护", "protectLowTemp"},
                {"短路保护", "protectShort"},
                {"充电 MOS", "protectChargeMos"},
                {"放电 MOS", "protectDischargeMos"},
        };
        for (String[] p : ps) rb.row(p[0], data.get(p[1], "正常"));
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
