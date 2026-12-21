package com.yadea.odo.widget;

import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.widget.Toast;

import com.yadea.odo.core.LogBus;
import com.yadea.odo.core.SyncManager;
import com.yadea.odo.core.SyncService;
import com.yadea.odo.data.OdoStore;

/** A · 里程圆环。所有样式的公开广播只处理桌面生命周期和预览更新。 */
public class OdoWidgetProvider extends AppWidgetProvider {

    /** MIUI/HyperOS 小部件中心曝光时发的刷新广播，基类不处理，这里单独接住 */
    private static final String MIUI_UPDATE = "miui.appwidget.action.APPWIDGET_UPDATE";

    @Override
    public void onReceive(Context c, Intent i) {
        if (i == null || i.getAction() == null) return;
        if (MIUI_UPDATE.equals(i.getAction())) {
            OdoWidget.refresh(c);
        } else {
            super.onReceive(c, i);
        }
    }

    /** 仅接受应用自身创建的显式 PendingIntent，避免公开的桌面入口触发蓝牙操作。 */
    public static final class ActionReceiver extends BroadcastReceiver {
        @Override
        public void onReceive(Context c, Intent i) {
            String act = i.getAction();
            if (OdoWidget.ACTION_PINNED.equals(act)) {
                LogBus.init(c);
                LogBus.add("WIDGET", "已添加到桌面 " + i.getStringExtra(OdoWidget.EXTRA_LABEL));
                OdoWidget.refresh(c);
            } else if (OdoWidget.ACTION_WIDGET_SYNC.equals(act)) {
                handleWidgetSync(c);
            } else if (OdoWidget.ACTION_WIDGET_CMD.equals(act)) {
                int code = i.getIntExtra(OdoWidget.EXTRA_CODE, -1);
                String label = i.getStringExtra(OdoWidget.EXTRA_LABEL);
                if (code >= 0) handleWidgetCmd(c, code, label == null ? "车控" : label);
            } else if (OdoWidget.ACTION_WIDGET_SETTING.equals(act)) {
                WidgetAction wa = WidgetAction.fromName(i.getStringExtra(OdoWidget.EXTRA_ACTION), null);
                if (wa != null && wa.isSetting()) handleWidgetSetting(c, wa);
            }
        }
    }

    private static void handleWidgetSync(Context c) {
        if (!checkPreconditions(c)) return;
        // 0ms 立刻让小部件原地进入转圈同步态，不等蓝牙连接或服务启动
        OdoWidget.showSyncing(c, "同步中…");
        if (SyncManager.get().busy()) return;
        if (!SyncService.syncNow(c)) {
            OdoWidget.showResult(c, false, "后台受限");
            Toast.makeText(c.getApplicationContext(), "系统限制后台启动，请先打开 App 或允许自启动", Toast.LENGTH_SHORT).show();
        }
    }

    private static void handleWidgetCmd(Context c, int code, String label) {
        if (!checkPreconditions(c)) return;
        if (SyncManager.get().busy()) {
            Toast.makeText(c.getApplicationContext(), "蓝牙正在使用，请稍后再试", Toast.LENGTH_SHORT).show();
            return;
        }
        OdoWidget.showSyncing(c, "正在" + label + "…");
        if (!SyncService.sendCommand(c, code, label)) {
            OdoWidget.showResult(c, false, "后台受限");
            Toast.makeText(c.getApplicationContext(), "系统限制后台启动，请先打开 App 或允许自启动", Toast.LENGTH_SHORT).show();
        }
    }

    private static void handleWidgetSetting(Context c, WidgetAction wa) {
        if (!checkPreconditions(c)) return;
        if (SyncManager.get().busy()) {
            Toast.makeText(c.getApplicationContext(), "蓝牙正在使用，请稍后再试", Toast.LENGTH_SHORT).show();
            return;
        }
        String hint = wa == WidgetAction.CLOCK ? "正在校时…" : ("正在设置" + wa.shortLabel + "…");
        OdoWidget.showSyncing(c, hint);
        if (!SyncService.sendWidgetSetting(c, wa.setting, null)) {
            OdoWidget.showResult(c, false, "后台受限");
            Toast.makeText(c.getApplicationContext(), "系统限制后台启动，请先打开 App 或允许自启动", Toast.LENGTH_SHORT).show();
        }
    }

    private static boolean checkPreconditions(Context c) {
        if (OdoStore.mac(c).isEmpty()) {
            OdoWidget.showResult(c, false, "未绑定车辆");
            Toast.makeText(c.getApplicationContext(), "请先在 App 中绑定车辆", Toast.LENGTH_SHORT).show();
            return false;
        }
        if (!SyncService.hasConnectPermission(c)) {
            OdoWidget.showResult(c, false, "需蓝牙权限");
            Toast.makeText(c.getApplicationContext(), "请先在 App 中授予蓝牙连接权限", Toast.LENGTH_SHORT).show();
            return false;
        }
        return true;
    }

    @Override
    public void onUpdate(Context c, AppWidgetManager mgr, int[] ids) {
        OdoWidget.refresh(c);
    }

    @Override
    public void onEnabled(Context c) {
        OdoWidget.refresh(c);
    }
}
