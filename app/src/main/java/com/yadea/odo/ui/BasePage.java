package com.yadea.odo.ui;

import android.app.Activity;
import android.os.Bundle;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.yadea.odo.R;
import com.yadea.odo.data.OdoStore;
import com.yadea.odo.data.TtpData;
import com.yadea.odo.data.TtpStore;

/** 二级页基类：统一标题栏、同步徽标、内容构建。 */
public abstract class BasePage extends Activity {

    protected LinearLayout content;
    protected RowBuilder rb;
    protected TtpData data;
    protected TextView tvBadge;
    private final SnapshotUi.Observer observer = new SnapshotUi.Observer(this::onStoreChanged);

    protected abstract String title();

    protected abstract void build(RowBuilder rb, TtpData data);

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_page);

        content = findViewById(R.id.content);
        tvBadge = findViewById(R.id.tvBadge);
        ((TextView) findViewById(R.id.tvTitle)).setText(title());
        findViewById(R.id.btnBack).setOnClickListener(v -> finish());

        data = TtpStore.read(this);
        rb = new RowBuilder(this, content);
        build(rb, data);
    }

    @Override
    protected void onResume() {
        super.onResume();
        observer.start(this);
    }

    @Override
    protected void onPause() {
        observer.stop(this);
        super.onPause();
    }

    protected void onStoreChanged() {
        refreshBadge();
    }

    /** 数据变化后重新生成页面内容。 */
    protected void rebuildPage() {
        content.removeAllViews();
        data = TtpStore.read(this);
        rb = new RowBuilder(this, content);
        build(rb, data);
    }

    protected void refreshBadge() {
        SnapshotUi.Status status = SnapshotUi.status(this, OdoStore.read(this));
        SnapshotUi.badge(tvBadge, status, status.label);
    }

    protected void toast(String m) {
        android.widget.Toast.makeText(this, m, android.widget.Toast.LENGTH_SHORT).show();
    }
}
