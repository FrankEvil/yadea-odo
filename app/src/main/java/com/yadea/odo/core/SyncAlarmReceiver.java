package com.yadea.odo.core;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import com.yadea.odo.widget.OdoWidget;

/**
 * 精确闹钟唤醒入口：
 * 在息屏/Doze 下由 AlarmManager 准时唤醒，立即抢占一把短暂 PARTIAL_WAKE_LOCK
 * 再投递给 SyncService，避免从广播唤醒到 BLE 会话启动之间 CPU 重新休眠。
 */
public class SyncAlarmReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null) return;
        // 覆盖安装会终止旧服务。按原有开关恢复调度，并重新绑定桌面控件的点击事件。
        if (intent != null && Intent.ACTION_MY_PACKAGE_REPLACED.equals(intent.getAction())) {
            SyncService.start(context);
            OdoWidget.refresh(context);
            return;
        }
        SyncService.acquireWakeLock(context, 25_000L);
        SyncService.triggerTick(context);
    }
}
