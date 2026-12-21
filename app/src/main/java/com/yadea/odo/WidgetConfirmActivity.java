package com.yadea.odo;

import android.app.Activity;
import android.app.Dialog;
import android.os.Bundle;
import android.widget.Toast;

import com.yadea.odo.core.SyncManager;
import com.yadea.odo.core.SyncService;
import com.yadea.odo.core.VehicleSettings;
import com.yadea.odo.data.OdoStore;
import com.yadea.odo.ui.YdSheet;
import com.yadea.odo.widget.OdoWidget;

/**
 * 桌面小部件点击关闭 TCS 时的轻量悬浮底部确认抽屉（仅在车主开启「桌面关闭 TCS 时弹窗确认」时触发）。
 */
public final class WidgetConfirmActivity extends Activity {

    private Dialog dlg;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        overridePendingTransition(0, 0);

        if (OdoStore.mac(this).isEmpty()) {
            OdoWidget.showResult(this, false, "未绑定车辆");
            Toast.makeText(getApplicationContext(), "请先在 App 中绑定车辆", Toast.LENGTH_SHORT).show();
            finishQuietly();
            return;
        }
        if (!SyncService.hasConnectPermission(this)) {
            OdoWidget.showResult(this, false, "需蓝牙权限");
            Toast.makeText(getApplicationContext(), "请先在 App 中授予蓝牙连接权限", Toast.LENGTH_SHORT).show();
            finishQuietly();
            return;
        }

        dlg = new YdSheet(this)
                .icon(R.drawable.ic_tcs_dark, YdSheet.Tone.BRAND)
                .title("关闭 TCS 车身稳定？")
                .message("请确认是否关闭 TCS 车身稳定功能（关闭后湿滑路面加速不再介入防滑辅助）。")
                .cancelButton("取消")
                .primaryButton("确认关闭", () -> {
                    if (SyncManager.get().busy()) {
                        Toast.makeText(getApplicationContext(), "蓝牙正在使用，请稍后再试", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    OdoWidget.showSyncing(this, "正在关闭 TCS…");
                    if (!SyncService.sendWidgetSetting(this, VehicleSettings.TCS, Boolean.FALSE)) {
                        OdoWidget.showResult(this, false, "后台受限");
                        Toast.makeText(getApplicationContext(), "系统限制后台启动，请先打开 App", Toast.LENGTH_SHORT).show();
                    }
                })
                .onDismiss(this::finishQuietly)
                .show();
    }

    private void finishQuietly() {
        if (!isFinishing()) {
            finish();
            overridePendingTransition(0, 0);
        }
    }

    @Override
    protected void onDestroy() {
        if (dlg != null && dlg.isShowing()) dlg.dismiss();
        dlg = null;
        super.onDestroy();
    }
}
