package com.yadea.odo.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;

import com.yadea.odo.core.CoordTransform;
import com.yadea.odo.core.TileMapLoader;
import com.yadea.odo.core.TripAnalyzer;

import java.util.ArrayList;
import java.util.List;

/**
 * 全屏骑行轨迹 & 停车定位原生地图视图：
 * - 真实浅灰中文路网静态瓦片（按包围盒自动拟合 zoom 12~17，本地缓存零 SDK）
 * - 支持双着色视角切换：车速热力（绿/橙/红）vs 掉电节点标注（绿/琥珀/红 + 电量百分比气泡）
 * - 支持点选任意轨迹节点高亮回调详情
 * - 无 GPS 历史老行程自动切换为里程进度示意轨，绝不白屏
 */
public class TrackMapView extends View {

    public static final int MODE_SPEED = 0;
    public static final int MODE_SOC = 1;

    private static final int TILE_PX = 256;

    public interface OnNodeSelectListener {
        void onSelect(int index, TripAnalyzer.TrackNode node);
    }

    private final List<TripAnalyzer.TrackNode> nodes;
    private final double fallbackLat;
    private final double fallbackLng;
    private final float dp;

    private int mode = MODE_SPEED;
    private int selectedIdx = -1;
    private OnNodeSelectListener listener;

    // 投影后的屏幕坐标缓存（用于绘制与点选命中）
    private final List<float[]> screenPts = new ArrayList<>();
    private final List<Integer> screenNodeIdx = new ArrayList<>();

    private final Paint pBg = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pLine = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pDotFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pDotStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pBadgeBg = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pBadgeBorder = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pBadgeTxt = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pEndTxt = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path clipPath = new Path();
    private final RectF clipRect = new RectF();
    private final Rect dstRect = new Rect();

    public TrackMapView(Context c, List<TripAnalyzer.TrackNode> nodes,
                        double fallbackLat, double fallbackLng) {
        super(c);
        this.nodes = nodes == null ? new ArrayList<TripAnalyzer.TrackNode>() : nodes;
        this.fallbackLat = fallbackLat;
        this.fallbackLng = fallbackLng;
        this.dp = c.getResources().getDisplayMetrics().density;
        if (!this.nodes.isEmpty()) this.selectedIdx = this.nodes.size() - 1;

        pBg.setColor(0xFFF2F4F7);
        pLine.setStyle(Paint.Style.STROKE);
        pLine.setStrokeWidth(4.5f * dp);
        pLine.setStrokeCap(Paint.Cap.ROUND);
        pLine.setStrokeJoin(Paint.Join.ROUND);

        pDotStroke.setStyle(Paint.Style.STROKE);
        pDotStroke.setStrokeWidth(2.2f * dp);

        pBadgeBg.setColor(0xF5FFFFFF);
        pBadgeBorder.setColor(0xFFE2E8F0);
        pBadgeBorder.setStyle(Paint.Style.STROKE);
        pBadgeBorder.setStrokeWidth(1f * dp);

        pBadgeTxt.setColor(0xFF1E293B);
        pBadgeTxt.setTextSize(9f * dp);
        pBadgeTxt.setTypeface(Typeface.DEFAULT_BOLD);
        pBadgeTxt.setTextAlign(Paint.Align.CENTER);

        pEndTxt.setColor(0xFFFFFFFF);
        pEndTxt.setTextSize(9f * dp);
        pEndTxt.setTypeface(Typeface.DEFAULT_BOLD);
        pEndTxt.setTextAlign(Paint.Align.CENTER);
    }

    public void setMode(int mode) {
        this.mode = mode;
        invalidate();
    }

    public void setSelectedIdx(int idx) {
        this.selectedIdx = idx;
        invalidate();
    }

    public void setOnNodeSelectListener(OnNodeSelectListener l) {
        this.listener = l;
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (event.getAction() == MotionEvent.ACTION_UP && !screenPts.isEmpty()) {
            float tx = event.getX(), ty = event.getY();
            int best = -1;
            float bestDist = 36f * dp;
            for (int i = 0; i < screenPts.size(); i++) {
                float[] pt = screenPts.get(i);
                float dist = (float) Math.hypot(pt[0] - tx, pt[1] - ty);
                if (dist < bestDist) {
                    bestDist = dist;
                    best = screenNodeIdx.get(i);
                }
            }
            if (best >= 0 && best < nodes.size()) {
                selectedIdx = best;
                invalidate();
                if (listener != null) listener.onSelect(best, nodes.get(best));
                return true;
            }
        }
        return true;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;

        float radius = 16f * dp;
        clipRect.set(0, 0, w, h);
        clipPath.reset();
        clipPath.addRoundRect(clipRect, radius, radius, Path.Direction.CW);
        canvas.save();
        canvas.clipPath(clipPath);
        canvas.drawRect(0, 0, w, h, pBg);

        screenPts.clear();
        screenNodeIdx.clear();

        // 统计有效地理坐标点
        List<Integer> geoIndices = new ArrayList<>();
        double minLat = 999, maxLat = -999, minLng = 999, maxLng = -999;
        for (int i = 0; i < nodes.size(); i++) {
            TripAnalyzer.TrackNode n = nodes.get(i);
            if (!n.hasCoord()) continue;
            geoIndices.add(i);
            if (n.lat < minLat) minLat = n.lat;
            if (n.lat > maxLat) maxLat = n.lat;
            if (n.lng < minLng) minLng = n.lng;
            if (n.lng > maxLng) maxLng = n.lng;
        }

        boolean hasGeo = !geoIndices.isEmpty();
        boolean hasFallbackPin = !hasGeo && CoordTransform.isValidCoord(fallbackLat, fallbackLng);

        if (hasGeo || hasFallbackPin) {
            double cLat = hasGeo ? (minLat + maxLat) / 2.0 : fallbackLat;
            double cLng = hasGeo ? (minLng + maxLng) / 2.0 : fallbackLng;
            int zoom = hasGeo ? chooseZoom(minLat, maxLat, minLng, maxLng, w, h) : 16;

            double[] cTile = CoordTransform.latLngToTileXY(cLat, cLng, zoom);
            double cWorldX = cTile[0] * TILE_PX;
            double cWorldY = cTile[1] * TILE_PX;
            // 留出底部浮条视觉空间，将中心略微上移
            double leftWorld = cWorldX - w / 2.0;
            double topWorld = cWorldY - h * 0.44;

            drawTiles(canvas, zoom, leftWorld, topWorld, w, h);

            if (hasGeo) {
                for (int idx : geoIndices) {
                    TripAnalyzer.TrackNode n = nodes.get(idx);
                    double[] xy = CoordTransform.latLngToTileXY(n.lat, n.lng, zoom);
                    float sx = (float) (xy[0] * TILE_PX - leftWorld);
                    float sy = (float) (xy[1] * TILE_PX - topWorld);
                    screenPts.add(new float[]{sx, sy});
                    screenNodeIdx.add(idx);
                }
                drawTrackLinesAndNodes(canvas);
            } else {
                // 仅单个停车点（无轨迹线）
                float px = w * 0.5f;
                float py = h * 0.44f;
                Paint halo = new Paint(Paint.ANTI_ALIAS_FLAG);
                halo.setColor(0x363B82F6);
                canvas.drawCircle(px, py, 20f * dp, halo);
                drawTerminalPin(canvas, px, py, "停", 0xFF2563EB, true);
            }
        } else {
            // 历史老行程（当时尚未采集 GPS）：画清爽的横向里程-节点示意轨，保留点选查明细体验
            drawFallbackTimeline(canvas, w, h);
        }

        canvas.restore();
    }

    private void drawTiles(Canvas canvas, int zoom, double leftWorld, double topWorld, int w, int h) {
        // 先画极淡网格底纹（离线或瓦片下载中过渡）
        Paint grid = new Paint(Paint.ANTI_ALIAS_FLAG);
        grid.setColor(0xFFE6ECF3);
        grid.setStrokeWidth(1f * dp);
        float step = 36f * dp;
        for (float x = step; x < w; x += step) canvas.drawLine(x, 0, x, h, grid);
        for (float y = step; y < h; y += step) canvas.drawLine(0, y, w, y, grid);

        int xMin = (int) Math.floor(leftWorld / TILE_PX);
        int xMax = (int) Math.floor((leftWorld + w) / TILE_PX);
        int yMin = (int) Math.floor(topWorld / TILE_PX);
        int yMax = (int) Math.floor((topWorld + h) / TILE_PX);
        boolean missing = false;
        for (int tx = xMin; tx <= xMax; tx++) {
            for (int ty = yMin; ty <= yMax; ty++) {
                Bitmap tile = TileMapLoader.getMemoryTile(zoom, tx, ty);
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
            TileMapLoader.prefetchGrid(getContext(), zoom, xMin, xMax, yMin, yMax, this::invalidate);
        }
    }

    private void drawTrackLinesAndNodes(Canvas canvas) {
        int m = screenPts.size();
        for (int i = 1; i < m; i++) {
            float[] a = screenPts.get(i - 1);
            float[] b = screenPts.get(i);
            TripAnalyzer.TrackNode na = nodes.get(screenNodeIdx.get(i - 1));
            TripAnalyzer.TrackNode nb = nodes.get(screenNodeIdx.get(i));
            pLine.setColor(segmentColor(na, nb));
            canvas.drawLine(a[0], a[1], b[0], b[1], pLine);
        }

        // 中间节点 + 掉电百分比气泡
        int lastBadgeX = -999, lastBadgeY = -999;
        for (int i = 0; i < m; i++) {
            int idx = screenNodeIdx.get(i);
            TripAnalyzer.TrackNode n = nodes.get(idx);
            float[] pt = screenPts.get(i);
            boolean sel = idx == selectedIdx;
            if (i == 0) {
                drawTerminalPin(canvas, pt[0], pt[1], "起", 0xFF12B76A, sel);
                continue;
            }
            if (i == m - 1) {
                drawTerminalPin(canvas, pt[0], pt[1], "停", 0xFF2563EB, sel);
                continue;
            }
            boolean showDot = sel || (mode == MODE_SOC && n.socDropMark) || m <= 16;
            if (showDot) {
                float r = sel ? 6.5f * dp : 4.2f * dp;
                pDotFill.setColor(sel ? 0xFFFF6A00 : 0xFFFFFFFF);
                pDotStroke.setColor(sel ? 0xFFFFFFFF : 0xFFFF6A00);
                canvas.drawCircle(pt[0], pt[1], r, pDotFill);
                canvas.drawCircle(pt[0], pt[1], r, pDotStroke);
            }
            if (mode == MODE_SOC && n.socDropMark && n.hasSoc()) {
                if (Math.hypot(pt[0] - lastBadgeX, pt[1] - lastBadgeY) > 34f * dp) {
                    drawSocBubble(canvas, pt[0], pt[1] - 12f * dp, Math.round(n.soc) + "%");
                    lastBadgeX = (int) pt[0];
                    lastBadgeY = (int) pt[1];
                }
            }
        }
    }

    private void drawFallbackTimeline(Canvas canvas, int w, int h) {
        Paint tip = new Paint(Paint.ANTI_ALIAS_FLAG);
        tip.setColor(0xFF94A3B8);
        tip.setTextSize(11f * dp);
        tip.setTextAlign(Paint.Align.CENTER);
        canvas.drawText("本段为历史同步记录（开启定位后自动绘制贴路轨迹）", w * 0.5f, 28f * dp, tip);

        if (nodes.isEmpty()) return;
        float padX = 28f * dp;
        float cy = h * 0.44f;
        int n = nodes.size();
        for (int i = 0; i < n; i++) {
            float x = n == 1 ? w * 0.5f : padX + (w - padX * 2) * (i / (float) (n - 1));
            // 随车速微幅起伏呈现节奏感
            float offset = (float) Math.min(20f * dp, nodes.get(i).speed * 0.45f * dp);
            float y = cy + 10f * dp - offset;
            screenPts.add(new float[]{x, y});
            screenNodeIdx.add(i);
        }
        drawTrackLinesAndNodes(canvas);
    }

    private int segmentColor(TripAnalyzer.TrackNode a, TripAnalyzer.TrackNode b) {
        if (mode == MODE_SPEED) {
            double spd = Math.max(a.speed, b.speed);
            if (spd >= 35.0) return 0xFFF04438;
            if (spd >= 22.0) return 0xFFFF6A00;
            return 0xFF12B76A;
        } else {
            double drop = (a.hasSoc() && b.hasSoc()) ? (a.soc - b.soc) : 0;
            if (drop >= 5.0) return 0xFFF04438;
            if (drop >= 2.0) return 0xFFF79009;
            return 0xFF12B76A;
        }
    }

    private void drawTerminalPin(Canvas canvas, float cx, float cy, String txt, int color, boolean sel) {
        float r = (sel ? 11f : 9f) * dp;
        pDotFill.setColor(color);
        pDotStroke.setColor(0xFFFFFFFF);
        canvas.drawCircle(cx, cy, r, pDotFill);
        canvas.drawCircle(cx, cy, r, pDotStroke);
        Paint.FontMetrics fm = pEndTxt.getFontMetrics();
        canvas.drawText(txt, cx, cy - (fm.ascent + fm.descent) / 2f, pEndTxt);
    }

    private void drawSocBubble(Canvas canvas, float cx, float bottomY, String txt) {
        float tw = pBadgeTxt.measureText(txt);
        float bw = Math.max(28f * dp, tw + 10f * dp);
        float bh = 15f * dp;
        RectF r = new RectF(cx - bw / 2f, bottomY - bh, cx + bw / 2f, bottomY);
        canvas.drawRoundRect(r, bh / 2f, bh / 2f, pBadgeBg);
        canvas.drawRoundRect(r, bh / 2f, bh / 2f, pBadgeBorder);
        Paint.FontMetrics fm = pBadgeTxt.getFontMetrics();
        canvas.drawText(txt, cx, r.centerY() - (fm.ascent + fm.descent) / 2f, pBadgeTxt);
    }

    private int chooseZoom(double minLat, double maxLat, double minLng, double maxLng, int w, int h) {
        if (Math.abs(maxLat - minLat) < 0.0003 && Math.abs(maxLng - minLng) < 0.0003) return 16;
        double padW = Math.max(80, w * 0.72);
        double padH = Math.max(80, h * 0.56);
        for (int z = 17; z >= 11; z--) {
            double[] tl = CoordTransform.latLngToTileXY(maxLat, minLng, z);
            double[] br = CoordTransform.latLngToTileXY(minLat, maxLng, z);
            double pxW = Math.abs(br[0] - tl[0]) * TILE_PX;
            double pxH = Math.abs(br[1] - tl[1]) * TILE_PX;
            if (pxW <= padW && pxH <= padH) return z;
        }
        return 11;
    }
}
