package com.yadea.odo.core;

import java.util.Locale;

/**
 * 纯 Java 地理坐标与瓦片投影工具（零外部依赖）：
 * - WGS-84（Android GPS 原生）→ GCJ-02（国内高德/腾讯路网瓦片与导航）纠偏
 * - 球面 Haversine 距离（米）
 * - Web Mercator 瓦片坐标与像素偏移换算
 */
public final class CoordTransform {

    private static final double PI = Math.PI;
    private static final double A = 6378245.0;
    private static final double EE = 0.00669342162296594323;
    private static final double EARTH_R = 6371000.0;

    private CoordTransform() {}

    /** 是否位于中国大陆粗略矩形之外（境外无需火星坐标纠偏） */
    public static boolean outOfChina(double lat, double lng) {
        return lng < 72.004 || lng > 137.8347 || lat < 0.8293 || lat > 55.8271;
    }

    /** WGS-84 转 GCJ-02，返回 {gcjLat, gcjLng} */
    public static double[] wgs84ToGcj02(double lat, double lng) {
        if (outOfChina(lat, lng)) return new double[]{lat, lng};
        double dLat = transformLat(lng - 105.0, lat - 35.0);
        double dLng = transformLng(lng - 105.0, lat - 35.0);
        double radLat = lat / 180.0 * PI;
        double magic = Math.sin(radLat);
        magic = 1.0 - EE * magic * magic;
        double sqrtMagic = Math.sqrt(magic);
        dLat = (dLat * 180.0) / ((A * (1.0 - EE)) / (magic * sqrtMagic) * PI);
        dLng = (dLng * 180.0) / (A / sqrtMagic * Math.cos(radLat) * PI);
        return new double[]{lat + dLat, lng + dLng};
    }

    /**
     * GCJ-02 转回 WGS-84（迭代逼近，误差 < 0.5 米）。
     * 系统 Geocoder 期望 WGS-84 输入，直接拿存下来的 GCJ-02 去反编码会偏出 400~600 米，
     * 这是「同一个点却出现两个不同地名」的根因。
     */
    public static double[] gcj02ToWgs84(double lat, double lng) {
        if (outOfChina(lat, lng)) return new double[]{lat, lng};
        double wLat = lat, wLng = lng;
        for (int i = 0; i < 8; i++) {
            double[] g = wgs84ToGcj02(wLat, wLng);
            double dLat = g[0] - lat, dLng = g[1] - lng;
            if (Math.abs(dLat) < 1e-9 && Math.abs(dLng) < 1e-9) break;
            wLat -= dLat;
            wLng -= dLng;
        }
        return new double[]{wLat, wLng};
    }

    private static double transformLat(double x, double y) {
        double ret = -100.0 + 2.0 * x + 3.0 * y + 0.2 * y * y + 0.1 * x * y + 0.2 * Math.sqrt(Math.abs(x));
        ret += (20.0 * Math.sin(6.0 * x * PI) + 20.0 * Math.sin(2.0 * x * PI)) * 2.0 / 3.0;
        ret += (20.0 * Math.sin(y * PI) + 40.0 * Math.sin(y / 3.0 * PI)) * 2.0 / 3.0;
        ret += (160.0 * Math.sin(y / 12.0 * PI) + 320.0 * Math.sin(y * PI / 30.0)) * 2.0 / 3.0;
        return ret;
    }

    private static double transformLng(double x, double y) {
        double ret = 300.0 + x + 2.0 * y + 0.1 * x * x + 0.1 * x * y + 0.1 * Math.sqrt(Math.abs(x));
        ret += (20.0 * Math.sin(6.0 * x * PI) + 20.0 * Math.sin(2.0 * x * PI)) * 2.0 / 3.0;
        ret += (20.0 * Math.sin(x * PI) + 40.0 * Math.sin(x / 3.0 * PI)) * 2.0 / 3.0;
        ret += (150.0 * Math.sin(x / 12.0 * PI) + 300.0 * Math.sin(x / 30.0 * PI)) * 2.0 / 3.0;
        return ret;
    }

    /** 两点球面距离（米） */
    public static double distanceMeters(double lat1, double lng1, double lat2, double lng2) {
        double rLat1 = Math.toRadians(lat1);
        double rLat2 = Math.toRadians(lat2);
        double dLat = rLat2 - rLat1;
        double dLng = Math.toRadians(lng2 - lng1);
        double sinLat = Math.sin(dLat / 2.0);
        double sinLng = Math.sin(dLng / 2.0);
        double a = sinLat * sinLat + Math.cos(rLat1) * Math.cos(rLat2) * sinLng * sinLng;
        double c = 2.0 * Math.atan2(Math.sqrt(a), Math.sqrt(Math.max(0.0, 1.0 - a)));
        return EARTH_R * c;
    }

    /** Web Mercator 连续瓦片浮点坐标 {tileX, tileY}（乘 256 即全局世界像素坐标） */
    public static double[] latLngToTileXY(double lat, double lng, int zoom) {
        double clampedLat = Math.max(-85.05112878, Math.min(85.05112878, lat));
        double n = Math.pow(2.0, zoom);
        double x = (lng + 180.0) / 360.0 * n;
        double rad = Math.toRadians(clampedLat);
        double y = (1.0 - Math.log(Math.tan(rad) + 1.0 / Math.cos(rad)) / PI) / 2.0 * n;
        return new double[]{x, y};
    }

    /** 约 50 米精度的网格键，用于本地地名缓存去重 */
    public static String gridKey(double lat, double lng) {
        long gLat = Math.round(lat * 2000.0);
        long gLng = Math.round(lng * 2000.0);
        return String.format(Locale.US, "%d_%d", gLat, gLng);
    }

    /** 校验经纬度是否在有效范围内且非 (0,0) */
    public static boolean isValidCoord(double lat, double lng) {
        if (Double.isNaN(lat) || Double.isNaN(lng)) return false;
        if (Math.abs(lat) < 0.01 && Math.abs(lng) < 0.01) return false;
        return lat >= -90.0 && lat <= 90.0 && lng >= -180.0 && lng <= 180.0;
    }
}
