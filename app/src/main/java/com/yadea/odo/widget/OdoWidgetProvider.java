package com.yadea.odo.widget;

import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.content.Intent;

public class OdoWidgetProvider extends AppWidgetProvider {

    /** MIUI/HyperOS 小部件中心曝光时发的刷新广播，基类不处理，这里单独接住 */
    private static final String MIUI_UPDATE = "miui.appwidget.action.APPWIDGET_UPDATE";

    @Override
    public void onReceive(Context c, Intent i) {
        super.onReceive(c, i);
        if (i != null && MIUI_UPDATE.equals(i.getAction())) {
            OdoWidget.refresh(c);
        }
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
