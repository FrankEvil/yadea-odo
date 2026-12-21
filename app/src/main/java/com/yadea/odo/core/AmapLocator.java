package com.yadea.odo.core;

import android.content.Context;
import android.text.TextUtils;

import com.amap.api.location.AMapLocation;
import com.amap.api.location.AMapLocationClient;
import com.amap.api.location.AMapLocationClientOption;

import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * 高德定位 SDK 的极薄封装（只做一次高精度单点定位 + 自带地址解析）。
 *
 * 为什么需要它：
 * 1) 官方 App 用的就是高德/百度融合定位（GPS + WiFi + 基站 + 传感器），室内/楼下也能到 10~20 米；
 *    纯系统 LocationManager 在室内会掉到 30~40 米，这就是「官方准、我们飘」的根本原因。
 * 2) 高德直接返回 GCJ-02 坐标 + 已纠偏的地址/POI 名，不用再拿坐标去喂系统 Geocoder，
 *    也就不会出现「GCJ-02 当 WGS-84 反编码 → 偏 400 米 → 地址看起来像乱码」。
 *
 * 降级策略：Key 未配置、隐私未同意、SDK 初始化失败或超时，全部返回 null，
 * 由 LocationTracker 回退到原来的系统 LocationManager 链路，绝不因缺 Key 而崩或卡住同步。
 */
public final class AmapLocator {

    private static final long FIX_TIMEOUT_MS = 12_000L;
    private static boolean inited;
    private static String key;

    /** 一次定位结果（坐标已是 GCJ-02，可直接与高德瓦片/导航对齐） */
    public static final class Fix {
        public double lat;
        public double lng;
        public float acc;
        public String shortName = "";
        public String fullName = "";
    }

    private AmapLocator() {}

    /**
     * Key 从 AndroidManifest 的 com.amap.api.v2.apikey meta-data 读取（值来自 @string/amap_key）。
     * 没有配置 Key 时整条高德链路直接跳过，走系统定位，绝不因缺 Key 崩或卡住同步。
     */
    private static synchronized String key(Context c) {
        if (key != null) return key;
        String k = "";
        try {
            android.content.pm.ApplicationInfo ai = c.getPackageManager()
                    .getApplicationInfo(c.getPackageName(), android.content.pm.PackageManager.GET_META_DATA);
            if (ai != null && ai.metaData != null) {
                String v = ai.metaData.getString("com.amap.api.v2.apikey");
                if (v != null) k = v.trim();
            }
        } catch (Throwable ignored) {}
        key = k;
        return key;
    }

    public static boolean available(Context c) {
        return !TextUtils.isEmpty(key(c));
    }

    /** 合规要求：必须在 startLocation 之前声明已展示隐私政策并取得同意 */
    private static synchronized boolean ensureInit(Context c) {
        if (inited) return true;
        final String k = key(c);
        if (TextUtils.isEmpty(k)) return false;
        try {
            Context app = c.getApplicationContext();
            AMapLocationClient.updatePrivacyShow(app, true, true);
            AMapLocationClient.updatePrivacyAgree(app, true);
            AMapLocationClient.setApiKey(k);
            inited = true;
            return true;
        } catch (Throwable e) {
            LogBus.add("LOC", "高德定位初始化失败，回退系统定位：" + e.getMessage());
            return false;
        }
    }

    /**
     * 阻塞式取一次高精度定位（内部最多等 12 秒）。
     * 必须运行在子线程，绝不能在主线程调用。
     */
    public static Fix requestOnce(Context c) {
        if (!ensureInit(c)) return null;
        AMapLocationClient client = null;
        try {
            final CountDownLatch latch = new CountDownLatch(1);
            final Fix[] out = {null};
            client = new AMapLocationClient(c.getApplicationContext());
            AMapLocationClientOption opt = new AMapLocationClientOption();
            opt.setLocationMode(AMapLocationClientOption.AMapLocationMode.Hight_Accuracy);
            opt.setOnceLocation(true);
            opt.setOnceLocationLatest(true);
            opt.setNeedAddress(true);
            opt.setMockEnable(false);
            opt.setHttpTimeOut((int) FIX_TIMEOUT_MS);
            client.setLocationOption(opt);
            final AMapLocationClient fc = client;
            client.setLocationListener(loc -> {
                out[0] = toFix(loc);
                latch.countDown();
            });
            client.startLocation();
            latch.await(FIX_TIMEOUT_MS, TimeUnit.MILLISECONDS);
            try { fc.stopLocation(); } catch (Throwable ignored) {}
            return out[0];
        } catch (Throwable e) {
            LogBus.add("LOC", "高德定位失败，回退系统定位：" + e.getMessage());
            return null;
        } finally {
            if (client != null) {
                try { client.onDestroy(); } catch (Throwable ignored) {}
            }
        }
    }

    private static Fix toFix(AMapLocation loc) {
        if (loc == null) return null;
        if (loc.getErrorCode() != 0) {
            LogBus.add("LOC", "高德定位返回错误 " + loc.getErrorCode() + "：" + loc.getErrorInfo());
            return null;
        }
        if (!CoordTransform.isValidCoord(loc.getLatitude(), loc.getLongitude())) return null;
        Fix f = new Fix();
        // 高德返回的就是 GCJ-02，绝不能再做 wgs84ToGcj02，否则会二次偏移约 500 米
        f.lat = loc.getLatitude();
        f.lng = loc.getLongitude();
        f.acc = loc.getAccuracy();
        f.shortName = buildShortName(loc);
        f.fullName = buildFullName(loc);
        return f;
    }

    /** 小部件/胶囊用的短名：优先 POI 名，其次 街道+门牌，最后 AOI */
    private static String buildShortName(AMapLocation loc) {
        String poi = safe(loc.getPoiName());
        if (!poi.isEmpty() && poi.length() <= 14) return poi;
        String street = safe(loc.getStreet());
        String num = safe(loc.getStreetNum());
        if (!street.isEmpty()) {
            String s = street + num;
            return s.length() <= 16 ? s : street;
        }
        String aoi = safe(loc.getAoiName());
        if (!aoi.isEmpty()) return aoi.length() <= 16 ? aoi : aoi.substring(0, 16);
        return poi;
    }

    /** App 位置条用的完整地址：去掉省市前缀，保留区/街道/门牌 */
    private static String buildFullName(AMapLocation loc) {
        String addr = safe(loc.getAddress());
        if (!addr.isEmpty()) {
            String s = addr.replaceFirst("^中国", "");
            String province = safe(loc.getProvince());
            if (!province.isEmpty() && s.startsWith(province)) s = s.substring(province.length());
            String city = safe(loc.getCity());
            if (!city.isEmpty() && s.startsWith(city)) s = s.substring(city.length());
            if (!s.isEmpty()) return s;
        }
        StringBuilder sb = new StringBuilder();
        String district = safe(loc.getDistrict());
        if (!district.isEmpty()) sb.append(district);
        String street = safe(loc.getStreet());
        if (!street.isEmpty()) sb.append(street);
        String num = safe(loc.getStreetNum());
        if (!num.isEmpty()) sb.append(num);
        String poi = safe(loc.getPoiName());
        if (sb.indexOf(poi) < 0 && !poi.isEmpty()) sb.append(poi);
        return sb.toString();
    }

    private static String safe(String s) {
        return s == null ? "" : s.trim();
    }
}