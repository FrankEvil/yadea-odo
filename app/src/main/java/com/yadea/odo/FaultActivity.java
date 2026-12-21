package com.yadea.odo;

import android.widget.LinearLayout;
import android.widget.TextView;

import com.yadea.odo.data.TtpData;
import com.yadea.odo.ui.BasePage;
import com.yadea.odo.ui.RowBuilder;

public class FaultActivity extends BasePage {

    @Override
    protected String title() { return "故障诊断"; }

    @Override
    protected void build(RowBuilder rb, TtpData data) {
        rb.section("总览");
        LinearLayout c0 = rb.card();
        c0.setPadding(20, 20, 20, 20);
        TextView st = new TextView(this);
        int n = -1;
        try { n = Integer.parseInt(data.get("faultCount")); }
        catch (NumberFormatException ignored) { /* 当前车况帧没有诊断字段 */ }
        st.setText(n < 0 ? "未收到故障数据" : n == 0 ? "未报告故障" : n + " 个故障");
        st.setTextSize(18);
        st.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        st.setTextColor(getColor(n < 0 ? R.color.text2 : n == 0 ? R.color.ok : R.color.err));
        c0.addView(st);
        TextView st2 = new TextView(this);
        st2.setText(n < 0 ? "当前车况无法判断车辆是否存在故障" : "来自上次同步的车况记录");
        st2.setTextSize(11);
        st2.setTextColor(getColor(R.color.text3));
        c0.addView(st2);

        rb.section("故障码");
        rb.card();
        for (int i = 0; i < 16; i++) {
            String v = data.get("faultCode" + i, "0x00");
            if (!"0x00".equals(v) && !"--".equals(v)) rb.row("故障码 " + i, v, getColor(R.color.err));
        }
        if (n < 0) rb.row("状态", "--");
        if (n == 0) rb.row("状态", "无故障码", getColor(R.color.ok));

        rb.section("系统自检");
        rb.card();
        rb.row("电池 BMS", data.get("bmsCheck", "--"));
        rb.row("控制器 MCU", data.get("mcuCheck", "--"));
        rb.row("仪表 ICM", data.get("icmCheck", "--"));
        rb.row("整车配置", data.get("vehicleCheck", "--"));
        rb.row("报警模块", data.get("alarmCheck", "--"));

        rb.section("版本");
        rb.card();
        rb.row("软件主版本", data.get("swPrimary", "--"));
        rb.row("软件次版本", data.get("swSecondary", "--"));
        rb.row("协议版本", data.get("protocolVersion", "--"));
        rb.row("配置版本", data.get("configVersion", "--"));
        rb.row("供应商码", data.get("supplierCode", "--"));
        rb.row("OTA 码", data.get("otaCode", "--"));
    }
}
