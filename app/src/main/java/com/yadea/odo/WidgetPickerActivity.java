package com.yadea.odo;

import android.app.Activity;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.RemoteViews;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import com.yadea.odo.data.BikeImageStore;
import com.yadea.odo.ui.YdSheet;
import com.yadea.odo.widget.OdoWidget;
import com.yadea.odo.widget.WidgetAction;
import com.yadea.odo.widget.WidgetTheme;

/** 同一份本地快照预览所有桌面样式，点击卡片只选样式。 */
public class WidgetPickerActivity extends Activity {

    private static final class Option {
        final int style, title, description;
        final String size;

        Option(int style, int title, int description) {
            this.style = style;
            this.title = title;
            this.description = description;
            size = isTall() ? "2×3" : style == OdoWidget.STYLE_MINI ? "2×2" : "4×2";
        }

        boolean isTall() {
            return style == OdoWidget.STYLE_TALL || style == OdoWidget.STYLE_POSTER;
        }
    }

    private static final Option[] OPTIONS = {
            new Option(OdoWidget.STYLE_RING, R.string.widget_ring_label, R.string.widget_ring_desc),
            new Option(OdoWidget.STYLE_BAR, R.string.widget_bar_label, R.string.widget_bar_desc),
            new Option(OdoWidget.STYLE_CREAM, R.string.widget_cream_label, R.string.widget_cream_desc),
            new Option(OdoWidget.STYLE_NIGHT, R.string.widget_night_label, R.string.widget_night_desc),
            new Option(OdoWidget.STYLE_TALL, R.string.widget_tall_label, R.string.widget_tall_desc),
            new Option(OdoWidget.STYLE_POSTER, R.string.widget_poster_label, R.string.widget_poster_desc),
            new Option(OdoWidget.STYLE_MINI, R.string.widget_mini_label, R.string.widget_mini_desc)
    };

    private static final int REQ_PICK_IMAGE = 11;
    private static final String STATE_STYLE = "selectedStyle";

    private int selected;
    private final LinearLayout[] itemBoxes = new LinearLayout[OPTIONS.length];
    private final TextView[] checkBadges = new TextView[OPTIONS.length];
    private final View[] previewViews = new View[OPTIONS.length];
    private final ImageView[] slotIcons = new ImageView[WidgetAction.SLOT_COUNT];
    private final TextView[] slotNames = new TextView[WidgetAction.SLOT_COUNT];
    private TextView btnResetSlots;
    private TextView btnAdd;
    private float dp;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        dp = getResources().getDisplayMetrics().density;
        applyLightBars();

        // 柔和浅渐变背景，模拟小米桌面预览氛围
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{0xFFEEF3FA, 0xFFF7F4F0, 0xFFEAF0F9});
        root.setBackground(bg);

        // 顶部栏
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(d(12), d(12), d(16), d(8));

        TextView back = new TextView(this);
        back.setText("‹");
        back.setContentDescription("返回");
        back.setTextSize(26);
        back.setGravity(Gravity.CENTER);
        back.setTextColor(getColor(R.color.text));
        back.setOnClickListener(v -> finish());
        header.addView(back, new LinearLayout.LayoutParams(d(36), d(36)));

        LinearLayout titleBox = new LinearLayout(this);
        titleBox.setOrientation(LinearLayout.VERTICAL);
        TextView title = new TextView(this);
        title.setText("桌面小部件");
        title.setTextSize(19);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(getColor(R.color.text));
        titleBox.addView(title);
        TextView sub = new TextView(this);
        sub.setText("配色与 4 个快捷按钮修改后自动同步至桌面");
        sub.setTextSize(11);
        sub.setTextColor(getColor(R.color.text2));
        titleBox.addView(sub);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        tlp.setMarginStart(d(4));
        header.addView(titleBox, tlp);

        TextView btnPhoto = new TextView(this);
        btnPhoto.setText("换车图");
        btnPhoto.setTextSize(12);
        btnPhoto.setTypeface(Typeface.DEFAULT_BOLD);
        btnPhoto.setTextColor(getColor(R.color.brand));
        btnPhoto.setBackgroundResource(R.drawable.pill_bg);
        btnPhoto.setPadding(d(12), d(6), d(12), d(6));
        btnPhoto.setOnClickListener(v -> onChangeImage());
        header.addView(btnPhoto);
        root.addView(header);

        // 配色固定在列表上方，浏览任意一款时都能直接切换、对比。
        root.addView(createThemeSelector());

        // 中部可滚动预览列表（首卡为 4 个快捷按钮自定义与 TCS 确认开关）
        ScrollView scroll = new ScrollView(this);
        scroll.setId(android.R.id.list);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(d(16), d(10), d(16), d(20));

        list.addView(createSlotCustomizerCard());

        RemoteViews[] previews = buildPreviews();
        int savedStyle = b == null ? OdoWidget.STYLE_RING : b.getInt(STATE_STYLE, OdoWidget.STYLE_RING);
        for (int i = 0; i < OPTIONS.length; i++) {
            final int idx = i;
            Option option = OPTIONS[i];
            if (option.style == savedStyle) selected = i;
            LinearLayout wrapper = new LinearLayout(this);
            wrapper.setOrientation(LinearLayout.VERTICAL);
            wrapper.setPadding(d(12), d(12), d(12), d(14));
            wrapper.setOnClickListener(v -> select(idx));
            LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            wlp.topMargin = d(14);

            // 卡片头：标题 + 尺寸 + 选中勾
            LinearLayout headRow = new LinearLayout(this);
            headRow.setOrientation(LinearLayout.HORIZONTAL);
            headRow.setGravity(Gravity.CENTER_VERTICAL);

            TextView tvName = new TextView(this);
            tvName.setText(option.title);
            tvName.setTextSize(14);
            tvName.setTypeface(Typeface.DEFAULT_BOLD);
            tvName.setTextColor(getColor(R.color.text));
            headRow.addView(tvName);

            TextView tvSize = new TextView(this);
            tvSize.setText(option.size);
            tvSize.setTextSize(11);
            tvSize.setTypeface(Typeface.DEFAULT_BOLD);
            tvSize.setTextColor(getColor(R.color.text2));
            tvSize.setBackgroundResource(R.drawable.pill_mute);
            tvSize.setPadding(d(8), d(2), d(8), d(2));
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            slp.setMarginStart(d(8));
            headRow.addView(tvSize, slp);

            View spacer = new View(this);
            headRow.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));

            TextView chk = new TextView(this);
            chk.setGravity(Gravity.CENTER);
            chk.setTextSize(12);
            chk.setTypeface(Typeface.DEFAULT_BOLD);
            headRow.addView(chk, new LinearLayout.LayoutParams(d(22), d(22)));
            checkBadges[i] = chk;
            wrapper.addView(headRow);

            // 说明
            TextView tvDesc = new TextView(this);
            tvDesc.setText(option.description);
            tvDesc.setTextSize(11);
            tvDesc.setTextColor(getColor(R.color.text2));
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            dlp.topMargin = d(4);
            dlp.bottomMargin = d(12);
            wrapper.addView(tvDesc, dlp);

            // 真实小部件预览容器（所见即所得，留出投影空间不裁切）
            wrapper.setClipChildren(false);
            wrapper.setClipToPadding(false);
            FrameLayout stage = new PreviewStage(option);
            stage.setClipChildren(false);
            stage.setClipToPadding(false);
            stage.setPadding(d(2), d(2), d(2), d(6));
            View preview = previews[i].apply(this, stage);
            previewViews[i] = preview;
            preview.setElevation(d(3));
            stage.addView(preview, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            wrapper.addView(stage);

            itemBoxes[i] = wrapper;
            list.addView(wrapper, wlp);
        }

        scroll.addView(list);
        root.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        // 底部操作栏（仿小米「添加到桌面」主按钮）
        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.VERTICAL);
        bottom.setBackgroundColor(0xE6FFFFFF);
        bottom.setPadding(d(20), d(12), d(20), d(18));

        btnAdd = new TextView(this);
        btnAdd.setGravity(Gravity.CENTER);
        btnAdd.setTextSize(15);
        btnAdd.setTypeface(Typeface.DEFAULT_BOLD);
        btnAdd.setTextColor(0xFFFFFFFF);
        btnAdd.setBackgroundResource(R.drawable.btn_brand);
        btnAdd.setPadding(0, d(14), 0, d(14));
        btnAdd.setOnClickListener(v -> pinSelected());
        bottom.addView(btnAdd, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        root.addView(bottom);
        setContentView(root);
        select(selected);
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt(STATE_STYLE, OPTIONS[selected].style);
    }

    private RadioGroup createThemeSelector() {
        WidgetTheme current = WidgetTheme.load(this);
        RadioGroup group = new RadioGroup(this);
        group.setOrientation(RadioGroup.HORIZONTAL);
        group.setPadding(d(16), d(2), d(16), 0);
        for (WidgetTheme theme : WidgetTheme.values()) {
            RadioButton button = new RadioButton(this);
            button.setId(View.generateViewId());
            // 恢复页面时，以已保存的全局配色为准。
            button.setSaveEnabled(false);
            button.setText(theme.label);
            button.setTextSize(13);
            button.setTextColor(getColor(R.color.text));
            button.setTypeface(Typeface.DEFAULT_BOLD);
            button.setMinHeight(d(44));
            button.setGravity(Gravity.CENTER);
            button.setPaddingRelative(0, 0, d(8), 0);
            button.setButtonTintList(ColorStateList.valueOf(theme.swatch()));
            RadioGroup.LayoutParams params = new RadioGroup.LayoutParams(
                    0, RadioGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (group.getChildCount() > 0) params.setMarginStart(d(8));
            group.addView(button, params);
            button.setChecked(theme == current);
            updateThemeButton(button, theme);
            button.setOnCheckedChangeListener((view, checked) -> {
                updateThemeButton(button, theme);
                if (checked) {
                    theme.save(this);
                    refreshPreviewsAndWidgets();
                }
            });
        }
        return group;
    }

    private void updateThemeButton(RadioButton button, WidgetTheme theme) {
        GradientDrawable background = new GradientDrawable();
        background.setCornerRadius(d(14));
        background.setColor(button.isChecked() ? 0xFFFFFFFF : 0x99FFFFFF);
        background.setStroke(button.isChecked() ? d(2) : d(1),
                button.isChecked() ? theme.swatch() : 0x99CBD5E1);
        button.setBackground(background);
    }

    private RemoteViews[] buildPreviews() {
        int[] styles = new int[OPTIONS.length];
        for (int i = 0; i < styles.length; i++) styles[i] = OPTIONS[i].style;
        return OdoWidget.buildPreviews(this, styles);
    }

    /** 按列表实际可用宽度还原横卡、竖卡和迷你方卡。 */
    private final class PreviewStage extends FrameLayout {
        private final Option option;

        PreviewStage(Option option) {
            super(WidgetPickerActivity.this);
            this.option = option;
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            setDescendantFocusability(FOCUS_BLOCK_DESCENDANTS);
            setSaveFromParentEnabled(false);
        }

        // 预览中的刷新和控车按钮不接收事件，整个卡片统一负责选择。
        @Override
        public boolean onInterceptTouchEvent(MotionEvent event) {
            return true;
        }

        @Override
        protected void onMeasure(int widthSpec, int heightSpec) {
            int available = MeasureSpec.getSize(widthSpec) - getPaddingLeft() - getPaddingRight();
            int wide = Math.max(1, Math.min(available, d(420)));
            boolean mini = option.style == OdoWidget.STYLE_MINI;
            // 按原型的横卡与竖卡比例测量，保留两列卡片之间的桌面间距。
            int width = option.isTall() ? Math.max(1, (wide - d(22)) / 2) : mini ? wide / 2 : wide;
            int height = option.isTall() ? Math.round(width * 1.65f) : Math.round(wide * 0.4865f);
            FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) getChildAt(0).getLayoutParams();
            params.width = width;
            params.height = height;
            params.gravity = Gravity.CENTER_HORIZONTAL;
            super.onMeasure(widthSpec, heightSpec);
        }
    }

    private void select(int idx) {
        selected = idx;
        for (int i = 0; i < OPTIONS.length; i++) {
            boolean on = i == idx;
            itemBoxes[i].setSelected(on);
            GradientDrawable cardBg = new GradientDrawable();
            cardBg.setCornerRadius(d(22));
            cardBg.setColor(on ? 0xD9FFFFFF : 0x80FFFFFF);
            cardBg.setStroke(on ? d(2) : d(1), on ? getColor(R.color.brand) : 0x66CBD5E1);
            itemBoxes[i].setBackground(cardBg);

            GradientDrawable dot = new GradientDrawable();
            dot.setShape(GradientDrawable.OVAL);
            if (on) {
                dot.setColor(getColor(R.color.brand));
                checkBadges[i].setText("✓");
                checkBadges[i].setTextColor(0xFFFFFFFF);
            } else {
                dot.setColor(0x00000000);
                dot.setStroke(d(1.5f), 0xFFCBD5E1);
                checkBadges[i].setText("");
            }
            checkBadges[i].setBackground(dot);
        }
        Option option = OPTIONS[idx];
        btnAdd.setText("直接添加到桌面　" + getString(option.title));
    }

    private void onChangeImage() {
        if (!BikeImageStore.hasCustom(this)) {
            openPicker();
            return;
        }
        String[] opts = {"从相册重新选择", "恢复默认车图（G26II-M）"};
        String[] subs = {"支持透明底 PNG 或实拍爱车照片", "还原内置高清矢量车型图"};
        new YdSheet(this)
                .icon(R.drawable.ic_photo_dark, YdSheet.Tone.BRAND)
                .title("更换车辆图片")
                .choices(opts, subs, -1, false, which -> {
                    if (which == 0) {
                        openPicker();
                    } else {
                        BikeImageStore.clear(this);
                        refreshPreviewsAndWidgets();
                        Toast.makeText(this, "已恢复默认车图", Toast.LENGTH_SHORT).show();
                    }
                })
                .cancelButton("取消")
                .show();
    }

    private void openPicker() {
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("image/*");
            startActivityForResult(i, REQ_PICK_IMAGE);
        } catch (Exception e) {
            try {
                startActivityForResult(new Intent(Intent.ACTION_GET_CONTENT).setType("image/*"), REQ_PICK_IMAGE);
            } catch (Exception ex) {
                Toast.makeText(this, "无法打开系统相册", Toast.LENGTH_SHORT).show();
            }
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_PICK_IMAGE && res == RESULT_OK && data != null && data.getData() != null) {
            if (BikeImageStore.saveFromUri(this, data.getData())) {
                refreshPreviewsAndWidgets();
                Toast.makeText(this, "已更换车图，预览与小部件已同步更新", Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this, "图片读取失败，请重试", Toast.LENGTH_SHORT).show();
            }
        }
    }

    private View createSlotCustomizerCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(d(14), d(12), d(14), d(12));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(d(20));
        bg.setColor(0xF2FFFFFF);
        bg.setStroke(d(1), 0x80CBD5E1);
        card.setBackground(bg);

        // 标题行 + 恢复默认按钮
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);

        TextView tvTitle = new TextView(this);
        tvTitle.setText("自定义 4 个快捷按钮（点击任意位置更换）");
        tvTitle.setTextSize(13);
        tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
        tvTitle.setTextColor(getColor(R.color.text));
        head.addView(tvTitle, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        btnResetSlots = new TextView(this);
        btnResetSlots.setText("恢复默认");
        btnResetSlots.setTextSize(11.5f);
        btnResetSlots.setTypeface(Typeface.DEFAULT_BOLD);
        btnResetSlots.setTextColor(getColor(R.color.settings_action));
        btnResetSlots.setPadding(d(8), d(3), d(4), d(3));
        btnResetSlots.setOnClickListener(v -> {
            WidgetAction.resetSlots(this);
            bindSlotViews();
            refreshPreviewsAndWidgets();
            Toast.makeText(this, "已恢复默认 4 键（开机 / 锁车 / 座垫 / 寻车）", Toast.LENGTH_SHORT).show();
        });
        head.addView(btnResetSlots);
        card.addView(head);

        // 4 个键位槽横排
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = d(10);
        for (int i = 0; i < WidgetAction.SLOT_COUNT; i++) {
            final int slotIdx = i;
            LinearLayout cell = new LinearLayout(this);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.CENTER);
            cell.setPadding(d(4), d(9), d(4), d(9));
            GradientDrawable cellBg = new GradientDrawable();
            cellBg.setCornerRadius(d(12));
            cellBg.setColor(getColor(R.color.fill));
            cellBg.setStroke(d(1), getColor(R.color.line));
            cell.setBackground(cellBg);
            cell.setOnClickListener(v -> showSlotPickerDialog(slotIdx));

            TextView badge = new TextView(this);
            badge.setText("位置 " + (i + 1));
            badge.setTextSize(10);
            badge.setTextColor(getColor(R.color.text3));
            cell.addView(badge);

            ImageView icon = new ImageView(this);
            icon.setColorFilter(getColor(R.color.text));
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(d(20), d(20));
            ilp.topMargin = d(5);
            cell.addView(icon, ilp);
            slotIcons[i] = icon;

            TextView name = new TextView(this);
            name.setTextSize(12);
            name.setTypeface(Typeface.DEFAULT_BOLD);
            name.setTextColor(getColor(R.color.text));
            name.setSingleLine(true);
            LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            nlp.topMargin = d(4);
            cell.addView(name, nlp);
            slotNames[i] = name;

            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) clp.setMarginStart(d(7));
            row.addView(cell, clp);
        }
        card.addView(row, rlp);

        // 分割线
        View div = new View(this);
        div.setBackgroundColor(getColor(R.color.line));
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, d(0.8f)));
        dlp.topMargin = d(11);
        dlp.bottomMargin = d(8);
        card.addView(div, dlp);

        // 桌面关闭 TCS 二次确认开关（用户自主控制）
        LinearLayout confirmRow = new LinearLayout(this);
        confirmRow.setOrientation(LinearLayout.HORIZONTAL);
        confirmRow.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout confirmText = new LinearLayout(this);
        confirmText.setOrientation(LinearLayout.VERTICAL);
        TextView tvConfirmTitle = new TextView(this);
        tvConfirmTitle.setText("桌面关闭 TCS 时弹窗确认");
        tvConfirmTitle.setTextSize(13);
        tvConfirmTitle.setTextColor(getColor(R.color.text));
        confirmText.addView(tvConfirmTitle);
        TextView tvConfirmSub = new TextView(this);
        tvConfirmSub.setText("关闭此项后，桌面点击 TCS 将直接切换不弹窗");
        tvConfirmSub.setTextSize(11);
        tvConfirmSub.setTextColor(getColor(R.color.text3));
        confirmText.addView(tvConfirmSub);
        confirmRow.addView(confirmText, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        Switch swConfirm = new Switch(this);
        swConfirm.setChecked(WidgetAction.confirmCloseTcs(this));
        swConfirm.setOnCheckedChangeListener((btn, checked) -> {
            WidgetAction.setConfirmCloseTcs(this, checked);
            OdoWidget.refresh(this);
        });
        confirmRow.addView(swConfirm);
        confirmRow.setOnClickListener(v -> swConfirm.toggle());
        card.addView(confirmRow);

        bindSlotViews();
        return card;
    }

    private void bindSlotViews() {
        WidgetAction[] cur = WidgetAction.loadSlots(this);
        for (int i = 0; i < WidgetAction.SLOT_COUNT; i++) {
            slotIcons[i].setImageResource(cur[i].iconRes);
            slotNames[i].setText(cur[i].shortLabel + " ▾");
        }
        if (btnResetSlots != null) {
            btnResetSlots.setVisibility(WidgetAction.isDefaultSlots(cur) ? View.GONE : View.VISIBLE);
        }
    }

    private void showSlotPickerDialog(final int slotIdx) {
        WidgetAction cur = WidgetAction.loadSlots(this)[slotIdx];
        new YdSheet(this)
                .title("选择「位置 " + (slotIdx + 1) + "」快捷功能")
                .tag("16 项可选", YdSheet.Tone.BRAND)
                .widgetActionGrid(cur, chosen -> {
                    WidgetAction.saveSlot(this, slotIdx, chosen);
                    bindSlotViews();
                    refreshPreviewsAndWidgets();
                    Toast.makeText(this, "位置 " + (slotIdx + 1) + " 已设为「" + chosen.shortLabel + "」",
                            Toast.LENGTH_SHORT).show();
                })
                .cancelButton("取消")
                .show();
    }

    private void refreshPreviewsAndWidgets() {
        RemoteViews[] previews = buildPreviews();
        for (int i = 0; i < OPTIONS.length; i++) {
            previews[i].reapply(this, previewViews[i]);
        }
        OdoWidget.refresh(this);
    }

    private void pinSelected() {
        Option option = OPTIONS[selected];
        if (OdoWidget.pinToDesktop(this, option.style)) return;
        new YdSheet(this)
                .icon(R.drawable.ic_widget_dark, YdSheet.Tone.BRAND)
                .title("未能发起桌面添加")
                .message("当前系统桌面未接受「" + getString(option.title) + "」的直添请求。可点击下方重试，或在桌面双指捏合手动添加。")
                .cancelButton("取消")
                .primaryButton("立即重试", this::pinSelected)
                .show();
    }

    private int d(float v) { return Math.round(v * dp); }

    @SuppressWarnings("deprecation")
    private void applyLightBars() {
        try {
            getWindow().setStatusBarColor(0xFFEEF3FA);
            getWindow().setNavigationBarColor(0xE6FFFFFF);
            int flags = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            if (Build.VERSION.SDK_INT >= 27) flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            getWindow().getDecorView().setSystemUiVisibility(flags);
        } catch (Exception ignored) {}
    }
}
