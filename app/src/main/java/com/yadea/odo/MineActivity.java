package com.yadea.odo;

import com.yadea.odo.core.SyncService;
import com.yadea.odo.core.TtpParser;
import com.yadea.odo.data.OdoDb;
import com.yadea.odo.data.OdoStore;
import com.yadea.odo.data.TtpData;
import com.yadea.odo.ui.BasePage;
import com.yadea.odo.ui.RowBuilder;
import com.yadea.odo.ui.YdSheet;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public class MineActivity extends BasePage {

    private static final int REQUEST_NOTIFICATIONS = 7;

    @Override
    protected String title() { return "我的"; }

    @Override
    protected void build(RowBuilder rb, TtpData data) {
        rb.section("车辆");
        rb.card();
        rb.row("名称", OdoStore.name(this));
        rb.row("地址", OdoStore.mac(this).isEmpty() ? "未绑定" : OdoStore.mac(this),
                getColor(com.yadea.odo.R.color.text3));
        rb.row("VIN", data.get("vin", "--"));
        rb.row("型号", data.get("modelName", "--"));
        rb.row("产品型号", data.get("productModel", "--"));
        rb.row("软件版本", data.get("swPrimary", "--") + " / " + data.get("swSecondary", "--"));
        rb.row("协议版本", data.get("protocolVersion", "--"));
        rb.row("IoT 模块", data.get("iotStatus"), getColor(com.yadea.odo.R.color.text3));

        rb.section("桌面");
        rb.card();
        rb.row("桌面小部件", "样式 · 配色 · 4 键自定义 ›", getColor(com.yadea.odo.R.color.brand),
                v -> startActivity(new android.content.Intent(this, WidgetPickerActivity.class)));

        rb.section("数据");
        rb.card();
        int n = OdoDb.get(this).count();
        long last = OdoStore.read(this).time;
        rb.row("历史记录", n + " 条");
        rb.row("最近同步", last > 0
                ? new SimpleDateFormat("MM-dd HH:mm", Locale.US).format(new Date(last)) : "从未同步");
        rb.row("导出 CSV", "›", getColor(com.yadea.odo.R.color.brand), v -> exportCsv());
        rb.row("清空历史", "›", getColor(com.yadea.odo.R.color.err), v -> clearHistory());

        rb.section("同步");
        rb.card();
        rb.switchRow("自动同步", OdoStore.autoSync(this), v -> {
            OdoStore.setAutoSync(this, !OdoStore.autoSync(this));
            if (OdoStore.autoSync(this)) SyncService.start(this); else SyncService.stop(this);
            rebuild();
        });
        rb.row("同步间隔", OdoStore.intervalMin(this) + " 分钟", getColor(com.yadea.odo.R.color.brand),
                v -> pickInterval());
        rb.switchRow("失败自动降频", OdoStore.backoff(this), v -> {
            OdoStore.setBackoff(this, !OdoStore.backoff(this));
            rebuild();
        });
        boolean visible = OdoStore.notify(this) && notificationsAllowed();
        rb.switchRow("通知栏显示里程和电量", visible, v -> {
            if (!visible && android.os.Build.VERSION.SDK_INT >= 33 && !notificationsAllowed()) {
                requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, REQUEST_NOTIFICATIONS);
                return;
            }
            OdoStore.setNotify(this, !visible);
            rebuild();
        });

        rb.section("调试");
        rb.card();
        rb.row("协议参数", com.yadea.odo.core.Protocol.status(), getColor(com.yadea.odo.R.color.brand),
                v -> startActivity(new android.content.Intent(this, DebugActivity.class)));

        rb.section("关于");
        rb.card();
        rb.row("版本", "1.0.0", getColor(com.yadea.odo.R.color.text3));
        rb.row("数据来源", "车机 BLE 本地读取", getColor(com.yadea.odo.R.color.text3));
    }

    private boolean notificationsAllowed() {
        return android.os.Build.VERSION.SDK_INT < 33 ||
                checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                        == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code != REQUEST_NOTIFICATIONS) return;
        boolean allowed = notificationsAllowed();
        OdoStore.setNotify(this, allowed);
        if (!allowed) toast("通知未授权，仍可在应用内查看车况");
        rebuild();
    }

    /** CSV 里的一列：没读出来的值（TtpParser.UNKNOWN）留空，不写成 -1 */
    private static String csvNum(double v) {
        if (v == com.yadea.odo.core.TtpParser.UNKNOWN) return "";
        return String.format(Locale.US, "%.1f", v);
    }

    /** 导出全部历史为 CSV，写到应用外部目录后拉起分享 */
    private void exportCsv() {
        java.util.List<com.yadea.odo.data.OdoDb.Row> rows = com.yadea.odo.data.OdoDb.get(this).latest(10000);
        if (rows.isEmpty()) { toast("暂无数据"); return; }
        StringBuilder sb = new StringBuilder();
        sb.append("时间,总里程km,电量%,续航km,本次里程km,速度km/h\n");
        java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US);
        for (int i = rows.size() - 1; i >= 0; i--) {
            com.yadea.odo.data.OdoDb.Row r = rows.get(i);
            sb.append(f.format(new java.util.Date(r.ts))).append(',')
              .append(String.format(java.util.Locale.US, "%.1f", r.odo)).append(',')
              .append(csvNum(r.soc)).append(',')
              .append(csvNum(r.range)).append(',')
              .append(csvNum(r.trip)).append(',')
              .append(csvNum(TtpParser.recordedSpeed(r.raw, r.speed))).append('\n');
        }
        try {
            java.io.File dir = getExternalFilesDir(null);
            if (dir == null) dir = getFilesDir();
            java.io.File out = new java.io.File(dir, "yadea_odo.csv");
            java.io.FileWriter w = new java.io.FileWriter(out);
            w.write(sb.toString());
            w.close();
            toast("已导出 " + rows.size() + " 条到\n" + out.getAbsolutePath());
        } catch (Exception e) {
            toast("导出失败：" + e.getMessage());
        }
    }

    private void pickInterval() {
        final int[] opts = {15, 30, 60};
        String[] labels = {"15 分钟", "30 分钟（默认）", "60 分钟"};
        String[] descs = {
                "驻车期间较快感知电量变化",
                "日常停放省电均衡档位",
                "长时间停放极低功耗值守"
        };
        int cur = 1;
        for (int i = 0; i < opts.length; i++) if (opts[i] == OdoStore.intervalMin(this)) cur = i;
        new YdSheet(this)
                .title("关机状态常规同步间隔")
                .choices(labels, descs, cur, true, which -> {
                    OdoStore.setIntervalMin(this, opts[which]);
                    rebuild();
                })
                .cancelButton("取消")
                .show();
    }

    private void clearHistory() {
        new YdSheet(this)
                .icon(com.yadea.odo.R.drawable.ic_trash_dark, YdSheet.Tone.DANGER)
                .title("清空全部历史记录？")
                .message("将永久删除本地数据库保存的全部 " + OdoDb.get(this).count() + " 条里程快照、能耗周期与骑行轨迹，此操作不可恢复。")
                .cancelButton("取消")
                .dangerButton("确认清空", () -> {
                    getApplicationContext().deleteDatabase("odo.db");
                    toast("已清空");
                    rebuild();
                })
                .show();
    }

    private void rebuild() { rebuildPage(); refreshBadge(); }
}
