package com.yadea.odo.core;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.location.Address;
import android.location.Geocoder;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import com.yadea.odo.data.OdoDb;
import com.yadea.odo.data.OdoStore;
import com.yadea.odo.widget.OdoWidget;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 纯原生手机定位与骑行轨迹采集器（零第三方 SDK、零静态耗电）：
 * - 平时停放完全不挂 GPS；
 * - 连车/同步/开机/关机时顺手抓一次手机坐标，自动纠偏到 GCJ-02 并反地理编码缓存地名；
 * - 仅在「已开机骑行中」开启按位移 >= 25 米被动打点，关机或蓝牙断开秒停 GPS 并固化最终停车位。
 */
public final class LocationTracker {

    /** 骑行打点最小位移（米）与最短间隔（毫秒） */
    private static final float RIDE_MIN_DISTANCE_M = 25f;
    private static final long RIDE_MIN_TIME_MS = 5_000L;
    /** 过滤明显飘移的大误差点（米） */
    private static final float MAX_VALID_ACC_M = 80f;
    private static final float MAX_ANCHOR_ACC_M = 200f;
    /** 上次已知位置可直接复用的保鲜期（毫秒） */
    private static final long LAST_KNOWN_FRESH_MS = 120_000L;

    private static final Object LOCK = new Object();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();

    private static boolean rideListening;
    private static double lastSavedLat;
    private static double lastSavedLng;
    private static long lastSavedTs;
    private static LocationListener rideListener;

    private LocationTracker() {}

    public static boolean hasLocationPermission(Context c) {
        return c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                || c.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    public static boolean hasFineLocation(Context c) {
        return c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    public static boolean hasBackgroundLocation(Context c) {
        if (!hasLocationPermission(c)) return false;
        if (Build.VERSION.SDK_INT < 29) return true;
        return c.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    /** 系统融合定位 Provider 名称（API 31+ 原生支持，结合惯导/WiFi/GNSS 低功耗调度） */
    private static final String FUSED_PROVIDER_NAME = "fused";

    /** 切换「骑行中按位移 >=25m 被动打点」状态；关闭或静止暂停时立刻释放 GNSS 硬件 */
    public static void setRidingTracking(Context ctx, boolean active) {
        final Context app = ctx.getApplicationContext();
        boolean shouldRun = active && OdoStore.rideTrackEnabled(app) && hasLocationPermission(app);
        MAIN.post(() -> {
            synchronized (LOCK) {
                if (shouldRun == rideListening) return;
                LocationManager lm = (LocationManager) app.getSystemService(Context.LOCATION_SERVICE);
                if (lm == null) return;
                if (!shouldRun) {
                    stopRideLocked(lm);
                    return;
                }
                startRideLocked(app, lm);
            }
        });
    }

    private static void startRideLocked(final Context app, LocationManager lm) {
        try {
            String provider = pickRideProvider(lm);
            if (provider == null) return;
            rideListener = new LocationListener() {
                @Override
                public void onLocationChanged(Location loc) {
                    handleRidePoint(app, loc);
                }
                @Override public void onStatusChanged(String p, int s, Bundle e) {}
                @Override public void onProviderEnabled(String p) {}
                @Override public void onProviderDisabled(String p) {}
            };
            lm.requestLocationUpdates(provider, RIDE_MIN_TIME_MS, RIDE_MIN_DISTANCE_M,
                    rideListener, Looper.getMainLooper());
            rideListening = true;
            LogBus.add("LOC", "已开启骑行位移打点（>=25米，源=" + provider + "）");
        } catch (SecurityException se) {
            LogBus.add("LOC", "启动骑行打点缺少定位权限");
        } catch (Exception e) {
            LogBus.add("LOC", "启动骑行打点失败：" + e.getMessage());
        }
    }

    private static void stopRideLocked(LocationManager lm) {
        try {
            if (rideListener != null) lm.removeUpdates(rideListener);
        } catch (Exception ignored) {}
        rideListener = null;
        if (rideListening) {
            rideListening = false;
            LogBus.add("LOC", "已停止骑行 GPS 打点（0 静态耗电）");
        }
    }

    private static String pickRideProvider(LocationManager lm) {
        try {
            if (Build.VERSION.SDK_INT >= 31 && lm.isProviderEnabled(FUSED_PROVIDER_NAME)) {
                return FUSED_PROVIDER_NAME;
            }
            if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) return LocationManager.GPS_PROVIDER;
            if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) return LocationManager.NETWORK_PROVIDER;
        } catch (Exception ignored) {}
        return null;
    }

    private static void handleRidePoint(Context app, Location loc) {
        if (loc == null || !OdoStore.locTrackEnabled(app)) return;
        if (loc.hasAccuracy() && loc.getAccuracy() > MAX_VALID_ACC_M) return;
        double[] gcj = CoordTransform.wgs84ToGcj02(loc.getLatitude(), loc.getLongitude());
        double lat = gcj[0], lng = gcj[1];
        if (!CoordTransform.isValidCoord(lat, lng)) return;

        long now = System.currentTimeMillis();
        if (CoordTransform.isValidCoord(lastSavedLat, lastSavedLng)) {
            double dist = CoordTransform.distanceMeters(lastSavedLat, lastSavedLng, lat, lng);
            if (dist < RIDE_MIN_DISTANCE_M && (now - lastSavedTs) < 60_000L) return;
        }
        lastSavedLat = lat;
        lastSavedLng = lng;
        lastSavedTs = now;

        OdoStore.Snap snap = OdoStore.read(app);
        double odo = snap.valid ? snap.odo : -1;
        double soc = snap.valid && snap.soc >= 0 && snap.soc <= 100 ? snap.soc : -1;
        double spd = snap.valid && snap.speed >= 0 ? snap.speed
                : (loc.hasSpeed() ? loc.getSpeed() * 3.6 : -1);
        float acc = loc.hasAccuracy() ? loc.getAccuracy() : 0f;

        IO.execute(() -> {
            try {
                OdoDb.get(app).insertTrackPoint(now, lat, lng, acc, spd, soc, odo, OdoDb.TrackPoint.SRC_RIDE_GPS);
                OdoStore.saveParkLoc(app, lat, lng, acc, now, null, null);
                resolvePlaceAsync(app, lat, lng, false);
            } catch (Exception ignored) {}
        });
    }

    /**
     * 抓取一次单点定位锚点（连车、手动同步、开关机、断连停放时顺手调用）。
     * 优先秒读最近已知新鲜定位；若过旧则发起一次带超时的单次定位。
     */
    public static void captureAnchor(Context ctx, double odo, double soc, double spd,
                                     int src, boolean preferFresh) {
        final Context app = ctx.getApplicationContext();
        if (!OdoStore.locTrackEnabled(app) || !hasLocationPermission(app)) return;
        final LocationManager lm = (LocationManager) app.getSystemService(Context.LOCATION_SERVICE);
        if (lm == null) return;

        Location best = bestLastKnown(lm);
        long now = System.currentTimeMillis();
        if (best != null && (now - best.getTime()) <= LAST_KNOWN_FRESH_MS) {
            saveAnchorLocation(app, best, odo, soc, spd, src);
            return;
        }
        // 先用较旧缓存兜底（避免空屏），同时如允许再刷一次单次新鲜定位
        if (best != null && !OdoStore.hasParkLoc(app)) {
            saveAnchorLocation(app, best, odo, soc, spd, src);
        }
        if (!preferFresh && best != null && (now - best.getTime()) <= 10 * 60_000L) {
            saveAnchorLocation(app, best, odo, soc, spd, src);
            return;
        }
        requestSingleFix(app, lm, odo, soc, spd, src);
    }

    private static Location bestLastKnown(LocationManager lm) {
        String[] providers = Build.VERSION.SDK_INT >= 31
                ? new String[]{FUSED_PROVIDER_NAME, LocationManager.GPS_PROVIDER,
                        LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER}
                : new String[]{LocationManager.GPS_PROVIDER,
                        LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER};
        Location best = null;
        for (String p : providers) {
            try {
                Location l = lm.getLastKnownLocation(p);
                if (l == null) continue;
                if (l.hasAccuracy() && l.getAccuracy() > MAX_ANCHOR_ACC_M) continue;
                if (best == null || betterLocation(l, best)) best = l;
            } catch (SecurityException ignored) {
            } catch (Exception ignored) {}
        }
        return best;
    }

    /** 两个都新鲜时优先精度（5m 的 GPS 胜过 30m 的网络定位），都过期时取更新的那个。 */
    private static boolean betterLocation(Location a, Location b) {
        long now = System.currentTimeMillis();
        boolean freshA = now - a.getTime() <= LAST_KNOWN_FRESH_MS;
        boolean freshB = now - b.getTime() <= LAST_KNOWN_FRESH_MS;
        if (freshA != freshB) return freshA;
        if (freshA) {
            float accA = a.hasAccuracy() ? a.getAccuracy() : MAX_ANCHOR_ACC_M;
            float accB = b.hasAccuracy() ? b.getAccuracy() : MAX_ANCHOR_ACC_M;
            if (Math.abs(accA - accB) > 5f) return accA < accB;
        }
        return a.getTime() > b.getTime();
    }

    private static void requestSingleFix(final Context app, final LocationManager lm,
                                         final double odo, final double soc,
                                         final double spd, final int src) {
        // 先试高德融合定位（GPS+WiFi+基站+传感器，自带 GCJ-02 与地址），失败再回退系统定位
        if (AmapLocator.available(app)) {
            IO.execute(() -> {
                AmapLocator.Fix fix = AmapLocator.requestOnce(app);
                if (fix != null) {
                    LogBus.add("LOC", String.format(Locale.US,
                            "高德定位成功 %.6f,%.6f 精度 %.1fm %s", fix.lat, fix.lng, fix.acc, fix.shortName));
                    saveAnchorFix(app, fix, odo, soc, spd, src);
                    return;
                }
                LogBus.add("LOC", "高德定位无结果，回退系统定位");
                requestSystemFix(app, lm, odo, soc, spd, src);
            });
            return;
        }
        requestSystemFix(app, lm, odo, soc, spd, src);
    }

    /**
     * 系统 LocationManager 单点定位：
     * Android 12+ 优先采用系统 FUSED_PROVIDER（室内秒回 WiFi/基站融合结果，室外自动用卫星，绝不空烧 8 秒纯 GNSS）；
     * 旧系统优先用低功耗 NETWORK_PROVIDER 秒定，失败再短时回退 GPS。
     */
    private static void requestSystemFix(final Context app, final LocationManager lm,
                                         final double odo, final double soc,
                                         final double spd, final int src) {
        MAIN.post(() -> {
            String fused = null, g = null, n = null;
            try {
                if (Build.VERSION.SDK_INT >= 31 && lm.isProviderEnabled(FUSED_PROVIDER_NAME)) {
                    fused = FUSED_PROVIDER_NAME;
                }
                if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) n = LocationManager.NETWORK_PROVIDER;
                if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) g = LocationManager.GPS_PROVIDER;
            } catch (Exception ignored) {}

            if (fused != null) {
                final String netFallback = n;
                requestOne(app, lm, fused, 5_000L, loc -> {
                    if (loc != null) saveAnchorLocation(app, loc, odo, soc, spd, src);
                    else if (netFallback != null) requestOne(app, lm, netFallback, 4_000L,
                            loc2 -> { if (loc2 != null) saveAnchorLocation(app, loc2, odo, soc, spd, src); });
                });
                return;
            }
            if (n != null) {
                final String gpsFallback = g;
                requestOne(app, lm, n, 4_000L, loc -> {
                    if (loc != null) saveAnchorLocation(app, loc, odo, soc, spd, src);
                    else if (gpsFallback != null) requestOne(app, lm, gpsFallback, 5_000L,
                            loc2 -> { if (loc2 != null) saveAnchorLocation(app, loc2, odo, soc, spd, src); });
                });
            } else if (g != null) {
                requestOne(app, lm, g, 5_000L,
                        loc -> { if (loc != null) saveAnchorLocation(app, loc, odo, soc, spd, src); });
            }
        });
    }

    private interface LocConsumer { void onLocation(Location loc); }

    /** 向单个 provider 求一次定位，带超时兜底（API30+ 用 getCurrentLocation，旧系统用 requestSingleUpdate）。 */
    private static void requestOne(final Context app, final LocationManager lm,
                                   final String provider, final long timeoutMs,
                                   final LocConsumer cb) {
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                final CancellationSignal cs = new CancellationSignal();
                MAIN.postDelayed(cs::cancel, timeoutMs);
                lm.getCurrentLocation(provider, cs, IO, loc -> cb.onLocation(loc));
                return;
            } catch (SecurityException ignored) {
            } catch (Exception ignored) {}
        }
        try {
            @SuppressWarnings("deprecation")
            LocationListener once = new LocationListener() {
                @Override public void onLocationChanged(Location loc) {
                    try { lm.removeUpdates(this); } catch (Exception ignored) {}
                    cb.onLocation(loc);
                }
                @Override public void onStatusChanged(String p, int s, Bundle e) {}
                @Override public void onProviderEnabled(String p) {}
                @Override public void onProviderDisabled(String p) {}
            };
            lm.requestSingleUpdate(provider, once, Looper.getMainLooper());
            MAIN.postDelayed(() -> {
                try { lm.removeUpdates(once); } catch (Exception ignored) {}
            }, timeoutMs);
        } catch (SecurityException ignored) {
        } catch (Exception ignored) {}
    }

    /** 保存高德定位结果（坐标已是 GCJ-02，且自带地名，无需再反编码） */
    private static void saveAnchorFix(Context app, AmapLocator.Fix fix, double odo, double soc,
                                      double spd, int src) {
        if (fix == null || !CoordTransform.isValidCoord(fix.lat, fix.lng)) return;
        final double lat = fix.lat, lng = fix.lng;
        final float acc = fix.acc;
        final String sName = fix.shortName == null ? "" : fix.shortName;
        final String fName = fix.fullName == null ? "" : fix.fullName;
        final long now = System.currentTimeMillis();
        IO.execute(() -> {
            try {
                if (!acceptAccuracy(app, lat, lng, acc, now)) return;
                boolean dup = CoordTransform.isValidCoord(lastSavedLat, lastSavedLng)
                        && CoordTransform.distanceMeters(lastSavedLat, lastSavedLng, lat, lng) < 15.0
                        && (now - lastSavedTs) < 20_000L;
                if (!dup) {
                    OdoDb.get(app).insertTrackPoint(now, lat, lng, acc, spd, soc, odo, src);
                    lastSavedLat = lat;
                    lastSavedLng = lng;
                    lastSavedTs = now;
                }
                OdoStore.saveParkLoc(app, lat, lng, acc, now, sName, fName);
                OdoWidget.refresh(app);
                if (sName.isEmpty()) resolvePlaceAsync(app, lat, lng, true);
            } catch (Exception ignored) {}
        });
    }

    /**
     * 精度守卫：30 分钟内、同一地点附近，明显更粗的定位（如 30m 网络定位）
     * 不允许覆盖已有的高精度 GPS/高德车位。
     */
    private static boolean acceptAccuracy(Context app, double lat, double lng, float acc, long now) {
        if (!OdoStore.hasParkLoc(app)) return true;
        float prevAcc = OdoStore.parkAcc(app);
        long prevTs = OdoStore.parkTime(app);
        boolean recent = prevTs > 0 && now - prevTs < 30 * 60_000L;
        double moved = CoordTransform.distanceMeters(OdoStore.parkLat(app), OdoStore.parkLng(app), lat, lng);
        return !(recent && moved < 80.0 && prevAcc > 0 && acc > 0 && acc > prevAcc + 8f);
    }

    private static void saveAnchorLocation(Context app, Location loc, double odo, double soc,
                                           double spd, int src) {
        if (loc == null) return;
        double[] gcj = CoordTransform.wgs84ToGcj02(loc.getLatitude(), loc.getLongitude());
        double lat = gcj[0], lng = gcj[1];
        if (!CoordTransform.isValidCoord(lat, lng)) return;

        long now = System.currentTimeMillis();
        float acc = loc.hasAccuracy() ? loc.getAccuracy() : 0f;
        IO.execute(() -> {
            try {
                if (!acceptAccuracy(app, lat, lng, acc, now)) return;
                // 若 20 秒内几乎原地重复锚点，不重复写 track_point，只更新最新停车时间
                boolean dup = CoordTransform.isValidCoord(lastSavedLat, lastSavedLng)
                        && CoordTransform.distanceMeters(lastSavedLat, lastSavedLng, lat, lng) < 15.0
                        && (now - lastSavedTs) < 20_000L;
                if (!dup) {
                    OdoDb.get(app).insertTrackPoint(now, lat, lng, acc, spd, soc, odo, src);
                    lastSavedLat = lat;
                    lastSavedLng = lng;
                    lastSavedTs = now;
                }
                OdoDb.PlaceItem cached = OdoDb.get(app).getPlaceCache(CoordTransform.gridKey(lat, lng));
                String sName = cached != null ? cached.shortName : "";
                String fName = cached != null ? cached.fullName : "";
                OdoStore.saveParkLoc(app, lat, lng, acc, now, sName, fName);
                OdoWidget.refresh(app);
                if (cached == null || sName.isEmpty()) {
                    resolvePlaceAsync(app, lat, lng, true);
                }
            } catch (Exception ignored) {}
        });
    }

    /** 异步解析经纬度地名（先查本地 50m 网格缓存，未命中再调系统 Geocoder） */
    public static void resolvePlaceAsync(Context app, double gcjLat, double gcjLng, boolean refreshWidget) {
        if (!CoordTransform.isValidCoord(gcjLat, gcjLng)) return;
        IO.execute(() -> {
            String key = CoordTransform.gridKey(gcjLat, gcjLng);
            OdoDb db = OdoDb.get(app);
            OdoDb.PlaceItem cached = db.getPlaceCache(key);
            if (cached != null && cached.shortName != null && !cached.shortName.isEmpty()) {
                if (OdoStore.updateParkPlaceIfNear(app, gcjLat, gcjLng, cached.shortName, cached.fullName)
                        && refreshWidget) {
                    OdoWidget.refresh(app);
                }
                return;
            }
            String[] names = reverseGeocodeSync(app, gcjLat, gcjLng);
            if (names != null && !names[0].isEmpty()) {
                db.putPlaceCache(key, names[0], names[1]);
                if (OdoStore.updateParkPlaceIfNear(app, gcjLat, gcjLng, names[0], names[1])
                        && refreshWidget) {
                    OdoWidget.refresh(app);
                }
            }
        });
    }

    /** 同步读取或解析某坐标的短地名（用于行程列表后台批量补齐地名） */
    public static String[] resolvePlaceSync(Context app, double gcjLat, double gcjLng) {
        if (!CoordTransform.isValidCoord(gcjLat, gcjLng)) return null;
        String key = CoordTransform.gridKey(gcjLat, gcjLng);
        OdoDb db = OdoDb.get(app);
        OdoDb.PlaceItem cached = db.getPlaceCache(key);
        if (cached != null && cached.shortName != null && !cached.shortName.isEmpty()) {
            return new String[]{cached.shortName, cached.fullName};
        }
        String[] names = reverseGeocodeSync(app, gcjLat, gcjLng);
        if (names != null && !names[0].isEmpty()) {
            db.putPlaceCache(key, names[0], names[1]);
        }
        return names;
    }

    @SuppressWarnings("deprecation")
    private static String[] reverseGeocodeSync(Context app, double gcjLat, double gcjLng) {
        if (!Geocoder.isPresent()) return null;
        // 存库坐标是 GCJ-02（高德瓦片坐标系），系统 Geocoder 只认 WGS-84；
        // 直接把 GCJ-02 喂进去会偏出 400~600 米，取到的是隔壁路名或无关 POI，看起来就像「地址乱码」。
        double[] wgs = CoordTransform.gcj02ToWgs84(gcjLat, gcjLng);
        double lat = wgs[0], lng = wgs[1];
        try {
            Geocoder gc = new Geocoder(app, Locale.CHINA);
            List<Address> list = gc.getFromLocation(lat, lng, 1);
            if (list == null || list.isEmpty()) return null;
            Address a = list.get(0);
            String full = buildFullAddress(a);
            String shortName = buildShortAddress(a, full);
            if (shortName.isEmpty()) return null;
            return new String[]{shortName, full.isEmpty() ? shortName : full};
        } catch (Exception ignored) {
            return null;
        }
    }

    private static String buildFullAddress(Address a) {
        String line = a.getAddressLine(0);
        if (line != null && !line.trim().isEmpty()) {
            String s = line.trim();
            // 去掉前面冗长的“中国XX省XX市”前缀，让手机一行直接看到区/路/门牌
            s = s.replaceFirst("^中国", "");
            if (a.getAdminArea() != null && s.startsWith(a.getAdminArea())) {
                s = s.substring(a.getAdminArea().length());
            }
            if (a.getLocality() != null && s.startsWith(a.getLocality())) {
                s = s.substring(a.getLocality().length());
            }
            if (!s.isEmpty()) return s;
        }
        StringBuilder sb = new StringBuilder();
        appendPart(sb, a.getSubLocality());
        appendPart(sb, a.getThoroughfare());
        appendPart(sb, a.getSubThoroughfare());
        if (a.getFeatureName() != null && !sb.toString().contains(a.getFeatureName())) {
            appendPart(sb, a.getFeatureName());
        }
        return sb.toString();
    }

    private static String buildShortAddress(Address a, String full) {
        String feat = a.getFeatureName();
        String road = a.getThoroughfare();
        if (feat != null && !feat.isEmpty() && !feat.matches("\\d+号?") && feat.length() <= 12) {
            return feat;
        }
        if (road != null && !road.isEmpty()) {
            String sub = a.getSubThoroughfare();
            String s = (sub != null && !sub.isEmpty() && sub.length() <= 6) ? road + sub : road;
            return s.length() <= 14 ? s : s.substring(0, 14);
        }
        if (a.getSubLocality() != null && !a.getSubLocality().isEmpty()) return a.getSubLocality();
        if (full != null && !full.isEmpty()) {
            return full.length() <= 12 ? full : full.substring(0, 12);
        }
        return "";
    }

    private static void appendPart(StringBuilder sb, String s) {
        if (s == null || s.trim().isEmpty()) return;
        sb.append(s.trim());
    }

    /**
     * 拉起地图应用导航到停车点。
     *
     * 优先用高德/百度自己的 URI 协议（能带中文地名、能直接落到「标记点」而不是搜索框），
     * 都不可用时才回退系统标准 geo: 协议。
     *
     * 为什么不能只用 geo:：高德收到 geo: 里的 q 参数时把它当搜索关键词，
     * 而 q 里的地名必须是百分号编码，高德又不解码，于是搜索框里会出现 %E5%8F%8C... 这种乱码。
     */
    public static void openExternalNavigation(Context ctx, double gcjLat, double gcjLng, String label) {
        if (!CoordTransform.isValidCoord(gcjLat, gcjLng)) {
            Toast.makeText(ctx, "暂无有效停车坐标，请先靠近车同步一次", Toast.LENGTH_SHORT).show();
            return;
        }
        String title = (label == null || label.isEmpty()) ? "爱车停放位置" : label;
        String enc = Uri.encode(title);

        // 1) 高德：新版只认 amapuri（androidamap 已被移除）。route/plan 直接进路线规划页，
        //    起点我的位置、终点停车点，比 viewMap 只丢一个标记点更贴近「导航去取车」。
        String amapRoute = String.format(Locale.US,
                "amapuri://route/plan/?sourceApplication=YadeaOdo&dlat=%.6f&dlon=%.6f&dname=%s&dev=0&t=0",
                gcjLat, gcjLng, enc);
        if (launchMap(ctx, "com.autonavi.minimap", amapRoute)) return;
        // 老版本高德仍可用 viewMap 显示标记点，作为第二选择
        String amapView = String.format(Locale.US,
                "androidamap://viewMap?sourceApplication=YadeaOdo&poiname=%s&lat=%.6f&lon=%.6f&dev=0",
                enc, gcjLat, gcjLng);
        if (launchMap(ctx, "com.autonavi.minimap", amapView)) return;

        // 2) 百度：baidumap://map/marker 显示标记点
        String baidu = String.format(Locale.US,
                "baidumap://map/marker?location=%.6f,%.6f&title=%s&content=%s&coord_type=gcj02&src=YadeaOdo",
                gcjLat, gcjLng, enc, enc);
        if (launchMap(ctx, "com.baidu.BaiduMap", baidu)) return;

        // 3) 腾讯：qqmap://map/marker
        String qq = String.format(Locale.US,
                "qqmap://map/marker?marker=coord:%.6f,%.6f;title:%s&referer=YadeaOdo",
                gcjLat, gcjLng, enc);
        if (launchMap(ctx, "com.tencent.map", qq)) return;

        // 4) 兜底：系统 geo: 协议。用 0,0?q= 形式（q 才是查询点），且不带地名避免乱码
        String geo = String.format(Locale.US, "geo:0,0?q=%.6f,%.6f", gcjLat, gcjLng);
        Intent gi = new Intent(Intent.ACTION_VIEW, Uri.parse(geo));
        gi.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            ctx.startActivity(gi);
        } catch (Exception e) {
            Toast.makeText(ctx, String.format(Locale.US, "未检测到地图导航应用（%.5f, %.5f）", gcjLat, gcjLng),
                    Toast.LENGTH_LONG).show();
        }
    }

    /** 只在目标地图已安装时拉起对应 URI，成功返回 true */
    private static boolean launchMap(Context ctx, String pkg, String uri) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(uri));
            i.setPackage(pkg);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** 兜底格式化坐标文本（无反地理编码结果时展示） */
    public static String formatCoordShort(double lat, double lng) {
        return String.format(Locale.US, "%.4f, %.4f", lat, lng);
    }
}
