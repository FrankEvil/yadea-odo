package com.yadea.odo;

import android.widget.LinearLayout;
import android.widget.TextView;

import com.yadea.odo.data.OdoStore;
import com.yadea.odo.data.TtpData;
import com.yadea.odo.ui.BasePage;
import com.yadea.odo.ui.RowBuilder;
import com.yadea.odo.ui.SnapshotUi;

public class BatteryActivity extends BasePage {
    private OdoStore.Snap shown;

    @Override
    protected String title() { return "电池"; }

    @Override
    protected void onStoreChanged() {
        super.onStoreChanged();
        OdoStore.Snap latest = OdoStore.read(this);
        // 同步开始、失败时只更新徽标，读数变化时才重建详情。
        if (latest.time != shown.time || latest.valid != shown.valid
                || latest.socTime != shown.socTime || latest.soc != shown.soc) {
            rebuildPage();
        }
    }

    @Override
    protected void build(RowBuilder rb, TtpData data) {
        shown = OdoStore.read(this);
        if (!shown.valid) data = new TtpData();

        rb.section("总览");
        LinearLayout card = rb.card();
        int padding = Math.round(16 * getResources().getDisplayMetrics().density);
        card.setPadding(padding, padding, padding, padding);
        TextView big = new TextView(this);
        big.setText(SnapshotUi.soc(shown));
        big.setTextSize(40);
        big.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        big.setTextColor(getColor(R.color.text));
        card.addView(big);
        TextView sub = new TextView(this);
        String source = "暂无电量读数";
        if (SnapshotUi.hasSoc(shown)) {
            source = SnapshotUi.cachedSoc(shown) ? "上次电量读数" : "电量读取时间";
            source += shown.socTime > 0 ? "  " + SnapshotUi.time(shown.socTime) : "（时间未知）";
        }
        if (data.has("socPB") || data.has("socSB")) {
            source += "\n主电池 " + value(data, "socPB", "%") + "　副电池 " + value(data, "socSB", "%");
        }
        sub.setText(source);
        sub.setTextSize(12);
        sub.setTextColor(getColor(R.color.text3));
        card.addView(sub);

        rb.section("电气参数");
        rb.card();
        rb.row("总电压", value(data, "voltage", " V"));
        rb.row("总电流", value(data, "current", " A"));
        rb.row("母线电压", value(data, "busbarVoltage", " V"));
        rb.row("母线电流", value(data, "busbarCurrent", " A"));
        rb.row("电池数量", data.get("batteryCount"));

        rb.section("健康");
        rb.card();
        rb.row("电池温度", value(data, "batteryTemperature", " ℃"));
        rb.row("健康度", value(data, "batteryHealth", "%"));
        rb.row("电池互认", data.get("batteryMutual"));
        rb.row("电池绑定", data.get("batteryBind"));

        rb.section("充电");
        rb.card();
        rb.row("充电状态", data.get("charging"));
        rb.row("充电功率", data.get("chargingPower"));
        rb.row("充电上限", data.get("chargingLimit"));
        rb.row("充满剩余", data.get("fullChargeMin"));
    }

    private static String value(TtpData data, String key, String unit) {
        String v = data.get(key);
        return v.isEmpty() || "--".equals(v) ? "--" : v + unit;
    }
}
