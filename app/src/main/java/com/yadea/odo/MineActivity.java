package com.yadea.odo;

import com.yadea.odo.core.SyncService;
import com.yadea.odo.data.OdoDb;
import com.yadea.odo.data.OdoStore;
import com.yadea.odo.data.TtpData;
import com.yadea.odo.ui.BasePage;
import com.yadea.odo.ui.RowBuilder;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public class MineActivity extends BasePage {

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
        rb.row("IoT 模块", data.get("iotStatus", "未配备"), getColor(com.yadea.odo.R.color.text3));

        rb.section("桌面");
        rb.card();
        rb.row("添加到桌面小部件", "›", getColor(com.yadea.odo.R.color.brand), v -> {
            boolean ok = com.yadea.odo.widget.OdoWidget.pinToDesktop(this);
            toast(ok ? "请在弹窗中确认添加" : "当前桌面不支持自动添加");
        });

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
        rb.switchRow("自动同步", OdoStore.autoSync(this), true, v -> {
            OdoStore.setAutoSync(this, !OdoStore.autoSync(this));
            if (OdoStore.autoSync(this)) SyncService.start(this); else SyncService.stop(this);
            rebuild();
        });
        rb.row("同步间隔", OdoStore.intervalMin(this) + " 分钟", getColor(com.yadea.odo.R.color.brand),
                v -> pickInterval());
        rb.switchRow("失败自动降频", OdoStore.backoff(this), true, v -> {
            OdoStore.setBackoff(this, !OdoStore.backoff(this));
            rebuild();
        });
        rb.switchRow("通知栏", OdoStore.notify(this), true, v -> {
            OdoStore.setNotify(this, !OdoStore.notify(this));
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

    /** CSV 里的一列：没读出来的值（TtpParser.UNKNOWN）留空，不写成 -1 */
    private static String csvNum(double v, int decimals) {
        if (v == com.yadea.odo.core.TtpParser.UNKNOWN) return "";
        return String.format(java.util.Locale.US, "%." + decimals + "f", v);
    }

    /** 导出全部历史为 CSV，写到应用外部目录后拉起分享 */
    private void exportCsv() {
        java.util.List<com.yadea.odo.data.OdoDb.Row> rows = com.yadea.odo.data.OdoDb.get(this).latest(10000);
        if (rows.isEmpty()) { toast("暂无数据"); return; }
        StringBuilder sb = new StringBuilder();
        sb.append("时间,总里程km,电量%,续航km,本次里程km,速度kmh\n");
        java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US);
        for (int i = rows.size() - 1; i >= 0; i--) {
            com.yadea.odo.data.OdoDb.Row r = rows.get(i);
            sb.append(f.format(new java.util.Date(r.ts))).append(',')
              .append(String.format(java.util.Locale.US, "%.1f", r.odo)).append(',')
              .append(csvNum(r.soc, 0)).append(',')
              .append(csvNum(r.range, 0)).append(',')
              .append(csvNum(r.trip, 1)).append(',')
              .append(csvNum(r.speed, 0)).append('\n');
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
        String[] labels = {"15 分钟", "30 分钟", "60 分钟"};
        int cur = 1;
        for (int i = 0; i < opts.length; i++) if (opts[i] == OdoStore.intervalMin(this)) cur = i;
        new android.app.AlertDialog.Builder(this)
                .setTitle("同步间隔")
                .setSingleChoiceItems(labels, cur, (d, which) -> {
                    OdoStore.setIntervalMin(this, opts[which]);
                    d.dismiss();
                    SyncService.stop(this);
                    SyncService.start(this);
                    rebuild();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void clearHistory() {
        new android.app.AlertDialog.Builder(this)
                .setTitle("清空历史")
                .setMessage("会删除全部 " + OdoDb.get(this).count() + " 条记录，不可恢复。")
                .setPositiveButton("清空", (d, w) -> {
                    getApplicationContext().deleteDatabase("odo.db");
                    toast("已清空");
                    rebuild();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** 重新构建页面（设置变更后） */
    private void rebuild() {
        content.removeAllViews();
        rb = new RowBuilder(this, content);
        build(rb, TtpStore2());
        refreshBadge();
    }

    private TtpData TtpStore2() {
        return com.yadea.odo.data.TtpStore.read(this);
    }
}
