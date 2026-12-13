package com.yadea.odo.ui;

import android.app.Activity;
import android.os.Bundle;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.yadea.odo.R;
import com.yadea.odo.data.OdoStore;
import com.yadea.odo.data.TtpData;
import com.yadea.odo.data.TtpStore;

/** 二级页基类：统一标题栏、连接徽标、内容构建。 */
public abstract class BasePage extends Activity {

    protected LinearLayout content;
    protected RowBuilder rb;
    protected TtpData data;
    protected TextView tvBadge;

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
        refreshBadge();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshBadge();
    }

    /** 数据变了之后重新生成页面内容。名字不叫 rebuild，因为「记录」「我的」两页各有自己的 rebuild */
    protected void rebuildPage() {
        content.removeAllViews();
        data = TtpStore.read(this);
        rb = new RowBuilder(this, content);
        build(rb, data);
    }

    protected void refreshBadge() {
        boolean conn = "已连接".equals(OdoStore.state(this));
        tvBadge.setText(conn ? "● 已连接" : "● 未连接");
        tvBadge.setBackgroundResource(conn ? R.drawable.pill_ok : R.drawable.pill_bg);
        tvBadge.setTextColor(getColor(conn ? R.color.ok : R.color.brand));
    }

    protected void toast(String m) {
        android.widget.Toast.makeText(this, m, android.widget.Toast.LENGTH_SHORT).show();
    }
}
