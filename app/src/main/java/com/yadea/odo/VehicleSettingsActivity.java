package com.yadea.odo;

import android.Manifest;
import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.yadea.odo.core.DeviceInfoCodec;
import com.yadea.odo.core.SyncManager;
import com.yadea.odo.core.VehicleCapabilities;
import com.yadea.odo.core.VehicleSettings;
import com.yadea.odo.data.DeviceInfo;
import com.yadea.odo.data.OdoStore;
import com.yadea.odo.data.TtpData;
import com.yadea.odo.ui.BasePage;
import com.yadea.odo.ui.RowBuilder;
import com.yadea.odo.ui.YdSheet;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;

/**
 * 车辆设置页（方案 C · 无头卡直达 + 品牌柔橙底）：
 * 2×3 骑行与灯光快捷磁贴 + 安防与声音分段控制 + 智能仪表 + 只读状态。
 * 平时零横幅干扰，仅在正在下发核对、行驶锁定或异常时展示顶部轻提示；
 * 常规项一点即发并等待车机连续 2 帧回读确认，仅关闭 TCS 保留防滑二次确认。
 */
public final class VehicleSettingsActivity extends BasePage {
    private static final VehicleSettings[] TILE_SETTINGS = {
            VehicleSettings.TCS, VehicleSettings.RANGE,
            VehicleSettings.LIGHT, VehicleSettings.WALK,
            VehicleSettings.DESCENT, VehicleSettings.HOLD
    };

    private static final VehicleSettings[] SWITCH_SETTINGS = {
            VehicleSettings.TCS, VehicleSettings.RANGE, VehicleSettings.LIGHT,
            VehicleSettings.WALK, VehicleSettings.DESCENT, VehicleSettings.HOLD,
            VehicleSettings.ALARM
    };

    private VehicleCapabilities vehicle;
    private boolean refreshing;
    private Dialog dialog;
    private String changingMac;
    private VehicleSettings changing;
    private SyncManager.SettingSession session;
    private final EnumMap<VehicleSettings, String> unverifiedMacs = new EnumMap<>(VehicleSettings.class);

    @Override protected String title() { return "车辆设置"; }

    @Override protected void onStoreChanged() {
        if (changingMac != null && !changingMac.equalsIgnoreCase(OdoStore.mac(this))) {
            stopChange();
            toast("绑定车辆已变化，请刷新车况");
        }
        rebuildPage();
    }

    private int d(float dpVal) {
        return Math.round(dpVal * getResources().getDisplayMetrics().density);
    }

    private VehicleCapabilities capabilities(String mac) {
        return new VehicleCapabilities(!mac.isEmpty(),
                DeviceInfo.forBoundVehicle(this, DeviceInfoCodec.MODEL),
                DeviceInfo.forBoundVehicle(this, DeviceInfoCodec.FIRMWARE));
    }

    private boolean missingInfo() {
        return vehicle.model.isEmpty() || vehicle.firmware.isEmpty();
    }

    private static Boolean autoLight(TtpData sample) {
        if (sample.ts() <= 0) return null;
        String value = sample.get("autoHeadlight");
        if ("1".equals(value)) return true;
        if ("0".equals(value)) return false;
        return null;
    }

    private static Boolean switchState(VehicleCapabilities caps, VehicleSettings setting, TtpData sample) {
        if (sample.ts() <= 0) return null;
        if (setting == VehicleSettings.LIGHT) {
            return caps.supportsAutoLight() ? autoLight(sample) : null;
        }
        return caps.switchState(setting, sample.all());
    }

    private boolean isUnverified(VehicleSettings setting, String mac) {
        return !mac.isEmpty() && mac.equalsIgnoreCase(unverifiedMacs.get(setting));
    }

    private VehicleSettings firstUnverified(String mac) {
        if (mac.isEmpty()) return null;
        for (VehicleSettings s : VehicleSettings.values()) {
            if (s != VehicleSettings.CLOCK && mac.equalsIgnoreCase(unverifiedMacs.get(s))) return s;
        }
        return null;
    }

    private static double parseSpeed(TtpData sample) {
        if (sample.ts() <= 0 || !sample.has("speed")) return -1;
        try {
            return Double.parseDouble(sample.get("speed"));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static String formatShortTime(long timestamp) {
        return new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(new Date(timestamp));
    }

    private static String formatSyncStamp(long timestamp) {
        SimpleDateFormat dayFmt = new SimpleDateFormat("yyyyMMdd", Locale.CHINA);
        Date d = new Date(timestamp);
        if (dayFmt.format(d).equals(dayFmt.format(new Date()))) {
            return new SimpleDateFormat("HH:mm", Locale.CHINA).format(d);
        }
        return new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(d);
    }

    private void updateTopBadge(String mac, boolean busy) {
        if (busy) {
            tvBadge.setText(refreshing ? "● 读取中…" : "● 同步中");
            tvBadge.setBackgroundResource(R.drawable.pill_bg);
            tvBadge.setTextColor(getColor(R.color.brand));
            tvBadge.setOnClickListener(null);
        } else {
            refreshBadge();
            if (vehicle != null && vehicle.bound) {
                CharSequence cur = tvBadge.getText();
                if (cur != null && !cur.toString().endsWith("↻")) {
                    tvBadge.setText(cur + " ↻");
                }
                tvBadge.setOnClickListener(v -> refresh(mac));
            } else {
                tvBadge.setOnClickListener(null);
            }
        }
    }

    @Override protected void build(RowBuilder rows, TtpData ignored) {
        String mac = OdoStore.mac(this);
        TtpData sample = SyncManager.settingsSnapshot(this);
        vehicle = capabilities(mac);
        Map<String, String> all = sample.all();
        boolean busy = refreshing || changingMac != null;
        double speed = parseSpeed(sample);
        boolean movingLocked = speed > 0;

        updateTopBadge(mac, busy);
        buildSlimTopNotice(rows, mac, speed);

        // 1. 骑行与灯光快捷设置（首行集成同步时间与一键刷新 + 2×3 品牌柔橙底磁贴卡片）
        buildFirstSectionHeader(mac, sample, busy);
        buildTileGridCard(rows, mac, sample, all, busy, movingLocked);

        // 2. 安防与声音（报警音 + 设防模式分段 + 车辆音量分段）
        rows.section("安防与声音");
        buildSecurityAndSoundCard(rows, mac, sample, all, busy, movingLocked);

        // 3. 智能仪表
        rows.section("智能仪表");
        buildMeterCard(rows, mac, sample, all, busy, movingLocked);

        // 4. 只读状态（密码解锁 + 离车定时关机）
        rows.section("只读状态");
        buildReadonlyCard(rows, mac, sample, all);
    }

    private void buildSlimTopNotice(RowBuilder rows, String mac, double speed) {
        if (!vehicle.bound) {
            LinearLayout empty = rows.card();
            empty.setPadding(d(16), d(14), d(16), d(14));
            empty.addView(label("未绑定车辆", 15, R.color.text, true));
            TextView tip = label("请先在首页绑定车辆并同步一次车况。", 12, R.color.text2, false);
            LinearLayout.LayoutParams tlp = wrapLp();
            tlp.topMargin = d(4);
            empty.addView(tip, tlp);
            return;
        }

        String notice = null;
        int bgColor = getColor(R.color.brand_soft);
        int textColor = getColor(R.color.settings_action);

        if (changing == VehicleSettings.CLOCK) {
            notice = "正在校准仪表时间并等待车机回执…";
        } else if (changing != null) {
            notice = "正在下发「" + changing.title + "」并等待连续 2 帧回读确认…";
        } else if (speed > 0) {
            notice = String.format(Locale.US, "车辆行驶中（%.0f km/h），请停车静止后再修改设置", speed);
            bgColor = 0xFFFEF3C7;
            textColor = 0xFFB45309;
        } else {
            VehicleSettings pending = firstUnverified(mac);
            if (pending != null) {
                notice = "上次「" + pending.title + "」未确认，请点击刷新核对车况";
            } else if (missingInfo()) {
                notice = "尚未读取车辆型号和固件版本，请点击刷新读取";
            } else if (!vehicle.supportsSetting(VehicleSettings.TCS)) {
                notice = "当前车型版本暂未核验写入参数，以下仅只读展示";
                bgColor = getColor(R.color.card);
                textColor = getColor(R.color.text2);
            }
        }

        if (notice != null) {
            TextView tvNotice = new TextView(this);
            tvNotice.setText(notice);
            tvNotice.setTextSize(12);
            tvNotice.setTypeface(Typeface.DEFAULT_BOLD);
            tvNotice.setTextColor(textColor);
            tvNotice.setBackground(roundRect(bgColor, d(14)));
            tvNotice.setPadding(d(13), d(9), d(13), d(9));
            LinearLayout.LayoutParams nlp = matchWrapLp();
            nlp.topMargin = d(2);
            nlp.bottomMargin = d(8);
            content.addView(tvNotice, nlp);
        }
    }

    private void buildFirstSectionHeader(String mac, TtpData sample, boolean busy) {
        LinearLayout head = hbox();
        head.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams hlp = matchWrapLp();
        hlp.setMargins(d(6), d(4), d(6), d(8));

        TextView title = label("骑行与灯光快捷设置", 12, R.color.text3, true);
        head.addView(title, weightLp(1f));

        if (vehicle.bound) {
            String refreshTxt;
            if (refreshing) {
                refreshTxt = "读取中…";
            } else if (sample.ts() > 0) {
                refreshTxt = formatSyncStamp(sample.ts()) + " 同步 · 刷新 ↻";
            } else {
                refreshTxt = "刷新 ↻";
            }
            TextView btnRefresh = label(refreshTxt, 12, R.color.settings_action, true);
            btnRefresh.setPadding(d(6), d(2), d(2), d(2));
            btnRefresh.setAlpha(busy ? 0.5f : 1f);
            if (!busy) btnRefresh.setOnClickListener(v -> refresh(mac));
            head.addView(btnRefresh, wrapLp());
        }
        content.addView(head, hlp);
    }

    private void buildTileGridCard(RowBuilder rows, String mac, TtpData sample, Map<String, String> all,
                                   boolean busy, boolean movingLocked) {
        LinearLayout card = rows.card();
        card.setPadding(d(12), d(12), d(12), d(12));

        for (int rowIdx = 0; rowIdx < TILE_SETTINGS.length; rowIdx += 2) {
            LinearLayout line = hbox();
            if (rowIdx > 0) {
                LinearLayout.LayoutParams llp = matchWrapLp();
                llp.topMargin = d(8);
                card.addView(line, llp);
            } else {
                card.addView(line, matchWrapLp());
            }

            View leftTile = createTileView(mac, TILE_SETTINGS[rowIdx], sample, all, busy, movingLocked);
            LinearLayout.LayoutParams leftLp = weightLp(1f);
            leftLp.setMarginEnd(d(4));
            line.addView(leftTile, leftLp);

            View rightTile = createTileView(mac, TILE_SETTINGS[rowIdx + 1], sample, all, busy, movingLocked);
            LinearLayout.LayoutParams rightLp = weightLp(1f);
            rightLp.setMarginStart(d(4));
            line.addView(rightTile, rightLp);
        }
    }

    private View createTileView(String mac, VehicleSettings setting, TtpData sample, Map<String, String> all,
                                boolean busy, boolean movingLocked) {
        boolean supported = vehicle.supportsSetting(setting);
        Boolean state = supported ? switchState(vehicle, setting, sample) : null;
        boolean isChanging = changing == setting;
        boolean pending = isUnverified(setting, mac);
        boolean isOn = Boolean.TRUE.equals(state);

        int tileBgColor = (isChanging || pending || isOn)
                ? getColor(R.color.brand_soft) : getColor(R.color.fill);

        LinearLayout tile = vbox();
        tile.setBackground(roundRect(tileBgColor, d(14)));
        tile.setPadding(d(12), d(11), d(12), d(10));
        tile.setMinimumHeight(d(70));
        if (movingLocked || (busy && !isChanging)) {
            tile.setAlpha(0.58f);
        }

        // 上排：左标题 + 右状态胶囊
        LinearLayout top = hbox();
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView tvTitle = label(setting.title, 13.5f, R.color.text, true);
        tvTitle.setSingleLine(true);
        tvTitle.setEllipsize(TextUtils.TruncateAt.END);
        top.addView(tvTitle, weightLp(1f));

        String pillText;
        int pillBg;
        int pillTextColor;
        if (isChanging) {
            pillText = "核对中…";
            pillBg = 0xFFFFE2CC;
            pillTextColor = getColor(R.color.settings_action);
        } else if (pending) {
            pillText = "待核对";
            pillBg = 0xFFFFE2CC;
            pillTextColor = getColor(R.color.settings_action);
        } else if (state != null) {
            if (isOn) {
                pillText = "开";
                pillBg = getColor(R.color.brand);
                pillTextColor = 0xFFFFFFFF;
            } else {
                pillText = "关";
                pillBg = 0xFFEEF0F4;
                pillTextColor = getColor(R.color.text2);
            }
        } else {
            pillText = sample.ts() == 0 ? "暂无" : vehicle.reading(setting, all);
            if (pillText.length() > 4) pillText = "未上报";
            pillBg = 0xFFEEF0F4;
            pillTextColor = getColor(R.color.text3);
        }

        TextView badge = new TextView(this);
        badge.setText(pillText);
        badge.setTextSize(10.5f);
        badge.setSingleLine(true);
        badge.setTypeface(Typeface.DEFAULT_BOLD);
        badge.setTextColor(pillTextColor);
        badge.setBackground(roundRect(pillBg, d(100)));
        badge.setPadding(d(8), d(2.5f), d(8), d(2.5f));
        LinearLayout.LayoutParams blp = wrapLp();
        blp.setMarginStart(d(6));
        top.addView(badge, blp);
        tile.addView(top, matchWrapLp());

        // 下排：左简述 + 右「详情 ›」
        LinearLayout subRow = hbox();
        subRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams srlp = matchWrapLp();
        srlp.topMargin = d(6);

        String subText = tileSubtitle(setting, supported, state, pending, all);
        TextView tvSub = label(subText, 11, R.color.text2, false);
        tvSub.setSingleLine(true);
        tvSub.setEllipsize(TextUtils.TruncateAt.END);
        subRow.addView(tvSub, weightLp(1f));

        String rawReading = sample.ts() == 0 ? "暂无读数" : vehicle.reading(setting, all);
        TextView tvMore = label("详情 ›", 10.5f, R.color.text3, false);
        tvMore.setSingleLine(true);
        tvMore.setPadding(d(4), d(2), 0, d(2));
        tvMore.setOnClickListener(v -> showDetails(mac, setting, rawReading, sample));
        subRow.addView(tvMore, wrapLp());
        tile.addView(subRow, srlp);

        tile.setOnClickListener(v -> onSwitchItemClick(mac, setting, supported, state, pending, movingLocked, sample, rawReading));
        tile.setOnLongClickListener(v -> {
            showDetails(mac, setting, rawReading, sample);
            return true;
        });
        return tile;
    }

    private static String tileSubtitle(VehicleSettings setting, boolean supported, Boolean state,
                                       boolean pending, Map<String, String> all) {
        if (pending) return "点此刷新核对";
        if (!supported) return "当前只读";
        if (setting == VehicleSettings.RANGE && "2".equals(all.get("longEndurance"))) {
            return "当前暂未开放";
        }
        if (state == null) return "开机刷新后可设";
        switch (setting) {
            case TCS: return state ? "牵引力辅助中" : "牵引力辅助已关";
            case RANGE: return state ? "当前：长续航" : "当前：性能模式";
            case LIGHT: return "环境光自动感应";
            case WALK: return "零速换档辅助";
            case DESCENT: return "下坡辅助限速";
            case HOLD: return "坡道防溜车辅助";
            default: return "";
        }
    }

    private void buildSecurityAndSoundCard(RowBuilder rows, String mac, TtpData sample, Map<String, String> all,
                                           boolean busy, boolean movingLocked) {
        LinearLayout card = rows.card();

        // 1. 报警音
        boolean alarmSupported = vehicle.supportsSetting(VehicleSettings.ALARM);
        Boolean alarmState = alarmSupported ? switchState(vehicle, VehicleSettings.ALARM, sample) : null;
        boolean alarmPending = isUnverified(VehicleSettings.ALARM, mac);
        String alarmRaw = sample.ts() == 0 ? "暂无读数" : vehicle.reading(VehicleSettings.ALARM, all);
        String alarmRight;
        int alarmColor;
        if (changing == VehicleSettings.ALARM) {
            alarmRight = "核对中…";
            alarmColor = R.color.settings_action;
        } else if (alarmPending) {
            alarmRight = "待核对 · 刷新  ›";
            alarmColor = R.color.settings_action;
        } else if (alarmState != null) {
            alarmRight = alarmState ? "开  ›" : "关  ›";
            alarmColor = alarmState ? R.color.brand : R.color.text2;
        } else {
            alarmRight = alarmRaw + "  ›";
            alarmColor = R.color.text2;
        }
        addSubtitleRow(card, "报警音", "后装提示音，关闭声音后触发报警仍有锁电机动作",
                alarmRight, alarmColor, movingLocked || (busy && changing != VehicleSettings.ALARM),
                v -> onSwitchItemClick(mac, VehicleSettings.ALARM, alarmSupported, alarmState,
                        alarmPending, movingLocked, sample, alarmRaw),
                v -> showDetails(mac, VehicleSettings.ALARM, alarmRaw, sample));

        addCardDivider(card);

        // 2. 设防模式（原生分段直选）
        int guard = sample.ts() <= 0 ? -1 : vehicle.guardMode(all);
        boolean guardSupported = vehicle.supportsGuardMode();
        boolean guardPending = isUnverified(VehicleSettings.GUARD, mac);
        String guardHint = changing == VehicleSettings.GUARD ? "核对中…"
                : guardPending ? "待核对 · 点此刷新"
                : !guardSupported ? "当前只读"
                : guard < 0 ? "未上报 · 点此刷新" : "关机后的默认偏好";
        addSegmentBlock(card, VehicleSettings.GUARD, VehicleSettings.guardLabels(), guard,
                guardHint, guardSupported, guardPending, busy, movingLocked,
                target -> submitGuardMode(mac, guard, target),
                () -> {
                    if (guardSupported && (guard < 0 || guardPending)) refresh(mac);
                    else showDetails(mac, VehicleSettings.GUARD,
                            sample.ts() == 0 ? "暂无读数" : VehicleSettings.GUARD.reading(all), sample);
                });

        addCardDivider(card);

        // 3. 车辆音量（原生分段直选）
        int volume = sample.ts() <= 0 ? -1 : vehicle.volumeLevel(all);
        boolean volSupported = vehicle.supportsVolume();
        boolean volPending = isUnverified(VehicleSettings.VOLUME, mac);
        String volHint = changing == VehicleSettings.VOLUME ? "核对中…"
                : volPending ? "待核对 · 点此刷新"
                : !volSupported ? "当前只读"
                : volume < 0 ? "未上报 · 点此刷新" : "报警器三档音量";
        addSegmentBlock(card, VehicleSettings.VOLUME, VehicleSettings.volumeLabels(), volume,
                volHint, volSupported, volPending, busy, movingLocked,
                target -> submitVolume(mac, volume, target),
                () -> {
                    if (volSupported && (volume < 0 || volPending)) refresh(mac);
                    else showDetails(mac, VehicleSettings.VOLUME,
                            sample.ts() == 0 ? "暂无读数" : VehicleSettings.VOLUME.reading(all), sample);
                });
    }

    private void buildMeterCard(RowBuilder rows, String mac, TtpData sample, Map<String, String> all,
                                boolean busy, boolean movingLocked) {
        LinearLayout card = rows.card();
        if (!vehicle.supportsMeterTime()) {
            String raw = sample.ts() == 0 ? "暂无读数" : VehicleSettings.CLOCK.reading(all);
            addSubtitleRow(card, "仪表校时", "同步手机本地时分秒到车辆仪表", raw + "  ›",
                    R.color.text2, false, v -> showDetails(mac, VehicleSettings.CLOCK, raw, sample), null);
            return;
        }

        boolean automatic = OdoStore.autoMeterTime(this);
        boolean autoSyncOn = OdoStore.autoSync(this);
        String autoSub = automatic && !autoSyncOn
                ? "已暂停 · 需在「我的」开启自动同步后生效"
                : "近车蓝牙连接且车速为零时自动校准一次";
        String autoVal = !automatic ? "已关闭  ›" : autoSyncOn ? "已开启  ›" : "已暂停  ›";
        int autoColor = automatic && autoSyncOn ? R.color.brand : R.color.text2;
        addSubtitleRow(card, "蓝牙连接时自动校时", autoSub, autoVal, autoColor, false,
                v -> toggleAutoMeter(mac, automatic), null);

        addCardDivider(card);

        long last = SyncManager.lastMeterSync(this);
        boolean clockUnverified = isUnverified(VehicleSettings.CLOCK, mac) && changing != VehicleSettings.CLOCK;
        String manualSub = clockUnverified
                ? "上次校时未确认 · 请对照实车仪表时间"
                : "上次成功回执 " + (last > 0 ? formatShortTime(last) : "暂无");
        String manualVal = changing == VehicleSettings.CLOCK ? "校时中…" : "同步手机时间  ›";
        addSubtitleRow(card, "手动校时", manualSub, manualVal, R.color.settings_action,
                movingLocked || (busy && changing != VehicleSettings.CLOCK),
                v -> submitMeterTime(mac, movingLocked),
                v -> showDetails(mac, VehicleSettings.CLOCK,
                        sample.ts() == 0 ? "暂无读数" : VehicleSettings.CLOCK.reading(all), sample));
    }

    private void buildReadonlyCard(RowBuilder rows, String mac, TtpData sample, Map<String, String> all) {
        LinearLayout card = rows.card();

        String pwdRaw = sample.ts() == 0 ? "暂无读数" : vehicle.reading(VehicleSettings.PASSWORD, all);
        String pwdShort = pwdRaw.startsWith("已关闭") ? "已关闭" : pwdRaw;
        addSubtitleRow(card, "密码解锁", "需雅迪云端同步校验密码，本地保持只读",
                pwdShort + "  ›", R.color.text2, false,
                v -> showDetails(mac, VehicleSettings.PASSWORD, pwdRaw, sample), null);

        addCardDivider(card);

        String shutRaw = sample.ts() == 0 ? "暂无读数" : VehicleSettings.SHUTDOWN.reading(all);
        addSubtitleRow(card, "离车定时关机", shutdownSubtitle(all),
                shutRaw + "  ›", R.color.text2, false,
                v -> showDetails(mac, VehicleSettings.SHUTDOWN, shutRaw, sample), null);
    }

    private static String shutdownSubtitle(Map<String, String> all) {
        String pwrMin = all.get("autoPowerDownTime");
        String lockCode = all.get("leaveAutoLockTime");
        String lockSec = "0".equals(lockCode) ? "3 秒"
                : "1".equals(lockCode) ? "5 秒"
                : "2".equals(lockCode) ? "10 秒"
                : "3".equals(lockCode) ? "15 秒" : null;
        if (pwrMin != null && !pwrMin.isEmpty() && lockSec != null) {
            return "静止下电 " + pwrMin + " 分钟 · 离车落锁 " + lockSec;
        }
        if (pwrMin != null && !pwrMin.isEmpty()) {
            return "静止下电 " + pwrMin + " 分钟";
        }
        return "车况分别上报静止下电与离车自动落锁";
    }

    private void addSubtitleRow(LinearLayout card, String title, String subtitle, String rightText,
                                int rightColorRes, boolean dimmed, View.OnClickListener onClick,
                                View.OnClickListener onLongClick) {
        LinearLayout row = hbox();
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(d(16), d(13), d(16), d(13));
        if (dimmed) row.setAlpha(0.58f);

        LinearLayout left = vbox();
        left.addView(label(title, 14, R.color.text, false));
        if (subtitle != null && !subtitle.isEmpty()) {
            TextView sub = label(subtitle, 11.5f, R.color.text3, false);
            LinearLayout.LayoutParams slp = wrapLp();
            slp.topMargin = d(2);
            left.addView(sub, slp);
        }
        row.addView(left, weightLp(1f));

        TextView right = label(rightText, 13, rightColorRes, true);
        right.setSingleLine(true);
        LinearLayout.LayoutParams rlp = wrapLp();
        rlp.setMarginStart(d(10));
        row.addView(right, rlp);

        if (onClick != null) row.setOnClickListener(onClick);
        if (onLongClick != null) {
            row.setOnLongClickListener(v -> {
                onLongClick.onClick(v);
                return true;
            });
        }
        card.addView(row, matchWrapLp());
    }

    private interface SegSelect { void onSelect(int index); }

    private void addSegmentBlock(LinearLayout card, VehicleSettings setting, String[] options, int selected,
                                 String hintText, boolean supported, boolean pending, boolean busy,
                                 boolean movingLocked, SegSelect onSelect, Runnable onFallback) {
        LinearLayout block = vbox();
        block.setPadding(d(16), d(13), d(16), d(14));
        if (movingLocked || (busy && changing != setting)) block.setAlpha(0.58f);

        LinearLayout head = hbox();
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(label(setting.title, 14, R.color.text, false), weightLp(1f));

        int hintColor = (changing == setting || pending || (supported && selected < 0))
                ? R.color.settings_action : R.color.text3;
        TextView tvHint = label(hintText, 11.5f, hintColor, hintColor == R.color.settings_action);
        tvHint.setOnClickListener(v -> onFallback.run());
        head.addView(tvHint, wrapLp());
        block.addView(head, matchWrapLp());

        LinearLayout track = hbox();
        track.setBackground(roundRect(getColor(R.color.fill), d(12)));
        track.setPadding(d(3), d(3), d(3), d(3));
        LinearLayout.LayoutParams tlp = matchWrapLp();
        tlp.topMargin = d(8);

        for (int i = 0; i < options.length; i++) {
            final int idx = i;
            boolean active = !pending && selected == i;
            TextView opt = new TextView(this);
            opt.setText(options[i]);
            opt.setTextSize(12);
            opt.setGravity(Gravity.CENTER);
            opt.setPadding(0, d(8), 0, d(8));
            opt.setBackgroundResource(active ? R.drawable.seg_on : R.drawable.seg_off);
            opt.setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            opt.setTextColor(getColor(active ? R.color.text : R.color.text2));
            LinearLayout.LayoutParams olp = weightLp(1f);
            if (i > 0) olp.setMarginStart(d(4));
            opt.setOnClickListener(v -> {
                if (!supported || selected < 0 || pending) {
                    onFallback.run();
                } else if (idx != selected) {
                    onSelect.onSelect(idx);
                }
            });
            track.addView(opt, olp);
        }
        block.addView(track, tlp);
        card.addView(block, matchWrapLp());
    }

    private void addCardDivider(LinearLayout card) {
        View line = new View(this);
        line.setBackgroundColor(getColor(R.color.line));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, d(0.5f)));
        lp.setMargins(d(16), 0, d(16), 0);
        card.addView(line, lp);
    }

    private void onSwitchItemClick(String mac, VehicleSettings setting, boolean supported, Boolean current,
                                   boolean pending, boolean movingLocked, TtpData sample, String rawReading) {
        if (!supported) {
            showDetails(mac, setting, rawReading, sample);
            return;
        }
        if (pending) {
            refresh(mac);
            return;
        }
        if (current == null) {
            showDetails(mac, setting, rawReading, sample);
            return;
        }
        if (movingLocked) {
            toast("请停车并确认车速为零后再设置");
            return;
        }
        if (!ready(mac)) return;

        boolean target = !current;
        // 与官方 App 一致：仅在「关闭 TCS」时做一句极简防滑确认，其余开关全部一点即发
        if (setting == VehicleSettings.TCS && !target) {
            if (dialog != null) return;
            dialog = new YdSheet(this)
                    .icon(R.drawable.ic_tcs_dark, YdSheet.Tone.BRAND)
                    .title("关闭 TCS 车身稳定？")
                    .message("请确认是否关闭 TCS 车身稳定功能（关闭后湿滑路面加速不再介入防滑辅助）。")
                    .cancelButton("取消")
                    .primaryButton("确认关闭", () -> {
                        if (ready(mac)) {
                            submitSwitch(mac, setting, current, false);
                        }
                    })
                    .onDismiss(() -> dialog = null)
                    .show();
            return;
        }
        submitSwitch(mac, setting, current, target);
    }

    private void submitSwitch(String mac, VehicleSettings setting, boolean expectedCurrent, boolean target) {
        VehicleCapabilities latestCaps = capabilities(mac);
        Boolean latestState = switchState(latestCaps, setting, SyncManager.settingsSnapshot(this));
        if (!latestCaps.supportsSetting(setting) || !Boolean.valueOf(expectedCurrent).equals(latestState)) {
            rebuildPage();
            toast("车辆信息或读数已变化，请刷新后重试");
            return;
        }
        if (setting == VehicleSettings.LIGHT) {
            startChange(mac, setting, out -> SyncManager.get().setAutoLight(this, mac, target, out));
        } else {
            startChange(mac, setting, out -> SyncManager.get().setSwitchSetting(this, mac, setting, target, out));
        }
    }

    private void submitGuardMode(String mac, int previous, int target) {
        if (parseSpeed(SyncManager.settingsSnapshot(this)) > 0) {
            toast("请停车并确认车速为零后再设置");
            return;
        }
        if (!ready(mac)) return;
        if (capabilities(mac).guardMode(SyncManager.settingsSnapshot(this).all()) != previous) {
            rebuildPage();
            toast("车辆设防状态已变化，请刷新后重试");
            return;
        }
        startChange(mac, VehicleSettings.GUARD, out ->
                SyncManager.get().setGuardMode(this, mac, previous, target, out));
    }

    private void submitVolume(String mac, int previous, int target) {
        if (parseSpeed(SyncManager.settingsSnapshot(this)) > 0) {
            toast("请停车并确认车速为零后再设置");
            return;
        }
        if (!ready(mac)) return;
        if (capabilities(mac).volumeLevel(SyncManager.settingsSnapshot(this).all()) != previous) {
            rebuildPage();
            toast("车辆音量读数已变化，请刷新后重试");
            return;
        }
        startChange(mac, VehicleSettings.VOLUME, out ->
                SyncManager.get().setVehicleVolume(this, mac, previous, target, out));
    }

    private void toggleAutoMeter(String mac, boolean currentlyEnabled) {
        if (isFinishing() || isDestroyed()) return;
        boolean target = !currentlyEnabled;
        if (target && !capabilities(mac).supportsMeterTime()) {
            rebuildPage();
            toast("绑定车辆或版本已变化，请刷新后重试");
            return;
        }
        if (OdoStore.setAutoMeterTime(this, mac, target)) {
            if (target) {
                toast(OdoStore.autoSync(this) ? "已开启连车自动校时" : "已开启（需在「我的」开启自动同步后生效）");
            } else {
                toast("已关闭连车自动校时");
            }
        }
        rebuildPage();
    }

    private void submitMeterTime(String mac, boolean movingLocked) {
        if (movingLocked) {
            toast("请停车并确认车速为零后再校时");
            return;
        }
        if (!ready(mac)) return;
        if (!capabilities(mac).supportsMeterTime()) {
            rebuildPage();
            toast("车辆信息已变化，请刷新后重试");
            return;
        }
        startChange(mac, VehicleSettings.CLOCK, out -> SyncManager.get().syncMeterTime(this, mac, out));
    }

    private void showDetails(String mac, VehicleSettings setting, String value, TtpData sample) {
        if (dialog != null || isFinishing() || isDestroyed()) return;
        boolean supported = vehicle.supportsSetting(setting);
        String rawDetails = setting.details(sample.all());
        int splitIdx = rawDetails.indexOf("\n\n");
        String explanation = splitIdx >= 0 ? rawDetails.substring(0, splitIdx) : rawDetails;
        String kvBlock = splitIdx >= 0 ? rawDetails.substring(splitIdx + 2) : "";

        YdSheet.Tone tagTone = !supported ? YdSheet.Tone.BRAND
                : ("开".equals(value) || "已同步".equals(value)) ? YdSheet.Tone.BRAND : YdSheet.Tone.MUTE;
        String tagLabel = !supported ? ("只读 · " + value) : value;

        YdSheet sheet = new YdSheet(this)
                .title(setting.title)
                .tag(tagLabel, tagTone)
                .message(explanation)
                .onDismiss(() -> dialog = null);

        if (!kvBlock.isEmpty()) {
            String[] lines = kvBlock.split("\n");
            java.util.List<String> keys = new java.util.ArrayList<>();
            java.util.List<String> vals = new java.util.ArrayList<>();
            for (String line : lines) {
                int sep = line.indexOf("  ");
                if (sep > 0) {
                    keys.add(line.substring(0, sep).trim());
                    vals.add(line.substring(sep + 2).trim());
                }
            }
            if (!keys.isEmpty()) {
                sheet.kvCard(keys.toArray(new String[0]), vals.toArray(new String[0]), -1);
            }
        }

        if (supported) {
            if (setting == VehicleSettings.RANGE && "2".equals(sample.get("longEndurance"))) {
                sheet.footNote("当前车辆配置暂未开放节能长续航设置。");
            } else if (setting != VehicleSettings.CLOCK
                    && ((setting == VehicleSettings.VOLUME && vehicle.volumeLevel(sample.all()) < 0)
                    || (setting == VehicleSettings.GUARD && vehicle.guardMode(sample.all()) < 0)
                    || (setting != VehicleSettings.VOLUME && setting != VehicleSettings.GUARD
                    && switchState(vehicle, setting, sample) == null))) {
                sheet.footNote("最近一次车况未上报此项有效状态（关机或刚唤醒时可能缺报），请先确认车辆开机并刷新车况后再设置。");
                sheet.softButton("刷新车况", () -> refresh(mac));
            }
        } else {
            sheet.footNote(vehicle.unavailableReason(setting));
            if (vehicle.bound) {
                sheet.softButton("打开雅迪 App", this::openYadea);
            }
        }
        sheet.primaryButton("知道了", null);
        dialog = sheet.show();
    }

    private void openYadea() {
        if (isFinishing() || isDestroyed()) return;
        if (refreshing || changingMac != null || SyncManager.get().busy()) {
            toast("蓝牙正在使用，请稍后再试");
            return;
        }
        try {
            Intent launch = getPackageManager().getLaunchIntentForPackage("com.yadea.smartmoto");
            if (launch == null) {
                toast("未找到可打开的雅迪 App");
                return;
            }
            startActivity(launch);
        } catch (ActivityNotFoundException | SecurityException e) {
            toast("无法打开雅迪 App，请手动打开");
        }
    }

    private interface Change {
        SyncManager.SettingSession start(SyncManager.Result result);
    }

    private void startChange(String mac, VehicleSettings setting, Change operation) {
        changingMac = mac;
        changing = setting;
        rebuildPage();
        SyncManager.SettingSession started = operation.start((ok, message, snap) -> {
            if (changingMac == null) return;
            finishChange(ok);
            if (isFinishing() || isDestroyed()) return;
            rebuildPage();
            toast(mac.equalsIgnoreCase(OdoStore.mac(this)) ? message : "绑定车辆已变化，请刷新车况");
        });
        // 校验失败可能同步回调，不能留下已结束会话的取消句柄。
        if (changingMac != null) session = started;
    }

    private void finishChange(boolean ok) {
        if (changing != null && (ok || (session != null && session.pendingConfirmation()))) {
            if (ok) unverifiedMacs.remove(changing);
            else unverifiedMacs.put(changing, changingMac);
        }
        changingMac = null;
        changing = null;
        session = null;
    }

    private void stopChange() {
        if (changingMac == null) return;
        SyncManager.SettingSession active = session;
        finishChange(false);
        if (active != null) active.cancel();
    }

    private boolean idleFor(String mac) {
        if (isFinishing() || isDestroyed()) return false;
        if (mac.isEmpty() || !mac.equalsIgnoreCase(OdoStore.mac(this))) {
            rebuildPage();
            toast("绑定车辆已变化，请刷新车况");
            return false;
        }
        if (refreshing || changingMac != null || SyncManager.get().busy()) {
            toast("蓝牙正在使用，请稍后再试");
            return false;
        }
        return true;
    }

    private boolean ready(String mac) {
        if (!idleFor(mac)) return false;
        boolean granted = Build.VERSION.SDK_INT >= 31
                ? checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
                    && checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED
                : checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
        if (!granted) toast("请先在首页授权蓝牙连接所需权限");
        return granted;
    }

    private void refresh(String mac) {
        if (!ready(mac)) return;
        refreshing = true;
        rebuildPage();
        SyncManager.Result result = (ok, message, snap) -> runOnUiThread(() -> {
            refreshing = false;
            if (isFinishing() || isDestroyed()) return;
            boolean same = mac.equalsIgnoreCase(OdoStore.mac(this));
            TtpData sample = SyncManager.settingsSnapshot(this);
            if (ok && same) {
                VehicleCapabilities caps = capabilities(mac);
                Map<String, String> all = sample.all();
                if (isUnverified(VehicleSettings.VOLUME, mac) && caps.volumeLevel(all) >= 0) {
                    unverifiedMacs.remove(VehicleSettings.VOLUME);
                }
                if (isUnverified(VehicleSettings.GUARD, mac) && caps.guardMode(all) >= 0) {
                    unverifiedMacs.remove(VehicleSettings.GUARD);
                }
                for (VehicleSettings s : SWITCH_SETTINGS) {
                    if (isUnverified(s, mac) && switchState(caps, s, sample) != null) {
                        unverifiedMacs.remove(s);
                    }
                }
            }
            rebuildPage();
            if (!same) toast("绑定车辆已变化，请重新刷新");
            else if (!ok) toast(message);
            else toast(sample.ts() > 0 ? "车况已刷新" : "没有可用的设置读数");
        });
        if (missingInfo()) SyncManager.get().refreshInfo(this, result);
        else SyncManager.get().sync(this, result);
    }

    private TextView label(String value, float sp, int colorRes, boolean bold) {
        TextView t = new TextView(this);
        t.setText(value);
        t.setTextSize(sp);
        t.setTextColor(getColor(colorRes));
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private GradientDrawable roundRect(int fill, float radiusPx) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(radiusPx);
        return g;
    }

    private LinearLayout hbox() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.HORIZONTAL);
        return l;
    }

    private LinearLayout vbox() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private static LinearLayout.LayoutParams wrapLp() {
        return new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
    }

    private static LinearLayout.LayoutParams matchWrapLp() {
        return new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
    }

    private static LinearLayout.LayoutParams weightLp(float w) {
        return new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, w);
    }

    @Override protected void onStop() {
        if (dialog != null) {
            dialog.dismiss();
            dialog = null;
        }
        stopChange();
        super.onStop();
    }
}
