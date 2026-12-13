package com.yadea.odo.widget;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.widget.RemoteViews;

import com.yadea.odo.MainActivity;
import com.yadea.odo.R;
import com.yadea.odo.core.TtpParser;
import com.yadea.odo.data.OdoDb;
import com.yadea.odo.data.OdoStore;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** 小部件渲染：只读本地缓存，永不发起连接。 */
public final class OdoWidget {

    private OdoWidget() {}

    /**
     * 通过系统「钉选小部件」流程把小部件加到桌面。
     * 走 AppWidgetManager.requestPinAppWidget，MIUI 会弹确认框，
     * 不受「小部件面板隐藏侧载 App」限制。
     * 返回 false 表示系统不支持或已拒绝。
     */
    public static boolean pinToDesktop(Context c) {
        AppWidgetManager mgr = AppWidgetManager.getInstance(c);
        if (android.os.Build.VERSION.SDK_INT < 26) return false;
        if (!mgr.isRequestPinAppWidgetSupported()) return false;
        android.content.ComponentName cn =
                new android.content.ComponentName(c.getPackageName(),
                        "com.yadea.odo.widget.OdoWidgetProvider");
        // 点击确认后回调刷新
        android.app.PendingIntent success = android.app.PendingIntent.getBroadcast(
                c, 99,
                new android.content.Intent(c, OdoWidgetProvider.class)
                        .setAction(android.appwidget.AppWidgetManager.ACTION_APPWIDGET_UPDATE),
                android.app.PendingIntent.FLAG_UPDATE_CURRENT | android.app.PendingIntent.FLAG_IMMUTABLE);
        try {
            return mgr.requestPinAppWidget(cn, null, success);
        } catch (Exception e) {
            return mgr.requestPinAppWidget(cn, null, null);
        }
    }

    public static void refresh(Context c) {
        AppWidgetManager mgr = AppWidgetManager.getInstance(c);
        ComponentName cn = new ComponentName(c, OdoWidgetProvider.class);
        int[] ids = mgr.getAppWidgetIds(cn);
        for (int id : ids) render(c, mgr, id);
    }

    private static void render(Context c, AppWidgetManager mgr, int id) {
        OdoStore.Snap s = OdoStore.read(c);
        RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.widget_odo);

        v.setTextViewText(R.id.wName, OdoStore.name(c));

        if (s.valid) {
            v.setTextViewText(R.id.wOdo, String.format(Locale.US, "%.1f", s.odo));
            // 电量这一包没带时沿用上次的值；从来没有过、以及还没读出来的续航，都显示 --
            v.setTextViewText(R.id.wSoc, s.soc == TtpParser.UNKNOWN ? "--" : (int) s.soc + "%");
            v.setTextViewText(R.id.wRange, s.range == TtpParser.UNKNOWN ? "--"
                    : String.format(Locale.US, "%.0fkm", s.range));
            double today = OdoDb.get(c).todayDelta();
            v.setTextViewText(R.id.wDelta, today > 0.05
                    ? String.format(Locale.US, "今日 +%.1f", today) : "");
            v.setTextViewText(R.id.wTime, new SimpleDateFormat("HH:mm", Locale.US)
                    .format(new Date(s.time)));
            long min = (System.currentTimeMillis() - s.time) / 60000;
            v.setTextViewText(R.id.wState,
                    min < 1 ? "刚刚" : (min < 60 ? min + " 分钟前" : (min / 60) + " 小时前"));
        } else {
            v.setTextViewText(R.id.wOdo, "--");
            v.setTextViewText(R.id.wSoc, "--");
            v.setTextViewText(R.id.wRange, "--");
            v.setTextViewText(R.id.wDelta, "");
            v.setTextViewText(R.id.wTime, "--:--");
            v.setTextViewText(R.id.wState, "点我同步");
        }

        // 点任意位置打开 App，由用户在 App 内确认同步
        Intent open = new Intent(c, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(c, 1, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        v.setOnClickPendingIntent(R.id.wRoot, pi);
        v.setOnClickPendingIntent(R.id.wOdo, pi);
        v.setOnClickPendingIntent(R.id.wRefresh, pi);
        v.setOnClickPendingIntent(R.id.wState, pi);

        mgr.updateAppWidget(id, v);
    }
}
