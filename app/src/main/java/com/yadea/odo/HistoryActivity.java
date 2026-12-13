package com.yadea.odo;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.yadea.odo.data.OdoDb;
import com.yadea.odo.data.OdoStore;
import com.yadea.odo.data.TtpData;
import com.yadea.odo.ui.BasePage;
import com.yadea.odo.ui.RowBuilder;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class HistoryActivity extends BasePage {

    private final SimpleDateFormat fmt = new SimpleDateFormat("MM-dd HH:mm", Locale.US);
    private int rangeIdx = 0;

    @Override
    protected String title() { return "记录"; }

    @Override
    protected void build(RowBuilder rb, TtpData data) {
        OdoDb db = OdoDb.get(this);

        // 四格统计
        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        row1.setPadding(0, 4, 0, 0);
        content.addView(row1, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        stat(row1, "今日里程", String.format(Locale.US, "%.1f", db.todayDelta()), "km");
        stat(row1, "本周里程", String.format(Locale.US, "%.1f", db.weekDelta()), "km");

        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp2.topMargin = 8;
        content.addView(row2, lp2);
        stat(row2, "本月里程", String.format(Locale.US, "%.0f", db.monthDelta()), "km");
        stat(row2, "累计里程", String.format(Locale.US, "%.1f", OdoStore.read(this).odo), "km");

        // 趋势图
        rb.section("总里程趋势");
        LinearLayout chartCard = rb.card();
        chartCard.setPadding(8, 12, 8, 8);
        TrendView tv = new TrendView(this, db);
        chartCard.addView(tv, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, (int) (140 * getResources().getDisplayMetrics().density)));

        // 明细
        rb.section("明细");
        rb.card();
        rb.segRow("时间范围", new String[]{"今日", "本周", "本月", "全部"},
                rangeIdx, i -> { rangeIdx = i; rebuild(); });

        long since = rangeIdx == 0 ? OdoDb.todayStart()
                : rangeIdx == 1 ? OdoDb.weekStart()
                : rangeIdx == 2 ? OdoDb.monthStart() : 0L;
        List<OdoDb.Row> rows = db.range(since, 50);
        if (rows.isEmpty()) {
            rb.row("暂无记录", "去同步一次", getColor(R.color.text3));
        } else {
            for (int i = 0; i < rows.size(); i++) {
                OdoDb.Row r = rows.get(i);
                String delta = "";
                if (i + 1 < rows.size()) {
                    double d = r.odo - rows.get(i + 1).odo;
                    if (d > 0.05) delta = String.format(Locale.US, "  +%.1f", d);
                }
                rb.row(fmt.format(new Date(r.ts)),
                        String.format(Locale.US, "%.1f km  %s%%%s", r.odo,
                                r.soc == com.yadea.odo.core.TtpParser.UNKNOWN ? "--"
                                        : String.format(Locale.US, "%.0f", r.soc), delta));
            }
        }

        rb.section("骑行统计");
        rb.card();
        rb.row("累计骑行时长", data.get("ridingTotal", "--"));
        rb.row("累计消耗", data.get("calorieTotal", "--"));
        rb.row("累计减碳", data.get("carbonTotal", "--"));
    }

    private void stat(LinearLayout parent, String k, String v, String unit) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundResource(R.drawable.card_bg);
        box.setPadding(dp(16), dp(14), dp(16), dp(14));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(dp(2), 0, dp(2), 0);
        box.setLayoutParams(lp);

        TextView tk = new TextView(this);
        tk.setText(k);
        tk.setTextSize(11);
        tk.setTextColor(getColor(R.color.text3));
        box.addView(tk);

        TextView tv = new TextView(this);
        tv.setText(v + " " + unit);
        tv.setTextSize(19);
        tv.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        tv.setTextColor(getColor(R.color.text));
        box.addView(tv);

        parent.addView(box);
    }

    private int dp(float v) { return (int) (v * getResources().getDisplayMetrics().density + .5f); }

    private void rebuild() {
        content.removeAllViews();
        rb = new RowBuilder(this, content);
        build(rb, com.yadea.odo.data.TtpStore.read(this));
        refreshBadge();
    }

    /** 简易折线图 */
    static class TrendView extends View {
        private final OdoDb db;
        private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);

        TrendView(android.content.Context c, OdoDb db) {
            super(c);
            this.db = db;
            line.setColor(0xFFFF6A00);
            line.setStrokeWidth(2.4f * c.getResources().getDisplayMetrics().density);
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeJoin(Paint.Join.ROUND);
            line.setStrokeCap(Paint.Cap.ROUND);
            fill.setColor(0x1AFF6A00);
            fill.setStyle(Paint.Style.FILL);
            dot.setColor(0xFFFF6A00);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            List<OdoDb.Row> rows = db.dailyTrend(30);
            if (rows.size() < 2) {
                Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
                p.setColor(0xFF9CA3AF);
                p.setTextSize(12 * getResources().getDisplayMetrics().scaledDensity);
                canvas.drawText("数据不足，同步几次后显示趋势", 16, getHeight() / 2f, p);
                return;
            }
            float w = getWidth(), h = getHeight(), pad = 12;
            double min = Double.MAX_VALUE, max = -Double.MAX_VALUE;
            for (OdoDb.Row r : rows) { min = Math.min(min, r.odo); max = Math.max(max, r.odo); }
            if (max - min < 0.5) { max = min + 1; }

            Path path = new Path();
            Path area = new Path();
            for (int i = 0; i < rows.size(); i++) {
                float x = pad + (w - pad * 2) * i / (float) (rows.size() - 1);
                float y = (float) (h - pad - (h - pad * 2) * (rows.get(i).odo - min) / (max - min));
                if (i == 0) { path.moveTo(x, y); area.moveTo(x, h); area.lineTo(x, y); }
                else { path.lineTo(x, y); area.lineTo(x, y); }
            }
            area.lineTo(w - pad, h);
            area.close();

            canvas.drawPath(area, fill);
            canvas.drawPath(path, line);
            canvas.drawCircle(w - pad,
                    (float) (h - pad - (h - pad * 2) * (rows.get(rows.size() - 1).odo - min) / (max - min)),
                    4 * getResources().getDisplayMetrics().density, dot);
        }
    }
}
