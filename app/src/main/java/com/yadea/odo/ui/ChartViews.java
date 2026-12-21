package com.yadea.odo.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.MotionEvent;
import android.view.View;

import com.yadea.odo.core.EnergyStats;
import com.yadea.odo.data.OdoDb;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 记录页三视角原生 Canvas 图表（零第三方库）：
 * 1. SocOdoChartView   — 电量与总里程关系图（放电橙线 + 充电绿虚线 + 20% 低电线 + 点击选点）
 * 2. EfficiencyBar — 每 10% 电里程与所选范围均值
 * 3. DailyOdoChartView — 每日总里程趋势图（带清晰坐标刻度）
 */
public final class ChartViews {

    private ChartViews() {}

    /** 1. 电量-总里程交互关系图 */
    public static class SocOdoChartView extends View {
        public interface OnSelect { void onSelect(EnergyStats.CurvePoint p); }

        private final List<EnergyStats.CurvePoint> pts;
        private final OnSelect listener;
        private int selected;
        private float[] xs = new float[0];
        private final float dp;
        private final Paint grid = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint warnLine = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint guideLine = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint axisText = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dischargeLine = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dischargeArea = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint chargeLine = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dotFill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dotStroke = new Paint(Paint.ANTI_ALIAS_FLAG);

        public SocOdoChartView(Context c, List<EnergyStats.CurvePoint> pts, OnSelect l) {
            super(c);
            this.pts = pts == null ? new ArrayList<>() : pts;
            this.listener = l;
            this.selected = this.pts.size() - 1;
            this.dp = c.getResources().getDisplayMetrics().density;

            grid.setColor(0xFFEEF0F4);
            grid.setStrokeWidth(1f * dp);

            warnLine.setColor(0xFFFECACA);
            warnLine.setStrokeWidth(1f * dp);
            warnLine.setStyle(Paint.Style.STROKE);
            warnLine.setPathEffect(new DashPathEffect(new float[]{4 * dp, 4 * dp}, 0));

            guideLine.setColor(0xFFD1D5DB);
            guideLine.setStrokeWidth(1f * dp);
            guideLine.setStyle(Paint.Style.STROKE);
            guideLine.setPathEffect(new DashPathEffect(new float[]{3 * dp, 3 * dp}, 0));

            axisText.setColor(0xFF9CA3AF);
            axisText.setTextSize(10.5f * dp);

            dischargeLine.setColor(0xFFFF6A00);
            dischargeLine.setStrokeWidth(2.4f * dp);
            dischargeLine.setStyle(Paint.Style.STROKE);
            dischargeLine.setStrokeCap(Paint.Cap.ROUND);
            dischargeLine.setStrokeJoin(Paint.Join.ROUND);

            dischargeArea.setColor(0x1AFF6A00);
            dischargeArea.setStyle(Paint.Style.FILL);

            chargeLine.setColor(0xFF12B76A);
            chargeLine.setStrokeWidth(2f * dp);
            chargeLine.setStyle(Paint.Style.STROKE);
            chargeLine.setStrokeCap(Paint.Cap.ROUND);
            chargeLine.setPathEffect(new DashPathEffect(new float[]{5 * dp, 4 * dp}, 0));

            dotFill.setStyle(Paint.Style.FILL);
            dotStroke.setStyle(Paint.Style.STROKE);
            dotStroke.setStrokeWidth(2f * dp);
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (pts.isEmpty() || xs.length != pts.size()) return super.onTouchEvent(e);
            if (e.getAction() == MotionEvent.ACTION_DOWN || e.getAction() == MotionEvent.ACTION_MOVE) {
                float tx = e.getX();
                int best = 0;
                float bestDist = Float.MAX_VALUE;
                for (int i = 0; i < xs.length; i++) {
                    float d = Math.abs(xs[i] - tx);
                    if (d < bestDist) { bestDist = d; best = i; }
                }
                if (best != selected) {
                    selected = best;
                    invalidate();
                    if (listener != null) listener.onSelect(pts.get(selected));
                }
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                return true;
            }
            return super.onTouchEvent(e);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth(), h = getHeight();
            if (pts.size() < 2) {
                axisText.setTextAlign(Paint.Align.CENTER);
                axisText.setTextSize(12f * dp);
                canvas.drawText("至少需要 2 条带电量的同步记录", w / 2f, h / 2f, axisText);
                return;
            }
            float padL = 36 * dp, padR = 14 * dp, padT = 14 * dp, padB = 26 * dp;
            float plotW = w - padL - padR, plotH = h - padT - padB;
            double minOdo = pts.get(0).odo, maxOdo = pts.get(0).odo;
            for (EnergyStats.CurvePoint p : pts) {
                if (p.odo < minOdo) minOdo = p.odo;
                if (p.odo > maxOdo) maxOdo = p.odo;
            }
            double span = Math.max(0.5, maxOdo - minOdo);

            // Y 轴刻度 100 / 50 / 0% + 20% 警戒线
            axisText.setTextSize(10.5f * dp);
            axisText.setTextAlign(Paint.Align.RIGHT);
            for (int v : new int[]{100, 50, 0}) {
                float y = padT + plotH * (1f - v / 100f);
                canvas.drawLine(padL, y, w - padR, y, grid);
                axisText.setColor(0xFF9CA3AF);
                canvas.drawText(v + "%", padL - 5 * dp, y + 3.5f * dp, axisText);
            }
            float y20 = padT + plotH * 0.8f;
            Path p20 = new Path();
            p20.moveTo(padL, y20);
            p20.lineTo(w - padR, y20);
            canvas.drawPath(p20, warnLine);
            axisText.setColor(0xFFF04438);
            canvas.drawText("20%", padL - 5 * dp, y20 + 3.5f * dp, axisText);

            // 计算节点坐标
            xs = new float[pts.size()];
            float[] ys = new float[pts.size()];
            for (int i = 0; i < pts.size(); i++) {
                xs[i] = (float) (padL + plotW * ((pts.get(i).odo - minOdo) / span));
                ys[i] = (float) (padT + plotH * (1.0 - Math.max(0, Math.min(100, pts.get(i).soc)) / 100.0));
            }

            // 选中点竖直虚线
            if (selected >= 0 && selected < pts.size()) {
                Path gp = new Path();
                gp.moveTo(xs[selected], padT);
                gp.lineTo(xs[selected], padT + plotH);
                canvas.drawPath(gp, guideLine);
            }

            // 逐段绘制：放电橙色实线+面积，充电绿色虚线
            float baseY = padT + plotH;
            for (int i = 1; i < pts.size(); i++) {
                EnergyStats.CurvePoint cur = pts.get(i);
                if (cur.charged) {
                    Path cp = new Path();
                    cp.moveTo(xs[i - 1], ys[i - 1]);
                    cp.lineTo(xs[i], ys[i]);
                    canvas.drawPath(cp, chargeLine);
                } else {
                    Path area = new Path();
                    area.moveTo(xs[i - 1], baseY);
                    area.lineTo(xs[i - 1], ys[i - 1]);
                    area.lineTo(xs[i], ys[i]);
                    area.lineTo(xs[i], baseY);
                    area.close();
                    canvas.drawPath(area, dischargeArea);
                    canvas.drawLine(xs[i - 1], ys[i - 1], xs[i], ys[i], dischargeLine);
                }
            }

            // 节点圆点：点数较多（>25）时仅标出首尾、充电跳升点与当前选中点，避免密集糊成一团
            boolean dense = pts.size() > 25;
            for (int i = 0; i < pts.size(); i++) {
                EnergyStats.CurvePoint p = pts.get(i);
                boolean isSel = i == selected;
                if (dense && !isSel && !p.charged && i != 0 && i != pts.size() - 1) continue;
                int col = p.charged ? 0xFF12B76A : (p.soc < 20 ? 0xFFF04438 : 0xFFFF6A00);
                dotFill.setColor(isSel ? col : 0xFFFFFFFF);
                dotStroke.setColor(col);
                float r = (isSel ? 4.8f : (p.charged ? 3.4f : 2.8f)) * dp;
                canvas.drawCircle(xs[i], ys[i], r, dotFill);
                canvas.drawCircle(xs[i], ys[i], r, dotStroke);
            }

            // X 轴总里程刻度（首/中/尾）
            axisText.setColor(0xFF9CA3AF);
            axisText.setTextAlign(Paint.Align.LEFT);
            canvas.drawText(String.format(Locale.US, "%.1f km", minOdo), padL, h - 6 * dp, axisText);
            axisText.setTextAlign(Paint.Align.CENTER);
            canvas.drawText(String.format(Locale.US, "%.1f", (minOdo + maxOdo) / 2.0), padL + plotW / 2f, h - 6 * dp, axisText);
            axisText.setTextAlign(Paint.Align.RIGHT);
            canvas.drawText(String.format(Locale.US, "%.1f km", maxOdo), w - padR, h - 6 * dp, axisText);
        }
    }

    /** 一行只绘制横条，文字、点击和无障碍由所在的原生列表行负责。 */
    static final class EfficiencyBar extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float fraction, mean;
        private final int color;

        EfficiencyBar(Context c, double value, double average, double maximum, int color) {
            super(c);
            fraction = value > 0 ? (float) (value / maximum) : 0;
            mean = average > 0 ? (float) (average / maximum) : 0;
            this.color = color;
        }

        @Override protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight(), radius = h / 4f;
            paint.setColor(0xFFEDF0F4);
            canvas.drawRoundRect(0, radius, w, h - radius, radius, radius, paint);
            if (fraction <= 0) return;
            paint.setColor(color);
            canvas.drawRoundRect(0, radius, w * fraction, h - radius, radius, radius, paint);
            paint.setColor(0xAA36475B);
            paint.setStrokeWidth(Math.max(1, h / 14f));
            canvas.drawLine(w * mean, h * .08f, w * mean, h * .92f, paint);
        }
    }

    /** 3. 每日总里程趋势图（带清晰坐标刻度） */
    public static class DailyOdoChartView extends View {
        private final List<OdoDb.Row> rows;
        private final float dp;
        private final SimpleDateFormat df = new SimpleDateFormat("MM-dd", Locale.US);
        private final Paint grid = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);

        public DailyOdoChartView(Context c, List<OdoDb.Row> rows) {
            super(c);
            this.rows = rows == null ? new ArrayList<>() : rows;
            this.dp = c.getResources().getDisplayMetrics().density;
            grid.setColor(0xFFEEF0F4);
            grid.setStrokeWidth(1f * dp);
            line.setColor(0xFFFF6A00);
            line.setStrokeWidth(2.4f * dp);
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeJoin(Paint.Join.ROUND);
            line.setStrokeCap(Paint.Cap.ROUND);
            fill.setColor(0x1AFF6A00);
            fill.setStyle(Paint.Style.FILL);
            dot.setColor(0xFFFF6A00);
            text.setColor(0xFF9CA3AF);
            text.setTextSize(10.5f * dp);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth(), h = getHeight();
            if (rows.size() < 2) {
                text.setTextAlign(Paint.Align.CENTER);
                text.setTextSize(12f * dp);
                canvas.drawText("至少需要两天的里程记录", w / 2f, h / 2f, text);
                return;
            }
            float padL = 44 * dp, padR = 16 * dp, padT = 16 * dp, padB = 26 * dp;
            float plotW = w - padL - padR, plotH = h - padT - padB;
            double min = Double.MAX_VALUE, max = -Double.MAX_VALUE;
            for (OdoDb.Row r : rows) { min = Math.min(min, r.odo); max = Math.max(max, r.odo); }
            if (max - min < 1.0) { max = min + 2.0; }

            text.setTextSize(10.5f * dp);
            text.setTextAlign(Paint.Align.RIGHT);
            for (int i = 0; i <= 2; i++) {
                double val = min + (max - min) * i / 2.0;
                float y = padT + plotH * (1f - i / 2f);
                canvas.drawLine(padL, y, w - padR, y, grid);
                canvas.drawText(String.format(Locale.US, "%.0f", val), padL - 5 * dp, y + 3.5f * dp, text);
            }

            Path path = new Path(), area = new Path();
            float baseY = padT + plotH;
            float[] xs = new float[rows.size()], ys = new float[rows.size()];
            for (int i = 0; i < rows.size(); i++) {
                xs[i] = padL + plotW * i / (float) (rows.size() - 1);
                ys[i] = (float) (baseY - plotH * (rows.get(i).odo - min) / (max - min));
                if (i == 0) { path.moveTo(xs[i], ys[i]); area.moveTo(xs[i], baseY); area.lineTo(xs[i], ys[i]); }
                else { path.lineTo(xs[i], ys[i]); area.lineTo(xs[i], ys[i]); }
            }
            area.lineTo(xs[rows.size() - 1], baseY);
            area.close();
            canvas.drawPath(area, fill);
            canvas.drawPath(path, line);
            if (rows.size() <= 35) {
                for (int i = 0; i < rows.size(); i++) canvas.drawCircle(xs[i], ys[i], 3.5f * dp, dot);
            } else {
                canvas.drawCircle(xs[0], ys[0], 3.5f * dp, dot);
                canvas.drawCircle(xs[rows.size() - 1], ys[rows.size() - 1], 3.5f * dp, dot);
            }

            // 首/尾日期标签
            text.setTextAlign(Paint.Align.LEFT);
            canvas.drawText(df.format(new Date(rows.get(0).ts)), padL, h - 6 * dp, text);
            text.setTextAlign(Paint.Align.RIGHT);
            canvas.drawText(df.format(new Date(rows.get(rows.size() - 1).ts)), w - padR, h - 6 * dp, text);
        }
    }
}
