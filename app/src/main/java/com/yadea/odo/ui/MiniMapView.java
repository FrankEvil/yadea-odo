package com.yadea.odo.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.View;

import com.yadea.odo.core.CoordTransform;
import com.yadea.odo.core.TileMapLoader;
import com.yadea.odo.core.TripAnalyzer;

import java.util.List;

/**
 * 首页大卡右侧翻转迷你地图视图 + 行程卡片 64×54dp 迷你轨迹缩略图。
 * 零第三方地图 SDK，使用 TileMapLoader 异步加载并缓存浅灰真实路网，离线时自动画淡灰格网兜底。
 */
public class MiniMapView extends View {

    private static final int TILE_PX = 256;
    private static final int ZOOM = 16;

    private final double lat;
    private final double lng;
    private final boolean validCoord;
    private final float dp;

    private final Paint pBg = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pRoad = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pHalo = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pPin = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pPinStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pPinText = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path clipPath = new Path();
    private final RectF clipRect = new RectF();
    private final Rect dstRect = new Rect();

    public MiniMapView(Context c, double gcjLat, double gcjLng) {
        super(c);
        this.lat = gcjLat;
        this.lng = gcjLng;
        this.validCoord = CoordTransform.isValidCoord(gcjLat, gcjLng);
        this.dp = c.getResources().getDisplayMetrics().density;

        pBg.setColor(0xFFF2F4F7);
        pRoad.setColor(0xFFFFFFFF);
        pRoad.setStrokeWidth(5f * dp);
        pRoad.setStyle(Paint.Style.STROKE);

        pHalo.setColor(0x363B82F6);
        pPin.setColor(0xFF4F7DF3);
        pPinStroke.setColor(0xFFFFFFFF);
        pPinStroke.setStyle(Paint.Style.STROKE);
        pPinStroke.setStrokeWidth(2f * dp);

        pPinText.setColor(0xFFFFFFFF);
        pPinText.setTextSize(9.5f * dp);
        pPinText.setTypeface(Typeface.DEFAULT_BOLD);
        pPinText.setTextAlign(Paint.Align.CENTER);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;

        float radius = 14f * dp;
        clipRect.set(0, 0, w, h);
        clipPath.reset();
        clipPath.addRoundRect(clipRect, radius, radius, Path.Direction.CW);
        canvas.save();
        canvas.clipPath(clipPath);

        // 底色 + 离线/空态淡色路网兜底
        canvas.drawRect(0, 0, w, h, pBg);
        drawFallbackRoads(canvas, w, h);

        if (validCoord) {
            double[] xy = CoordTransform.latLngToTileXY(lat, lng, ZOOM);
            double worldX = xy[0] * TILE_PX;
            double worldY = xy[1] * TILE_PX;
            double leftWorld = worldX - w / 2.0;
            // 蓝点画在 43% 高度处，瓦片中心必须与蓝点对齐（否则整张图会偏出约 50m）
            double topWorld = worldY - h * 0.43;

            int xMin = (int) Math.floor(leftWorld / TILE_PX);
            int xMax = (int) Math.floor((leftWorld + w) / TILE_PX);
            int yMin = (int) Math.floor(topWorld / TILE_PX);
            int yMax = (int) Math.floor((topWorld + h) / TILE_PX);

            boolean missing = false;
            for (int tx = xMin; tx <= xMax; tx++) {
                for (int ty = yMin; ty <= yMax; ty++) {
                    Bitmap tile = TileMapLoader.getMemoryTile(ZOOM, tx, ty);
                    if (tile != null && !tile.isRecycled()) {
                        int left = (int) Math.round(tx * TILE_PX - leftWorld);
                        int top = (int) Math.round(ty * TILE_PX - topWorld);
                        dstRect.set(left, top, left + TILE_PX, top + TILE_PX);
                        canvas.drawBitmap(tile, null, dstRect, null);
                    } else {
                        missing = true;
                    }
                }
            }
            if (missing) {
                TileMapLoader.prefetchGrid(getContext(), ZOOM, xMin, xMax, yMin, yMax, this::invalidate);
            }

            // 中心定位蓝点「车」标（严格仅在存在真实车位坐标时绘制，空态不造假点）
            float cx = w * 0.5f;
            float cy = h * 0.43f;
            canvas.drawCircle(cx, cy, 16f * dp, pHalo);
            canvas.drawCircle(cx, cy, 10f * dp, pPin);
            canvas.drawCircle(cx, cy, 10f * dp, pPinStroke);
            Paint.FontMetrics fm = pPinText.getFontMetrics();
            float ty = cy - (fm.ascent + fm.descent) / 2f;
            canvas.drawText("车", cx, ty, pPinText);
        }

        canvas.restore();

        // 空态加一圈极细浅灰描边，与渐变大卡柔和区分
        if (!validCoord) {
            Paint border = new Paint(Paint.ANTI_ALIAS_FLAG);
            border.setColor(0xFFE2E8F0);
            border.setStyle(Paint.Style.STROKE);
            border.setStrokeWidth(1f * dp);
            float inset = 0.5f * dp;
            canvas.drawRoundRect(new RectF(inset, inset, w - inset, h - inset), radius, radius, border);
        }
    }

    private void drawFallbackRoads(Canvas canvas, int w, int h) {
        Paint green = new Paint(Paint.ANTI_ALIAS_FLAG);
        green.setColor(validCoord ? 0xFFDFF2E1 : 0xFFE5F0E8);
        canvas.drawCircle(w * 0.88f, h * 0.14f, w * 0.28f, green);
        Paint blk = new Paint(Paint.ANTI_ALIAS_FLAG);
        blk.setColor(0xFFE8EDF3);
        canvas.drawRoundRect(new RectF(w * 0.08f, h * 0.12f, w * 0.42f, h * 0.36f), 4 * dp, 4 * dp, blk);
        canvas.drawRoundRect(new RectF(w * 0.52f, h * 0.54f, w * 0.88f, h * 0.80f), 4 * dp, 4 * dp, blk);
        canvas.drawLine(w * 0.45f, 0, w * 0.42f, h, pRoad);
        Paint mainRoad = new Paint(Paint.ANTI_ALIAS_FLAG);
        mainRoad.setColor(validCoord ? 0xFFFFF4D4 : 0xFFFFFFFF);
        mainRoad.setStrokeWidth(6f * dp);
        canvas.drawLine(0, h * 0.48f, w, h * 0.53f, mainRoad);
    }

    /** 行程列表卡片右侧 64×54dp 迷你轨迹缩略图 */
    public static final class TripThumbView extends View {
        private final List<TripAnalyzer.TrackNode> nodes;
        private final boolean warnColor;
        private final float dp;

        public TripThumbView(Context c, List<TripAnalyzer.TrackNode> nodes, boolean warnColor) {
            super(c);
            this.nodes = nodes;
            this.warnColor = warnColor;
            this.dp = c.getResources().getDisplayMetrics().density;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;

            Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
            bg.setColor(0xFFEFF3F8);
            canvas.drawRoundRect(new RectF(0, 0, w, h), 10 * dp, 10 * dp, bg);

            // 收集有效经纬度边界
            double minLat = 999, maxLat = -999, minLng = 999, maxLng = -999;
            int coordCnt = 0;
            if (nodes != null) {
                for (TripAnalyzer.TrackNode n : nodes) {
                    if (!n.hasCoord()) continue;
                    coordCnt++;
                    if (n.lat < minLat) minLat = n.lat;
                    if (n.lat > maxLat) maxLat = n.lat;
                    if (n.lng < minLng) minLng = n.lng;
                    if (n.lng > maxLng) maxLng = n.lng;
                }
            }

            float pad = 9 * dp;
            Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeWidth(2.6f * dp);
            line.setStrokeCap(Paint.Cap.ROUND);
            line.setStrokeJoin(Paint.Join.ROUND);
            line.setColor(warnColor ? 0xFFF79009 : 0xFFFF6A00);

            Paint pStart = new Paint(Paint.ANTI_ALIAS_FLAG);
            pStart.setColor(0xFF12B76A);
            Paint pEnd = new Paint(Paint.ANTI_ALIAS_FLAG);
            pEnd.setColor(0xFF2563EB);

            if (coordCnt >= 2) {
                double dLat = Math.max(0.0005, maxLat - minLat);
                double dLng = Math.max(0.0005, maxLng - minLng);
                float usableW = w - pad * 2;
                float usableH = h - pad * 2;
                Path path = new Path();
                float sx = 0, sy = 0, ex = 0, ey = 0;
                boolean first = true;
                for (TripAnalyzer.TrackNode n : nodes) {
                    if (!n.hasCoord()) continue;
                    float x = (float) (pad + (n.lng - minLng) / dLng * usableW);
                    float y = (float) (pad + (1.0 - (n.lat - minLat) / dLat) * usableH);
                    if (first) {
                        path.moveTo(x, y);
                        sx = x; sy = y;
                        first = false;
                    } else {
                        path.lineTo(x, y);
                    }
                    ex = x; ey = y;
                }
                canvas.drawPath(path, line);
                canvas.drawCircle(sx, sy, 3.2f * dp, pStart);
                canvas.drawCircle(ex, ey, 3.4f * dp, pEnd);
            } else {
                // 无 GPS 历史老行程：绘制轻巧斜线示意（避免空白灰块）
                line.setColor(0xFF94A3B8);
                Path path = new Path();
                path.moveTo(pad, h - pad);
                path.lineTo(w * 0.45f, h * 0.62f);
                path.lineTo(w - pad, pad);
                canvas.drawPath(path, line);
                canvas.drawCircle(pad, h - pad, 3.0f * dp, pStart);
                canvas.drawCircle(w - pad, pad, 3.2f * dp, pEnd);
            }
        }
    }
}
