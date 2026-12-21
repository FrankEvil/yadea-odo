package com.yadea.odo.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 纯 Java 骑行行程切分、轨迹节点融合与同路线通勤同比分析器（零 Android 依赖，便于单测）：
 * 1. 基于车机快照（odo/soc/speed）与手机 GPS 轨迹点自动切分每一段独立骑行行程；
 * 2. 将 BLE 车速/电量精准映射到 GPS 轨迹节点上，标出每个「掉电节点」；
 * 3. 起终点均在 300 米内的历史行程自动归为同一通勤路线，产出「省电/费电百分比」同比结论。
 */
public final class TripAnalyzer {

    /** 停驻满 10 分钟（且无位移）自动切分为下一段行程 */
    public static final long SPLIT_GAP_MS = 10 * 60_000L;
    /** 最小成行里程（km）或 GPS 轨迹位移（m） */
    public static final double MIN_TRIP_KM = 0.3;
    public static final double MIN_TRIP_GPS_M = 300.0;
    /** 判定同路线通勤的起终点半径（米） */
    public static final double SAME_ROUTE_RADIUS_M = 300.0;
    /** 单段相邻跳变上限（防坏数据） */
    private static final double MAX_STEP_KM = 80.0;
    /** 车机里程精度为 0.1 km，抵消十进制里程相减的浮点误差。 */
    private static final double KM_EPS = 1e-6;
    /** 开关机帧可能不带电量。只允许本段内相邻的短缺口，且实测覆盖绝大部分里程。 */
    private static final long MAX_SOC_GAP_MS = 60_000L;
    private static final double MAX_SOC_GAP_KM = 0.1;
    private static final double MIN_SOC_COVERAGE = 0.9;

    /** 纯 Java 轻量轨迹点输入（与 OdoDb.TrackPoint 对应，避免绑定 Android 类） */
    public static final class GeoSample {
        public final long ts;
        public final double lat;
        public final double lng;
        public final float acc;
        public final double spd;
        public final double soc;
        public final double odo;
        public final int src;

        public GeoSample(long ts, double lat, double lng, float acc,
                         double spd, double soc, double odo, int src) {
            this.ts = ts;
            this.lat = lat;
            this.lng = lng;
            this.acc = acc;
            this.spd = spd;
            this.soc = soc;
            this.odo = odo;
            this.src = src;
        }
    }

    /** 融合后的单个轨迹展示节点（供地图画热力线、点选查明细、标掉电点） */
    public static final class TrackNode {
        public final long ts;
        public final double lat;
        public final double lng;
        public final double odo;
        public final double soc;
        public final double speed;
        /** 是否为掉电关键节点（相对上一标注节点掉电 >=2% 或行程终点） */
        public final boolean socDropMark;

        public TrackNode(long ts, double lat, double lng, double odo,
                         double soc, double speed, boolean socDropMark) {
            this.ts = ts;
            this.lat = lat;
            this.lng = lng;
            this.odo = odo;
            this.soc = soc;
            this.speed = speed;
            this.socDropMark = socDropMark;
        }

        public boolean hasCoord() { return CoordTransform.isValidCoord(lat, lng); }
        public boolean hasSoc() { return soc >= 0 && soc <= 100; }
    }

    /** 单次骑行行程汇总 */
    public static final class Trip {
        public final long startTs;
        public final long endTs;
        public final double distKm;
        public final double odoStart;
        public final double odoEnd;
        public final double socStart;
        public final double socEnd;
        /** 与两次实测电量对应的里程，缺测的首尾距离不参与折算和加权。 */
        public final double energyKm;
        public final boolean usesNearbySoc;
        public final double maxSpeed;
        public final double avgSpeed;
        /** 行程内电量从低点明显回升，无法把净变化归于本次骑行。 */
        public final boolean hasCharge;
        /** 每 10% 电折算里程，-1 表示数据不足或异常 */
        public final double per10Km;
        public final double startLat;
        public final double startLng;
        public final double endLat;
        public final double endLng;
        public final List<TrackNode> nodes;
        /** 同路线聚类统计（由 analyzeTrips 自动填充） */
        public int sameRouteCount;
        public double routeAvgPer10;
        public int comparePct; // 正数省电 +%，负数费电 -%
        public String startPlace = "";
        public String endPlace = "";

        public Trip(long startTs, long endTs, double distKm, double odoStart, double odoEnd,
                    double socStart, double socEnd, double energyKm, boolean usesNearbySoc,
                    double maxSpeed, double avgSpeed, boolean hasCharge,
                    double startLat, double startLng, double endLat, double endLng,
                    List<TrackNode> nodes) {
            this.startTs = startTs;
            this.endTs = endTs;
            this.distKm = distKm;
            this.odoStart = odoStart;
            this.odoEnd = odoEnd;
            this.socStart = socStart;
            this.socEnd = socEnd;
            this.energyKm = energyKm;
            this.usesNearbySoc = usesNearbySoc;
            this.maxSpeed = maxSpeed;
            this.avgSpeed = avgSpeed;
            this.hasCharge = hasCharge;
            double drop = socDrop();
            double per10 = drop >= 2.0 ? energyKm / drop * 10.0 : -1;
            this.per10Km = per10 + KM_EPS >= 1.5 && per10 <= 30.0 + KM_EPS ? per10 : -1;
            this.startLat = startLat;
            this.startLng = startLng;
            this.endLat = endLat;
            this.endLng = endLng;
            this.nodes = nodes;
        }

        public int durationMinutes() {
            return Math.max(1, (int) Math.round((endTs - startTs) / 60_000.0));
        }

        public boolean hasSocDelta() {
            return endTs > startTs && !hasCharge && EnergyStats.isValidSoc(socStart)
                    && EnergyStats.isValidSoc(socEnd) && socStart >= socEnd;
        }

        public double socDrop() {
            return hasSocDelta() ? (socStart - socEnd) : -1;
        }

        /** 每公里净消耗的电量百分点，与每 10% 电折算里程共用有效性判断。 */
        public double percentPerKm() {
            return per10Km > 0 ? socDrop() / energyKm : -1;
        }

        public boolean hasGps() {
            return CoordTransform.isValidCoord(startLat, startLng) && CoordTransform.isValidCoord(endLat, endLng);
        }

        public boolean hasTrackLine() {
            int n = 0;
            for (TrackNode tn : nodes) if (tn.hasCoord()) n++;
            return n >= 2;
        }
    }

    private TripAnalyzer() {}

    /**
     * 自动切分骑行行程并做同路线通勤能耗同比（返回结果按最新行程倒序排列）。
     * 即使历史快照尚未采集 GPS，也会基于里程/电量/车速切出清晰行程，老数据不空屏。
     */
    public static List<Trip> analyzeTrips(List<EnergyStats.Sample> snapsAsc,
                                          List<GeoSample> geosAsc) {
        List<EnergyStats.Sample> snaps = snapsAsc == null ? Collections.<EnergyStats.Sample>emptyList() : snapsAsc;
        List<GeoSample> geos = geosAsc == null ? Collections.<GeoSample>emptyList() : geosAsc;

        List<long[]> windows = extractRideWindows(snaps, geos);
        List<Trip> trips = new ArrayList<>();
        for (long[] win : windows) {
            Trip t = buildTrip(win[0], win[1], snaps, geos);
            if (t != null) trips.add(t);
        }

        // 同路线通勤聚类（起终点均在 300 米内自动归类并算同比）
        annotateSameRoutes(trips);

        // 按最新行程在前返回
        Collections.reverse(trips);
        return trips;
    }

    /**
     * 先从快照变化流识别骑行时间窗口 [startTs, endTs]；
     * 若某时段内只有 GPS 位移打点（例如 BLE 偶发漏采），也一并补全窗口。
     */
    private static List<long[]> extractRideWindows(List<EnergyStats.Sample> snaps, List<GeoSample> geos) {
        List<long[]> out = new ArrayList<>();
        long curStart = -1;
        long curEnd = -1;
        long idleStart = -1; // 记录连续静止停驻的起始时刻
        double idleMinSoc = Double.POSITIVE_INFINITY;
        EnergyStats.Sample prev = null;

        for (EnergyStats.Sample s : snaps) {
            if (s.odo <= 0) continue;
            if (prev == null) {
                prev = s;
                continue;
            }
            long gap = s.ts - prev.ts;
            double dOdo = s.odo - prev.odo;
            boolean moving = (dOdo + KM_EPS >= 0.1 && dOdo <= MAX_STEP_KM) || s.speed > 0.5;
            // 停车慢充时相邻快照可能只增加 1%，需从本次停驻的最低电量累计。
            if (idleStart < 0) idleMinSoc = Double.POSITIVE_INFINITY;
            if (EnergyStats.isValidSoc(prev.soc)) idleMinSoc = Math.min(idleMinSoc, prev.soc);
            boolean charged = EnergyStats.isValidSoc(s.soc)
                    && s.soc - idleMinSoc >= EnergyStats.CHARGE_JUMP_SOC;
            // 当采样稀疏（例如漏采 12~30 分钟）但区间均速 >= 5 km/h 时，属于同一段连续骑行而非停驻
            double stepHours = Math.max(1.0 / 3600.0, gap / 3600_000.0);
            boolean continuousRide = moving && gap <= 45 * 60_000L
                    && (gap <= SPLIT_GAP_MS || (dOdo / stepHours) >= 5.0);

            if (charged) {
                if (curStart >= 0) {
                    out.add(new long[]{curStart, curEnd});
                    curStart = -1;
                    curEnd = -1;
                    idleStart = -1;
                }
                prev = s;
                continue;
            }

            if (moving) {
                if (curStart < 0) {
                    curStart = (gap <= 30 * 60_000L) ? prev.ts : s.ts;
                    curEnd = s.ts;
                } else if (!continuousRide) {
                    // 间隔过长且均速偏低，视为两段独立行程
                    out.add(new long[]{curStart, curEnd});
                    curStart = s.ts;
                    curEnd = s.ts;
                } else {
                    curEnd = s.ts;
                }
                idleStart = -1;
            } else if (curStart >= 0) {
                if (idleStart < 0) {
                    idleStart = prev.ts;
                    // 只保留刚从骑行转为静止的收尾快照，不把后续停车掉电计入骑行。
                    if (prev.speed > 0.5 && gap <= 90_000L
                            && (!EnergyStats.isValidSoc(prev.soc) || s.soc <= prev.soc)) curEnd = s.ts;
                }
                if (s.ts - idleStart >= SPLIT_GAP_MS) {
                    // 确认已静止停驻 >= 10 分钟，以刚停稳点收尾切段
                    out.add(new long[]{curStart, curEnd});
                    curStart = -1;
                    curEnd = -1;
                    idleStart = -1;
                }
            }
            prev = s;
        }
        if (curStart >= 0) {
            out.add(new long[]{curStart, curEnd});
        }

        // 如果某些 GPS 骑行打点完全落在快照窗口之外，补充纯 GPS 行程窗口
        long gStart = -1, gEnd = -1;
        double gDist = 0;
        GeoSample lastG = null;
        for (GeoSample g : geos) {
            if (!CoordTransform.isValidCoord(g.lat, g.lng)) continue;
            if (isCoveredByWindows(g.ts, out)) continue;
            if (lastG == null || g.ts - lastG.ts > SPLIT_GAP_MS) {
                if (gStart >= 0 && gDist >= MIN_TRIP_GPS_M) {
                    out.add(new long[]{gStart, gEnd});
                }
                gStart = g.ts;
                gEnd = g.ts;
                gDist = 0;
            } else {
                double step = CoordTransform.distanceMeters(lastG.lat, lastG.lng, g.lat, g.lng);
                if (step >= 10 && step <= 3000) gDist += step;
                gEnd = g.ts;
            }
            lastG = g;
        }
        if (gStart >= 0 && gDist >= MIN_TRIP_GPS_M) {
            out.add(new long[]{gStart, gEnd});
        }

        Collections.sort(out, (a, b) -> Long.compare(a[0], b[0]));
        return out;
    }

    private static boolean isCoveredByWindows(long ts, List<long[]> wins) {
        for (long[] w : wins) {
            if (ts >= w[0] - 120_000L && ts <= w[1] + 120_000L) return true;
        }
        return false;
    }

    private static Trip buildTrip(long fromTs, long toTs,
                                  List<EnergyStats.Sample> allSnaps,
                                  List<GeoSample> allGeos) {
        List<EnergyStats.Sample> segSnaps = new ArrayList<>();
        for (EnergyStats.Sample s : allSnaps) {
            if (s.ts >= fromTs && s.ts <= toTs && s.odo > 0) segSnaps.add(s);
        }
        List<GeoSample> segGeos = new ArrayList<>();
        // GPS 点放宽前后 90 秒窗口，捕捉刚开机/刚停稳落下的锚点
        for (GeoSample g : allGeos) {
            if (g.ts >= fromTs - 90_000L && g.ts <= toTs + 90_000L
                    && CoordTransform.isValidCoord(g.lat, g.lng)) {
                segGeos.add(g);
            }
        }

        double distKm = 0;
        double odoStart = -1, odoEnd = -1;
        double socStart = -1, socEnd = -1;
        double energyKm = 0;
        boolean usesNearbySoc = false;
        boolean hasCharge = false;
        double maxSpeed = 0;
        if (!segSnaps.isEmpty()) {
            EnergyStats.Sample first = segSnaps.get(0), last = segSnaps.get(segSnaps.size() - 1);
            odoStart = first.odo;
            odoEnd = last.odo;
            // GPS 节点可能重复引用缓存电量，只采信本段车机快照。
            if (first.ts == fromTs && EnergyStats.isValidSoc(first.soc)) socStart = first.soc;
            if (last.ts == toTs && last.ts > first.ts && EnergyStats.isValidSoc(last.soc)) socEnd = last.soc;
            double minSoc = Double.POSITIVE_INFINITY;
            double prevOdo = odoStart;
            EnergyStats.Sample firstSoc = null, lastSoc = null;
            boolean consistentOdo = true;
            for (EnergyStats.Sample s : segSnaps) {
                double step = s.odo - prevOdo;
                if (step > 0 && step <= MAX_STEP_KM) distKm += step;
                if (step < -KM_EPS || step > MAX_STEP_KM) consistentOdo = false;
                prevOdo = s.odo;
                if (EnergyStats.isValidSoc(s.soc)) {
                    if (firstSoc == null) firstSoc = s;
                    lastSoc = s;
                    minSoc = Math.min(minSoc, s.soc);
                    if (s.soc - minSoc >= EnergyStats.CHARGE_JUMP_SOC) hasCharge = true;
                }
                if (s.speed > maxSpeed) maxSpeed = s.speed;
            }
            // 只向行程内收缩实测区间，保留原行程时间和里程，不能借用下一次开机的电量。
            if ((first.soc == -1 || last.soc == -1) && !hasCharge && consistentOdo
                    && first.ts == fromTs && last.ts == toTs
                    && firstSoc != null && lastSoc.ts > firstSoc.ts
                    && nearBoundary(first, firstSoc) && nearBoundary(last, lastSoc)) {
                double coveredKm = lastSoc.odo - firstSoc.odo;
                if (coveredKm + KM_EPS >= Math.max(MIN_TRIP_KM, distKm * MIN_SOC_COVERAGE)) {
                    socStart = firstSoc.soc;
                    socEnd = lastSoc.soc;
                    energyKm = coveredKm;
                    usesNearbySoc = true;
                }
            }
        }

        double gpsDistM = 0;
        for (int i = 1; i < segGeos.size(); i++) {
            GeoSample a = segGeos.get(i - 1), b = segGeos.get(i);
            double step = CoordTransform.distanceMeters(a.lat, a.lng, b.lat, b.lng);
            if (step >= 5 && step <= 3000) gpsDistM += step;
            if (b.spd > maxSpeed) maxSpeed = b.spd;
        }
        if (distKm + KM_EPS < MIN_TRIP_KM && gpsDistM >= MIN_TRIP_GPS_M) {
            distKm = gpsDistM / 1000.0;
        }
        if (distKm + KM_EPS < MIN_TRIP_KM) return null;
        if (!usesNearbySoc && socStart >= 0 && socEnd >= 0) energyKm = distKm;

        long actualStart = fromTs;
        long actualEnd = toTs;
        if (!segSnaps.isEmpty()) {
            actualStart = segSnaps.get(0).ts;
            actualEnd = segSnaps.get(segSnaps.size() - 1).ts;
        }
        if (!segGeos.isEmpty()) {
            actualStart = Math.min(actualStart, segGeos.get(0).ts);
            actualEnd = Math.max(actualEnd, segGeos.get(segGeos.size() - 1).ts);
        }
        double durHours = Math.max(1.0 / 60.0, (actualEnd - actualStart) / 3600_000.0);
        double avgSpeed = Math.min(60.0, distKm / durHours);

        List<TrackNode> nodes = fuseTrackNodes(segSnaps, segGeos);
        double sLat = 0, sLng = 0, eLat = 0, eLng = 0;
        if (!segGeos.isEmpty()) {
            sLat = segGeos.get(0).lat;
            sLng = segGeos.get(0).lng;
            eLat = segGeos.get(segGeos.size() - 1).lat;
            eLng = segGeos.get(segGeos.size() - 1).lng;
        }

        return new Trip(actualStart, actualEnd, distKm, odoStart, odoEnd,
                socStart, socEnd, energyKm, usesNearbySoc, maxSpeed, avgSpeed, hasCharge,
                sLat, sLng, eLat, eLng, nodes);
    }

    private static boolean nearBoundary(EnergyStats.Sample edge, EnergyStats.Sample reading) {
        return edge == reading || (edge.soc == -1
                && Math.abs(edge.ts - reading.ts) <= MAX_SOC_GAP_MS
                && Math.abs(edge.odo - reading.odo) <= MAX_SOC_GAP_KM + KM_EPS);
    }

    /** 将车机快照（odo/soc/spd）与 GPS 打点融合成可供地图渲染与点选的轨迹节点序列 */
    private static List<TrackNode> fuseTrackNodes(List<EnergyStats.Sample> snaps, List<GeoSample> geos) {
        List<TrackNode> out = new ArrayList<>();
        if (!geos.isEmpty()) {
            double lastMarkedSoc = -1;
            int n = geos.size();
            for (int i = 0; i < n; i++) {
                GeoSample g = geos.get(i);
                EnergyStats.Sample near = nearestSnap(snaps, g.ts);
                double odo = g.odo > 0 ? g.odo : (near != null ? near.odo : -1);
                double soc = (g.soc >= 0 && g.soc <= 100) ? g.soc
                        : (near != null && near.soc >= 0 && near.soc <= 100 ? near.soc : -1);
                double spd = g.spd >= 0 ? g.spd : (near != null && near.speed >= 0 ? near.speed : 0);
                // 若相邻两点无速度值，可用位移/时间补算参考速度
                if (spd <= 0.1 && i > 0 && i < n - 1) {
                    GeoSample prev = geos.get(i - 1);
                    long dt = g.ts - prev.ts;
                    if (dt >= 2000 && dt <= 120_000) {
                        double dm = CoordTransform.distanceMeters(prev.lat, prev.lng, g.lat, g.lng);
                        double calc = (dm / (dt / 1000.0)) * 3.6;
                        if (calc >= 3.0 && calc <= 55.0) spd = calc;
                    }
                }
                boolean markDrop = false;
                if (soc >= 0 && soc <= 100) {
                    if (lastMarkedSoc < 0) {
                        lastMarkedSoc = soc;
                    } else if (lastMarkedSoc - soc >= 2.0 || i == n - 1) {
                        markDrop = (lastMarkedSoc - soc >= 1.0);
                        lastMarkedSoc = soc;
                    }
                }
                out.add(new TrackNode(g.ts, g.lat, g.lng, odo, soc, spd, markDrop));
            }
            return downsampleNodes(out, 120);
        }

        // 老数据没有 GPS 点时，也把快照节点保留下来，方便在详情页查看各时刻电量/速度变化
        double lastMarkedSoc = -1;
        for (int i = 0; i < snaps.size(); i++) {
            EnergyStats.Sample s = snaps.get(i);
            boolean markDrop = false;
            if (s.soc >= 0 && s.soc <= 100) {
                if (lastMarkedSoc < 0) lastMarkedSoc = s.soc;
                else if (lastMarkedSoc - s.soc >= 2.0) {
                    markDrop = true;
                    lastMarkedSoc = s.soc;
                }
            }
            out.add(new TrackNode(s.ts, 0, 0, s.odo, s.soc, Math.max(0, s.speed), markDrop));
        }
        return downsampleNodes(out, 60);
    }

    private static EnergyStats.Sample nearestSnap(List<EnergyStats.Sample> snaps, long ts) {
        if (snaps.isEmpty()) return null;
        int lo = 0, hi = snaps.size() - 1;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (snaps.get(mid).ts < ts) lo = mid + 1;
            else hi = mid;
        }
        EnergyStats.Sample best = snaps.get(lo);
        if (lo > 0) {
            EnergyStats.Sample prev = snaps.get(lo - 1);
            if (Math.abs(ts - prev.ts) < Math.abs(best.ts - ts)) best = prev;
        }
        return best;
    }

    /** 抽稀超长轨迹，保留首尾、掉电标记点与均匀关键点 */
    private static List<TrackNode> downsampleNodes(List<TrackNode> src, int maxPoints) {
        if (src.size() <= maxPoints) return src;
        List<TrackNode> out = new ArrayList<>(maxPoints);
        int n = src.size();
        double step = (double) (n - 1) / (maxPoints - 1);
        int nextKeep = 0;
        for (int i = 0; i < n; i++) {
            TrackNode tn = src.get(i);
            boolean must = (i == 0 || i == n - 1 || tn.socDropMark);
            if (must || i >= nextKeep) {
                out.add(tn);
                if (i >= nextKeep) nextKeep = (int) Math.round(out.size() * step);
            }
        }
        return out;
    }

    /** 起终点 300 米内自动归类为同一通勤路线并计算能耗同比 */
    private static void annotateSameRoutes(List<Trip> trips) {
        int n = trips.size();
        for (int i = 0; i < n; i++) {
            Trip cur = trips.get(i);
            if (!cur.hasGps()) continue;
            int cnt = 0;
            double totalKm = 0, totalDrop = 0;
            int per10Cnt = 0;
            for (int j = 0; j < n; j++) {
                Trip other = trips.get(j);
                if (!other.hasGps()) continue;
                double dStart = CoordTransform.distanceMeters(cur.startLat, cur.startLng, other.startLat, other.startLng);
                double dEnd = CoordTransform.distanceMeters(cur.endLat, cur.endLng, other.endLat, other.endLng);
                if (dStart <= SAME_ROUTE_RADIUS_M && dEnd <= SAME_ROUTE_RADIUS_M) {
                    cnt++;
                    if (other.per10Km > 0) {
                        totalKm += other.energyKm;
                        totalDrop += other.socDrop();
                        per10Cnt++;
                    }
                }
            }
            cur.sameRouteCount = cnt;
            if (cnt >= 2 && per10Cnt >= 2 && cur.per10Km > 0) {
                // 短途和长途掉电不同，按实际累计里程与掉电计算同路线基准。
                double avg = totalKm / totalDrop * 10;
                cur.routeAvgPer10 = avg;
                cur.comparePct = (int) Math.round((cur.per10Km - avg) / avg * 100.0);
            }
        }
    }
}
