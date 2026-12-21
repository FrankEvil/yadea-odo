package com.yadea.odo.ui;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.yadea.odo.R;
import com.yadea.odo.core.ChargeCycle;
import com.yadea.odo.core.CoordTransform;
import com.yadea.odo.core.DeviceInfoCodec;
import com.yadea.odo.core.EnergyStats;
import com.yadea.odo.core.LocationTracker;
import com.yadea.odo.core.Protocol;
import com.yadea.odo.core.SocBands;
import com.yadea.odo.core.SyncManager;
import com.yadea.odo.core.SyncService;
import com.yadea.odo.core.TripAnalyzer;
import com.yadea.odo.core.TtpParser;
import com.yadea.odo.data.BikeImageStore;
import com.yadea.odo.data.DeviceInfo;
import com.yadea.odo.data.OdoDb;
import com.yadea.odo.data.OdoStore;
import com.yadea.odo.data.TtpData;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 四个同级 Tab 的内容构建器（概览 / 车辆 / 记录 / 我的）。
 * 所有 UI 均用纯原生组件构建，遵循“有值才显、零满屏 --”原则。
 */
public final class TabsRenderer {

    public interface Host {
        void onSwitchTab(int tabIndex);
        void onSendCmd(byte[] cmd, String label);
        void onRefreshInfo();
        void onEditName();
        void onPickBikeImage();
        void onPickWidget();
        void onExportCsv();
        void onClearHistory();
        void onToggleAutoSync();
        void onPickHighFreq();
        void onPickInterval();
        void onRequestBatteryIgnore();
        void onRequestExactAlarm();
        void onToggleBackoff();
        void onToggleNotify();
        void onToggleLocTrack();
        void onRequestLocationPermission();
        void onCaptureLocationNow();
        void onOpenTrack(long startTs, long endTs);
        void onOpenNavigation();
        void onOpenDebug();
        void onOpenVehicleSettings();
        void onRerender();
    }

    public static final class UiState {
        public boolean showUnsupported;
        /** 首页大卡右侧车图是否处于翻转迷你地图态 */
        public boolean bikeFlipped;
        /** 记录页图表模式：0=电量-里程, 1=能耗监控, 2=每日里程 */
        public int chartMode = 0;
        /** 能耗监控独立记住比较维度，默认按充电周期。 */
        public int energyMode = 1;
        /** 记录页图表时间窗：0=近7天, 1=近30天, 2=全部 */
        public int chartRange = 1;
        /** 记录页下方列表视角：0=骑行行程, 1=充电后, 2=同步明细 */
        public int historySubMode = 0;
        public int tripLimit = 20;
        public int chargeLimit = 20;
        /** 记录页明细范围：0=今日, 1=本周, 2=本月, 3=全部 */
        public int historyRange = 0;
        /** 记录页明细是否合并连续静止同步（默认开启） */
        public boolean historyCompact = true;
        /** 记录页明细当前展示上限（分页每次 +30） */
        public int historyPageLimit = 30;
    }

    private TabsRenderer() {}

    // ==================== Tab 0：概览（首页 · 优化 B + 方案 1 底栏位置条 + 车图翻转 + 1 排 4 列一体指标条） ====================

    public static void buildHome(Activity a, LinearLayout root, OdoStore.Snap snap,
                                 TtpData extra, UiState st, Host host) {
        float dp = a.getResources().getDisplayMetrics().density;
        OdoDb db = OdoDb.get(a);
        EnergyStats.Summary energy = summarizeRecentEnergy(db, snap.soc);
        long day = OdoDb.todayStart();
        double todayKm = snap.valid && snap.time >= day ? db.todayDelta() : -1;
        double weekKm = snap.valid && snap.time >= OdoDb.weekStart() ? db.weekDelta() : -1;
        double monthKm = snap.valid && snap.time >= OdoDb.monthStart() ? db.monthDelta() : -1;
        // 本次里程是骑行者最关心的数：放在总里程下方的醒目胶囊里；今日里程移到 4 列指标条首格
        boolean tripKnown = snap.valid && snap.trip != TtpParser.UNKNOWN;
        String todayVal = todayKm >= 0 ? fmt1(todayKm) : "--";

        RowBuilder rb = new RowBuilder(a, root);

        // 1. 核心车况大卡（全响应式 52:48 比例分配，零写死像素宽度，兼容 360dp~430dp 任意手机）
        LinearLayout card = rb.card();
        card.setBackgroundResource(R.drawable.card_hero_bg);
        card.setPadding(d(dp, 15), d(dp, 15), d(dp, 13), d(dp, 12));

        LinearLayout top = hbox(a);
        top.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout left = vbox(a);
        left.addView(label(a, "总里程", 11.5f, R.color.text2, false));

        LinearLayout odoRow = hbox(a);
        odoRow.setGravity(Gravity.BOTTOM);
        TextView tvOdo = label(a, snap.valid ? fmt1(snap.odo) : "--", 36, R.color.text, true);
        tvOdo.setIncludeFontPadding(false);
        tvOdo.setSingleLine(true);
        tvOdo.setMaxLines(1);
        tvOdo.setAutoSizeTextTypeUniformWithConfiguration(26, 36, 1, TypedValue.COMPLEX_UNIT_SP);
        odoRow.addView(tvOdo, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, d(dp, 40)));
        TextView tvUnit = label(a, "km", 12.5f, R.color.text3, true);
        LinearLayout.LayoutParams ulp = wrapLp();
        ulp.setMarginStart(d(dp, 3));
        ulp.bottomMargin = d(dp, 5);
        odoRow.addView(tvUnit, ulp);
        LinearLayout.LayoutParams orlp = wrapLp();
        orlp.topMargin = d(dp, 2);
        left.addView(odoRow, orlp);

        // 本次里程胶囊 + 低电量/寻车标签（强制同行不换行）
        boolean cached = SnapshotUi.cachedSoc(snap);
        boolean lowWarn = SnapshotUi.hasSoc(snap) && snap.soc < 20;
        LinearLayout pills = hbox(a);
        pills.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams plp = wrapLp();
        plp.topMargin = d(dp, 6);
        TextView pTrip = pillCompact(a, dp,
                tripKnown ? "↗ 本次 " + fmt1(snap.trip) + " km" : "本次 --",
                R.drawable.pill_bg, a.getColor(R.color.brand), 10.5f, 8);
        pills.addView(pTrip);
        if (lowWarn) {
            TextView pLow = pillCompact(a, dp, "低电量", R.drawable.pill_err, a.getColor(R.color.err), 10f, 6);
            LinearLayout.LayoutParams lp = wrapLp();
            lp.setMarginStart(d(dp, 4));
            pills.addView(pLow, lp);
        } else if ("寻车鸣笛中".equals(extra.get("whistleStatus"))) {
            TextView wh = pillCompact(a, dp, "寻车中", R.drawable.pill_bg, a.getColor(R.color.warn), 10f, 6);
            LinearLayout.LayoutParams lp = wrapLp();
            lp.setMarginStart(d(dp, 4));
            pills.addView(wh, lp);
        }
        left.addView(pills, plp);

        // 48dp 彩色电量小圆环 + 续航描述（点击直达电量曲线图）
        double socVal = SnapshotUi.hasSoc(snap) ? snap.soc : TtpParser.UNKNOWN;
        LinearLayout socRow = hbox(a);
        socRow.setGravity(Gravity.CENTER_VERTICAL);
        socRow.setOnClickListener(v -> {
            st.chartMode = 0;
            host.onSwitchTab(2);
        });
        LinearLayout.LayoutParams srlp = wrapLp();
        srlp.topMargin = d(dp, 11);

        SocRingView ring = new SocRingView(a);
        ring.setCompact(true);
        ring.setSoc(socVal, cached);
        socRow.addView(ring, new LinearLayout.LayoutParams(d(dp, 48), d(dp, 48)));

        LinearLayout socMeta = vbox(a);
        LinearLayout.LayoutParams smlp = wrapLp();
        smlp.setMarginStart(d(dp, 8));
        String socState = !SnapshotUi.hasSoc(snap) ? "暂无电量"
                : cached ? "上次电量"
                : snap.soc < 20 ? "低电量提醒"
                : snap.soc < 40 ? "电量适中" : "电量充足";
        TextView tvSocState = new TextView(a);
        tvSocState.setText(socState);
        tvSocState.setTextSize(12);
        tvSocState.setSingleLine(true);
        tvSocState.setTypeface(Typeface.DEFAULT_BOLD);
        tvSocState.setTextColor(SocRingView.colorFor(socVal, cached));
        socMeta.addView(tvSocState);
        String socSub = energy.estRangeKm > 0 ? "约 " + Math.round(energy.estRangeKm) + " km 续航 ›"
                : (cached && snap.socTime > 0 ? SnapshotUi.time(snap.socTime) + " ›" : "车机实测电量 ›");
        TextView tvSocSub = label(a, socSub, 11.5f, R.color.text2, false);
        tvSocSub.setSingleLine(true);
        socMeta.addView(tvSocSub);
        socRow.addView(socMeta, smlp);
        left.addView(socRow, srlp);

        top.addView(left, weightLp(0.52f));

        // 右侧响应式 48% 舞台：车图随屏幕等比撑满消除死白；点击原地翻迷你地图（无车位时展示方案 A 空态图），长按换图
        boolean hasPark = OdoStore.hasParkLoc(a);
        boolean hasLocPerm = LocationTracker.hasLocationPermission(a);
        FrameLayout rightStage = new FrameLayout(a);
        rightStage.setMinimumHeight(d(dp, 130));
        LinearLayout.LayoutParams rslp = new LinearLayout.LayoutParams(0, d(dp, 132), 0.48f);
        rslp.setMarginStart(d(dp, 4));

        if (!st.bikeFlipped) {
            ImageView bikeIv = new ImageView(a);
            bikeIv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            Bitmap customBike = BikeImageStore.loadBitmap(a);
            if (customBike != null) bikeIv.setImageBitmap(customBike);
            else bikeIv.setImageResource(R.drawable.ic_bike_g26);
            boolean poweredOff = "已关机".equals(extra.get("onOffStatus"));
            if (poweredOff) {
                ColorMatrix cm = new ColorMatrix();
                cm.setSaturation(0.55f);
                bikeIv.setColorFilter(new ColorMatrixColorFilter(cm));
                bikeIv.setAlpha(0.86f);
            }
            FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT, Gravity.CENTER);
            blp.setMargins(0, 0, 0, d(dp, 2));
            rightStage.addView(bikeIv, blp);

            // 右下角极轻「线性图标 + 地图」角标（有车位亮蓝、无车位柔和灰，始终可点翻转）
            LinearLayout mapHint = hbox(a);
            mapHint.setGravity(Gravity.CENTER_VERTICAL);
            mapHint.setBackground(roundRect(0xEBFFFFFF, d(dp, 10), d(dp, 0.7f), 0xFFE2E8F0));
            mapHint.setPadding(d(dp, 7), d(dp, 3), d(dp, 8), d(dp, 3));
            ImageView hintPin = new ImageView(a);
            hintPin.setImageResource(hasPark ? R.drawable.ic_pin_blue : R.drawable.ic_pin_slate);
            mapHint.addView(hintPin, new LinearLayout.LayoutParams(d(dp, 10.5f), d(dp, 10.5f)));
            TextView hintTxt = label(a, "地图", 9.5f, hasPark ? R.color.text2 : R.color.text3, true);
            LinearLayout.LayoutParams htlp = wrapLp();
            htlp.setMarginStart(d(dp, 3));
            mapHint.addView(hintTxt, htlp);
            FrameLayout.LayoutParams mhlp = new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM | Gravity.END);
            mhlp.setMargins(0, 0, d(dp, 2), d(dp, 2));
            rightStage.addView(mapHint, mhlp);

            rightStage.setOnClickListener(v -> {
                st.bikeFlipped = true;
                host.onRerender();
            });
            rightStage.setOnLongClickListener(v -> {
                host.onPickBikeImage();
                return true;
            });
        } else {
            double pLat = hasPark ? OdoStore.parkLat(a) : Double.NaN;
            double pLng = hasPark ? OdoStore.parkLng(a) : Double.NaN;
            MiniMapView miniMap = new MiniMapView(a, pLat, pLng);
            miniMap.setOnClickListener(v -> {
                st.bikeFlipped = false;
                host.onRerender();
            });
            rightStage.addView(miniMap, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

            // 右上角干净纯文字「车图」返回按钮
            TextView btnBackBike = label(a, "车图", 10, R.color.text, true);
            btnBackBike.setBackground(roundRect(0xF2FFFFFF, d(dp, 10), 0, 0));
            btnBackBike.setPadding(d(dp, 8), d(dp, 3), d(dp, 8), d(dp, 3));
            btnBackBike.setElevation(2 * dp);
            btnBackBike.setOnClickListener(v -> {
                st.bikeFlipped = false;
                host.onRerender();
            });
            FrameLayout.LayoutParams bblp = new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.TOP | Gravity.END);
            bblp.setMargins(0, d(dp, 6), d(dp, 6), 0);
            rightStage.addView(btnBackBike, bblp);

            if (hasPark) {
                // 底部左右双按钮：轨迹 / 导航 ↗
                LinearLayout miniActions = hbox(a);
                TextView bTrack = new TextView(a);
                bTrack.setText("轨迹");
                bTrack.setTextSize(10);
                bTrack.setTypeface(Typeface.DEFAULT_BOLD);
                bTrack.setTextColor(0xFF2563EB);
                bTrack.setGravity(Gravity.CENTER);
                bTrack.setBackground(roundRect(0xF2FFFFFF, d(dp, 10), 0, 0));
                bTrack.setPadding(0, d(dp, 4), 0, d(dp, 4));
                bTrack.setOnClickListener(v -> host.onOpenTrack(-1, -1));

                TextView bNav = new TextView(a);
                bNav.setText("导航 ↗");
                bNav.setTextSize(10);
                bNav.setTypeface(Typeface.DEFAULT_BOLD);
                bNav.setTextColor(0xFFFFFFFF);
                bNav.setGravity(Gravity.CENTER);
                bNav.setBackground(roundRect(0xFF2563EB, d(dp, 10), 0, 0));
                bNav.setPadding(0, d(dp, 4), 0, d(dp, 4));
                bNav.setOnClickListener(v -> host.onOpenNavigation());

                miniActions.addView(bTrack, gapLp(dp, 5));
                miniActions.addView(bNav, weightLp(1f));
                FrameLayout.LayoutParams malp = new FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                        Gravity.BOTTOM);
                malp.setMargins(d(dp, 6), 0, d(dp, 6), d(dp, 6));
                rightStage.addView(miniActions, malp);
            } else {
                // 方案 A：无车位空态等待地图（淡灰底图 + 居中诚实提示 + 底部一键连车同步/开启定位）
                LinearLayout emptyHint = vbox(a);
                emptyHint.setGravity(Gravity.CENTER_HORIZONTAL);
                emptyHint.setClickable(false);

                FrameLayout iconWrap = new FrameLayout(a);
                iconWrap.setBackground(roundRect(0xEBFFFFFF, d(dp, 13), 0, 0));
                iconWrap.setElevation(1.5f * dp);
                ImageView emptyPin = new ImageView(a);
                emptyPin.setImageResource(R.drawable.ic_pin_slate);
                iconWrap.addView(emptyPin, new FrameLayout.LayoutParams(d(dp, 13), d(dp, 13), Gravity.CENTER));
                emptyHint.addView(iconWrap, new LinearLayout.LayoutParams(d(dp, 26), d(dp, 26)));

                TextView tvEmptyTitle = label(a, "暂无停车位", 11, R.color.text, true);
                tvEmptyTitle.setSingleLine(true);
                LinearLayout.LayoutParams etlp = wrapLp();
                etlp.topMargin = d(dp, 4);
                emptyHint.addView(tvEmptyTitle, etlp);

                TextView tvEmptySub = label(a, hasLocPerm ? "连车后自动记录" : "开启定位后自动记录", 9.5f, R.color.text2, false);
                tvEmptySub.setSingleLine(true);
                LinearLayout.LayoutParams eslp = wrapLp();
                eslp.topMargin = d(dp, 1);
                emptyHint.addView(tvEmptySub, eslp);

                FrameLayout.LayoutParams ehlp = new FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                        Gravity.CENTER);
                ehlp.setMargins(d(dp, 6), 0, d(dp, 6), d(dp, 14));
                rightStage.addView(emptyHint, ehlp);

                TextView bAction = new TextView(a);
                bAction.setText(hasLocPerm ? "连车同步" : "开启定位");
                bAction.setTextSize(10);
                bAction.setTypeface(Typeface.DEFAULT_BOLD);
                bAction.setTextColor(0xFFFFFFFF);
                bAction.setGravity(Gravity.CENTER);
                bAction.setBackground(roundRect(0xFF2563EB, d(dp, 10), 0, 0));
                bAction.setPadding(0, d(dp, 4.5f), 0, d(dp, 4.5f));
                bAction.setOnClickListener(v -> {
                    if (hasLocPerm) host.onCaptureLocationNow();
                    else host.onRequestLocationPermission();
                });
                FrameLayout.LayoutParams balp = new FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                        Gravity.BOTTOM);
                balp.setMargins(d(dp, 8), 0, d(dp, 8), d(dp, 6));
                rightStage.addView(bAction, balp);
            }
        }

        top.addView(rightStage, rslp);
        card.addView(top);

        // 中区：精简 1 排 4 列一体圆角指标条（浅灰蓝承托 #EEF3F9，层次分明不再白底贴白底）
        LinearLayout strip = hbox(a);
        strip.setGravity(Gravity.CENTER_VERTICAL);
        strip.setBackground(roundRect(0xFFEEF3F9, d(dp, 12), 0, 0));
        strip.setPadding(0, d(dp, 10), 0, d(dp, 10));
        LinearLayout.LayoutParams stlp = matchWrapLp();
        stlp.topMargin = d(dp, 13);

        String spdVal = snap.valid && snap.speed != TtpParser.UNKNOWN
                ? String.format(Locale.US, "%.0f", snap.speed) : "--";
        String weekVal = weekKm >= 0 ? fmt1(weekKm) : "--";
        String monthVal = monthKm >= 0 ? fmt1(monthKm) : "--";

        strip.addView(stripCell(a, dp, "今日", todayVal, "km", null), weightLp(1f));
        strip.addView(vDiv(a), new LinearLayout.LayoutParams(Math.max(1, d(dp, 0.8f)), d(dp, 26)));
        strip.addView(stripCell(a, dp, "车速", spdVal, "km/h", null), weightLp(1f));
        strip.addView(vDiv(a), new LinearLayout.LayoutParams(Math.max(1, d(dp, 0.8f)), d(dp, 26)));
        strip.addView(stripCell(a, dp, "本周", weekVal, "km", v -> { st.chartMode = 2; host.onSwitchTab(2); }), weightLp(1f));
        strip.addView(vDiv(a), new LinearLayout.LayoutParams(Math.max(1, d(dp, 0.8f)), d(dp, 26)));
        strip.addView(stripCell(a, dp, "本月", monthVal, "km", v -> { st.chartMode = 2; host.onSwitchTab(2); }), weightLp(1f));
        card.addView(strip, stlp);

        // 底区：大卡底栏全宽单行位置条（线性蓝图标 + 地址与时间紧贴不留中间白洞；未连车绝不冒充手机位置）
        View locDiv = new View(a);
        locDiv.setBackgroundColor(0xFFE4ECF6);
        LinearLayout.LayoutParams ldlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, d(dp, 0.8f)));
        ldlp.topMargin = d(dp, 12);
        card.addView(locDiv, ldlp);

        LinearLayout locBar = hbox(a);
        locBar.setGravity(Gravity.CENTER_VERTICAL);
        locBar.setPadding(d(dp, 2), d(dp, 10), d(dp, 2), d(dp, 2));

        ImageView locPin = new ImageView(a);
        locPin.setImageResource(hasPark ? R.drawable.ic_pin_blue : R.drawable.ic_pin_slate);
        LinearLayout.LayoutParams pinLp = new LinearLayout.LayoutParams(d(dp, 13.5f), d(dp, 13.5f));
        pinLp.setMarginEnd(d(dp, 6));
        locBar.addView(locPin, pinLp);

        if (hasPark) {
            // 与小部件共用同一份展示名，避免同一坐标在 App 和小部件显示成两个地方
            String full = OdoStore.parkLabel(a);
            if (full.isEmpty()) full = LocationTracker.formatCoordShort(OdoStore.parkLat(a), OdoStore.parkLng(a));
            long pTs = OdoStore.parkTime(a);
            String tStr = pTs > 0 ? " · " + new SimpleDateFormat("HH:mm", Locale.US).format(new Date(pTs)) : "";

            SpannableStringBuilder ssb = new SpannableStringBuilder(full);
            ssb.setSpan(new StyleSpan(Typeface.BOLD), 0, full.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            ssb.setSpan(new ForegroundColorSpan(0xFF334155), 0, full.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            if (!tStr.isEmpty()) {
                int s0 = ssb.length();
                ssb.append(tStr);
                ssb.setSpan(new ForegroundColorSpan(0xFF94A3B8), s0, ssb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            TextView tvAddr = new TextView(a);
            tvAddr.setText(ssb);
            tvAddr.setTextSize(11.5f);
            tvAddr.setSingleLine(true);
            tvAddr.setEllipsize(TextUtils.TruncateAt.END);
            locBar.addView(tvAddr, weightLp(1f));

            TextView tvTrack = new TextView(a);
            tvTrack.setText("轨迹 ›");
            tvTrack.setTextSize(11);
            tvTrack.setTypeface(Typeface.DEFAULT_BOLD);
            tvTrack.setTextColor(0xFF2563EB);
            tvTrack.setSingleLine(true);
            LinearLayout.LayoutParams tklp = wrapLp();
            tklp.setMarginStart(d(dp, 8));
            locBar.addView(tvTrack, tklp);

            TextView tvNav = new TextView(a);
            tvNav.setText("导航 ↗");
            tvNav.setTextSize(10.5f);
            tvNav.setTypeface(Typeface.DEFAULT_BOLD);
            tvNav.setTextColor(0xFF2563EB);
            tvNav.setSingleLine(true);
            tvNav.setBackground(roundRect(0x1A2563EB, d(dp, 10), 0, 0));
            tvNav.setPadding(d(dp, 8), d(dp, 3), d(dp, 8), d(dp, 3));
            tvNav.setOnClickListener(v -> host.onOpenNavigation());
            LinearLayout.LayoutParams nvlp = wrapLp();
            nvlp.setMarginStart(d(dp, 6));
            locBar.addView(tvNav, nvlp);

            locBar.setOnClickListener(v -> host.onOpenTrack(-1, -1));
        } else if (hasLocPerm) {
            TextView tvTip = label(a, "靠近车辆连接后自动记录停车位", 11.5f, R.color.text2, false);
            tvTip.setSingleLine(true);
            tvTip.setEllipsize(TextUtils.TruncateAt.END);
            locBar.addView(tvTip, weightLp(1f));

            TextView btnCap = new TextView(a);
            btnCap.setText("连车同步 ›");
            btnCap.setTextSize(11);
            btnCap.setTypeface(Typeface.DEFAULT_BOLD);
            btnCap.setTextColor(0xFF2563EB);
            LinearLayout.LayoutParams clp = wrapLp();
            clp.setMarginStart(d(dp, 8));
            locBar.addView(btnCap, clp);
            locBar.setOnClickListener(v -> host.onCaptureLocationNow());
        } else {
            TextView tvTip = label(a, "开启停车位置记忆与骑行轨迹", 11.5f, R.color.text2, false);
            tvTip.setSingleLine(true);
            tvTip.setEllipsize(TextUtils.TruncateAt.END);
            locBar.addView(tvTip, weightLp(1f));

            TextView btnGrant = new TextView(a);
            btnGrant.setText("去开启 ›");
            btnGrant.setTextSize(11);
            btnGrant.setTypeface(Typeface.DEFAULT_BOLD);
            btnGrant.setTextColor(0xFF2563EB);
            LinearLayout.LayoutParams glp = wrapLp();
            glp.setMarginStart(d(dp, 8));
            locBar.addView(btnGrant, glp);
            locBar.setOnClickListener(v -> host.onRequestLocationPermission());
        }
        card.addView(locBar, matchWrapLp());

        // 2. 故障主动提醒条（有故障才出现）
        int faultCount = parseIntSafe(extra.get("faultCount"), -1);
        if (faultCount > 0) {
            LinearLayout alert = hbox(a);
            alert.setGravity(Gravity.CENTER_VERTICAL);
            alert.setBackgroundResource(R.drawable.pill_err);
            alert.setPadding(d(dp, 16), d(dp, 12), d(dp, 16), d(dp, 12));
            alert.setOnClickListener(v -> host.onSwitchTab(1));
            alert.addView(label(a, "检测到 " + faultCount + " 项车辆故障，点击查看 ›", 12, R.color.err, true));
            LinearLayout.LayoutParams alp = matchWrapLp();
            alp.topMargin = d(dp, 10);
            root.addView(alert, alp);
        }

        // 3. 快捷控车（2 主：开机/关机 + 4 副：寻车/开座垫/解锁/锁车）
        rb.section("快捷控车");
        LinearLayout ctrlCard = rb.card();
        ctrlCard.setPadding(d(dp, 14), d(dp, 14), d(dp, 14), d(dp, 14));

        LinearLayout mainBtns = hbox(a);
        mainBtns.addView(primaryBtn(a, dp, "开机", R.drawable.ic_power_white, true,
                v -> host.onSendCmd(Protocol.CMD_POWER_ON, "开机")), gapLp(dp, 8));
        mainBtns.addView(primaryBtn(a, dp, "关机", R.drawable.ic_power_dark, false,
                v -> host.onSendCmd(Protocol.CMD_POWER_OFF, "关机")), weightLp(1f));
        ctrlCard.addView(mainBtns);

        LinearLayout subBtns = hbox(a);
        LinearLayout.LayoutParams slp = matchWrapLp();
        slp.topMargin = d(dp, 10);
        subBtns.addView(subBtn(a, dp, "寻车", R.drawable.ic_find_dark,
                v -> host.onSendCmd(Protocol.CMD_FIND, "寻车")), gapLp(dp, 6));
        subBtns.addView(subBtn(a, dp, "开座垫", R.drawable.ic_seat_dark,
                v -> host.onSendCmd(Protocol.CMD_CUSHION, "开座垫")), gapLp(dp, 6));
        subBtns.addView(subBtn(a, dp, "解锁", R.drawable.ic_unlock_dark,
                v -> host.onSendCmd(Protocol.CMD_UNLOCK, "解锁")), gapLp(dp, 6));
        subBtns.addView(subBtn(a, dp, "锁车", R.drawable.ic_lock_dark,
                v -> host.onSendCmd(Protocol.CMD_LOCK, "锁车")), weightLp(1f));
        ctrlCard.addView(subBtns, slp);

        // 4. 当前配置速览卡（点击平滑切换「车辆」Tab）
        rb.section("当前配置速览");
        LinearLayout ovCard = rb.card();
        ovCard.setPadding(d(dp, 14), d(dp, 14), d(dp, 14), d(dp, 12));
        ovCard.setOnClickListener(v -> host.onSwitchTab(1));

        LinearLayout chipRow1 = hbox(a);
        addChip(a, dp, chipRow1, "蓝牙解锁", extra.has("bleKeyDistance") ? extra.get("bleKeyDistance") : extra.switchText("bleKey"));
        addChip(a, dp, chipRow1, "自动大灯", extra.switchText("autoHeadlight"));
        addChip(a, dp, chipRow1, "上次 TCS", SyncManager.tcsReading(a, extra));
        ovCard.addView(chipRow1);

        LinearLayout chipRow2 = hbox(a);
        LinearLayout.LayoutParams c2lp = matchWrapLp();
        c2lp.topMargin = d(dp, 8);
        addChip(a, dp, chipRow2, "边撑开关", extra.switchText("sideBraceSwitch"));
        addChip(a, dp, chipRow2, "能量回收", extra.switchText("energyRecovery"));
        addChip(a, dp, chipRow2, "离车落锁", extra.switchText("leaveAutoLock"));
        ovCard.addView(chipRow2, c2lp);

        View div2 = new View(a);
        div2.setBackgroundColor(a.getColor(R.color.line));
        LinearLayout.LayoutParams d2lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, d(dp, 0.5f)));
        d2lp.topMargin = d(dp, 12);
        d2lp.bottomMargin = d(dp, 10);
        ovCard.addView(div2, d2lp);

        LinearLayout foot = hbox(a);
        foot.setGravity(Gravity.CENTER_VERTICAL);
        int fieldCount = extra.all().size();
        foot.addView(label(a, fieldCount > 4 ? "已解析 " + fieldCount + " 项真车状态与配置" : "同步一次即可读取全车配置",
                12, R.color.text2, false), weightLp(1f));
        foot.addView(label(a, "查看全部 ›", 12, R.color.brand, true));
        ovCard.addView(foot);
    }

    // ==================== Tab 1：车辆（全车有效字段收拢，默认 0 个 --） ====================

    public static void buildVehicle(Activity a, LinearLayout root, OdoStore.Snap snap,
                                    TtpData data, UiState st, Host host) {
        float dp = a.getResources().getDisplayMetrics().density;
        RowBuilder rb = new RowBuilder(a, root);
        int cOk = a.getColor(R.color.ok);
        int cErr = a.getColor(R.color.err);
        int cMute = a.getColor(R.color.text3);

        rb.card();
        rb.row("车辆设置", "TCS · 安防 · 骑行等 10 项  ›", a.getColor(R.color.settings_action), v -> host.onOpenVehicleSettings());

        // 1. 条件自动浮现：电池电气与故障诊断（本车上报电压/温度/故障码时自动出现）
        int faultN = parseIntSafe(data.get("faultCount"), -1);
        boolean hasDiag = data.has("voltage") || data.has("current") || data.has("batteryTemperature")
                || data.has("charging") || faultN >= 0;
        if (hasDiag) {
            rb.section("电池电气与诊断");
            rb.card();
            if (data.has("voltage")) rb.row("总电压", data.get("voltage") + " V");
            if (data.has("current")) rb.row("总电流", data.get("current") + " A");
            if (data.has("batteryTemperature")) rb.row("电池温度", data.get("batteryTemperature") + " ℃");
            if (data.has("batteryHealth")) rb.row("电池健康度", data.get("batteryHealth") + "%");
            if (data.has("charging")) rb.row("充电状态", data.get("charging"));
            if (faultN == 0) rb.row("故障诊断", "无故障码", cOk);
            else if (faultN > 0) {
                StringBuilder fc = new StringBuilder();
                for (int i = 0; i < 16; i++) {
                    if (data.has("faultCode" + i)) {
                        if (fc.length() > 0) fc.append(" / ");
                        fc.append(data.get("faultCode" + i));
                    }
                }
                rb.row("故障码 (" + faultN + ")", fc.length() > 0 ? fc.toString() : "存在故障", cErr);
            }
        }

        // 2. 实时状态
        rb.section("实时状态");
        rb.card();
        if (data.has("onOffStatus")) {
            String onOff = data.get("onOffStatus");
            rb.row("电源状态", onOff, "已开机".equals(onOff) ? cOk : cMute);
        }
        if (data.has("parking")) rb.row("驻车状态", data.get("parking"));
        if (data.has("whistleStatus")) rb.row("寻车状态", data.get("whistleStatus"));
        if (data.has("realKey")) rb.row("机械钥匙", data.get("realKey"));
        if (data.has("syncTimeResult")) rb.row("时间同步", data.get("syncTimeResult"));
        String socVal = SnapshotUi.hasSoc(snap)
                ? (SnapshotUi.cachedSoc(snap) ? SnapshotUi.soc(snap) + "（上次 " + SnapshotUi.time(snap.socTime) + "）" : SnapshotUi.soc(snap))
                : "--";
        rb.row("主电池电量", socVal, SocRingView.colorFor(snap.soc, SnapshotUi.cachedSoc(snap)));
        if (data.has("socSB")) rb.row("副电池电量", data.get("socSB") + "%");

        // 3. 钥匙与安防（有值才显）
        boolean hasSec = data.has("bleKey") || data.has("offMode") || data.has("autoPowerDown")
                || data.has("leaveAutoLock") || data.has("sideBraceSwitch") || data.has("alarmSound");
        if (hasSec) {
            rb.section("钥匙与安防");
            rb.card();
            if (data.has("bleKey")) {
                String ble = data.switchText("bleKey");
                if (data.has("bleKeyDistance")) ble += " · " + data.get("bleKeyDistance");
                rb.row("蓝牙靠近解锁", ble, "1".equals(data.get("bleKey")) ? cOk : cMute);
            }
            if (data.has("offMode")) rb.row("关机模式", data.get("offMode"));
            if (data.has("autoPowerDown")) {
                String ap = data.switchText("autoPowerDown");
                if (data.has("autoPowerDownTime")) ap += " · 延时 " + data.get("autoPowerDownTime");
                rb.row("自动下电", ap, "1".equals(data.get("autoPowerDown")) ? cOk : cMute);
            }
            if (data.has("leaveAutoLock")) {
                String ll = data.switchText("leaveAutoLock");
                if (data.has("leaveAutoLockTime")) ll += " · 延时 " + data.get("leaveAutoLockTime");
                rb.row("离车自动落锁", ll, "1".equals(data.get("leaveAutoLock")) ? cOk : cMute);
            }
            if (data.has("sideBraceSwitch")) {
                rb.row("边撑感应开关", data.switchText("sideBraceSwitch"),
                        "1".equals(data.get("sideBraceSwitch")) ? cOk : cMute);
            }
            if (data.has("sideBrace")) rb.row("边撑状态", data.get("sideBrace"));
            if (data.has("passwordUnlock")) rb.row("密码解锁", data.get("passwordUnlock"));
            if (data.has("alarmSound")) {
                String al = data.switchText("alarmSound");
                if (data.has("alarmSensitivity")) al += " · 灵敏度 " + data.get("alarmSensitivity");
                if (data.has("alarmVolume")) al += " · 音量 " + data.get("alarmVolume");
                rb.row("后装报警音", al);
            }
            if (data.has("iotRemoveAlarm")) {
                rb.row("防拆报警", data.switchText("iotRemoveAlarm"),
                        "1".equals(data.get("iotRemoveAlarm")) ? cOk : cMute);
            }
        }

        // 4. 驾驶与灯光（有值才显）
        boolean hasDrive = data.has("autoHeadlight") || data.has("energyRecovery") || data.has("tcs")
                || data.has("steepSlope") || data.has("reversingSwitch") || data.has("longEndurance");
        if (hasDrive) {
            rb.section("驾驶与灯光");
            rb.card();
            if (data.has("autoHeadlight")) {
                rb.row("自动大灯", data.switchText("autoHeadlight"),
                        "1".equals(data.get("autoHeadlight")) ? cOk : cMute);
            }
            if (data.has("headlight")) rb.row("大灯状态", data.switchText("headlight"));
            if (data.has("energyRecovery")) {
                String er = data.switchText("energyRecovery");
                String lv = data.optionText("energyLevel", "弱", "中", "强");
                if (!"--".equals(lv)) er += "（强度：" + lv + "）";
                rb.row("滑行能量回收", er, "1".equals(data.get("energyRecovery")) ? cOk : cMute);
            }
            rb.row("TCS 上次读数", SyncManager.tcsReading(a, data));
            if (data.has("steepSlope") || data.has("rampSlope")) {
                rb.row("陡坡缓降 / 坡道驻停",
                        data.switchText("steepSlope") + " / " + data.switchText("rampSlope"), cMute);
            }
            if (data.has("reversingSwitch")) {
                rb.row("倒车功能开关", data.switchText("reversingSwitch"),
                        "1".equals(data.get("reversingSwitch")) ? cOk : cMute);
            }
            if (data.has("helpCarSwitch")) {
                rb.row("推行辅助开关", data.switchText("helpCarSwitch"),
                        "1".equals(data.get("helpCarSwitch")) ? cOk : cMute);
            }
            if (data.has("longEndurance")) {
                rb.row("长续航状态码", data.get("longEndurance"));
            }
            if (data.has("liftSpeedLimit") || data.has("removeOverSpeedPrompt")) {
                rb.row("抬速解限速 / 超速提示移除",
                        data.switchText("liftSpeedLimit") + " / " + data.switchText("removeOverSpeedPrompt"), cMute);
            }
        }

        // 5. 硬件与版本（合并标准设备信息服务 + 2A 帧版本）
        rb.section("硬件与版本");
        rb.card();
        String model = DeviceInfo.get(a, DeviceInfoCodec.MODEL);
        if (!model.isEmpty()) rb.row("车辆型号", model);
        String fw = DeviceInfo.get(a, DeviceInfoCodec.FIRMWARE);
        String hw = DeviceInfo.get(a, DeviceInfoCodec.HARDWARE);
        if (!fw.isEmpty() || !hw.isEmpty()) {
            rb.row("固件 / 硬件版本", joinSlash(fw, hw));
        }
        String proto = data.get("protocolVersion", "");
        String sw = data.has("swPrimary") ? data.get("swPrimary") + "." + data.get("swSecondary", "0") : "";
        if (!proto.isEmpty() || !sw.isEmpty()) {
            rb.row("协议 / 车机软件", joinSlash(proto, sw));
        }
        String sup = data.get("supplierCode", "");
        String ota = data.get("otaCode", "");
        if (!sup.isEmpty() || !ota.isEmpty()) {
            rb.row("供应商码 / OTA 码", joinSlash(sup, ota));
        }
        String mfr = DeviceInfo.get(a, DeviceInfoCodec.MANUFACTURER);
        if (!mfr.isEmpty()) rb.row("模组厂商", mfr);
        boolean hasInfo = DeviceInfo.hasData(a);
        SimpleDateFormat fmt = new SimpleDateFormat("MM-dd HH:mm", Locale.US);
        rb.row(hasInfo ? "重新读取硬件信息" : "在车旁读取硬件信息",
                hasInfo && DeviceInfo.time(a) > 0 ? "上次 " + fmt.format(new Date(DeviceInfo.time(a))) + " ›" : "›",
                a.getColor(R.color.brand), v -> host.onRefreshInfo());

        // 6. 低调折叠的未上报兼容字段
        TextView toggle = label(a, st.showUnsupported ? "收起本车未上报字段 ▲" : "查看本车未上报的兼容字段 ▼",
                12, R.color.text2, true);
        toggle.setGravity(Gravity.CENTER);
        toggle.setBackgroundResource(R.drawable.card_bg);
        toggle.setPadding(d(dp, 14), d(dp, 12), d(dp, 14), d(dp, 12));
        toggle.setOnClickListener(v -> {
            st.showUnsupported = !st.showUnsupported;
            host.onRerender();
        });
        LinearLayout.LayoutParams tglp = matchWrapLp();
        tglp.topMargin = d(dp, 16);
        root.addView(toggle, tglp);

        if (st.showUnsupported) {
            LinearLayout unCard = rb.card();
            ((LinearLayout.LayoutParams) unCard.getLayoutParams()).topMargin = d(dp, 8);
            rb.row("总电压 / 总电流 / 电池温度", data.get("voltage") + " / " + data.get("current"));
            rb.row("车机原生剩余续航", snap.valid && snap.range != TtpParser.UNKNOWN ? fmt1(snap.range) + " km" : "--");
            rb.row("充电状态 / 功率 / 剩余时间", data.get("charging") + " / " + data.get("chargingPower"));
            rb.row("大灯 / 远光 / 氛围灯 / 灯带", data.switchText("headlight") + " / " + data.switchText("ambient"));
            rb.row("故障码 / 系统自检", faultN < 0 ? "未上报" : String.valueOf(faultN));
            rb.row("GPS / 蜂窝 / WiFi / 座垫加热", data.get("gpsStatus") + " / " + data.get("wifiStatus"));
        }
    }

    // ==================== Tab 2：记录（双核心图 + 能耗复盘 + 明细） ====================

    public static void buildHistory(Activity a, LinearLayout root, OdoStore.Snap snap,
                                    UiState st, Host host) {
        float dp = a.getResources().getDisplayMetrics().density;
        OdoDb db = OdoDb.get(a);
        RowBuilder rb = new RowBuilder(a, root);
        SimpleDateFormat fmt = new SimpleDateFormat("MM-dd HH:mm", Locale.US);

        // 1. 四格统计
        long time = snap.valid ? snap.time : 0L;
        LinearLayout r1 = hbox(a);
        r1.addView(statBox(a, dp, "今日里程", time >= OdoDb.todayStart() ? fmt1(db.todayDelta()) : "--", "km"), gapLp(dp, 8));
        r1.addView(statBox(a, dp, "本周里程", time >= OdoDb.weekStart() ? fmt1(db.weekDelta()) : "--", "km"), weightLp(1f));
        root.addView(r1);

        LinearLayout r2 = hbox(a);
        LinearLayout.LayoutParams r2lp = matchWrapLp();
        r2lp.topMargin = d(dp, 8);
        r2.addView(statBox(a, dp, "本月里程", time >= OdoDb.monthStart() ? fmt1(db.monthDelta()) : "--", "km"), gapLp(dp, 8));
        r2.addView(statBox(a, dp, "累计里程", snap.valid ? fmt1(snap.odo) : "--", "km"), weightLp(1f));
        root.addView(r2, r2lp);

        // 2. 核心图表卡（电量-里程 / 能耗监控 / 每日里程 + 时间窗切换）
        long now = System.currentTimeMillis();
        long chartSince = st.chartRange == 0 ? now - 7L * 86400_000L
                : st.chartRange == 1 ? now - 30L * 86400_000L : 0L;
        int trendDays = st.chartRange == 0 ? 7 : st.chartRange == 1 ? 30 : 0;
        String title = st.chartMode == 0 ? "电量与里程"
                : st.chartMode == 1 ? "能耗监控"
                : "每日里程";
        rb.section(title);
        LinearLayout chartCard = rb.card();
        chartCard.setPadding(d(dp, 12), d(dp, 12), d(dp, 12), d(dp, 12));

        // 3 模式分段切换
        LinearLayout segBar = hbox(a);
        segBar.setBackgroundResource(R.drawable.fill_bg);
        segBar.setPadding(d(dp, 3), d(dp, 3), d(dp, 3), d(dp, 3));
        String[] modes = {"电量-里程", "能耗监控", "每日里程"};
        for (int i = 0; i < modes.length; i++) {
            final int idx = i;
            TextView btn = label(a, modes[i], 12, st.chartMode == i ? R.color.text : R.color.text2, st.chartMode == i);
            btn.setGravity(Gravity.CENTER);
            btn.setPadding(0, d(dp, 7), 0, d(dp, 7));
            btn.setBackgroundResource(st.chartMode == i ? R.drawable.seg_on : R.drawable.seg_off);
            btn.setOnClickListener(v -> { st.chartMode = idx; host.onRerender(); });
            segBar.addView(btn, weightLp(1f));
        }
        chartCard.addView(segBar);

        // 图表时间窗切换（近7天 / 近30天 / 全部）
        LinearLayout rangeRow = hbox(a);
        rangeRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rrlp = topLp(dp, 8);
        rangeRow.addView(label(a, "统计范围", 11, R.color.text3, false), weightLp(1f));
        String[] rangeLabels = {"近7天", "近30天", "全部"};
        for (int i = 0; i < rangeLabels.length; i++) {
            final int idx = i;
            boolean on = st.chartRange == i;
            TextView chip = label(a, rangeLabels[i], 11, on ? R.color.brand : R.color.text2, on);
            chip.setBackgroundResource(on ? R.drawable.pill_bg : R.drawable.fill_bg);
            chip.setPadding(d(dp, 10), d(dp, 4), d(dp, 10), d(dp, 4));
            chip.setOnClickListener(v -> { st.chartRange = idx; host.onRerender(); });
            LinearLayout.LayoutParams clp = wrapLp();
            if (i > 0) clp.setMarginStart(d(dp, 6));
            rangeRow.addView(chip, clp);
        }
        chartCard.addView(rangeRow, rrlp);

        if (st.chartMode == 1) {
            buildEnergyMonitor(a, dp, chartCard, root, rb, db, st, host, chartSince);
            return;
        }

        List<EnergyStats.Sample> samples = db.samplesWithSocSince(chartSince);
        EnergyStats.Summary summary = EnergyStats.summarize(samples, snap.soc);
        boolean extended = !summary.hasEstimate() && st.chartRange == 0;
        if (extended) {
            // 近 7 天未满有效放电段时，复盘卡自动参考更长窗口避免估算续航变空
            summary = summarizeRecentEnergy(db, snap.soc);
        }

        if (st.chartMode == 0) {
            List<EnergyStats.CurvePoint> curve = EnergyStats.socOdoSeries(samples, 90);
            TextView info = infoStrip(a, dp);
            if (!curve.isEmpty()) {
                EnergyStats.CurvePoint last = curve.get(curve.size() - 1);
                info.setText(formatPoint(fmt, last));
            } else {
                info.setText("当前范围暂无带电量的同步记录");
            }
            chartCard.addView(info, topLp(dp, 8));
            ChartViews.SocOdoChartView view = new ChartViews.SocOdoChartView(a, curve,
                    p -> info.setText(formatPoint(fmt, p)));
            chartCard.addView(view, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, d(dp, 178)));
            TextView legend = label(a, "橙线：放电斜率   绿虚线：充电跳升   红虚线：20% 低电线",
                    11, R.color.text3, false);
            chartCard.addView(legend, topLp(dp, 4));
        } else {
            ChartViews.DailyOdoChartView view = new ChartViews.DailyOdoChartView(a, db.dailyTrend(trendDays));
            LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, d(dp, 165));
            vlp.topMargin = d(dp, 8);
            chartCard.addView(view, vlp);
        }

        // 3. 实测能耗复盘卡（取代永远 -- 的骑行统计）
        rb.section("实测能耗复盘");
        LinearLayout eCard = rb.card();
        eCard.setPadding(d(dp, 14), d(dp, 14), d(dp, 14), d(dp, 12));
        LinearLayout eTri = hbox(a);
        String per10Txt = summary.hasEstimate() ? fmt1(summary.avgPer10) + " km" : "--";
        String estTxt = summary.estRangeKm >= 0 ? "约 " + Math.round(summary.estRangeKm) + " km" : "--";
        double maxSpd = db.todayMaxSpeed();
        String spdTxt = maxSpd > 0 ? String.format(Locale.US, "%.0f km/h", maxSpd) : "--";
        eTri.addView(metricBox(a, dp, "每 10% 电", per10Txt, null), triLp(dp, true));
        eTri.addView(metricBox(a, dp, "估算续航 ›", estTxt, null), triLp(dp, true));
        eTri.addView(metricBox(a, dp, "今日最高", spdTxt, null), triLp(dp, false));
        eCard.addView(eTri);
        String note = summary.hasEstimate()
                ? String.format(Locale.US, "有效放电 %.1f km / 耗电 %.0f%%（折合满电约 %.0f km）",
                summary.totalDisKm, summary.totalDisSoc, summary.avgPer10 * 10.0)
                : "待积累有效放电记录（≥5% 电且 ≥1 km）后自动推算";
        if (extended && summary.hasEstimate()) note = "参考更早记录 · " + note;
        eCard.addView(label(a, note, 11, R.color.text2, false), topLp(dp, 10));
        final EnergyStats.Summary displayed = summary;
        eCard.setOnClickListener(v -> showRangeFormula(a, displayed, snap, extended ? "近 30 天或全部记录" : rangeLabels[st.chartRange]));

        // 行程与充电后的平均各自按完整区间统计，不按上方图表的日期截断。
        long since = st.historyRange == 0 ? OdoDb.todayStart()
                : st.historyRange == 1 ? OdoDb.weekStart()
                : st.historyRange == 2 ? OdoDb.monthStart() : 0L;

        LinearLayout subHeader = hbox(a);
        subHeader.setGravity(Gravity.CENTER_VERTICAL);
        subHeader.setPadding(d(dp, 6), d(dp, 16), d(dp, 4), d(dp, 8));
        String[] headings = {"近 60 天骑行", "历次充电", "同步明细"};
        TextView tvSubTitle = label(a, headings[st.historySubMode], 12.5f, R.color.text2, true);
        tvSubTitle.setSingleLine(true);
        subHeader.addView(tvSubTitle, weightLp(1f));

        LinearLayout modePill = hbox(a);
        modePill.setBackground(roundRect(0xFFE5E7EB, d(dp, 9), 0, 0));
        modePill.setPadding(d(dp, 2), d(dp, 2), d(dp, 2), d(dp, 2));
        String[] tabs = {"行程", "充电后", "明细"};
        for (int i = 0; i < tabs.length; i++) {
            final int pos = i;
            TextView button = subModeBtn(a, dp, tabs[i], st.historySubMode == i);
            button.setSelected(st.historySubMode == i);
            button.setOnClickListener(v -> {
                if (st.historySubMode == pos) return;
                st.historySubMode = pos;
                host.onRerender();
            });
            modePill.addView(button);
        }
        subHeader.addView(modePill);
        root.addView(subHeader, matchWrapLp());

        if (st.historySubMode == 0) {
            buildTripsSection(a, dp, root, db, st, host, loadTrips(db, now - 60L * 86400_000L));
        } else if (st.historySubMode == 1) {
            buildChargeSection(a, dp, root, st, host, ChargeCycle.analyze(db.chargeSamples()));
        } else {
            LinearLayout histCard = rb.card();
            rb.segRow("时间范围", new String[]{"今日", "本周", "本月", "全部"}, st.historyRange, i -> {
                st.historyRange = i;
                st.historyPageLimit = 30;
                host.onRerender();
            });
            OdoDb.HistoryPage page = db.queryHistory(since, st.historyCompact, st.historyPageLimit);

            // 明细模式切换与真实总数提示条
            LinearLayout metaBar = hbox(a);
            metaBar.setGravity(Gravity.CENTER_VERTICAL);
            metaBar.setPadding(d(dp, 16), 0, d(dp, 16), d(dp, 12));
            String countText;
            if (page.totalRaw == 0) {
                countText = "当前范围暂无同步记录";
            } else if (st.historyCompact && page.totalEntries < page.totalRaw) {
                countText = "共 " + page.totalRaw + " 次同步 · 折叠后 " + page.totalEntries + " 条";
            } else {
                countText = "共 " + page.totalRaw + " 条同步记录";
            }
            metaBar.addView(label(a, countText, 11, R.color.text3, false), weightLp(1f));

            TextView btnCompact = label(a, "精简", 11, st.historyCompact ? R.color.brand : R.color.text2, st.historyCompact);
            btnCompact.setBackgroundResource(st.historyCompact ? R.drawable.pill_bg : R.drawable.fill_bg);
            btnCompact.setPadding(d(dp, 9), d(dp, 4), d(dp, 9), d(dp, 4));
            btnCompact.setOnClickListener(v -> {
                if (!st.historyCompact) {
                    st.historyCompact = true;
                    st.historyPageLimit = 30;
                    host.onRerender();
                }
            });
            metaBar.addView(btnCompact);

            TextView btnAll = label(a, "全部流水", 11, !st.historyCompact ? R.color.brand : R.color.text2, !st.historyCompact);
            btnAll.setBackgroundResource(!st.historyCompact ? R.drawable.pill_bg : R.drawable.fill_bg);
            btnAll.setPadding(d(dp, 9), d(dp, 4), d(dp, 9), d(dp, 4));
            btnAll.setOnClickListener(v -> {
                if (st.historyCompact) {
                    st.historyCompact = false;
                    st.historyPageLimit = 30;
                    host.onRerender();
                }
            });
            LinearLayout.LayoutParams allLp = wrapLp();
            allLp.setMarginStart(d(dp, 6));
            metaBar.addView(btnAll, allLp);
            histCard.addView(metaBar);

            if (page.entries.isEmpty()) {
                rb.row("暂无记录", "点右上角同步一次", a.getColor(R.color.text3));
            } else {
                SimpleDateFormat hmFmt = new SimpleDateFormat("HH:mm", Locale.US);
                SimpleDateFormat dayKeyFmt = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
                String todayKey = dayKeyFmt.format(new Date(OdoDb.todayStart()));
                String yestKey = dayKeyFmt.format(new Date(OdoDb.todayStart() - 86400_000L));
                String curYear = todayKey.substring(0, 4);
                boolean groupByDay = st.historyRange > 0;
                String lastDay = null;
                boolean needDivider = false;

                for (EnergyStats.HistoryEntry e : page.entries) {
                    if (groupByDay && !e.dayKey.equals(lastDay)) {
                        lastDay = e.dayKey;
                        Double dKm = page.dayDeltas.get(e.dayKey);
                        addDayHeader(a, dp, histCard, formatDayTitle(e.dayKey, todayKey, yestKey, curYear),
                                dKm == null ? 0.0 : dKm);
                        needDivider = false;
                    }
                    if (needDivider) addThinDivider(a, dp, histCard);
                    addHistoryEntryRow(a, dp, histCard, hmFmt, e);
                    needDivider = true;
                }

                // 底部分页加载或完整提示
                if (page.hasMore) {
                    addThinDivider(a, dp, histCard);
                    int remain = page.totalEntries - page.entries.size();
                    TextView more = label(a, "加载更多（已显 " + page.entries.size() + " / " + page.totalEntries
                            + " 条，余 " + remain + " 条）", 12, R.color.brand, true);
                    more.setGravity(Gravity.CENTER);
                    more.setPadding(d(dp, 16), d(dp, 13), d(dp, 16), d(dp, 13));
                    more.setOnClickListener(v -> {
                        st.historyPageLimit += 30;
                        host.onRerender();
                    });
                    histCard.addView(more, matchWrapLp());
                } else if (page.totalEntries > 10) {
                    addThinDivider(a, dp, histCard);
                    TextView end = label(a, "已展示当前范围全部 " + page.totalEntries + " 条", 11, R.color.text3, false);
                    end.setGravity(Gravity.CENTER);
                    end.setPadding(d(dp, 16), d(dp, 10), d(dp, 16), d(dp, 12));
                    histCard.addView(end, matchWrapLp());
                }
            }
        }
    }

    // ==================== Tab 3：我的（车辆档案 + 自定义车名 + 小部件选择 + 设置） ====================

    public static void buildMine(Activity a, LinearLayout root, TtpData data, Host host, boolean notifyOn) {
        RowBuilder rb = new RowBuilder(a, root);
        int cBrand = a.getColor(R.color.brand);
        int cMute = a.getColor(R.color.text3);

        rb.section("已绑定车辆");
        rb.card();
        rb.row("车辆名称（点击改名）", OdoStore.name(a) + " ›", cBrand, v -> host.onEditName());
        rb.row("车辆图片（小部件展示）",
                (BikeImageStore.hasCustom(a) ? "自定义图片" : "默认 G26II-M") + " ›",
                cBrand, v -> host.onPickBikeImage());
        rb.row("蓝牙地址", OdoStore.mac(a).isEmpty() ? "未绑定" : OdoStore.mac(a), cMute);
        String model = DeviceInfo.get(a, DeviceInfoCodec.MODEL);
        if (!model.isEmpty()) rb.row("车辆型号", model);
        String fw = DeviceInfo.get(a, DeviceInfoCodec.FIRMWARE);
        if (!fw.isEmpty()) rb.row("固件版本", fw);
        if (data.has("protocolVersion") || data.has("swPrimary")) {
            String sw = data.has("swPrimary") ? data.get("swPrimary") + "." + data.get("swSecondary", "0") : "--";
            rb.row("协议 / 软件版本", data.get("protocolVersion", "--") + " / " + sw);
        }

        rb.section("桌面与数据");
        rb.card();
        rb.row("桌面小部件", "样式 · 配色 · 4 键自定义 ›", cBrand, v -> host.onPickWidget());
        int count = OdoDb.get(a).count();
        long last = OdoStore.read(a).time;
        rb.row("历史记录", count + " 条" + (last > 0 ? " · 最近 " + SnapshotUi.time(last) : ""));
        rb.row("导出 CSV", "›", cBrand, v -> host.onExportCsv());
        rb.row("清空历史", "›", a.getColor(R.color.err), v -> host.onClearHistory());

        rb.section("智能同步");
        rb.card();
        String modeDesc = SyncService.currentModeDesc(a);
        boolean activeFast = modeDesc.startsWith("开机高频") || modeDesc.startsWith("驻车守候");
        rb.row("当前调度模式", modeDesc, activeFast ? a.getColor(R.color.ok) : cMute);
        rb.switchRow("自动同步（含靠近连车/离车秒停）", OdoStore.autoSync(a), v -> host.onToggleAutoSync());
        int hf = OdoStore.highFreqSec(a);
        String hfLabel = hf < 60 ? (hf + " 秒") : (hf / 60) + " 分钟";
        rb.row("骑行高频间隔（开机在线）", hfLabel + " ›", cBrand, v -> host.onPickHighFreq());
        rb.row("关机常规间隔", OdoStore.intervalMin(a) + " 分钟 ›", cBrand, v -> host.onPickInterval());
        boolean batOk = SyncService.isBatteryOptimizationIgnored(a);
        rb.row("息屏电池白名单", batOk ? "已允许（无限制）" : "待开启（防息屏停摆）›",
                batOk ? a.getColor(R.color.ok) : cBrand, v -> host.onRequestBatteryIgnore());
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            boolean alarmOk = SyncService.canScheduleExactAlarms(a);
            rb.row("息屏精确闹钟", alarmOk ? "已允许" : "待开启（防延迟）›",
                    alarmOk ? a.getColor(R.color.ok) : cBrand, v -> host.onRequestExactAlarm());
        }
        rb.switchRow("离车失败自动降频", OdoStore.backoff(a), v -> host.onToggleBackoff());
        rb.switchRow("通知栏显示里程和电量", notifyOn, v -> host.onToggleNotify());
        int locMode = OdoStore.locMode(a);
        rb.row("停车位置与骑行轨迹", OdoStore.locModeLabel(locMode) + " ›",
                locMode == OdoStore.LOC_MODE_OFF ? cMute : cBrand, v -> host.onToggleLocTrack());
        boolean locFg = LocationTracker.hasLocationPermission(a);
        boolean locBg = LocationTracker.hasBackgroundLocation(a);
        String locPermDesc = locBg ? "已允许（含息屏后台）"
                : locFg ? "仅前台（点此升级始终允许）›" : "待开启 ›";
        rb.row("手机位置权限", locPermDesc, locBg ? a.getColor(R.color.ok) : cBrand,
                v -> host.onRequestLocationPermission());

        rb.section("调试与关于");
        rb.card();
        rb.row("BLE 调试与日志", Protocol.status() + " ›", cBrand, v -> host.onOpenDebug());
        rb.row("版本与来源", "v1.1 · 车机 BLE 本地读取", cMute);
    }

    // ==================== 辅助 UI 构造 ====================

    private static String formatPoint(SimpleDateFormat fmt, EnergyStats.CurvePoint p) {
        String s = String.format(Locale.US, "%.1f km · 电量 %.0f%% · %s",
                p.odo, p.soc, fmt.format(new Date(p.ts)));
        if (p.speed > 0) s += String.format(Locale.US, " · %.0fkm/h", p.speed);
        if (p.charged) s += " · ⚡充电";
        return s;
    }

    private static TextView infoStrip(Activity a, float dp) {
        TextView tv = label(a, "", 11, R.color.text, true);
        tv.setBackgroundResource(R.drawable.fill_bg);
        tv.setPadding(d(dp, 10), d(dp, 7), d(dp, 10), d(dp, 7));
        return tv;
    }

    private static LinearLayout statBox(Activity a, float dp, String k, String v, String u) {
        LinearLayout box = vbox(a);
        box.setBackgroundResource(R.drawable.card_bg);
        box.setPadding(d(dp, 15), d(dp, 13), d(dp, 15), d(dp, 13));
        box.addView(label(a, k, 11, R.color.text3, false));
        TextView tv = label(a, v + " " + u, 19, R.color.text, true);
        box.addView(tv, topLp(dp, 3));
        return box;
    }

    private static LinearLayout metricBox(Activity a, float dp, String k, String v, View.OnClickListener click) {
        LinearLayout box = vbox(a);
        box.setBackgroundResource(R.drawable.fill_bg);
        box.setPadding(d(dp, 10), d(dp, 9), d(dp, 10), d(dp, 9));
        TextView tk = label(a, k, 11, R.color.text3, false);
        tk.setSingleLine(true);
        box.addView(tk);
        TextView tv = label(a, v, 14, R.color.text, true);
        tv.setSingleLine(true);
        box.addView(tv, topLp(dp, 3));
        if (click != null) box.setOnClickListener(click);
        return box;
    }

    private static LinearLayout periodCell(Activity a, String k, String v) {
        LinearLayout box = vbox(a);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        TextView tk = label(a, k, 11, R.color.text3, false);
        tk.setGravity(Gravity.CENTER);
        TextView tv = label(a, v, 14, R.color.text, true);
        tv.setGravity(Gravity.CENTER);
        box.addView(tk);
        box.addView(tv);
        return box;
    }

    private static LinearLayout primaryBtn(Activity a, float dp, String text, int iconRes,
                                           boolean brand, View.OnClickListener l) {
        LinearLayout btn = hbox(a);
        btn.setGravity(Gravity.CENTER);
        btn.setBackgroundResource(brand ? R.drawable.btn_brand : R.drawable.btn_soft);
        btn.setPadding(0, d(dp, 13), 0, d(dp, 13));
        ImageView iv = new ImageView(a);
        iv.setImageResource(iconRes);
        btn.addView(iv, new LinearLayout.LayoutParams(d(dp, 18), d(dp, 18)));
        TextView tv = label(a, text, 14, brand ? R.color.card : R.color.text, true);
        LinearLayout.LayoutParams lp = wrapLp();
        lp.setMarginStart(d(dp, 6));
        btn.addView(tv, lp);
        btn.setOnClickListener(l);
        return btn;
    }

    private static LinearLayout subBtn(Activity a, float dp, String text, int iconRes, View.OnClickListener l) {
        LinearLayout btn = vbox(a);
        btn.setGravity(Gravity.CENTER);
        btn.setBackgroundResource(R.drawable.fill_bg);
        btn.setPadding(0, d(dp, 11), 0, d(dp, 10));
        ImageView iv = new ImageView(a);
        iv.setImageResource(iconRes);
        btn.addView(iv, new LinearLayout.LayoutParams(d(dp, 19), d(dp, 19)));
        TextView tv = label(a, text, 12, R.color.text, true);
        tv.setGravity(Gravity.CENTER);
        btn.addView(tv, topLp(dp, 5));
        btn.setOnClickListener(l);
        return btn;
    }

    private static void addChip(Activity a, float dp, LinearLayout row, String k, String v) {
        LinearLayout chip = hbox(a);
        chip.setGravity(Gravity.CENTER);
        chip.setBackgroundResource(R.drawable.fill_bg);
        chip.setPadding(d(dp, 8), d(dp, 6), d(dp, 8), d(dp, 6));
        TextView tk = label(a, k + " ", 11, R.color.text2, false);
        tk.setSingleLine(true);
        chip.addView(tk);
        int col = "开".equals(v) || v.endsWith("档") ? R.color.ok : R.color.text3;
        TextView tv = label(a, v, 11, col, true);
        tv.setSingleLine(true);
        chip.addView(tv);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        if (row.getChildCount() > 0) lp.setMarginStart(d(dp, 6));
        row.addView(chip, lp);
    }

    private static void showRangeFormula(Activity a, EnergyStats.Summary s, OdoStore.Snap snap, String window) {
        YdSheet sheet = new YdSheet(a)
                .title("续航是怎么算的？")
                .tag(window, YdSheet.Tone.OK)
                .formulaBanner("累计行驶里程 ÷ 累计掉电百分点 × 当前剩余电量%");
        if (s.estRangeKm >= 0) {
            double per10 = s.totalDisSoc > 0 ? (s.totalDisKm / s.totalDisSoc * 10.0) : 0;
            sheet.kvCard(
                    new String[]{
                            "有效放电样本",
                            "累计实测掉电",
                            String.format(Locale.US, "当前剩余电量 %.0f%%%s", snap.soc,
                                    SnapshotUi.cachedSoc(snap) ? "（上次）" : "")
                    },
                    new String[]{
                            String.format(Locale.US, "%d 段（共 %.1f km）", s.segmentCount, s.totalDisKm),
                            String.format(Locale.US, "%.0f%%（每 10%% 跑 %.2f km）", s.totalDisSoc, per10),
                            String.format(Locale.US, "预计可骑 ~%.0f km", s.estRangeKm)
                    },
                    2);
        } else {
            sheet.message("当前缺少实时电量或有效放电记录，暂未生成预计续航。");
        }
        sheet.footNote("每段至少行驶 1 km、掉电 ≥ 5% 才纳入统计；优先采用近 30 天真实骑行表现，样本不足时自动回退全部历史。")
                .primaryButton("知道了", null)
                .show();
    }

    /** 图表、均值和下方明细共用同一批记录，不能用旧的放电切片代替充电周期。 */
    private static void buildEnergyMonitor(Activity a, float dp, LinearLayout card, LinearLayout root,
                                           RowBuilder rb, OdoDb db, UiState st, Host host, long since) {
        LinearLayout modes = hbox(a);
        String[] names = {"按行程", "按充电周期", "按电量区间"};
        for (int i = 0; i < names.length; i++) {
            final int index = i;
            boolean active = st.energyMode == i;
            TextView btn = label(a, names[i], 12, active ? R.color.text : R.color.text2, active);
            btn.setSelected(active);
            btn.setGravity(Gravity.CENTER);
            btn.setMinHeight(d(dp, 36));
            if (active) {
                btn.setTextColor(0xFFAD4300);
                btn.setBackgroundResource(R.drawable.pill_bg);
            }
            btn.setOnClickListener(v -> {
                if (st.energyMode == index) return;
                st.energyMode = index;
                host.onRerender();
            });
            modes.addView(btn, weightLp(1f));
        }
        card.addView(modes, topLp(dp, 10));
        EnergyMonitor monitor = new EnergyMonitor(a, card);
        if (st.energyMode == 0) {
            List<TripAnalyzer.Trip> trips = loadTrips(db, since);
            monitor.trips(trips, host);
            rb.section("行程明细");
            buildTripsSection(a, dp, root, db, st, host, trips);
        } else if (st.energyMode == 1) {
            List<ChargeCycle> cycles = ChargeCycle.analyze(db.chargeSamples());
            cycles.removeIf(cycle -> cycle.endTs < since);
            monitor.cycles(cycles);
            rb.section("充电周期明细");
            buildChargeSection(a, dp, root, st, host, cycles);
        } else {
            monitor.bands(SocBands.analyze(db.chargeSamples(), since));
        }
    }

    private static void addEnergyLine(Activity a, float dp, LinearLayout card, double drop, double per10,
                                      boolean usesNearbySoc) {
        LinearLayout row = hbox(a);
        row.setGravity(Gravity.CENTER_VERTICAL);
        String usage = drop < 0 ? "耗电未知" : String.format(Locale.US,
                usesNearbySoc ? "实测区间耗电 %.0f%%" : "耗电 %.0f%%", drop);
        row.addView(label(a, usage, 12, R.color.text, true), weightLp(1f));
        if (per10 > 0) {
            TextView value = label(a, "每 10% 电  " + EnergyMonitor.km(per10) + " km", 13, R.color.text, true);
            value.setTextColor(0xFF087953);
            row.addView(value);
        } else {
            row.addView(label(a, drop < 0 ? "起止电量缺失或有回升" : "样本不足，暂不折算",
                    11.5f, R.color.text2, false));
        }
        card.addView(row, topLp(dp, 9));
    }

    private static void buildChargeSection(Activity a, float dp, LinearLayout root, UiState st, Host host,
                                           List<ChargeCycle> cycles) {
        if (cycles.isEmpty()) {
            LinearLayout empty = vbox(a);
            empty.setBackgroundResource(R.drawable.card_bg);
            empty.setPadding(d(dp, 16), d(dp, 16), d(dp, 16), d(dp, 16));
            empty.addView(label(a, "当前范围没有充电记录", 13, R.color.text, true));
            empty.addView(label(a, "充电前后各同步一次。电量回升至少 5 个百分点后，就能开始统计。", 12, R.color.text2, false), topLp(dp, 6));
            root.addView(empty, matchWrapLp());
            return;
        }
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US);
        int count = Math.min(st.chargeLimit, cycles.size());
        for (int i = 0; i < count; i++) {
            ChargeCycle cycle = cycles.get(i);
            LinearLayout card = vbox(a);
            card.setBackgroundResource(R.drawable.card_bg);
            card.setPadding(d(dp, 14), d(dp, 12), d(dp, 14), d(dp, 12));
            LinearLayout heading = hbox(a);
            heading.setGravity(Gravity.CENTER_VERTICAL);
            heading.addView(label(a, fmt.format(new Date(cycle.startTs)) + " 起", 12, R.color.text2, false), weightLp(1f));
            heading.addView(label(a, cycle.current ? "本次充电后" : "历史", 12,
                    cycle.current ? R.color.brand : R.color.text2, true));
            card.addView(heading, matchWrapLp());
            LinearLayout totals = hbox(a);
            totals.setGravity(Gravity.CENTER_VERTICAL);
            totals.addView(label(a, fmt1(cycle.km) + " km", 20, R.color.text, true), weightLp(1f));
            totals.addView(label(a, String.format(Locale.US, "%.0f%% → %.0f%%", cycle.startSoc, cycle.endSoc),
                    13, R.color.text2, true));
            card.addView(totals, topLp(dp, 7));
            addEnergyLine(a, dp, card, cycle.drop, cycle.kmPer10(), false);
            card.addView(label(a, "截至 " + fmt.format(new Date(cycle.endTs)), 11, R.color.text2, false), topLp(dp, 7));
            root.addView(card, topLp(dp, i == 0 ? 0 : 8));
        }
        moreEnergyRows(a, dp, root, count, cycles.size(), () -> { st.chargeLimit += 20; host.onRerender(); });
        root.addView(label(a, "从充电后的实测峰值算到下次充电前或最新读数，包含停车掉电。每 10% 电里程按总里程除以累计掉电百分点再乘 10 计算。",
                11.5f, R.color.text2, false), topLp(dp, 10));
    }

    private static void moreEnergyRows(Activity a, float dp, LinearLayout root, int shown, int total, Runnable load) {
        if (shown >= total) return;
        TextView button = label(a, "查看更多（已显示 " + shown + " / " + total + "）", 12.5f, R.color.brand, true);
        button.setGravity(Gravity.CENTER);
        button.setMinHeight(d(dp, 46));
        button.setOnClickListener(v -> load.run());
        root.addView(button, matchWrapLp());
    }

    private static List<TripAnalyzer.Trip> loadTrips(OdoDb db, long since) {
        // 先向前读取一天作为切分上下文，再按结束时间筛选，保留跨日骑行。
        long from = Math.max(0L, since - 86400_000L);
        List<EnergyStats.Sample> snaps = db.snapshotsLiteSince(from);
        List<OdoDb.TrackPoint> rawPts = db.trackPointsSince(from);
        List<TripAnalyzer.GeoSample> geos = new ArrayList<>(rawPts.size());
        for (OdoDb.TrackPoint p : rawPts) {
            geos.add(new TripAnalyzer.GeoSample(p.ts, p.lat, p.lng, p.acc, p.spd, p.soc, p.odo, p.src));
        }
        List<TripAnalyzer.Trip> trips = TripAnalyzer.analyzeTrips(snaps, geos);
        trips.removeIf(trip -> trip.endTs < since);
        return trips;
    }

    private static void buildTripsSection(Activity a, float dp, LinearLayout root, OdoDb db, UiState st,
                                          Host host, List<TripAnalyzer.Trip> trips) {
        if (trips.isEmpty()) {
            LinearLayout empty = vbox(a);
            empty.setBackgroundResource(R.drawable.card_bg);
            empty.setPadding(d(dp, 16), d(dp, 16), d(dp, 16), d(dp, 16));
            empty.addView(label(a, "暂无骑行行程", 13, R.color.text, true));
            empty.addView(label(a, "单次骑行达到 0.3 km 后自动切分行程，开启定位同步记录轨迹与同路线能耗对比。",
                    11.5f, R.color.text3, false), topLp(dp, 4));
            root.addView(empty, matchWrapLp());
            return;
        }

        SimpleDateFormat dFmt = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        SimpleDateFormat hmFmt = new SimpleDateFormat("HH:mm", Locale.US);
        String todayStr = dFmt.format(new Date(OdoDb.todayStart()));
        String yestStr = dFmt.format(new Date(OdoDb.todayStart() - 86400_000L));

        int showMax = Math.min(trips.size(), st.tripLimit);
        for (int i = 0; i < showMax; i++) {
            final TripAnalyzer.Trip t = trips.get(i);
            LinearLayout card = vbox(a);
            card.setBackgroundResource(R.drawable.card_bg);
            card.setPadding(d(dp, 14), d(dp, 12), d(dp, 14), d(dp, 12));
            card.setOnClickListener(v -> host.onOpenTrack(t.startTs, t.endTs));

            LinearLayout head = hbox(a);
            head.setGravity(Gravity.CENTER_VERTICAL);
            String dKey = dFmt.format(new Date(t.startTs));
            String dayPrefix = dKey.equals(todayStr) ? "今日" : dKey.equals(yestStr) ? "昨日" : dKey;
            String span = dayPrefix + " " + hmFmt.format(new Date(t.startTs)) + " → " + hmFmt.format(new Date(t.endTs));
            head.addView(label(a, span, 12.5f, R.color.text, true), weightLp(1f));

            TextView dur = label(a, t.durationMinutes() + " 分钟", 10.5f, R.color.text2, true);
            dur.setBackground(roundRect(0xFFF1F5F9, d(dp, 10), 0, 0));
            dur.setPadding(d(dp, 8), d(dp, 2.5f), d(dp, 8), d(dp, 2.5f));
            head.addView(dur);
            card.addView(head, matchWrapLp());

            LinearLayout mid = hbox(a);
            mid.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams mlp = matchWrapLp();
            mlp.topMargin = d(dp, 8);

            LinearLayout info = vbox(a);
            String fromStr = placeOrFallback(db, t.startLat, t.startLng,
                    String.format(Locale.US, "起点 %.1f km", t.odoStart));
            String toStr = placeOrFallback(db, t.endLat, t.endLng,
                    String.format(Locale.US, "终点 %.1f km", t.odoEnd));

            TextView tvFrom = label(a, "● " + fromStr, 11.5f, R.color.text2, false);
            tvFrom.setSingleLine(true);
            tvFrom.setEllipsize(TextUtils.TruncateAt.END);
            info.addView(tvFrom);

            TextView tvTo = label(a, "● " + toStr, 11.5f, R.color.text2, false);
            tvTo.setSingleLine(true);
            tvTo.setEllipsize(TextUtils.TruncateAt.END);
            info.addView(tvTo, topLp(dp, 3));

            LinearLayout nums = hbox(a);
            nums.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams nlp = matchWrapLp();
            nlp.topMargin = d(dp, 7);
            nums.addView(label(a, fmt1(t.distKm) + " km", 11.5f, R.color.brand, true));
            if (t.hasSocDelta()) {
                TextView tvSoc = label(a, String.format(Locale.US, t.usesNearbySoc ? "  实测 %.0f%%→%.0f%%" : "  %.0f%%→%.0f%%",
                        t.socStart, t.socEnd),
                        11.5f, R.color.text2, true);
                nums.addView(tvSoc);
            }
            info.addView(nums, nlp);
            mid.addView(info, weightLp(1f));

            boolean warnEff = t.sameRouteCount >= 2 && t.comparePct < -5;
            MiniMapView.TripThumbView thumb = new MiniMapView.TripThumbView(a, t.nodes, warnEff);
            LinearLayout.LayoutParams thlp = new LinearLayout.LayoutParams(d(dp, 64), d(dp, 54));
            thlp.setMarginStart(d(dp, 10));
            mid.addView(thumb, thlp);
            card.addView(mid, mlp);
            addEnergyLine(a, dp, card, t.socDrop(), t.per10Km, t.usesNearbySoc);

            LinearLayout.LayoutParams clp = matchWrapLp();
            if (i > 0) clp.topMargin = d(dp, 8);
            root.addView(card, clp);
        }
        moreEnergyRows(a, dp, root, showMax, trips.size(), () -> { st.tripLimit += 20; host.onRerender(); });
    }

    private static String placeOrFallback(OdoDb db, double lat, double lng, String fallback) {
        if (!CoordTransform.isValidCoord(lat, lng)) return fallback;
        OdoDb.PlaceItem pi = db.getPlaceCache(CoordTransform.gridKey(lat, lng));
        if (pi != null && pi.shortName != null && !pi.shortName.isEmpty()) return pi.shortName;
        return LocationTracker.formatCoordShort(lat, lng);
    }

    private static TextView subModeBtn(Activity a, float dp, String text, boolean active) {
        TextView tv = label(a, text, 11.5f, active ? R.color.text : R.color.text2, true);
        tv.setSingleLine(true);
        tv.setPadding(d(dp, 12), d(dp, 4), d(dp, 12), d(dp, 4));
        if (active) tv.setBackground(roundRect(0xFFFFFFFF, d(dp, 7), 0, 0));
        return tv;
    }

    private static LinearLayout stripCell(Activity a, float dp, String title, String value,
                                          String unit, View.OnClickListener click) {
        LinearLayout box = vbox(a);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(d(dp, 2), 0, d(dp, 2), 0);
        TextView tk = label(a, title, 10.5f, R.color.text2, false);
        tk.setSingleLine(true);
        tk.setGravity(Gravity.CENTER);
        box.addView(tk);

        LinearLayout valRow = hbox(a);
        valRow.setGravity(Gravity.CENTER_HORIZONTAL | Gravity.BOTTOM);
        TextView tv = label(a, value, 14, R.color.text, true);
        tv.setSingleLine(true);
        valRow.addView(tv);
        if (!"--".equals(value)) {
            TextView tu = label(a, unit, 10f, R.color.text2, false);
            tu.setSingleLine(true);
            LinearLayout.LayoutParams ulp = wrapLp();
            ulp.setMarginStart(d(dp, 1.5f));
            valRow.addView(tu, ulp);
        }
        LinearLayout.LayoutParams vlp = wrapLp();
        vlp.topMargin = d(dp, 2.5f);
        box.addView(valRow, vlp);
        if (click != null) box.setOnClickListener(click);
        return box;
    }

    private static View vDiv(Activity a) {
        View v = new View(a);
        v.setBackgroundColor(0xFFDCE5F0);
        return v;
    }

    private static TextView pillCompact(Activity a, float dp, String text, int bgRes,
                                        int textColor, float sp, int padH) {
        TextView tv = new TextView(a);
        tv.setText(text);
        tv.setTextSize(sp);
        tv.setSingleLine(true);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setTextColor(textColor);
        tv.setBackgroundResource(bgRes);
        tv.setPadding(d(dp, padH), d(dp, 2.5f), d(dp, padH), d(dp, 2.5f));
        return tv;
    }

    private static GradientDrawable roundRect(int fill, float radiusPx, float strokeW, int strokeColor) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(radiusPx);
        if (strokeW > 0) g.setStroke(Math.max(1, Math.round(strokeW)), strokeColor);
        return g;
    }

    private static TextView pill(Activity a, float dp, String text, int bgRes, int textColor) {
        TextView tv = new TextView(a);
        tv.setText(text);
        tv.setTextSize(11);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setTextColor(textColor);
        tv.setBackgroundResource(bgRes);
        tv.setPadding(d(dp, 9), d(dp, 3), d(dp, 9), d(dp, 3));
        return tv;
    }

    private static TextView label(Activity a, String text, float sp, int colorRes, boolean bold) {
        TextView tv = new TextView(a);
        tv.setText(text);
        tv.setTextSize(sp);
        tv.setTextColor(a.getColor(colorRes));
        if (bold) tv.setTypeface(Typeface.DEFAULT_BOLD);
        return tv;
    }

    /** 优先用近 30 天流式去重样本估算续航，不足时自动回退到全部历史流式样本 */
    private static EnergyStats.Summary summarizeRecentEnergy(OdoDb db, double soc) {
        long since30 = System.currentTimeMillis() - 30L * 86400_000L;
        EnergyStats.Summary s = EnergyStats.summarize(db.samplesWithSocSince(since30), soc);
        if (s.hasEstimate()) return s;
        return EnergyStats.summarize(db.samplesWithSocSince(0L), soc);
    }

    private static String formatDayTitle(String dayKey, String todayKey, String yestKey, String curYear) {
        String shortDay = dayKey.startsWith(curYear + "-") && dayKey.length() >= 10
                ? dayKey.substring(5) : dayKey;
        if (dayKey.equals(todayKey)) return shortDay + "（今日）";
        if (dayKey.equals(yestKey)) return shortDay + "（昨日）";
        return shortDay;
    }

    private static void addDayHeader(Activity a, float dp, LinearLayout card, String title, double dayDelta) {
        LinearLayout bar = hbox(a);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(0xFFF7F8FA);
        bar.setPadding(d(dp, 16), d(dp, 7), d(dp, 16), d(dp, 7));
        bar.addView(label(a, title, 11.5f, R.color.text2, true), weightLp(1f));
        if (dayDelta > 0.05) {
            bar.addView(label(a, String.format(Locale.US, "+%.1f km", dayDelta), 11.5f, R.color.brand, true));
        } else {
            bar.addView(label(a, "停放", 11.5f, R.color.text3, false));
        }
        card.addView(bar, matchWrapLp());
    }

    private static void addHistoryEntryRow(Activity a, float dp, LinearLayout card,
                                           SimpleDateFormat hmFmt, EnergyStats.HistoryEntry e) {
        LinearLayout row = hbox(a);
        row.setGravity(Gravity.CENTER_VERTICAL);
        int vPad = e.isIdleGroup() ? d(dp, 10) : d(dp, 12);
        row.setPadding(d(dp, 16), vPad, d(dp, 16), vPad);

        String leftTxt;
        int leftColor;
        boolean leftBold = false;
        float leftSp = 13.5f;
        int rightColor;
        boolean rightBold = true;
        float rightSp = 13f;

        if (e.isIdleGroup()) {
            String t1 = hmFmt.format(new Date(e.startTs));
            String t2 = hmFmt.format(new Date(e.endTs));
            leftTxt = (t1.equals(t2) ? t1 : t1 + "~" + t2) + " · 静止 " + e.count + " 次";
            leftColor = R.color.text2;
            leftSp = 12.5f;
            rightColor = R.color.text3;
            rightBold = false;
            rightSp = 12.5f;
        } else if (e.charged) {
            leftTxt = hmFmt.format(new Date(e.endTs))
                    + String.format(Locale.US, " · ⚡充电 +%.0f%%", e.deltaSoc);
            leftColor = R.color.ok;
            leftBold = true;
            rightColor = R.color.ok;
        } else {
            String t = hmFmt.format(new Date(e.endTs));
            leftTxt = e.maxSpeed > 0 ? t + String.format(Locale.US, " · %.0fkm/h", e.maxSpeed) : t;
            leftColor = R.color.text;
            rightColor = e.deltaOdo > 0.05 ? R.color.brand : R.color.text2;
        }

        String delta = e.deltaOdo > 0.05 ? String.format(Locale.US, " +%.1f", e.deltaOdo) : "";
        String odoPart = e.odo > 0 ? String.format(Locale.US, "%.1f km", e.odo) : "--";
        String socPart = e.hasSoc() ? SnapshotUi.soc(e.soc) : "--";
        String rightTxt = odoPart + delta + " · " + socPart;

        row.addView(label(a, leftTxt, leftSp, leftColor, leftBold), weightLp(1f));
        row.addView(label(a, rightTxt, rightSp, rightColor, rightBold));
        card.addView(row, matchWrapLp());
    }

    private static void addThinDivider(Activity a, float dp, LinearLayout card) {
        View line = new View(a);
        line.setBackgroundColor(a.getColor(R.color.line));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, d(dp, 0.5f)));
        lp.setMargins(d(dp, 16), 0, d(dp, 16), 0);
        card.addView(line, lp);
    }

    private static String joinSlash(String a, String b) {
        if (a == null || a.isEmpty() || "--".equals(a)) return b == null || b.isEmpty() ? "--" : b;
        if (b == null || b.isEmpty() || "--".equals(b)) return a;
        return a + " / " + b;
    }

    private static int parseIntSafe(String s, int def) {
        try { return Integer.parseInt(s); } catch (Exception e) { return def; }
    }

    private static String fmt1(double v) { return String.format(Locale.US, "%.1f", v); }
    private static int d(float dp, float v) { return Math.round(v * dp); }
    private static LinearLayout hbox(Activity a) { LinearLayout l = new LinearLayout(a); l.setOrientation(LinearLayout.HORIZONTAL); return l; }
    private static LinearLayout vbox(Activity a) { LinearLayout l = new LinearLayout(a); l.setOrientation(LinearLayout.VERTICAL); return l; }
    private static LinearLayout.LayoutParams wrapLp() { return new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT); }
    private static LinearLayout.LayoutParams matchWrapLp() { return new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT); }
    private static LinearLayout.LayoutParams weightLp(float w) { return new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, w); }
    private static LinearLayout.LayoutParams gapLp(float dp, int endDp) { LinearLayout.LayoutParams lp = weightLp(1f); lp.setMarginEnd(d(dp, endDp)); return lp; }
    private static LinearLayout.LayoutParams triLp(float dp, boolean gap) { LinearLayout.LayoutParams lp = weightLp(1f); if (gap) lp.setMarginEnd(d(dp, 6)); return lp; }
    private static LinearLayout.LayoutParams topLp(float dp, int topDp) { LinearLayout.LayoutParams lp = matchWrapLp(); lp.topMargin = d(dp, topDp); return lp; }
}
