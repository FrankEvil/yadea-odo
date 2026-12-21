package com.yadea.odo.widget;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.view.View;
import android.widget.RemoteViews;

import com.yadea.odo.MainActivity;
import com.yadea.odo.R;
import com.yadea.odo.WidgetConfirmActivity;
import com.yadea.odo.core.DeviceInfoCodec;
import com.yadea.odo.core.EnergyStats;
import com.yadea.odo.core.LogBus;
import com.yadea.odo.core.SyncManager;
import com.yadea.odo.core.TtpParser;
import com.yadea.odo.core.VehicleCapabilities;
import com.yadea.odo.data.BikeImageStore;
import com.yadea.odo.data.DeviceInfo;
import com.yadea.odo.data.OdoDb;
import com.yadea.odo.data.OdoStore;
import com.yadea.odo.data.TtpData;
import com.yadea.odo.data.TtpStore;
import com.yadea.odo.ui.SnapshotUi;
import com.yadea.odo.ui.SocRingView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.Map;

/** 桌面与应用内选择页共用渲染逻辑。只在实际推送到桌面时绑定控车、刷新和打开应用的操作。 */
public final class OdoWidget {

    public static final int STYLE_RING   = 0;
    public static final int STYLE_BAR    = 1;
    public static final int STYLE_MINI   = 2;
    public static final int STYLE_TALL   = 3;
    public static final int STYLE_POSTER = 4;

    public static final int STYLE_CREAM  = 5;
    public static final int STYLE_NIGHT  = 6;

    // 保持原来五款的编号和组件名。预览、添加和刷新使用同一张映射表。
    private static final class Style {
        final Class<?> provider;
        final int layout;
        final boolean controls;

        Style(Class<?> provider, int layout, boolean controls) {
            this.provider = provider;
            this.layout = layout;
            this.controls = controls;
        }
    }

    private static final Style[] STYLES = {
            new Style(OdoWidgetProvider.class, R.layout.widget_odo, true),
            new Style(OdoBarWidgetProvider.class, R.layout.widget_bar, true),
            new Style(OdoMiniWidgetProvider.class, R.layout.widget_mini, false),
            new Style(OdoTallWidgetProvider.class, R.layout.widget_tall, true),
            new Style(OdoPosterWidgetProvider.class, R.layout.widget_poster, false),
            new Style(OdoCreamWidgetProvider.class, R.layout.widget_cream, true),
            new Style(OdoNightWidgetProvider.class, R.layout.widget_night, true)
    };

    static final String ACTION_WIDGET_SYNC    = "com.yadea.odo.WIDGET_SYNC";
    static final String ACTION_WIDGET_CMD     = "com.yadea.odo.WIDGET_CMD";
    static final String ACTION_WIDGET_SETTING = "com.yadea.odo.WIDGET_ACTION_SETTING";
    static final String ACTION_PINNED         = "com.yadea.odo.WIDGET_PINNED";
    static final String EXTRA_CODE   = "code";
    static final String EXTRA_LABEL  = "label";
    static final String EXTRA_ACTION = "widget_action";

    /** 小部件原地交互反馈四段状态机：常态 -> 进行中（转圈）-> 成功/失败回执 -> 自动归位 */
    private static final int PHASE_IDLE    = 0;
    private static final int PHASE_SYNCING = 1;
    private static final int PHASE_OK      = 2;
    private static final int PHASE_ERR     = 3;

    private static final long SYNCING_TIMEOUT_MS = 20_000L;
    private static final long OK_HOLD_MS         = 2_500L;
    private static final long ERR_HOLD_MS        = 3_000L;

    private static final Object LOCK = new Object();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static int phase = PHASE_IDLE;
    private static String phaseLabel = "";
    private static long phaseUntilMs = 0L;
    private static int phaseGen = 0;

    private OdoWidget() {}

    /** 点击瞬间（0ms）让桌面小部件原地进入转圈同步/执行态，并加 20 秒硬兜底防卡死 */
    public static void showSyncing(Context c, String label) {
        final Context app = c.getApplicationContext();
        final int gen;
        synchronized (LOCK) {
            phase = PHASE_SYNCING;
            phaseLabel = (label == null || label.isEmpty()) ? "同步中…" : label;
            phaseUntilMs = SystemClock.elapsedRealtime() + SYNCING_TIMEOUT_MS;
            gen = ++phaseGen;
        }
        refresh(app);
        scheduleReset(app, gen, SYNCING_TIMEOUT_MS);
    }

    /** 操作完成后原地短暂展示结果回执（成功 2.5s / 失败 3s），到期自动恢复常态 */
    public static void showResult(Context c, boolean ok, String label) {
        final Context app = c.getApplicationContext();
        final long hold = ok ? OK_HOLD_MS : ERR_HOLD_MS;
        final int gen;
        synchronized (LOCK) {
            phase = ok ? PHASE_OK : PHASE_ERR;
            phaseLabel = (label == null || label.isEmpty()) ? (ok ? "已更新" : "未连到车") : label;
            phaseUntilMs = SystemClock.elapsedRealtime() + hold;
            gen = ++phaseGen;
        }
        refresh(app);
        scheduleReset(app, gen, hold);
    }

    public static boolean isSyncing() {
        synchronized (LOCK) {
            return phase == PHASE_SYNCING && SystemClock.elapsedRealtime() < phaseUntilMs;
        }
    }

    /** 把冗长蓝牙失败原因压成适合小部件轻胶囊展示的简短标签 */
    public static String shortFailLabel(String msg) {
        if (msg == null || msg.isEmpty()) return "未连到车";
        if (msg.contains("蓝牙未开") || msg.contains("未开启")) return "蓝牙未开";
        if (msg.contains("权限")) return "需蓝牙权限";
        if (msg.contains("未绑定")) return "未绑定车辆";
        if (msg.contains("后台") || msg.contains("拦截")) return "后台受限";
        return "未连到车";
    }

    private static void scheduleReset(final Context app, final int gen, long delayMs) {
        MAIN.postDelayed(() -> {
            boolean changed = false;
            synchronized (LOCK) {
                if (phaseGen == gen && phase != PHASE_IDLE) {
                    phase = PHASE_IDLE;
                    phaseLabel = "";
                    phaseUntilMs = 0L;
                    changed = true;
                }
            }
            if (changed) refresh(app);
        }, delayMs);
    }

    public static boolean pinToDesktop(Context c) {
        return pinToDesktop(c, STYLE_RING);
    }

    /** 未上架的小部件走原生直添。预览留在应用内，给桌面只传选中的组件和成功回调。 */
    public static boolean pinToDesktop(Context c, int style) {
        if (style < 0 || style >= STYLES.length) return false;
        ComponentName cn = new ComponentName(c, STYLES[style].provider);
        try {
            PendingIntent success = broadcastPi(c, 100 + style,
                    new Intent(c, OdoWidgetProvider.ActionReceiver.class)
                            .setAction(ACTION_PINNED).putExtra(EXTRA_LABEL, cn.getShortClassName()));
            boolean accepted = AppWidgetManager.getInstance(c).requestPinAppWidget(cn, null, success);
            LogBus.add("WIDGET", "直添请求 " + cn.getShortClassName() + " accepted=" + accepted);
            return accepted;
        } catch (RuntimeException e) {
            LogBus.add("WIDGET", "直添请求异常 " + cn.getShortClassName() + " " + e.getClass().getSimpleName());
            return false;
        }
    }

    /** 刷新桌面上已添加的全部样式小部件 */
    public static void refresh(Context c) {
        AppWidgetManager mgr = AppWidgetManager.getInstance(c);
        int[][] groups = new int[STYLES.length][];
        boolean active = false;
        for (int i = 0; i < STYLES.length; i++) {
            groups[i] = mgr.getAppWidgetIds(new ComponentName(c, STYLES[i].provider));
            if (groups[i].length > 0) active = true;
        }
        if (!active) return;

        WidgetData data = new WidgetData(c);
        PendingIntent openApp = PendingIntent.getActivity(c, 1, new Intent(c, MainActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        PendingIntent syncPi = broadcastPi(c, 2, new Intent(c, OdoWidgetProvider.ActionReceiver.class).setAction(ACTION_WIDGET_SYNC));

        int curPhase;
        String curLabel;
        synchronized (LOCK) {
            if (phase != PHASE_IDLE && SystemClock.elapsedRealtime() >= phaseUntilMs) {
                phase = PHASE_IDLE;
                phaseLabel = "";
                phaseUntilMs = 0L;
            }
            curPhase = phase;
            curLabel = phaseLabel;
        }

        for (int style = 0; style < groups.length; style++) {
            if (groups[style].length == 0) continue;
            RemoteViews v = render(c, data, style, curPhase, curLabel);
            v.setOnClickPendingIntent(R.id.wRoot, openApp);
            v.setOnClickPendingIntent(R.id.wRefresh, syncPi);
            if (style != STYLE_MINI) {
                v.setOnClickPendingIntent(R.id.wTop, openApp);
                v.setOnClickPendingIntent(R.id.wBikeImg, openApp);
            }
            if (STYLES[style].controls) {
                bindControls(c, v, data);
            }
            mgr.updateAppWidget(groups[style], v);
        }
    }

    /** 同一轮刷新仅读取一次快照、能耗记录和用户车图。 */
    private static final class WidgetData {
        final WidgetTheme theme;
        final WidgetAction[] slots;
        final VehicleCapabilities caps;
        final Map<String, String> settingsMap;
        final double soc;
        final boolean cached;
        final String percent, odo, trip, range, place, state, compactState, time;
        final Bitmap bike;

        WidgetData(Context c) {
            theme = WidgetTheme.load(c);
            slots = WidgetAction.loadSlots(c);
            String mac = OdoStore.mac(c);
            caps = new VehicleCapabilities(!mac.isEmpty(),
                    DeviceInfo.forBoundVehicle(c, DeviceInfoCodec.MODEL),
                    DeviceInfo.forBoundVehicle(c, DeviceInfoCodec.FIRMWARE));
            TtpData settingSample = SyncManager.settingsSnapshot(c);
            settingsMap = settingSample.ts() > 0 ? settingSample.all() : java.util.Collections.emptyMap();
            OdoStore.Snap s = OdoStore.read(c);
            TtpData extra = s.valid ? TtpStore.read(c) : new TtpData();
            cached = SnapshotUi.cachedSoc(s);
            soc = SnapshotUi.hasSoc(s) ? s.soc : TtpParser.UNKNOWN;
            percent = SnapshotUi.soc(s);
            odo = s.valid ? String.format(Locale.US, "%.1f", s.odo) : "--";
            trip = s.valid && s.trip >= 0 ? String.format(Locale.US, "%.1f", s.trip) : "--";
            double estimate = soc >= 0 ? summarizeRecentEnergy(OdoDb.get(c), soc).estRangeKm : -1;
            range = estimate >= 0 ? "~" + Math.round(estimate)
                    : s.valid && s.range >= 0 ? Long.toString(Math.round(s.range)) : "--";
            place = verifiedParkShort(c, s, extra);
            state = shortVehicleState(c, s, extra);
            compactState = compactVehicleState(c, s, extra);
            time = s.valid ? shortTime(s.time) : "--:--";
            bike = BikeImageStore.loadBitmap(c);
        }
    }

    /** 选择页仅渲染静态预览，点击卡片不会触发车辆操作。 */
    public static RemoteViews[] buildPreviews(Context c, int[] styles) {
        WidgetData data = new WidgetData(c);
        RemoteViews[] previews = new RemoteViews[styles.length];
        for (int i = 0; i < styles.length; i++) {
            previews[i] = render(c, data, styles[i], PHASE_IDLE, "");
        }
        return previews;
    }

    private static RemoteViews render(Context c, WidgetData data, int style, int curPhase, String curLabel) {
        RemoteViews v = new RemoteViews(c.getPackageName(), STYLES[style].layout);
        boolean hasPlace = !data.place.isEmpty();
        boolean portrait = style == STYLE_TALL || style == STYLE_POSTER;
        WidgetTheme theme = data.theme;
        boolean dark = theme.dark(style);
        int primary = dark ? 0xFFF7FBFF : 0xFF162334;
        int secondary = theme.secondary(style);
        int charge = chargeColor(data, style);
        int percent = data.soc >= 20 ? primary : charge;
        CharSequence trip = metric(data.trip, theme.tripColor(style));
        CharSequence range = metric(data.range, theme.rangeColor(style));
        // 桌面可能在已有 View 上 reapply，浅色也要显式恢复背景、文字和图标。
        v.setInt(R.id.wRoot, "setBackgroundResource", theme.background(style));
        if (STYLES[style].controls) {
            WidgetControls.apply(c, v, style, theme, data.slots, data.caps, data.settingsMap);
        }

        if (style != STYLE_CREAM) {
            v.setTextColor(R.id.wOdo, primary);
            v.setTextViewText(R.id.wOdo, km(data.odo, style == STYLE_BAR ? .78f : .5f,
                    style == STYLE_NIGHT ? primary : secondary));
        }
        if (style == STYLE_RING || portrait) {
            v.setImageViewBitmap(R.id.wSocRing,
                    SocRingView.renderBitmap(c, data.soc, data.cached, portrait ? 48 : 62, charge, percent));
            v.setContentDescription(R.id.wSocRing, "电量 " + data.percent);
        } else {
            v.setTextViewText(R.id.wSoc, data.percent);
            v.setTextColor(R.id.wSoc, style == STYLE_BAR ? percent : charge);
            if (style == STYLE_CREAM) {
                v.setImageViewBitmap(R.id.wBatteryIcon, batteryIcon(c, data.soc, charge));
            } else {
                v.setImageViewBitmap(R.id.wSocBar, renderBarBitmap(c, data.soc, charge, dark));
            }
        }
        if (style == STYLE_MINI) {
            CharSequence sub = "--".equals(data.range) ? TextUtils.concat("本次 ", trip, " km")
                    : TextUtils.concat("本次 ", trip, "  续航 ", range, " km");
            applyFeedbackMini(v, curPhase, curLabel, sub, data.time, dark);
            v.setImageViewBitmap(R.id.wLocIconMini, tintedIcon(c, R.drawable.ic_pin_slate, secondary));
            v.setImageViewBitmap(R.id.wSyncIcon, tintedIcon(c, R.drawable.ic_sync_dark, secondary));
            v.setTextColor(R.id.wLoc, secondary);
            v.setViewVisibility(R.id.wLocRow, hasPlace ? View.VISIBLE : View.GONE);
            v.setTextViewText(R.id.wLoc, data.place);
            return v;
        }
        if (data.bike != null) v.setImageViewBitmap(R.id.wBikeImg, data.bike);
        else v.setImageViewResource(R.id.wBikeImg, R.drawable.ic_bike_g26);

        v.setTextColor(R.id.wDelta, secondary);
        if (style != STYLE_NIGHT) v.setTextColor(R.id.wRange, secondary);
        if (style == STYLE_CREAM) {
            // 大号数字下方已注明预计续航，无需再加估算符号。
            v.setTextViewText(R.id.wRange, km(metric(data.range.replace("~", ""), theme.rangeColor(style)), .46f, primary));
            v.setTextViewText(R.id.wDelta, TextUtils.concat("预计续航 · 本次 ", trip, " km"));
        } else if (style == STYLE_NIGHT) {
            v.setTextViewText(R.id.wDelta, TextUtils.concat("续航 ", range, " km　　 本次 ", trip, " km"));
        } else if (portrait) {
            v.setTextColor(R.id.wRangeLabel, secondary);
            v.setTextColor(R.id.wTripLabel, secondary);
            v.setTextViewText(R.id.wRange, km(range, .8f, secondary));
            v.setTextViewText(R.id.wDelta, km(trip, .8f, secondary));
        } else {
            v.setTextViewText(R.id.wDelta, TextUtils.concat("本次 ", trip, style == STYLE_BAR ? " km" : ""));
            v.setTextViewText(R.id.wRange, TextUtils.concat("续航 ", range, " km"));
        }
        String status = hasPlace ? (portrait ? compactPlace(data.place) : data.place)
                : (portrait ? data.compactState : data.state);
        applyStatusLine(c, v, dark, secondary, curPhase, curLabel, status, data.time, hasPlace);
        return v;
    }

    private static CharSequence metric(String value, int color) {
        if ("--".equals(value)) return value;
        SpannableString text = new SpannableString(value);
        text.setSpan(new ForegroundColorSpan(color), 0, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        text.setSpan(new StyleSpan(Typeface.BOLD), 0, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return text;
    }

    private static CharSequence km(CharSequence number, float ratio, int color) {
        SpannableString text = new SpannableString(TextUtils.concat(number, " km"));
        text.setSpan(new RelativeSizeSpan(ratio), number.length(), text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        text.setSpan(new ForegroundColorSpan(color), number.length(), text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return text;
    }

    private static int chargeColor(WidgetData data, int style) {
        double soc = data.soc;
        if (soc >= 0 && data.theme.dark(style)) {
            return soc < 20 ? 0xFFFF8271 : soc < 40 ? 0xFFFFBF6B : 0xFF66E5B0;
        }
        if (soc >= 0 && (style == STYLE_CREAM || style == STYLE_MINI || soc < 20)) {
            return soc < 20 ? 0xFFC53627 : soc < 40 ? 0xFFAB5200 : 0xFF087953;
        }
        return SocRingView.colorFor(soc, data.cached);
    }

    /** 顶部和车图下方使用同一条透明刷新行，所有状态都显式还原，避免桌面复用时残留。 */
    private static void applyStatusLine(Context c, RemoteViews v, boolean night, int normal, int phase, String label,
                                        String status, String time, boolean hasPlace) {
        boolean idle = phase == PHASE_IDLE;
        int color = normal;
        if (phase == PHASE_SYNCING) color = night ? 0xFFFFB986 : 0xFFCE530D;
        if (phase == PHASE_OK) color = night ? 0xFF6DE5BA : 0xFF078259;
        if (phase == PHASE_ERR) color = night ? 0xFFFF8271 : 0xFFC53627;
        v.setViewVisibility(R.id.wLocIcon, idle && hasPlace ? View.VISIBLE : View.GONE);
        v.setTextViewText(R.id.wState, idle ? status : label);
        v.setTextColor(R.id.wState, color);
        boolean showTime = idle || (phase == PHASE_OK && "已更新".equals(label));
        v.setViewVisibility(R.id.wTime, showTime ? View.VISIBLE : View.GONE);
        v.setTextViewText(R.id.wTime, time);
        v.setTextColor(R.id.wTime, color);
        v.setImageViewBitmap(R.id.wLocIcon, tintedIcon(c, R.drawable.ic_pin_slate, normal));
        v.setImageViewBitmap(R.id.wSyncIcon, tintedIcon(c, R.drawable.ic_sync_dark, normal));
        applyStatusIcons(v, phase);
    }

    private static Bitmap tintedIcon(Context c, int resId, int color) {
        Drawable icon = c.getDrawable(resId).mutate();
        icon.setTint(color);
        int size = Math.round(18 * c.getResources().getDisplayMetrics().density);
        Bitmap bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        icon.setBounds(0, 0, size, size);
        icon.draw(new Canvas(bitmap));
        return bitmap;
    }

    /** 2×2 迷你方卡右上角圆钮 + 底部副文四段联动 */
    private static void applyFeedbackMini(RemoteViews v, int curPhase, String curLabel,
                                          CharSequence idleSub, String timeText, boolean dark) {
        if (curPhase == PHASE_SYNCING) {
            v.setInt(R.id.wRefresh, "setBackgroundResource", R.drawable.widget_refresh_syncing);
            v.setTextViewText(R.id.wSub, curLabel);
            v.setTextColor(R.id.wSub, dark ? 0xFFFFB986 : 0xFFB54408);
        } else if (curPhase == PHASE_OK) {
            v.setInt(R.id.wRefresh, "setBackgroundResource", R.drawable.widget_refresh_ok);
            v.setTextViewText(R.id.wSub, "已更新".equals(curLabel) ? "已更新 · " + timeText : curLabel);
            v.setTextColor(R.id.wSub, dark ? 0xFF6DE5BA : 0xFF087953);
        } else if (curPhase == PHASE_ERR) {
            v.setInt(R.id.wRefresh, "setBackgroundResource", R.drawable.widget_refresh_err);
            v.setTextViewText(R.id.wSub, curLabel);
            v.setTextColor(R.id.wSub, dark ? 0xFFFF8271 : 0xFFC53627);
        } else {
            v.setInt(R.id.wRefresh, "setBackgroundResource", dark ? R.drawable.widget_refresh_ink : R.drawable.widget_mini_btn_idle);
            v.setTextViewText(R.id.wSub, idleSub);
            v.setTextColor(R.id.wSub, dark ? 0xFFC4D0DE : 0xFF526173);
        }
        applyStatusIcons(v, curPhase);
    }

    private static void applyStatusIcons(RemoteViews v, int curPhase) {
        v.setViewVisibility(R.id.wSyncIcon,     curPhase == PHASE_IDLE    ? View.VISIBLE : View.GONE);
        v.setViewVisibility(R.id.wSyncProgress, curPhase == PHASE_SYNCING ? View.VISIBLE : View.GONE);
        v.setViewVisibility(R.id.wSyncOk,       curPhase == PHASE_OK      ? View.VISIBLE : View.GONE);
        v.setViewVisibility(R.id.wSyncErr,      curPhase == PHASE_ERR     ? View.VISIBLE : View.GONE);
    }

    private static void bindControls(Context c, RemoteViews v, WidgetData data) {
        boolean confirmTcsOff = WidgetAction.confirmCloseTcs(c);
        for (int i = 0; i < WidgetControls.BUTTONS.length; i++) {
            WidgetAction act = data.slots[i];
            int viewId = WidgetControls.BUTTONS[i];
            if (!act.isSetting()) {
                v.setOnClickPendingIntent(viewId, cmdPi(c, 11 + i, act.commandCode, act.shortLabel));
            } else if (act == WidgetAction.TCS && confirmTcsOff
                    && Boolean.TRUE.equals(act.cachedSwitchState(data.caps, data.settingsMap))) {
                Intent confirm = new Intent(c, WidgetConfirmActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                PendingIntent pi = PendingIntent.getActivity(c, 21 + i, confirm,
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
                v.setOnClickPendingIntent(viewId, pi);
            } else {
                v.setOnClickPendingIntent(viewId, settingPi(c, 31 + i, act));
            }
        }
    }

    private static PendingIntent cmdPi(Context c, int req, int code, String label) {
        Intent i = new Intent(c, OdoWidgetProvider.ActionReceiver.class)
                .setAction(ACTION_WIDGET_CMD)
                .putExtra(EXTRA_CODE, code)
                .putExtra(EXTRA_LABEL, label);
        return broadcastPi(c, req, i);
    }

    private static PendingIntent settingPi(Context c, int req, WidgetAction act) {
        Intent i = new Intent(c, OdoWidgetProvider.ActionReceiver.class)
                .setAction(ACTION_WIDGET_SETTING)
                .putExtra(EXTRA_ACTION, act.name());
        return broadcastPi(c, req, i);
    }

    private static PendingIntent broadcastPi(Context c, int req, Intent i) {
        return PendingIntent.getBroadcast(c, req, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    /** 暖白卡片使用电池轮廓，电芯宽度随真实电量变化。 */
    private static Bitmap batteryIcon(Context c, double soc, int color) {
        float dp = c.getResources().getDisplayMetrics().density;
        Bitmap icon = Bitmap.createBitmap(Math.round(26 * dp), Math.round(14 * dp), Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(icon);
        canvas.scale(dp, dp);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(color);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.4f);
        canvas.drawRoundRect(1, 1, 22, 13, 2.8f, 2.8f, paint);
        paint.setStyle(Paint.Style.FILL);
        canvas.drawRoundRect(23.5f, 4.5f, 25.5f, 9.5f, .8f, .8f, paint);
        if (soc > 0) canvas.drawRoundRect(3, 3, 3 + 17 * (float) soc / 100, 11, 1, 1, paint);
        return icon;
    }

    private static Bitmap renderBarBitmap(Context c, double soc, int color, boolean night) {
        float dp = c.getResources().getDisplayMetrics().density;
        int w = Math.max(60, Math.round(174 * dp));
        int h = Math.max(8, Math.round(5 * dp));
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);
        float r = h / 2f;

        Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
        bg.setColor(night ? 0x29FFFFFF : 0x99CBD5E1);
        canvas.drawRoundRect(new RectF(0, 0, w, h), r, r, bg);

        if (soc >= 0 && soc <= 100 && soc > 0) {
            Paint fg = new Paint(Paint.ANTI_ALIAS_FLAG);
            fg.setColor(color);
            float fillW = Math.max(h, (float) (w * Math.min(100.0, soc) / 100.0));
            canvas.drawRoundRect(new RectF(0, 0, fillW, h), r, r, fg);
        }
        return bmp;
    }

    private static String shortVehicleState(Context c, OdoStore.Snap s, TtpData extra) {
        if (!s.valid) return OdoStore.name(c);
        String onOff = extra.get("onOffStatus", "");
        String park = extra.get("parking", "");
        if ("已开机".equals(onOff)) {
            if ("行驶就绪".equals(park)) return "行驶中";
            return "已驻车·P档";
        }
        if ("已关机".equals(onOff)) return "关机不设防".equals(extra.get("offMode", "")) ? "已关机" : "已关机·设防";
        return OdoStore.name(c);
    }

    /** 2×3 窄胶囊专用简短状态，避免挤压时间与刷新图标 */
    private static String compactVehicleState(Context c, OdoStore.Snap s, TtpData extra) {
        if (!s.valid) return OdoStore.name(c);
        String onOff = extra.get("onOffStatus", "");
        String park = extra.get("parking", "");
        if ("已开机".equals(onOff)) return "行驶就绪".equals(park) ? "行驶中" : "已驻车";
        if ("已关机".equals(onOff)) return "关机不设防".equals(extra.get("offMode", "")) ? "已关机" : "已关机·设防";
        return OdoStore.name(c);
    }

    /** 返回经真实连车记录的简短车位名；行驶中或未连车记录车位时返回空串，回退到状态文本 */
    private static String verifiedParkShort(Context c, OdoStore.Snap s, TtpData extra) {
        if (!OdoStore.locTrackEnabled(c) || !OdoStore.hasParkLoc(c)) return "";
        if ("已开机".equals(extra.get("onOffStatus", ""))
                && "行驶就绪".equals(extra.get("parking", ""))) {
            return "";
        }
        // 与 App 首页位置条共用同一份展示名（OdoStore.parkLabel），避免两边显示成两个地方
        return OdoStore.parkLabel(c);
    }

    private static String shortTime(long ts) {
        return new SimpleDateFormat("HH:mm", Locale.US).format(new Date(ts));
    }

    /** 与首页同源：优先近 30 天流式去重样本，不足时回退全历史流式样本 */
    private static EnergyStats.Summary summarizeRecentEnergy(OdoDb db, double soc) {
        long since30 = System.currentTimeMillis() - 30L * 86400_000L;
        EnergyStats.Summary s = EnergyStats.summarize(db.samplesWithSocSince(since30), soc);
        return s.hasEstimate() ? s : EnergyStats.summarize(db.samplesWithSocSince(0L), soc);
    }

    /** 2×3 定位栏宽度有限：去掉门牌号只留路名（青云路88号 → 青云路） */
    private static String compactPlace(String s) {
        if (s == null) return "";
        String t = s.replaceAll("\\s*\\d+号?$", "").trim();
        return t.isEmpty() ? s : t;
    }
}
