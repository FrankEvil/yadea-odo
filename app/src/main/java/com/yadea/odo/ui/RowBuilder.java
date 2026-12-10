package com.yadea.odo.ui;

import android.content.Context;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.yadea.odo.R;

/** 用代码拼装分组列表，避免为每个页面写大量 XML。 */
public class RowBuilder {

    private final Context ctx;
    private final LinearLayout root;
    private final float dp;

    public RowBuilder(Context c, LinearLayout root) {
        this.ctx = c;
        this.root = root;
        this.dp = c.getResources().getDisplayMetrics().density;
    }

    private int d(float v) { return (int) (v * dp + .5f); }

    public RowBuilder section(String title) {
        TextView t = new TextView(ctx);
        t.setText(title);
        t.setTextSize(12);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(ctx.getColor(R.color.text3));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(d(6), d(16), d(6), d(8));
        t.setLayoutParams(lp);
        root.addView(t);
        return this;
    }

    public LinearLayout card() {
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.card_bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        card.setLayoutParams(lp);
        root.addView(card);
        return card;
    }

    /** 一行：左标签，右值 */
    public RowBuilder row(String label, String value) {
        return row(label, value, null, null);
    }

    public RowBuilder row(String label, String value, Integer valueColor) {
        return row(label, value, valueColor, null);
    }

    public RowBuilder row(String label, String value, Integer valueColor, View.OnClickListener onClick) {
        LinearLayout card = lastCard();
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(d(16), d(15), d(16), d(15));
        row.setBackground(null);

        TextView l = new TextView(ctx);
        l.setText(label);
        l.setTextSize(14);
        l.setTextColor(ctx.getColor(R.color.text));
        row.addView(l, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView v = new TextView(ctx);
        v.setText(value == null ? "--" : value);
        v.setTextSize(13);
        v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setTextColor(valueColor != null ? valueColor : ctx.getColor(R.color.text2));
        row.addView(v);

        if (onClick != null) row.setOnClickListener(onClick);
        card.addView(row);
        addDivider(card);
        return this;
    }

    /** 带开关的一行 */
    public RowBuilder switchRow(String label, boolean on, boolean enabled, View.OnClickListener l) {
        LinearLayout card = lastCard();
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(d(16), d(13), d(16), d(13));

        TextView t = new TextView(ctx);
        t.setText(label);
        t.setTextSize(14);
        t.setTextColor(ctx.getColor(enabled ? R.color.text : R.color.text3));
        row.addView(t, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        Switch sw = new Switch(ctx);
        sw.setChecked(on);
        sw.setEnabled(enabled);
        sw.setOnCheckedChangeListener(checked -> { if (l != null) l.onClick(sw); });
        row.addView(sw);

        card.addView(row);
        addDivider(card);
        return this;
    }

    /** 分段选择 */
    public RowBuilder segRow(String label, String[] options, int selected, SegListener l) {
        LinearLayout card = lastCard();

        TextView t = new TextView(ctx);
        t.setText(label);
        t.setTextSize(12);
        t.setTextColor(ctx.getColor(R.color.text3));
        t.setPadding(d(16), d(13), d(16), d(6));
        card.addView(t);

        LinearLayout seg = new LinearLayout(ctx);
        seg.setOrientation(LinearLayout.HORIZONTAL);
        seg.setPadding(d(16), 0, d(16), d(14));

        for (int i = 0; i < options.length; i++) {
            final int idx = i;
            TextView o = new TextView(ctx);
            o.setText(options[i]);
            o.setTextSize(12);
            o.setGravity(Gravity.CENTER);
            o.setPadding(0, d(8), 0, d(8));
            o.setBackgroundResource(idx == selected ? R.drawable.seg_on : R.drawable.seg_off);
            o.setTextColor(ctx.getColor(idx == selected ? R.color.text : R.color.text2));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            lp.setMargins(d(2), 0, d(2), 0);
            o.setLayoutParams(lp);
            o.setOnClickListener(v -> { if (l != null) l.onSelect(idx); });
            seg.addView(o);
        }

        card.addView(seg);
        return this;
    }

    public interface SegListener { void onSelect(int index); }

    private LinearLayout lastCard() {
        int n = root.getChildCount();
        for (int i = n - 1; i >= 0; i--) {
            View v = root.getChildAt(i);
            if (v instanceof LinearLayout && v.getBackground() != null) return (LinearLayout) v;
        }
        return card();
    }

    private void addDivider(LinearLayout card) {
        View line = new View(ctx);
        line.setBackgroundColor(ctx.getColor(R.color.line));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, d(0.5f)));
        lp.setMargins(d(16), 0, d(16), 0);
        line.setLayoutParams(lp);
        card.addView(line);
    }

    /** 简单的 Switch，避免依赖 AndroidX */
    public static class Switch extends View {

        public interface OnChange { void onChange(boolean checked); }

        private boolean checked;
        private OnChange onChange;
        private final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);

        public Switch(Context c) {
            super(c);
            setMinimumWidth((int) (46 * c.getResources().getDisplayMetrics().density));
            setMinimumHeight((int) (27 * c.getResources().getDisplayMetrics().density));
        }

        public void setChecked(boolean b) { checked = b; invalidate(); }
        public boolean isChecked() { return checked; }
        public void setEnabled(boolean b) { super.setEnabled(b); invalidate(); }
        public void setOnCheckedChangeListener(OnChange l) { this.onChange = l; }

        @Override
        public boolean onTouchEvent(android.view.MotionEvent e) {
            if (!isEnabled()) return false;
            if (e.getAction() == android.view.MotionEvent.ACTION_UP) {
                checked = !checked;
                invalidate();
                if (onChange != null) onChange.onChange(checked);
                return true;
            }
            return true;
        }

        @Override
        protected void onDraw(android.graphics.Canvas canvas) {
            float w = getWidth(), h = getHeight();
            float r = h / 2f;
            p.setColor(isEnabled() && checked ? getContext().getColor(R.color.brand) : 0xFFE3E5EA);
            canvas.drawRoundRect(0, 0, w, h, r, r, p);
            p.setColor(0xFFFFFFFF);
            float cx = isEnabled() && checked ? w - r : r;
            canvas.drawCircle(cx, r, r - 3 * getResources().getDisplayMetrics().density, p);
        }
    }
}
