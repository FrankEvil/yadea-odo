package com.yadea.odo.ui;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.yadea.odo.R;
import com.yadea.odo.widget.WidgetAction;

import java.util.ArrayList;
import java.util.List;

/**
 * 全应用统一的 HyperOS 风格悬浮底部抽屉弹窗（零第三方依赖）。
 * 涵盖确认/危险确认、柔橙胶囊单选与菜单、圆角输入框、结构化键值详情卡及小部件 16 项图标网格面板。
 */
public final class YdSheet {

    public enum Tone { BRAND, OK, DANGER, INFO, MUTE }

    public interface IntListener { void onSelect(int index); }
    public interface TextListener { void onConfirm(String text); }
    public interface ActionListener { void onPick(WidgetAction action); }

    private static final class BtnSpec {
        final String label;
        final int bgColor, textColor;
        final Runnable action;

        BtnSpec(String label, int bgColor, int textColor, Runnable action) {
            this.label = label;
            this.bgColor = bgColor;
            this.textColor = textColor;
            this.action = action;
        }
    }

    private final Activity act;
    private final float dp;
    private int iconRes;
    private Tone iconTone = Tone.BRAND;
    private String title = "";
    private String tagText;
    private Tone tagTone = Tone.BRAND;
    private CharSequence topMessage;
    private CharSequence footNote;
    private String formulaText;
    private final List<View> bodyViews = new ArrayList<>();
    private final List<BtnSpec> buttons = new ArrayList<>();
    private EditText focusInput;
    private Runnable dismissListener;

    public YdSheet(Activity activity) {
        this.act = activity;
        this.dp = activity.getResources().getDisplayMetrics().density;
    }

    private int d(float v) { return Math.round(v * dp); }

    private static GradientDrawable roundRect(int fill, float radiusPx, int strokeWidthPx, int strokeColor) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.RECTANGLE);
        g.setColor(fill);
        g.setCornerRadius(radiusPx);
        if (strokeWidthPx > 0) g.setStroke(strokeWidthPx, strokeColor);
        return g;
    }

    private int toneBg(Tone t) {
        switch (t) {
            case OK: return 0xFFE9F9F0;
            case DANGER: return 0xFFFEF3F2;
            case INFO: return 0xFFEFF6FF;
            case MUTE: return 0xFFEEF0F4;
            default: return act.getColor(R.color.brand_soft);
        }
    }

    private int toneFg(Tone t) {
        switch (t) {
            case OK: return act.getColor(R.color.ok);
            case DANGER: return act.getColor(R.color.err);
            case INFO: return 0xFF2563EB;
            case MUTE: return act.getColor(R.color.text2);
            default: return act.getColor(R.color.settings_action);
        }
    }

    public YdSheet title(String title) {
        this.title = title == null ? "" : title;
        return this;
    }

    public YdSheet icon(int drawableRes, Tone tone) {
        this.iconRes = drawableRes;
        this.iconTone = tone == null ? Tone.BRAND : tone;
        return this;
    }

    public YdSheet tag(String text, Tone tone) {
        this.tagText = text;
        this.tagTone = tone == null ? Tone.BRAND : tone;
        return this;
    }

    public YdSheet message(CharSequence msg) {
        this.topMessage = msg;
        return this;
    }

    public YdSheet footNote(CharSequence note) {
        this.footNote = note;
        return this;
    }

    public YdSheet formulaBanner(String formula) {
        this.formulaText = formula;
        return this;
    }

    public YdSheet onDismiss(Runnable listener) {
        this.dismissListener = listener;
        return this;
    }

    /** 添加结构化键值展示卡片（highlightRow >= 0 时对应值使用绿色高亮）。 */
    public YdSheet kvCard(String[] keys, String[] values, int highlightRow) {
        if (keys == null || values == null || keys.length == 0) return this;
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(roundRect(act.getColor(R.color.fill), d(14), 0, 0));
        box.setPadding(d(14), d(11), d(14), d(11));

        int n = Math.min(keys.length, values.length);
        for (int i = 0; i < n; i++) {
            LinearLayout row = new LinearLayout(act);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            if (i > 0) {
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rlp.topMargin = d(8);
                box.addView(row, rlp);
            } else {
                box.addView(row, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }

            TextView tk = new TextView(act);
            tk.setText(keys[i]);
            tk.setTextSize(12.5f);
            tk.setTextColor(act.getColor(R.color.text2));
            row.addView(tk, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView tv = new TextView(act);
            tv.setText(values[i]);
            tv.setTextSize(12.5f);
            tv.setTypeface(Typeface.DEFAULT_BOLD);
            tv.setGravity(Gravity.END);
            tv.setTextColor(i == highlightRow ? act.getColor(R.color.ok) : act.getColor(R.color.text));
            LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            vlp.setMarginStart(d(8));
            row.addView(tv, vlp);
        }
        bodyViews.add(box);
        return this;
    }

    /** 添加 10% 电量区间放电明细卡片列表。 */
    public YdSheet passList(List<String[]> items) {
        if (items == null || items.isEmpty()) return this;
        LinearLayout list = new LinearLayout(act);
        list.setOrientation(LinearLayout.VERTICAL);
        for (int i = 0; i < items.size(); i++) {
            String[] pair = items.get(i);
            LinearLayout row = new LinearLayout(act);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setBackground(roundRect(act.getColor(R.color.fill), d(12), 0, 0));
            row.setPadding(d(13), d(10), d(13), d(10));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) lp.topMargin = d(6);

            TextView km = new TextView(act);
            km.setText(pair[0]);
            km.setTextSize(14);
            km.setTypeface(Typeface.DEFAULT_BOLD);
            km.setTextColor(act.getColor(R.color.text));
            row.addView(km);

            TextView ts = new TextView(act);
            ts.setText(pair.length > 1 ? pair[1] : "");
            ts.setTextSize(11.5f);
            ts.setGravity(Gravity.END);
            ts.setTextColor(act.getColor(R.color.text2));
            row.addView(ts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            list.addView(row, lp);
        }
        bodyViews.add(list);
        return this;
    }

    /** 添加柔橙胶囊单选列表或操作菜单列表（点击即关闭弹窗并触发回调）。 */
    public YdSheet choices(String[] titles, String[] descs, int selectedIndex, boolean radioMode, IntListener onSelect) {
        if (titles == null || titles.length == 0) return this;
        LinearLayout list = new LinearLayout(act);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setTag("CHOICE_CONTAINER");
        for (int i = 0; i < titles.length; i++) {
            final int idx = i;
            boolean sel = (i == selectedIndex);
            LinearLayout item = new LinearLayout(act);
            item.setOrientation(LinearLayout.HORIZONTAL);
            item.setGravity(Gravity.CENTER_VERTICAL);
            item.setPadding(d(14), d(12), d(14), d(12));
            item.setBackground(roundRect(
                    sel ? act.getColor(R.color.brand_soft) : act.getColor(R.color.fill),
                    d(14),
                    sel ? Math.max(1, d(1.3f)) : 0,
                    0x59FF6A00));

            LinearLayout textCol = new LinearLayout(act);
            textCol.setOrientation(LinearLayout.VERTICAL);
            TextView tvTitle = new TextView(act);
            tvTitle.setText(titles[i]);
            tvTitle.setTextSize(14);
            tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
            tvTitle.setTextColor(sel ? act.getColor(R.color.settings_action) : act.getColor(R.color.text));
            textCol.addView(tvTitle);

            if (descs != null && i < descs.length && descs[i] != null && !descs[i].isEmpty()) {
                TextView tvSub = new TextView(act);
                tvSub.setText(descs[i]);
                tvSub.setTextSize(11.5f);
                tvSub.setTextColor(act.getColor(R.color.text3));
                LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                slp.topMargin = d(2);
                textCol.addView(tvSub, slp);
            }
            item.addView(textCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView right = new TextView(act);
            right.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams rlp;
            if (radioMode) {
                rlp = new LinearLayout.LayoutParams(d(20), d(20));
                GradientDrawable dot = new GradientDrawable();
                dot.setShape(GradientDrawable.OVAL);
                if (sel) {
                    dot.setColor(act.getColor(R.color.brand));
                    right.setText("✓");
                    right.setTextSize(11);
                    right.setTypeface(Typeface.DEFAULT_BOLD);
                    right.setTextColor(Color.WHITE);
                } else {
                    dot.setColor(Color.TRANSPARENT);
                    dot.setStroke(Math.max(1, d(1.5f)), 0xFFCBD5E1);
                }
                right.setBackground(dot);
            } else {
                rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                right.setText(sel ? "推荐 ›" : "›");
                right.setTextSize(sel ? 12 : 15);
                right.setTypeface(Typeface.DEFAULT_BOLD);
                right.setTextColor(sel ? act.getColor(R.color.settings_action) : act.getColor(R.color.text3));
            }
            rlp.setMarginStart(d(10));
            item.addView(right, rlp);

            item.setTag(idx);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) lp.topMargin = d(7);
            list.addView(item, lp);
        }
        list.setTag(R.id.content, onSelect);
        bodyViews.add(list);
        return this;
    }

    /** 小部件 4 键专用 16 项分组图标网格面板（6 项基础控车 + 10 项车辆设置一屏快选）。 */
    public YdSheet widgetActionGrid(WidgetAction current, ActionListener onPick) {
        LinearLayout wrap = new LinearLayout(act);
        wrap.setOrientation(LinearLayout.VERTICAL);

        List<WidgetAction> ctrls = new ArrayList<>();
        List<WidgetAction> sets = new ArrayList<>();
        for (WidgetAction a : WidgetAction.values()) {
            if (a.isSetting()) sets.add(a);
            else ctrls.add(a);
        }

        wrap.addView(groupTitle("基础控车（6 项 · 瞬时下发）", 0));
        wrap.addView(buildActionRows(ctrls, current, wrap, onPick));

        wrap.addView(groupTitle("车辆设置（10 项 · 自动读取翻转/切档）", d(11)));
        wrap.addView(buildActionRows(sets, current, wrap, onPick));

        bodyViews.add(wrap);
        return this;
    }

    private TextView groupTitle(String text, int topMargin) {
        TextView tv = new TextView(act);
        tv.setText(text);
        tv.setTextSize(11.5f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setTextColor(act.getColor(R.color.text3));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = topMargin;
        lp.bottomMargin = d(6);
        lp.setMarginStart(d(2));
        tv.setLayoutParams(lp);
        return tv;
    }

    private LinearLayout buildActionRows(List<WidgetAction> items, WidgetAction current,
                                         View rootMarker, ActionListener onPick) {
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        final int cols = 4;
        for (int r = 0; r < items.size(); r += cols) {
            LinearLayout row = new LinearLayout(act);
            row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (r > 0) rlp.topMargin = d(7);

            for (int c = 0; c < cols; c++) {
                int idx = r + c;
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                if (c > 0) clp.setMarginStart(d(7));
                if (idx < items.size()) {
                    final WidgetAction wa = items.get(idx);
                    boolean sel = (wa == current);
                    FrameLayout chip = new FrameLayout(act);
                    chip.setBackground(roundRect(
                            sel ? act.getColor(R.color.brand_soft) : act.getColor(R.color.fill),
                            d(13),
                            sel ? Math.max(1, d(1.5f)) : 0,
                            act.getColor(R.color.brand)));
                    chip.setPadding(d(4), d(9), d(4), d(8));

                    LinearLayout inner = new LinearLayout(act);
                    inner.setOrientation(LinearLayout.VERTICAL);
                    inner.setGravity(Gravity.CENTER);

                    ImageView iv = new ImageView(act);
                    iv.setImageResource(wa.iconRes);
                    iv.setColorFilter(sel ? act.getColor(R.color.brand) : 0xFF1E293B);
                    inner.addView(iv, new LinearLayout.LayoutParams(d(20), d(20)));

                    TextView tv = new TextView(act);
                    tv.setText(wa.shortLabel);
                    tv.setTextSize(11.5f);
                    tv.setSingleLine(true);
                    tv.setEllipsize(TextUtils.TruncateAt.END);
                    tv.setTypeface(sel ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
                    tv.setTextColor(sel ? act.getColor(R.color.settings_action) : act.getColor(R.color.text));
                    LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    tlp.topMargin = d(5);
                    inner.addView(tv, tlp);

                    chip.addView(inner, new FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

                    if (sel) {
                        TextView chk = new TextView(act);
                        chk.setText("✓");
                        chk.setTextSize(9.5f);
                        chk.setTypeface(Typeface.DEFAULT_BOLD);
                        chk.setTextColor(act.getColor(R.color.brand));
                        FrameLayout.LayoutParams klp = new FrameLayout.LayoutParams(
                                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                                Gravity.TOP | Gravity.END);
                        klp.setMarginEnd(d(2));
                        klp.topMargin = -d(4);
                        chip.addView(chk, klp);
                    }

                    chip.setOnClickListener(v -> {
                        Object dlgObj = rootMarker.getTag(R.id.tvTitle);
                        if (dlgObj instanceof Dialog) ((Dialog) dlgObj).dismiss();
                        if (onPick != null) onPick.onPick(wa);
                    });
                    row.addView(chip, clp);
                } else {
                    row.addView(new View(act), clp);
                }
            }
            box.addView(row, rlp);
        }
        return box;
    }

    /** 添加带品牌橙圆角聚焦框与一键清空圆钮的输入框，并返回 EditText。 */
    public EditText addInput(String currentValue, String hint) {
        LinearLayout wrap = new LinearLayout(act);
        wrap.setOrientation(LinearLayout.HORIZONTAL);
        wrap.setGravity(Gravity.CENTER_VERTICAL);
        wrap.setBackground(roundRect(act.getColor(R.color.fill), d(14), Math.max(1, d(1.5f)), act.getColor(R.color.brand)));
        wrap.setPadding(d(14), d(10), d(10), d(10));

        EditText et = new EditText(act);
        et.setBackground(null);
        et.setSingleLine(true);
        et.setHint(hint);
        et.setHintTextColor(act.getColor(R.color.text3));
        et.setTextSize(15);
        et.setTypeface(Typeface.DEFAULT_BOLD);
        et.setTextColor(act.getColor(R.color.text));
        et.setPadding(0, 0, 0, 0);
        String init = currentValue == null ? "" : currentValue;
        et.setText(init);
        et.setSelection(init.length());
        wrap.addView(et, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView clear = new TextView(act);
        clear.setText("×");
        clear.setTextSize(13);
        clear.setTypeface(Typeface.DEFAULT_BOLD);
        clear.setTextColor(Color.WHITE);
        clear.setGravity(Gravity.CENTER);
        GradientDrawable cbg = new GradientDrawable();
        cbg.setShape(GradientDrawable.OVAL);
        cbg.setColor(0xFFD1D5DB);
        clear.setBackground(cbg);
        clear.setOnClickListener(v -> {
            et.setText("");
            et.requestFocus();
        });
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(d(20), d(20));
        clp.setMarginStart(d(8));
        wrap.addView(clear, clp);

        focusInput = et;
        bodyViews.add(wrap);
        return et;
    }

    public YdSheet customView(View view) {
        if (view != null) bodyViews.add(view);
        return this;
    }

    public YdSheet cancelButton(String label) {
        return cancelButton(label, null);
    }

    public YdSheet cancelButton(String label, Runnable onCancel) {
        buttons.add(new BtnSpec(label, 0xFFF1F3F7, 0xFF374151, onCancel));
        return this;
    }

    public YdSheet softButton(String label, Runnable onClick) {
        buttons.add(new BtnSpec(label, act.getColor(R.color.brand_soft), act.getColor(R.color.settings_action), onClick));
        return this;
    }

    public YdSheet primaryButton(String label, Runnable onClick) {
        buttons.add(new BtnSpec(label, act.getColor(R.color.brand), Color.WHITE, onClick));
        return this;
    }

    public YdSheet dangerButton(String label, Runnable onClick) {
        buttons.add(new BtnSpec(label, act.getColor(R.color.err), Color.WHITE, onClick));
        return this;
    }

    public Dialog show() {
        if (act == null || act.isFinishing() || act.isDestroyed()) return null;

        final Dialog dlg = new Dialog(act);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);

        FrameLayout outer = new FrameLayout(act);
        outer.setPadding(d(12), d(12), d(12), d(12));
        outer.setOnClickListener(v -> dlg.cancel());

        LinearLayout sheet = new LinearLayout(act);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setClickable(true);
        sheet.setBackground(roundRect(Color.WHITE, d(26), 0, 0));
        sheet.setElevation(d(10));
        sheet.setPadding(d(18), d(10), d(18), d(18));

        // 1. 顶部拖拽抓手小横条
        View handle = new View(act);
        handle.setBackground(roundRect(0xFFE2E6EE, d(2), 0, 0));
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(d(36), d(4));
        hlp.gravity = Gravity.CENTER_HORIZONTAL;
        hlp.bottomMargin = d(12);
        sheet.addView(handle, hlp);

        // 2. 头部标题栏（微章图标 + 标题 + 右侧状态小胶囊）
        if (!title.isEmpty() || iconRes != 0 || tagText != null) {
            LinearLayout head = new LinearLayout(act);
            head.setOrientation(LinearLayout.HORIZONTAL);
            head.setGravity(Gravity.CENTER_VERTICAL);

            if (iconRes != 0) {
                FrameLayout badge = new FrameLayout(act);
                badge.setBackground(roundRect(toneBg(iconTone), d(10), 0, 0));
                ImageView iv = new ImageView(act);
                iv.setImageResource(iconRes);
                iv.setColorFilter(toneFg(iconTone));
                badge.addView(iv, new FrameLayout.LayoutParams(d(18), d(18), Gravity.CENTER));
                LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(d(32), d(32));
                blp.setMarginEnd(d(9));
                head.addView(badge, blp);
            }

            TextView tvTitle = new TextView(act);
            tvTitle.setText(title);
            tvTitle.setTextSize(17);
            tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
            tvTitle.setTextColor(act.getColor(R.color.text));
            head.addView(tvTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            if (tagText != null && !tagText.isEmpty()) {
                TextView tvTag = new TextView(act);
                tvTag.setText(tagText);
                tvTag.setTextSize(11);
                tvTag.setTypeface(Typeface.DEFAULT_BOLD);
                tvTag.setTextColor(toneFg(tagTone));
                tvTag.setBackground(roundRect(toneBg(tagTone), d(50), 0, 0));
                tvTag.setPadding(d(9), d(3), d(9), d(3));
                LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                tlp.setMarginStart(d(8));
                head.addView(tvTag, tlp);
            }
            sheet.addView(head, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        // 3. 中部自适应限高滚动体
        MaxHeightScrollView scroll = new MaxHeightScrollView(act,
                Math.round(act.getResources().getDisplayMetrics().heightPixels * 0.58f));
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout body = new LinearLayout(act);
        body.setOrientation(LinearLayout.VERTICAL);

        if (topMessage != null && topMessage.length() > 0) {
            TextView tvMsg = new TextView(act);
            tvMsg.setText(topMessage);
            tvMsg.setTextSize(13.5f);
            tvMsg.setTextColor(0xFF4B5563);
            tvMsg.setLineSpacing(0, 1.24f);
            LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            mlp.topMargin = d(6);
            body.addView(tvMsg, mlp);
        }

        if (formulaText != null && !formulaText.isEmpty()) {
            TextView tvFormula = new TextView(act);
            tvFormula.setText(formulaText);
            tvFormula.setTextSize(12);
            tvFormula.setTypeface(Typeface.DEFAULT_BOLD);
            tvFormula.setGravity(Gravity.CENTER);
            tvFormula.setTextColor(act.getColor(R.color.settings_action));
            tvFormula.setBackground(roundRect(act.getColor(R.color.brand_soft), d(12), 0, 0));
            tvFormula.setPadding(d(12), d(9), d(12), d(9));
            LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            flp.topMargin = d(8);
            body.addView(tvFormula, flp);
        }

        for (View v : bodyViews) {
            v.setTag(R.id.tvTitle, dlg);
            if ("CHOICE_CONTAINER".equals(v.getTag()) && v instanceof LinearLayout) {
                LinearLayout list = (LinearLayout) v;
                final IntListener cb = (IntListener) list.getTag(R.id.content);
                for (int i = 0; i < list.getChildCount(); i++) {
                    View child = list.getChildAt(i);
                    final int idx = i;
                    child.setOnClickListener(itemView -> {
                        dlg.dismiss();
                        if (cb != null) cb.onSelect(idx);
                    });
                }
            }
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            blp.topMargin = d(8);
            body.addView(v, blp);
        }

        if (footNote != null && footNote.length() > 0) {
            TextView tvNote = new TextView(act);
            tvNote.setText(footNote);
            tvNote.setTextSize(12);
            tvNote.setTextColor(act.getColor(R.color.text2));
            tvNote.setLineSpacing(0, 1.24f);
            LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            nlp.topMargin = d(8);
            body.addView(tvNote, nlp);
        }

        if (body.getChildCount() > 0) {
            scroll.addView(body);
            sheet.addView(scroll, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        // 4. 底部等宽胶囊大按钮栏
        if (!buttons.isEmpty()) {
            LinearLayout actRow = new LinearLayout(act);
            actRow.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            alp.topMargin = d(15);

            for (int i = 0; i < buttons.size(); i++) {
                final BtnSpec spec = buttons.get(i);
                TextView btn = new TextView(act);
                btn.setText(spec.label);
                btn.setTextSize(14.5f);
                btn.setTypeface(Typeface.DEFAULT_BOLD);
                btn.setTextColor(spec.textColor);
                btn.setGravity(Gravity.CENTER);
                btn.setBackground(roundRect(spec.bgColor, d(14), 0, 0));
                btn.setOnClickListener(v -> {
                    dlg.dismiss();
                    if (spec.action != null) spec.action.run();
                });
                LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, d(44), 1f);
                if (i > 0) blp.setMarginStart(d(10));
                actRow.addView(btn, blp);
            }
            sheet.addView(actRow, alp);
        }

        outer.addView(sheet, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));
        dlg.setContentView(outer);

        if (dismissListener != null) {
            dlg.setOnDismissListener(d -> dismissListener.run());
        }

        Window w = dlg.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setGravity(Gravity.BOTTOM);
            w.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT);
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            w.setDimAmount(0.45f);
            w.setWindowAnimations(R.style.YdSheetAnimation);
            w.setSoftInputMode(focusInput != null
                    ? WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE | WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
                    : WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }

        dlg.show();
        if (focusInput != null) {
            focusInput.post(() -> {
                focusInput.requestFocus();
                InputMethodManager imm = (InputMethodManager) act.getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm != null) imm.showSoftInput(focusInput, InputMethodManager.SHOW_IMPLICIT);
            });
        }
        return dlg;
    }

    private static final class MaxHeightScrollView extends ScrollView {
        private final int maxHeightPx;

        MaxHeightScrollView(Context context, int maxHeightPx) {
            super(context);
            this.maxHeightPx = maxHeightPx;
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int cappedSpec = MeasureSpec.makeMeasureSpec(maxHeightPx, MeasureSpec.AT_MOST);
            super.onMeasure(widthMeasureSpec, cappedSpec);
        }
    }
}
