package com.yadea.odo;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.yadea.odo.core.CoordTransform;
import com.yadea.odo.core.EnergyStats;
import com.yadea.odo.core.LocationTracker;
import com.yadea.odo.core.TripAnalyzer;
import com.yadea.odo.data.OdoDb;
import com.yadea.odo.data.OdoStore;
import com.yadea.odo.ui.TrackMapView;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 全屏停车位置与骑行轨迹详情页：
 * - 顶部返回 + 行程标题与时长
 * - 双视角切换：车速热力轨迹 / 掉电节点标注
 * - 原生静态路网底图 + 可点选轨迹节点浮条
 * - 同路线通勤能耗同比对比卡 + 一键系统 geo: 协议步行导航去停车点
 */
public class TrackDetailActivity extends Activity {

    private static final String EXTRA_TRIP_START = "trip_start_ts";
    private static final String EXTRA_TRIP_END   = "trip_end_ts";

    public static void openLatest(Context c) {
        Intent i = new Intent(c, TrackDetailActivity.class);
        c.startActivity(i);
    }

    public static void openTrip(Context c, long startTs, long endTs) {
        Intent i = new Intent(c, TrackDetailActivity.class);
        i.putExtra(EXTRA_TRIP_START, startTs);
        i.putExtra(EXTRA_TRIP_END, endTs);
        c.startActivity(i);
    }

    private int colorMode = TrackMapView.MODE_SPEED;
    private TripAnalyzer.Trip trip;
    private double navLat, navLng;
    private String navLabel = "";

    private TextView btnSpeed, btnSoc, tvLegend, tvPtTitle, tvPtSub, tvPtSpd;
    private TrackMapView mapView;
    private TextView tvFromAddr, tvToAddr;
    private final SimpleDateFormat hmFmt = new SimpleDateFormat("HH:mm", Locale.US);
    private final SimpleDateFormat dayHmFmt = new SimpleDateFormat("MM-dd HH:mm", Locale.US);

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        applyLightSystemBars();

        long reqStart = getIntent().getLongExtra(EXTRA_TRIP_START, -1L);
        long reqEnd = getIntent().getLongExtra(EXTRA_TRIP_END, -1L);
        loadTrip(reqStart, reqEnd);
        buildUi();
        resolvePlacesInBackground();
    }

    private void loadTrip(long reqStart, long reqEnd) {
        OdoDb db = OdoDb.get(this);
        long since = System.currentTimeMillis() - 60L * 86400_000L;
        // 能耗监控的「全部」允许打开 60 天前的行程。
        if (reqStart > 0) since = Math.min(since, Math.max(0L, reqStart - 86400_000L));
        List<EnergyStats.Sample> snaps = db.snapshotsLiteSince(since);
        List<OdoDb.TrackPoint> rawPts = db.trackPointsSince(since);
        List<TripAnalyzer.GeoSample> geos = new ArrayList<>(rawPts.size());
        for (OdoDb.TrackPoint p : rawPts) {
            geos.add(new TripAnalyzer.GeoSample(p.ts, p.lat, p.lng, p.acc, p.spd, p.soc, p.odo, p.src));
        }
        List<TripAnalyzer.Trip> trips = TripAnalyzer.analyzeTrips(snaps, geos);

        if (reqStart > 0 && reqEnd > 0) {
            for (TripAnalyzer.Trip t : trips) {
                if (Math.abs(t.startTs - reqStart) <= 120_000L && Math.abs(t.endTs - reqEnd) <= 120_000L) {
                    trip = t;
                    break;
                }
            }
        }
        if (trip == null && reqStart <= 0 && !trips.isEmpty()) {
            trip = trips.get(0);
        }

        if (trip != null && trip.hasGps()) {
            navLat = trip.endLat;
            navLng = trip.endLng;
            OdoDb.PlaceItem pi = db.getPlaceCache(CoordTransform.gridKey(navLat, navLng));
            navLabel = (pi != null && !pi.fullName.isEmpty()) ? pi.fullName : OdoStore.parkFull(this);
        } else if (OdoStore.hasParkLoc(this)) {
            navLat = OdoStore.parkLat(this);
            navLng = OdoStore.parkLng(this);
            navLabel = OdoStore.parkFull(this);
            if (navLabel.isEmpty()) navLabel = OdoStore.parkShort(this);
        }
    }

    private void buildUi() {
        float dp = getResources().getDisplayMetrics().density;

        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(getColor(R.color.bg));
        page.setFitsSystemWindows(true);

        // 1. 顶部栏（白底圆返回键 + 标题 + 时长）
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(d(dp, 14), d(dp, 10), d(dp, 16), d(dp, 10));

        TextView back = new TextView(this);
        back.setText("‹");
        back.setTextSize(20);
        back.setTypeface(Typeface.DEFAULT_BOLD);
        back.setTextColor(0xFF334155);
        back.setGravity(Gravity.CENTER);
        back.setBackground(roundRect(0xFFFFFFFF, d(dp, 16), 0, 0));
        back.setElevation(2 * dp);
        back.setOnClickListener(v -> finish());
        topBar.addView(back, new LinearLayout.LayoutParams(d(dp, 32), d(dp, 32)));

        String titleText = trip != null ? formatTripTitle(trip) : "停车位置";
        TextView tvTitle = text(titleText, 15, R.color.text, true);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        tlp.setMarginStart(d(dp, 10));
        topBar.addView(tvTitle, tlp);

        if (trip != null) {
            topBar.addView(text(trip.durationMinutes() + " 分钟", 12, R.color.text2, true));
        }
        page.addView(topBar, matchWrap());

        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(d(dp, 14), d(dp, 4), d(dp, 14), d(dp, 24));

        // 2. 双视角切换：车速热力轨迹 | 掉电节点标注
        LinearLayout segWrap = new LinearLayout(this);
        segWrap.setOrientation(LinearLayout.HORIZONTAL);
        segWrap.setBackground(roundRect(0xFFFFFFFF, d(dp, 12), 0, 0));
        segWrap.setPadding(d(dp, 4), d(dp, 4), d(dp, 4), d(dp, 4));
        btnSpeed = segTab("车速热力轨迹", dp);
        btnSoc = segTab("掉电节点标注", dp);
        btnSpeed.setOnClickListener(v -> setColorMode(TrackMapView.MODE_SPEED));
        btnSoc.setOnClickListener(v -> setColorMode(TrackMapView.MODE_SOC));
        segWrap.addView(btnSpeed, weightLp(1f));
        segWrap.addView(btnSoc, weightLp(1f));
        body.addView(segWrap, matchWrap());

        // 3. 真实路网地图容器 + 右上角图例 + 底部点选节点浮条
        FrameLayout mapCard = new FrameLayout(this);
        mapCard.setBackground(roundRect(0xFFEFF3F8, d(dp, 16), 0, 0));
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, d(dp, 268));
        mlp.topMargin = d(dp, 12);

        List<TripAnalyzer.TrackNode> nodes = trip != null ? trip.nodes : new ArrayList<TripAnalyzer.TrackNode>();
        mapView = new TrackMapView(this, nodes, navLat, navLng);
        mapView.setOnNodeSelectListener((idx, node) -> updateSelectedNodeBar(node));
        mapCard.addView(mapView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        // 右上角图例胶囊
        tvLegend = text("", 10.5f, R.color.text2, true);
        tvLegend.setBackground(roundRect(0xEBFFFFFF, d(dp, 12), 0, 0));
        tvLegend.setPadding(d(dp, 10), d(dp, 4), d(dp, 10), d(dp, 4));
        FrameLayout.LayoutParams legLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.END);
        legLp.setMargins(0, d(dp, 10), d(dp, 10), 0);
        mapCard.addView(tvLegend, legLp);

        // 底部点选节点信息浮条
        LinearLayout ptBar = new LinearLayout(this);
        ptBar.setOrientation(LinearLayout.HORIZONTAL);
        ptBar.setGravity(Gravity.CENTER_VERTICAL);
        ptBar.setBackground(roundRect(0xF2FFFFFF, d(dp, 12), 0, 0));
        ptBar.setPadding(d(dp, 12), d(dp, 8), d(dp, 12), d(dp, 8));
        ptBar.setElevation(2 * dp);

        LinearLayout ptLeft = new LinearLayout(this);
        ptLeft.setOrientation(LinearLayout.VERTICAL);
        tvPtTitle = text("", 12, R.color.text, true);
        tvPtTitle.setSingleLine(true);
        tvPtSub = text("", 11, R.color.text2, false);
        tvPtSub.setSingleLine(true);
        ptLeft.addView(tvPtTitle);
        ptLeft.addView(tvPtSub);
        ptBar.addView(ptLeft, weightLp(1f));

        tvPtSpd = text("", 11.5f, R.color.brand, true);
        tvPtSpd.setBackground(roundRect(0xFFFFF2E8, d(dp, 12), 0, 0));
        tvPtSpd.setPadding(d(dp, 10), d(dp, 4), d(dp, 10), d(dp, 4));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        slp.setMarginStart(d(dp, 8));
        ptBar.addView(tvPtSpd, slp);

        FrameLayout.LayoutParams ptLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        ptLp.setMargins(d(dp, 10), 0, d(dp, 10), d(dp, 10));
        mapCard.addView(ptBar, ptLp);
        body.addView(mapCard, mlp);

        // 初始化节点浮条
        if (trip != null && !trip.nodes.isEmpty()) {
            updateSelectedNodeBar(trip.nodes.get(trip.nodes.size() - 1));
        } else {
            String place = !navLabel.isEmpty() ? navLabel
                    : (CoordTransform.isValidCoord(navLat, navLng) ? LocationTracker.formatCoordShort(navLat, navLng) : "尚未记录停车坐标");
            tvPtTitle.setText(place);
            long pts = OdoStore.parkTime(this);
            tvPtSub.setText(pts > 0 ? "停放记录于 " + dayHmFmt.format(new Date(pts)) : "靠近车辆同步或开启定位后自动记录");
            tvPtSpd.setText("停放");
        }

        // 4. 行程统计 & 同路线通勤对比卡片
        LinearLayout statCard = new LinearLayout(this);
        statCard.setOrientation(LinearLayout.VERTICAL);
        statCard.setBackgroundResource(R.drawable.card_bg);
        statCard.setPadding(d(dp, 14), d(dp, 14), d(dp, 14), d(dp, 14));
        LinearLayout.LayoutParams sclp = matchWrap();
        sclp.topMargin = d(dp, 12);

        if (trip != null) {
            String routeTitle = trip.sameRouteCount >= 2
                    ? "同路线骑行 " + trip.sameRouteCount + " 次"
                    : "单次骑行统计";
            statCard.addView(text(routeTitle, 12.5f, R.color.text, true), matchWrap());

            // 四格指标
            LinearLayout grid = new LinearLayout(this);
            grid.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams glp = matchWrap();
            glp.topMargin = d(dp, 10);
            grid.addView(miniStat(String.format(Locale.US, "%.1f km", trip.distKm), "里程", R.color.text, dp), gapLp(dp, 6));
            grid.addView(miniStat(trip.hasSocDelta() ? String.format(Locale.US, "%.0f%%", trip.socDrop()) : "--",
                    trip.usesNearbySoc ? "区间耗电" : "本次耗电", R.color.brand, dp), gapLp(dp, 6));
            grid.addView(miniStat(trip.per10Km > 0 ? String.format(Locale.US, "%.2f km", trip.per10Km) : "--",
                    "每 10% 电", R.color.ok, dp), gapLp(dp, 6));
            grid.addView(miniStat(trip.maxSpeed > 0 ? String.format(Locale.US, "%.0f", trip.maxSpeed) : "--",
                    "最高km/h", R.color.text, dp), weightLp(1f));
            statCard.addView(grid, glp);
            LinearLayout.LayoutParams energyLp = matchWrap();
            energyLp.topMargin = d(dp, 8);
            statCard.addView(text(energySummary(trip), 11.5f, R.color.text2, false), energyLp);
            if (trip.sameRouteCount >= 2 && trip.per10Km > 0 && trip.routeAvgPer10 > 0) {
                LinearLayout.LayoutParams comparisonLp = matchWrap();
                comparisonLp.topMargin = d(dp, 4);
                statCard.addView(text(routeComparison(trip), 11.5f, R.color.text2, false), comparisonLp);
            }

            // 起终点地址
            tvFromAddr = text("● 起点：" + initialAddr(trip.startLat, trip.startLng, trip.startTs), 11.5f, R.color.text2, false);
            tvToAddr = text("● 终点：" + initialAddr(trip.endLat, trip.endLng, trip.endTs), 11.5f, R.color.text2, false);
            LinearLayout.LayoutParams flp = matchWrap();
            flp.topMargin = d(dp, 10);
            statCard.addView(tvFromAddr, flp);
            LinearLayout.LayoutParams tolp = matchWrap();
            tolp.topMargin = d(dp, 4);
            statCard.addView(tvToAddr, tolp);
        } else {
            statCard.addView(text("暂无骑行行程", 13, R.color.text, true));
            TextView tip = text("开启定位并骑行超过 0.3 km 后，系统会自动切分行程并生成车速热力与掉电轨迹。",
                    12, R.color.text2, false);
            LinearLayout.LayoutParams tiplp = matchWrap();
            tiplp.topMargin = d(dp, 6);
            statCard.addView(tip, tiplp);
        }
        body.addView(statCard, sclp);

        // 5. 底部导航按钮（标准 geo: 协议调起高德/百度导航）
        TextView navBtn = new TextView(this);
        navBtn.setText("高德 / 百度步行导航去停车点 ↗");
        navBtn.setTextSize(13.5f);
        navBtn.setTypeface(Typeface.DEFAULT_BOLD);
        navBtn.setTextColor(0xFFFFFFFF);
        navBtn.setGravity(Gravity.CENTER);
        navBtn.setPadding(0, d(dp, 13), 0, d(dp, 13));
        navBtn.setBackground(roundRect(0xFF2563EB, d(dp, 14), 0, 0));
        navBtn.setOnClickListener(v -> LocationTracker.openExternalNavigation(this, navLat, navLng, navLabel));
        LinearLayout.LayoutParams nlp = matchWrap();
        nlp.topMargin = d(dp, 14);
        body.addView(navBtn, nlp);

        sv.addView(body, matchWrap());
        page.addView(sv, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(page);

        setColorMode(TrackMapView.MODE_SPEED);
    }

    private static String energySummary(TripAnalyzer.Trip trip) {
        if (trip.hasCharge) return "途中电量明显回升，可能有充电，本次耗电无法计算。";
        if (!EnergyStats.isValidSoc(trip.socStart) || !EnergyStats.isValidSoc(trip.socEnd)) {
            return "起点或终点附近缺少可靠的电量记录，本次耗电无法计算。";
        }
        String range = trip.usesNearbySoc
                ? String.format(Locale.US, "起终点附近实测电量 %.0f%% → %.0f%%，覆盖 %.1f km",
                        trip.socStart, trip.socEnd, trip.energyKm)
                : String.format(Locale.US, "电量 %.0f%% → %.0f%%", trip.socStart, trip.socEnd);
        if (!trip.hasSocDelta()) return range + " · 电量回升，无法计算耗电。";
        if (trip.socDrop() < 2) return range + " · 耗电不足 2 个百分点，暂不折算每 10% 电的里程。";
        if (trip.per10Km <= 0) return range + " · 里程与耗电比例异常，暂不折算每 10% 电的里程。";
        return range + String.format(Locale.US, " · 按%s估算，满电约 %.0f km，仅供参考。",
                trip.usesNearbySoc ? "实测区间" : "本次骑行", trip.per10Km * 10);
    }

    private static String routeComparison(TripAnalyzer.Trip trip) {
        // 用界面显示的两位小数比较，避免相同的显示值出现不同结论。
        long delta = Math.round(trip.per10Km * 100) - Math.round(trip.routeAvgPer10 * 100);
        String avg = String.format(Locale.US, "每 10%% 电，同路线平均骑行 %.2f km", trip.routeAvgPer10);
        if (delta == 0) return avg + "，本次与平均值持平。";
        return avg + String.format(Locale.US, "，本次%s骑 %.2f km。", delta > 0 ? "多" : "少",
                Math.abs(delta) / 100.0);
    }

    private void setColorMode(int mode) {
        colorMode = mode;
        boolean spd = mode == TrackMapView.MODE_SPEED;
        float dp = getResources().getDisplayMetrics().density;
        btnSpeed.setBackground(roundRect(spd ? 0xFFFFF2E8 : 0x00000000, d(dp, 9), 0, 0));
        btnSpeed.setTextColor(spd ? getColor(R.color.brand) : getColor(R.color.text2));
        btnSoc.setBackground(roundRect(!spd ? 0xFFECFDF3 : 0x00000000, d(dp, 9), 0, 0));
        btnSoc.setTextColor(!spd ? getColor(R.color.ok) : getColor(R.color.text2));
        tvLegend.setText(spd ? "●慢  ●中  ●35+" : "●省电  ●常规  ●掉电快");
        if (mapView != null) mapView.setMode(mode);
    }

    private void updateSelectedNodeBar(TripAnalyzer.TrackNode n) {
        if (n == null) return;
        String t = hmFmt.format(new Date(n.ts));
        String tag = n.speed > 0.5 ? "骑行节点" : "停靠节点";
        if (trip != null && !trip.nodes.isEmpty()) {
            if (n == trip.nodes.get(0)) tag = "出发起点";
            else if (n == trip.nodes.get(trip.nodes.size() - 1)) tag = "停放终点";
        }
        tvPtTitle.setText(t + " · " + tag);
        String socPart = n.hasSoc() ? String.format(Locale.US, "电量 %.0f%%", n.soc) : "电量 --";
        String odoPart = n.odo > 0 ? String.format(Locale.US, "总里程 %.1f km", n.odo) : "";
        tvPtSub.setText(odoPart.isEmpty() ? socPart : socPart + " · " + odoPart);
        tvPtSpd.setText(n.speed > 0.5 ? String.format(Locale.US, "%.0f km/h", n.speed) : "停放");
    }

    private String initialAddr(double lat, double lng, long ts) {
        if (!CoordTransform.isValidCoord(lat, lng)) {
            return dayHmFmt.format(new Date(ts)) + "（未记录位置）";
        }
        OdoDb.PlaceItem pi = OdoDb.get(this).getPlaceCache(CoordTransform.gridKey(lat, lng));
        if (pi != null && !pi.fullName.isEmpty()) return pi.fullName;
        return LocationTracker.formatCoordShort(lat, lng);
    }

    private void resolvePlacesInBackground() {
        if (trip == null || !trip.hasGps()) return;
        new Thread(() -> {
            String[] from = LocationTracker.resolvePlaceSync(getApplicationContext(), trip.startLat, trip.startLng);
            String[] to = LocationTracker.resolvePlaceSync(getApplicationContext(), trip.endLat, trip.endLng);
            runOnUiThread(() -> {
                if (isFinishing()) return;
                if (from != null && !from[1].isEmpty() && tvFromAddr != null) {
                    tvFromAddr.setText("● 起点：" + from[1]);
                }
                if (to != null && !to[1].isEmpty() && tvToAddr != null) {
                    tvToAddr.setText("● 终点：" + to[1]);
                    navLabel = to[1];
                }
            });
        }).start();
    }

    private String formatTripTitle(TripAnalyzer.Trip t) {
        SimpleDateFormat dFmt = new SimpleDateFormat("MM-dd", Locale.US);
        String dStr = dFmt.format(new Date(t.startTs));
        String today = dFmt.format(new Date(OdoDb.todayStart()));
        String prefix = dStr.equals(today) ? "今日 " : dStr + " ";
        return prefix + hmFmt.format(new Date(t.startTs)) + " → " + hmFmt.format(new Date(t.endTs));
    }

    private TextView segTab(String s, float dp) {
        TextView tv = text(s, 12.5f, R.color.text2, true);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(0, d(dp, 8), 0, d(dp, 8));
        return tv;
    }

    private LinearLayout miniStat(String val, String lbl, int valColorRes, float dp) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setBackground(roundRect(0xFFF8FAFC, d(dp, 10), 0, 0));
        box.setPadding(d(dp, 2), d(dp, 9), d(dp, 2), d(dp, 9));
        TextView v = text(val, 13, valColorRes, true);
        v.setGravity(Gravity.CENTER);
        TextView k = text(lbl, 10.5f, R.color.text3, false);
        k.setGravity(Gravity.CENTER);
        box.addView(v);
        box.addView(k);
        return box;
    }

    private TextView text(String s, float sp, int colorRes, boolean bold) {
        TextView tv = new TextView(this);
        tv.setText(s);
        tv.setTextSize(sp);
        tv.setTextColor(getColor(colorRes));
        if (bold) tv.setTypeface(Typeface.DEFAULT_BOLD);
        return tv;
    }

    private static GradientDrawable roundRect(int fill, float radiusPx, int strokeW, int strokeColor) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(radiusPx);
        if (strokeW > 0) g.setStroke(strokeW, strokeColor);
        return g;
    }

    private static int d(float dp, float v) { return Math.round(v * dp); }
    private static LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
    }
    private static LinearLayout.LayoutParams weightLp(float w) {
        return new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, w);
    }
    private static LinearLayout.LayoutParams gapLp(float dp, int endDp) {
        LinearLayout.LayoutParams lp = weightLp(1f);
        lp.setMarginEnd(d(dp, endDp));
        return lp;
    }

    @SuppressWarnings("deprecation")
    private void applyLightSystemBars() {
        try {
            getWindow().setStatusBarColor(getColor(R.color.bg));
            getWindow().setNavigationBarColor(getColor(R.color.bg));
            int flags = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            if (Build.VERSION.SDK_INT >= 27) flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            getWindow().getDecorView().setSystemUiVisibility(flags);
        } catch (Exception ignored) {}
    }
}
