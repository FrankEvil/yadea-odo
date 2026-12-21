package com.yadea.odo.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.View;

import com.yadea.odo.core.TtpParser;

import java.util.Locale;

/**
 * 彩色圆弧电量环（绿 >=40% / 橙 20~39% / 红 <20%），颜色只由电量决定，不因关机/缓存态变灰。
 * 自适应 46dp 小环（概览页）、62dp 中环（桌面小部件）及 72dp 大环，确保数字与圆弧留足空隙不碰边。
 */
public class SocRingView extends View {

    private double soc = TtpParser.UNKNOWN;
    private boolean cached;
    private boolean compact;

    public SocRingView(Context c) { super(c); }
    public SocRingView(Context c, AttributeSet a) { super(c, a); }

    public void setSoc(double soc, boolean cached) {
        this.soc = soc;
        this.cached = cached;
        invalidate();
    }

    public void setCompact(boolean compact) {
        this.compact = compact;
        invalidate();
    }

    /** 统一主题色只受电量控制；缓存（上次）电量沿用同一档位颜色，关机不变灰 */
    public static int colorFor(double soc, boolean cached) {
        if (soc == TtpParser.UNKNOWN || soc < 0) return 0xFF9CA3AF;
        if (soc >= 40) return 0xFF12B76A;
        if (soc >= 20) return 0xFFF79009;
        return 0xFFF04438;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int size = Math.min(getWidth(), getHeight());
        if (size <= 0) return;
        float dx = (getWidth() - size) / 2f;
        float dy = (getHeight() - size) / 2f;
        canvas.save();
        canvas.translate(dx, dy);
        int color = colorFor(soc, cached);
        drawRing(canvas, size, soc, cached, compact, getResources().getDisplayMetrics().density, color, color);
        canvas.restore();
    }

    /** 给桌面小部件 RemoteViews 生成透明底高清圆环位图 */
    public static Bitmap renderBitmap(Context c, double soc, boolean cached, int sizeDp,
                                      int arcColor, int numberColor) {
        float dp = c.getResources().getDisplayMetrics().density;
        int px = Math.max(48, Math.round(sizeDp * dp));
        Bitmap bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);
        drawRing(canvas, px, soc, cached, sizeDp < 54, dp, arcColor, numberColor);
        return bmp;
    }

    private static void drawRing(Canvas canvas, int size, double soc, boolean cached, boolean compact,
                                 float dp, int arcColor, int numberColor) {
        float sizeDp = size / dp;
        float stroke = Math.max(3f, (sizeDp < 52 ? 4.4f : (sizeDp < 66 ? 4.8f : 5.6f)) * dp);
        float pad = stroke / 2f + dp;
        RectF oval = new RectF(pad, pad, size - pad, size - pad);

        Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
        track.setStyle(Paint.Style.STROKE);
        track.setStrokeWidth(stroke);
        track.setColor(0x4594A3B8);
        canvas.drawOval(oval, track);

        boolean known = soc >= 0 && soc <= 100;
        if (known && soc > 0) {
            Paint arc = new Paint(Paint.ANTI_ALIAS_FLAG);
            arc.setStyle(Paint.Style.STROKE);
            arc.setStrokeWidth(stroke);
            arc.setStrokeCap(Paint.Cap.ROUND);
            arc.setColor(arcColor);
            float sweep = (float) (360.0 * Math.min(100.0, soc) / 100.0);
            canvas.drawArc(oval, -90f, sweep, false, arc);
        }

        Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        text.setTextAlign(Paint.Align.CENTER);
        text.setColor(numberColor);
        text.setTypeface(Typeface.DEFAULT_BOLD);

        String val = known ? String.format(Locale.US, "%.0f%%", soc) : "--";
        if (cached && known && !compact && sizeDp >= 56) {
            // 62dp 及以上圆环内展示「上次 / 34%」，留足内边距避免碰弧线
            Paint sub = new Paint(Paint.ANTI_ALIAS_FLAG);
            sub.setTextAlign(Paint.Align.CENTER);
            sub.setColor(0xFF9CA3AF);
            sub.setTextSize((sizeDp < 66 ? 9.5f : 10f) * dp);
            text.setTextSize((sizeDp < 66 ? 12.5f : 14f) * dp);
            float cx = size / 2f;
            float cy = size / 2f;
            canvas.drawText("上次", cx, cy - 2.5f * dp, sub);
            canvas.drawText(val, cx, cy + 11.5f * dp, text);
        } else {
            float sp = sizeDp < 44 ? 11f : (sizeDp < 52 ? 12f : (sizeDp < 66 ? 15f : 16f));
            text.setTextSize(sp * dp);
            Paint.FontMetrics fm = text.getFontMetrics();
            float baseline = size / 2f - (fm.ascent + fm.descent) / 2f;
            canvas.drawText(val, size / 2f, baseline, text);
        }
    }
}
