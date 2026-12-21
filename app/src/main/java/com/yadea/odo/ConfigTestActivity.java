package com.yadea.odo;

import android.app.Activity;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.yadea.odo.core.ConfigFrames;
import com.yadea.odo.core.LogBus;
import com.yadea.odo.core.SyncManager;

import java.util.List;

/**
 * 配置指令试验页：把官方 SDK 里的 5A 配置帧逐条列出来，明文 / 加密两种形态各一个按钮。
 * 用途是确认真车接受哪一种（官方代码里两套并存，调用条件被加固字符串挡住）。
 */
public class ConfigTestActivity extends Activity {

    private float dp;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        dp = getResources().getDisplayMetrics().density;

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFFF3F4F6);

        // 顶部返回栏
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(d(8), d(10), d(16), d(8));
        TextView back = new TextView(this);
        back.setText("‹");
        back.setTextSize(26);
        back.setGravity(Gravity.CENTER);
        back.setTextColor(0xFF111318);
        back.setOnClickListener(v -> finish());
        bar.addView(back, new LinearLayout.LayoutParams(d(36), d(36)));
        TextView title = new TextView(this);
        title.setText("配置指令试验");
        title.setTextSize(16);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(0xFF111318);
        bar.addView(title, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(bar);

        // 说明
        TextView note = new TextView(this);
        note.setText("每条配置对应官方 BleScooterControlCommands 的一条定义。"
                + "点「明文」或「加密」下发，看哪一条车真的响应（状态变化即为生效）。"
                + "下发前请确认车已开机且在身边。");
        note.setTextSize(11.5f);
        note.setTextColor(0xFF64748B);
        note.setLineSpacing(d(2), 1f);
        note.setPadding(d(16), d(4), d(16), d(12));
        root.addView(note);

        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(d(12), 0, d(12), d(24));

        List<ConfigFrames.Def> all = ConfigFrames.ALL;
        for (ConfigFrames.Def def : all) {
            list.addView(row(def), rowLp());
        }

        scroll.addView(list);
        root.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);

        // 联调用：adb 直接触发，不必手点
        //   am start -n com.yadea.odo/.ConfigTestActivity --es auto "TCS 关:plain"
        String auto = getIntent() == null ? null : getIntent().getStringExtra("auto");
        if (auto != null && auto.contains(":")) {
            String label = auto.substring(0, auto.lastIndexOf(':'));
            boolean enc = auto.endsWith(":encrypt");
            for (ConfigFrames.Def d : ConfigFrames.ALL) {
                if (d.label.equals(label)) {
                    final ConfigFrames.Def target = d;
                    final boolean e = enc;
                    root.postDelayed(() -> send(target, e), 800L);
                    break;
                }
            }
        }
    }

    private View row(ConfigFrames.Def def) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFFFFFFFF);
        bg.setCornerRadius(d(12));
        box.setBackground(bg);
        box.setPadding(d(12), d(10), d(10), d(10));

        TextView name = new TextView(this);
        name.setText(def.label);
        name.setTextSize(13.5f);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        name.setTextColor(0xFF111318);
        box.addView(name, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        box.addView(btn("明文", def, false));
        box.addView(btn("加密", def, true));
        return box;
    }

    private View btn(String text, ConfigFrames.Def def, boolean encrypt) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(11.5f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setGravity(Gravity.CENTER);
        tv.setTextColor(encrypt ? 0xFFFFFFFF : 0xFF2563EB);
        tv.setBackgroundResource(encrypt ? R.drawable.btn_brand : R.drawable.pill_bg);
        tv.setPadding(d(10), d(5), d(10), d(5));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMarginStart(d(6));
        tv.setLayoutParams(lp);
        tv.setOnClickListener(v -> send(def, encrypt));
        return tv;
    }

    private void send(ConfigFrames.Def def, boolean encrypt) {
        byte[] frame = ConfigFrames.build(def.values, encrypt);
        String shape = encrypt ? "加密" : "明文";
        LogBus.add("CFG", "点击「" + def.label + "」" + shape + " 帧=" + ConfigFrames.hex(frame));
        toast("发送 " + def.label + "（" + shape + "）" + ConfigFrames.hex(frame));
        waitAndSend(def, encrypt, frame, 0);
    }

    /**
     * 后台每 30 秒一次高频同步，点击时很可能正撞上蓝牙会话。
     * 直接拒绝会让用户以为「指令无效」，所以这里排队等空闲（最多 10 秒）。
     */
    private void waitAndSend(ConfigFrames.Def def, boolean encrypt, byte[] frame, int tick) {
        final int MAX_TICK = 20;   // 20 × 500ms = 10 秒
        if (SyncManager.get().busy()) {
            if (tick >= MAX_TICK) {
                LogBus.add("CFG", "蓝牙持续被占用，放弃下发「" + def.label + "」");
                toast("蓝牙一直被占用，请稍后再试");
                return;
            }
            if (tick == 0) {
                LogBus.add("CFG", "蓝牙忙，排队等待空闲");
                toast("等待蓝牙空闲…");
            }
            new android.os.Handler(android.os.Looper.getMainLooper())
                    .postDelayed(() -> waitAndSend(def, encrypt, frame, tick + 1), 500L);
            return;
        }
        LogBus.add("CFG", "开始下发「" + def.label + "」" + (encrypt ? "加密" : "明文"));
        SyncManager.get().command(this, frame, (ok, msg, snap) -> runOnUiThread(() -> {
            if (!ok) {
                LogBus.add("CFG", "下发失败：「" + def.label + "」 " + msg);
                toast("失败：" + msg);
                return;
            }
            LogBus.add("CFG", "下发成功：「" + def.label + "」，2 秒后回读");
            toast(def.label + " 已下发，2 秒后回读车况确认");
            readBackAfterDelay();
        }));
    }

    /** 下发后隔 2 秒回读一次车况，用状态变化判断是否生效 */
    private void readBackAfterDelay() {
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
            if (SyncManager.get().busy()) {
                LogBus.add("CFG", "回读时蓝牙忙，跳过回读");
                return;
            }
            SyncManager.get().sync(this, (ok, msg, snap) -> runOnUiThread(() -> {
                if (ok && snap != null && snap.valid) {
                    LogBus.add("CFG", "回读成功 odo=" + snap.odo + " soc=" + snap.soc);
                    toast("回读成功，去看「车辆」页确认状态有没有变");
                } else {
                    LogBus.add("CFG", "回读失败：" + msg);
                }
            }));
        }, 2000L);
    }

    private int d(float v) { return Math.round(v * dp); }

    private LinearLayout.LayoutParams rowLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = d(8);
        return lp;
    }

    private void toast(String m) { Toast.makeText(this, m, Toast.LENGTH_SHORT).show(); }
}
