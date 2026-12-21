package com.yadea.odo.ui;

import android.app.Activity;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.yadea.odo.R;
import com.yadea.odo.core.ChargeCycle;
import com.yadea.odo.core.SocBands;
import com.yadea.odo.core.TripAnalyzer;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** 与下方明细共享完整的行程、充电周期，或使用固定 10 个百分点的实测区间。 */
final class EnergyMonitor {
    private static final int GREEN = 0xFF069669, ORANGE = 0xFFE67726;
    private static final int TREND_ROWS = 6;
    private final Activity a;
    private final LinearLayout card;
    private final SimpleDateFormat shortDate = new SimpleDateFormat("MM/dd HH:mm", Locale.US);
    private final SimpleDateFormat date = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US);

    EnergyMonitor(Activity a, LinearLayout card) {
        this.a = a;
        this.card = card;
    }

    private static final class Row {
        final String label;
        final double value;
        final View.OnClickListener open;

        Row(String label, double value, View.OnClickListener open) {
            this.label = label;
            this.value = value;
            this.open = open;
        }
    }

    /** 先合计全部有效记录，只有图表可见的行数受限，均值不跟随列表分页变化。 */
    private static final class Data {
        final List<Row> rows = new ArrayList<>();
        double km, drop, max;
        int valid;

        void add(Row row, double distance, double used, int samples) {
            rows.add(row);
            if (row.value <= 0) return;
            km += distance;
            drop += used;
            valid += samples;
            max = Math.max(max, row.value);
        }
    }

    void trips(List<TripAnalyzer.Trip> trips, TabsRenderer.Host host) {
        Data data = new Data();
        for (TripAnalyzer.Trip trip : trips) {
            data.add(new Row(shortDate.format(new Date(trip.startTs)), trip.per10Km,
                    v -> host.onOpenTrack(trip.startTs, trip.endTs)), trip.energyKm, trip.socDrop(), 1);
        }
        draw(data, false, "趟", "按结束时间筛选。仅按电量实测区间统计，掉电至少 2 个百分点且里程合理才计入均值。");
    }

    void cycles(List<ChargeCycle> cycles) {
        Data data = new Data();
        for (ChargeCycle c : cycles) {
            data.add(new Row(shortDate.format(new Date(c.startTs)), c.kmPer10(),
                    v -> showCycle(c)), c.km, c.drop, 1);
        }
        draw(data, false, "个周期", "按最后实测时间筛选，含停车掉电。至少行驶 1 km、掉电 5 个百分点且里程合理才计入均值。");
    }

    void bands(List<SocBands.Band> bands) {
        Data data = new Data();
        for (SocBands.Band b : bands) {
            int n = b.passes.size();
            String label = b.high + "%→" + b.low + "%";
            data.add(new Row(label, b.averageKm, v -> showBand(label, b)), b.averageKm * n, 10.0 * n, n);
        }
        draw(data, true, "段", "点区间查看历次里程和样本数。仅计入同一次放电中两端都有读数的区间，按结束时间归档。");
    }

    private void draw(Data data, boolean bands, String unit, String note) {
        double avg = data.drop > 0 ? 10 * data.km / data.drop : -1;
        LinearLayout heading = line();
        heading.setPadding(dp(3), dp(15), dp(3), dp(3));
        heading.addView(text(bands ? "每 10% 电平均行驶 · 完整区间" : "每 10% 电平均行驶", 12, R.color.text2, false), flex());
        heading.addView(text("计入 " + data.valid + " " + unit, 11, R.color.text2, false));
        card.addView(heading);
        TextView average = text(avg > 0 ? km(avg) + " km" : "暂无有效样本", avg > 0 ? 23 : 16, R.color.text, true);
        average.setPadding(dp(3), 0, 0, dp(5));
        card.addView(average);
        int count = bands ? data.rows.size() : Math.min(TREND_ROWS, data.rows.size());
        for (int i = 0; i < count; i++) {
            Row row = data.rows.get(i);
            boolean valid = row.value > 0;
            boolean below = valid && Math.round(row.value * 100) < Math.round(avg * 100);
            LinearLayout line = line();
            line.setMinimumHeight(dp(44));
            line.setBackgroundResource(android.R.drawable.list_selector_background);
            line.setPadding(dp(3), 0, dp(3), 0);
            TextView name = text(row.label, 12, R.color.text, false);
            name.setMinWidth(dp(bands ? 82 : 88));
            line.addView(name);
            LinearLayout.LayoutParams bar = flex();
            bar.height = dp(16);
            bar.setMarginStart(dp(4));
            bar.setMarginEnd(dp(8));
            line.addView(new ChartViews.EfficiencyBar(a, row.value, avg, data.max * 1.05,
                    below ? ORANGE : GREEN), bar);
            String value = valid ? km(row.value) + " km" : "暂无";
            TextView result = text(value, 12, valid ? R.color.text : R.color.text3, true);
            result.setGravity(Gravity.END);
            result.setMinWidth(dp(62));
            line.addView(result);
            line.setContentDescription(row.label + "，" + value + (valid ? (below ? "，低于均值" : "，达到或高于均值") : ""));
            line.setOnClickListener(row.open);
            card.addView(line);
        }
        if (data.valid > 0) {
            TextView legend = text((count < data.rows.size() ? "最近 " + count + " 条 · " : "")
                    + "竖线表示均值，橙色表示低于均值", 11, R.color.text2, false);
            legend.setPadding(dp(3), dp(6), dp(3), 0);
            card.addView(legend);
        }
        TextView help = text(note, 11.5f, R.color.text2, false);
        help.setPadding(dp(3), dp(7), dp(3), dp(2));
        card.addView(help);
    }

    private void showBand(String label, SocBands.Band band) {
        if (band.passes.isEmpty()) {
            new YdSheet(a)
                    .title(label + " 电量区间")
                    .tag("暂无完整记录", YdSheet.Tone.MUTE)
                    .message("需要在同一次放电过程中先后实测到 " + band.high + "% 与 " + band.low + "% 边界读数才计入统计；中途充电或缺少边界读数时不插值估算。")
                    .primaryButton("知道了", null)
                    .show();
            return;
        }
        List<String[]> rows = new ArrayList<>(band.passes.size());
        for (int i = 0; i < band.passes.size(); i++) {
            SocBands.Pass p = band.passes.get(i);
            String start = date.format(new Date(p.startTs));
            String end = date.format(new Date(p.endTs));
            String tsRange = start + " → " + (start.regionMatches(0, end, 0, 10) ? end.substring(11) : end);
            rows.add(new String[]{km(p.km) + " km", tsRange});
        }
        new YdSheet(a)
                .title(label + " 电量区间")
                .tag("共 " + rows.size() + " 次 · 均值 " + km(band.averageKm) + " km", YdSheet.Tone.BRAND)
                .passList(rows)
                .primaryButton("关闭", null)
                .show();
    }

    private void showCycle(ChargeCycle c) {
        boolean hasRate = c.kmPer10() > 0;
        String rateVal = hasRate
                ? String.format(Locale.US, "%s km / 10%%电（满电 ~%.0f km）", km(c.kmPer10()), c.kmPer10() * 10)
                : "暂无有效折算值";
        new YdSheet(a)
                .title(c.current ? "本次充电后" : "充电周期详情")
                .tag(c.current ? "进行中" : "已归档", c.current ? YdSheet.Tone.OK : YdSheet.Tone.MUTE)
                .kvCard(
                        new String[]{"统计时段", "电量变化", "实际行驶", "周期能耗折算"},
                        new String[]{
                                date.format(new Date(c.startTs)) + " → " + date.format(new Date(c.endTs)),
                                String.format(Locale.US, "%.0f%% → %.0f%%（消耗 %.0f%%）",
                                        c.startSoc, c.endSoc, Math.max(0, c.startSoc - c.endSoc)),
                                String.format(Locale.US, "%.1f km", c.km),
                                rateVal
                        },
                        hasRate ? 3 : -1)
                .primaryButton("关闭", null)
                .show();
    }

    static String km(double value) { return String.format(Locale.US, "%.2f", value); }
    private int dp(int n) { return Math.round(n * a.getResources().getDisplayMetrics().density); }
    private LinearLayout line() {
        LinearLayout l = new LinearLayout(a);
        l.setGravity(Gravity.CENTER_VERTICAL);
        l.setBaselineAligned(false);
        return l;
    }

    private TextView text(String value, float size, int color, boolean bold) {
        TextView v = new TextView(a);
        v.setText(value);
        v.setTextSize(size);
        v.setTextColor(a.getColor(color));
        if (bold) v.setTypeface(Typeface.DEFAULT_BOLD);
        return v;
    }

    private static LinearLayout.LayoutParams flex() {
        return new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
    }
}
