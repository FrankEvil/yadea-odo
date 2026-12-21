import com.yadea.odo.core.CoordTransform;
import com.yadea.odo.core.EnergyStats;
import com.yadea.odo.core.TripAnalyzer;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * 纯 JVM 单元测试：验证坐标纠偏、距离/瓦片投影、行程自动切分、掉电点标注与同路线能耗同比。
 */
public class TripAnalyzerTest {

    private static int passed = 0;

    private static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError("FAIL: " + msg);
        passed++;
    }

    public static void main(String[] args) {
        testCoordTransform();
        testTripSplitAndSameRoute();
        testLegacySnapsWithoutGps();
        testEnergyCoverage();
        testMissingParkingSoc();
        testNearbySocLimits();
        testParkingAndCharging();
        testDistanceThresholds();
        testSplitOnRealStopButNotSparseRide();
        testFilterTinyJitter();
        System.out.println("ALL_PASS (" + passed + " checks)");
    }

    private static void testCoordTransform() {
        // 成都天府广场附近 WGS-84 -> GCJ-02 偏移应在 100~800 米内
        double wLat = 30.6574, wLng = 104.0658;
        double[] gcj = CoordTransform.wgs84ToGcj02(wLat, wLng);
        double shift = CoordTransform.distanceMeters(wLat, wLng, gcj[0], gcj[1]);
        check(shift > 100 && shift < 800, "成都坐标纠偏偏移合理: " + shift);

        // 境外（东京）不纠偏
        double[] jp = CoordTransform.wgs84ToGcj02(35.6812, 139.7671);
        check(Math.abs(jp[0] - 35.6812) < 1e-9 && Math.abs(jp[1] - 139.7671) < 1e-9, "境外不纠偏");

        // 球面距离（天府广场 -> 天府软件园约 12~14 km）
        double d = CoordTransform.distanceMeters(30.6574, 104.0658, 30.5415, 104.0695);
        check(d > 12000 && d < 14000, "天府广场到软件园距离合理: " + d);

        // 瓦片坐标范围（zoom 16: 0..65536）
        double[] tile = CoordTransform.latLngToTileXY(gcj[0], gcj[1], 16);
        check(tile[0] > 50000 && tile[0] < 55000, "成都 tileX 合理: " + tile[0]);
        check(tile[1] > 26000 && tile[1] < 29000, "成都 tileY 合理: " + tile[1]);

        // GCJ-02 -> WGS-84 逆变换：往返误差必须 < 1 米，且偏移量与正向一致（约 367m）
        double[] back = CoordTransform.gcj02ToWgs84(gcj[0], gcj[1]);
        double roundTrip = CoordTransform.distanceMeters(back[0], back[1], wLat, wLng);
        check(roundTrip < 1.0, "GCJ-02 逆变换往返误差 < 1m: " + roundTrip);
        double inverseShift = CoordTransform.distanceMeters(back[0], back[1], gcj[0], gcj[1]);
        check(Math.abs(inverseShift - shift) < 1.0, "逆变换偏移与正向一致: " + inverseShift + " vs " + shift);
        // Geocoder 修正是关键：拿 GCJ-02 当 WGS-84 反编码会偏出 300 米以上
        check(inverseShift > 300, "误用坐标系时偏移足够大（证明必须逆变换）: " + inverseShift);

        // 同 10m 内共享 50m 网格键
        String k1 = CoordTransform.gridKey(30.54150, 104.06950);
        String k2 = CoordTransform.gridKey(30.54152, 104.06951);
        check(k1.equals(k2), "相近点共享缓存网格键: " + k1 + " vs " + k2);
    }

    private static void testTripSplitAndSameRoute() {
        long base = 1734220800_000L; // 基准时间
        List<EnergyStats.Sample> snaps = new ArrayList<>();
        List<TripAnalyzer.GeoSample> geos = new ArrayList<>();

        // 行程 1（昨日早高峰，家->公司 14.7 km，62% -> 41%，耗时 37 分 -> 7.0 km/10%）
        snaps.add(new EnergyStats.Sample(base,                 2879.7, 62, 0));
        snaps.add(new EnergyStats.Sample(base + 12 * 60_000L,  2884.7, 55, 28));
        snaps.add(new EnergyStats.Sample(base + 25 * 60_000L,  2889.8, 48, 36));
        snaps.add(new EnergyStats.Sample(base + 37 * 60_000L,  2894.4, 41, 0));

        geos.add(new TripAnalyzer.GeoSample(base,                 30.4900, 104.0400, 10f, 0,  62, 2879.7, 3));
        geos.add(new TripAnalyzer.GeoSample(base + 12 * 60_000L,  30.5100, 104.0550, 12f, 28, 55, 2884.7, 0));
        geos.add(new TripAnalyzer.GeoSample(base + 25 * 60_000L,  30.5300, 104.0650, 10f, 36, 48, 2889.8, 0));
        geos.add(new TripAnalyzer.GeoSample(base + 37 * 60_000L,  30.5415, 104.0695, 10f, 0,  41, 2894.4, 2));

        // 夜间充满电到 100%（次日早高峰，家->公司同路线 14.7 km，100% -> 82%，耗时 40 分 -> 8.17 km/10% 更省电）
        long day2 = base + 24 * 3600_000L;
        snaps.add(new EnergyStats.Sample(day2 - 10 * 60_000L,  2894.4, 100, 0));
        int day2Start = snaps.size();
        snaps.add(new EnergyStats.Sample(day2,                 2894.4, 100, 0));
        snaps.add(new EnergyStats.Sample(day2 + 15 * 60_000L,  2900.2, 93,  25));
        snaps.add(new EnergyStats.Sample(day2 + 28 * 60_000L,  2905.5, 87,  38));
        snaps.add(new EnergyStats.Sample(day2 + 40 * 60_000L,  2909.1, 82,  0));

        // 起终点偏差 ~50 米（在 300 米聚类半径内）
        geos.add(new TripAnalyzer.GeoSample(day2,                 30.4903, 104.0402, 10f, 0,  100, 2894.4, 3));
        geos.add(new TripAnalyzer.GeoSample(day2 + 15 * 60_000L,  30.5105, 104.0555, 10f, 25, 93,  2900.2, 0));
        geos.add(new TripAnalyzer.GeoSample(day2 + 28 * 60_000L,  30.5302, 104.0653, 10f, 38, 87,  2905.5, 0));
        geos.add(new TripAnalyzer.GeoSample(day2 + 40 * 60_000L,  30.5417, 104.0697, 10f, 0,  82,  2909.1, 2));

        List<TripAnalyzer.Trip> trips = TripAnalyzer.analyzeTrips(snaps, geos);
        check(trips.size() == 2, "准确切出 2 段行程，实际=" + trips.size());

        TripAnalyzer.Trip latest = trips.get(0); // 倒序，最新在前
        TripAnalyzer.Trip older = trips.get(1);
        check(!latest.usesNearbySoc && latest.energyKm == latest.distKm, "首尾电量齐全时按全程计算");
        check(Math.abs(latest.distKm - 14.7) < 0.05, "行程 2 里程准确: " + latest.distKm);
        check(latest.socDrop() == 18.0, "行程 2 耗电 18%: " + latest.socDrop());
        check(Math.abs(latest.percentPerKm() - 18 / 14.7) < 1e-6, "每公里耗电按本次净掉电计算");
        check(Math.abs(older.percentPerKm() - 21 / 14.7) < 1e-6, "同路线前次骑行独立计算");
        check(latest.maxSpeed == 38.0, "行程 2 极速 38: " + latest.maxSpeed);
        check(latest.sameRouteCount == 2, "同路线聚类数为 2: " + latest.sameRouteCount);
        check(Math.abs(latest.routeAvgPer10 - 29.4 / 39 * 10) < 1e-6, "同路线按总里程和总耗电加权");
        check(latest.comparePct > 0, "今日更省电同比应为正: " + latest.comparePct);
        check(older.comparePct < 0, "昨日相对费电同比应为负: " + older.comparePct);

        int dropMarks = 0;
        for (TripAnalyzer.TrackNode n : latest.nodes) if (n.socDropMark) dropMarks++;
        check(dropMarks >= 2, "应自动标注多个掉电节点: " + dropMarks);

        // 第二天起步后 0.1 km 才读到电量，GPS 缓存仍有起点电量。
        snaps.set(day2Start, new EnergyStats.Sample(day2, 2894.4, -1, 0));
        snaps.add(day2Start + 1, new EnergyStats.Sample(day2 + 60_000L, 2894.5, 99, 20));
        TripAnalyzer.Trip delayed = TripAnalyzer.analyzeTrips(snaps, geos).get(0);
        check(delayed.startTs == day2 && delayed.usesNearbySoc && delayed.socStart == 99,
                "起点缺测允许向后取 60 秒内的车机电量，保留出发时间");
        check(Math.abs(delayed.energyKm - 14.6) < 1e-6 && Math.abs(delayed.distKm - 14.7) < 1e-6,
                "出发缺测距离只从能耗里程扣除");
        check(Math.abs(delayed.routeAvgPer10 - (14.7 + 14.6) / (21 + 17) * 10) < 1e-6,
                "同路线按两次实测区间加权");
    }

    private static void testLegacySnapsWithoutGps() {
        long t = 1734000000_000L;
        List<EnergyStats.Sample> snaps = Arrays.asList(
                new EnergyStats.Sample(t,                2865.4, 82, 0),
                new EnergyStats.Sample(t + 10 * 60_000L, 2870.0, 75, 32),
                new EnergyStats.Sample(t + 22 * 60_000L, 2875.4, 68, 0)
        );
        List<TripAnalyzer.Trip> trips = TripAnalyzer.analyzeTrips(snaps, Collections.<TripAnalyzer.GeoSample>emptyList());
        check(trips.size() == 1, "无 GPS 老数据仍切出 1 段行程");
        check(!trips.get(0).hasGps(), "老数据标记 hasGps=false");
        check(trips.get(0).nodes.size() == 3, "老数据保留 3 个可点节点");
        check(Math.abs(trips.get(0).distKm - 10.0) < 0.05, "老数据里程准确");
        check(Math.abs(trips.get(0).percentPerKm() - 1.4) < 1e-6, "无 GPS 快照同样可算每公里耗电");
    }

    private static TripAnalyzer.Trip ride(double... levels) {
        List<EnergyStats.Sample> snaps = new ArrayList<>();
        for (int i = 0; i < levels.length; i++) {
            snaps.add(new EnergyStats.Sample(i * 120_000L, 100 + i, levels[i], 30));
        }
        List<TripAnalyzer.Trip> trips = TripAnalyzer.analyzeTrips(snaps, null);
        check(trips.size() == 1, "应保留一次骑行 " + Arrays.toString(levels));
        return trips.get(0);
    }

    private static void checkUnknown(TripAnalyzer.Trip trip, String reason) {
        check(!trip.hasSocDelta() && trip.socDrop() == -1, reason + "不展示实测耗电");
        check(trip.percentPerKm() == -1 && trip.per10Km == -1, reason + "不计算平均");
    }

    private static void testEnergyCoverage() {
        checkUnknown(ride(-1, 80, 76), "缺起点");
        checkUnknown(ride(80, 76, -1), "缺终点");
        checkUnknown(ride(-1, 80, -1), "仅一次有效电量");
        checkUnknown(ride(101, 80, 74), "电量越界");
        checkUnknown(ride(80, 81), "终点电量回升");
        checkUnknown(ride(90, 80, 83, 85, 82), "途中电量累计回升 5 个百分点");
        checkUnknown(ride(90, 80, -1, 86, 82), "充电期间漏采");
        TripAnalyzer.Trip shortRide = ride(80, 79);
        check(shortRide.socDrop() == 1 && shortRide.per10Km == -1 && shortRide.percentPerKm() == -1,
                "低于 2 个百分点只展示实测耗电");
        TripAnalyzer.Trip unchanged = ride(80, 80);
        check(unchanged.socDrop() == 0 && unchanged.percentPerKm() == -1, "两端同电量与缺测区分");
        check(ride(4, -1, 0).percentPerKm() == 2, "中间漏采但两端有效，0% 是合法读数");
        check(ride(80, 60).percentPerKm() == -1, "超出合理范围不推算平均耗电");
        List<TripAnalyzer.GeoSample> geos = Arrays.asList(
                new TripAnalyzer.GeoSample(60_000, 30.49, 104.04, 10, 20, 90, 100, 0),
                new TripAnalyzer.GeoSample(180_000, 30.50, 104.04, 10, 20, 88, 101, 0));
        List<EnergyStats.Sample> singleSnap = Collections.singletonList(
                new EnergyStats.Sample(120_000, 100, 89, 20));
        checkUnknown(TripAnalyzer.analyzeTrips(singleSnap, geos).get(0), "仅有 GPS 和一次车机快照");
        checkUnknown(TripAnalyzer.analyzeTrips(null, geos).get(0), "仅有 GPS 缓存");
    }

    private static void testMissingParkingSoc() {
        long min = 60_000L;
        List<EnergyStats.Sample> snaps = Arrays.asList(
                new EnergyStats.Sample(min, 100, 89, 0),
                new EnergyStats.Sample(31 * min - 33_000, 111.9, 71, 20),
                new EnergyStats.Sample(31 * min, 112, -1, 0),
                new EnergyStats.Sample(41 * min, 112, 70, 0),
                new EnergyStats.Sample(47 * min - 20_000, 114.5, 65, 15),
                new EnergyStats.Sample(47 * min, 114.5, -1, 0),
                new EnergyStats.Sample(47 * min + 5_000, 114.5, -1, 0));
        List<TripAnalyzer.Trip> trips = TripAnalyzer.analyzeTrips(snaps, null);
        check(trips.size() == 2, "停车十分钟仍切成两段");
        TripAnalyzer.Trip first = trips.get(1), second = trips.get(0);
        check(first.startTs == min && first.endTs == 31 * min && first.distKm == 12,
                "第一段保留完整的 12 km 和起止时间");
        check(first.usesNearbySoc && first.socStart == 89 && first.socEnd == 71 && first.socDrop() == 18,
                "第一段用停车前 33 秒的读数，不计停车掉电");
        check(Math.abs(first.energyKm - 11.9) < 1e-6 && Math.abs(first.per10Km - 11.9 / 18 * 10) < 1e-6
                && Math.abs(first.percentPerKm() - 18 / 11.9) < 1e-6, "两种能耗均按实测 11.9 km 折算");
        check(second.startTs == 41 * min && second.endTs == 47 * min && second.distKm == 2.5,
                "第二段以首次停车帧收尾");
        check(second.usesNearbySoc && second.socStart == 70 && second.socEnd == 65
                && second.energyKm == 2.5 && second.per10Km == 5 && second.percentPerKm() == 2,
                "连续两帧缺电量，停车前同里程读数也标记为近端实测");
    }

    private static TripAnalyzer.Trip missingEnd(double measuredKm, double totalKm, long gapMs) {
        List<EnergyStats.Sample> snaps = Arrays.asList(
                new EnergyStats.Sample(60_000, 100, 80, 0),
                new EnergyStats.Sample(300_000, 100 + measuredKm, 78, 20),
                new EnergyStats.Sample(300_000 + gapMs, 100 + totalKm, -1, 0));
        return TripAnalyzer.analyzeTrips(snaps, null).get(0);
    }

    private static void testNearbySocLimits() {
        check(missingEnd(0.9, 1, 60_000).socDrop() == 2, "覆盖正好 90% 且相差 60 秒、0.1 km 可用");
        checkUnknown(missingEnd(0.8, 0.9, 10_000), "实测覆盖不足 90%");
        checkUnknown(missingEnd(2, 2.2, 10_000), "覆盖充足但缺口超过 0.1 km");
        checkUnknown(missingEnd(2, 2, 60_001), "同里程但读数超时");

        List<EnergyStats.Sample> bothMissing = Arrays.asList(
                new EnergyStats.Sample(60_000, 100, -1, 0),
                new EnergyStats.Sample(80_000, 100.1, 80, 20),
                new EnergyStats.Sample(330_000, 101.9, 79, 20),
                new EnergyStats.Sample(360_000, 102, -1, 0));
        TripAnalyzer.Trip smallDrop = TripAnalyzer.analyzeTrips(bothMissing, null).get(0);
        check(smallDrop.usesNearbySoc && Math.abs(smallDrop.energyKm - 1.8) < 1e-6
                && smallDrop.socDrop() == 1 && smallDrop.percentPerKm() == -1 && smallDrop.per10Km == -1,
                "首尾缺测合计覆盖 90%，仅掉 1% 时不折算");
        bothMissing.set(2, new EnergyStats.Sample(80_000, 101.9, 77, 20));
        bothMissing.set(3, new EnergyStats.Sample(100_000, 102, -1, 0));
        checkUnknown(TripAnalyzer.analyzeTrips(bothMissing, null).get(0), "两次电量时间戳相同");

        List<EnergyStats.Sample> parked = Arrays.asList(
                new EnergyStats.Sample(60_000, 100, 80, 0),
                new EnergyStats.Sample(300_000, 102, -1, 0),
                new EnergyStats.Sample(310_000, 102, 76, 0));
        checkUnknown(TripAnalyzer.analyzeTrips(parked, null).get(0), "停车后十秒的电量不能回填");

        List<EnergyStats.Sample> shortCoverage = Arrays.asList(
                new EnergyStats.Sample(60_000, 100, 80, 0),
                new EnergyStats.Sample(90_000, 100.2, 79, 20),
                new EnergyStats.Sample(100_000, 100.2, -1, 0));
        List<TripAnalyzer.GeoSample> geos = Arrays.asList(
                new TripAnalyzer.GeoSample(60_000, 30.49, 104.04, 10, 0, 80, 100, 3),
                new TripAnalyzer.GeoSample(100_000, 30.493, 104.04, 10, 0, 78, 100.2, 2));
        checkUnknown(TripAnalyzer.analyzeTrips(shortCoverage, geos).get(0),
                "GPS 足以成行，但车机实测不足 0.3 km，不能用 GPS 缓存补足");
    }

    private static void testParkingAndCharging() {
        long min = 60_000L;
        List<EnergyStats.Sample> snaps = Arrays.asList(
                new EnergyStats.Sample(min, 100, 90, 0),
                new EnergyStats.Sample(6 * min, 102, 86, 0),
                new EnergyStats.Sample(8 * min, 102, 85, 0),
                new EnergyStats.Sample(12 * min, 102, 84, 0),
                new EnergyStats.Sample(16 * min, 102, 83, 0),
                new EnergyStats.Sample(21 * min, 104, 80, 0));
        List<TripAnalyzer.Trip> trips = TripAnalyzer.analyzeTrips(snaps, null);
        check(trips.size() == 2, "密集停车采样满 10 分钟切段");
        check(trips.get(1).endTs == 6 * min && trips.get(1).socDrop() == 4, "停车掉电不计入前段");
        check(trips.get(0).startTs == 16 * min && trips.get(0).socDrop() == 3, "停车掉电不计入后段");

        List<EnergyStats.Sample> charging = Arrays.asList(
                new EnergyStats.Sample(min, 100, 90, 0),
                new EnergyStats.Sample(6 * min, 102, 86, 0),
                new EnergyStats.Sample(8 * min, 102, 89, 0),
                new EnergyStats.Sample(10 * min, 102, 91, 0),
                new EnergyStats.Sample(15 * min, 104, 85, 0));
        trips = TripAnalyzer.analyzeTrips(charging, null);
        check(trips.size() == 2, "慢充累计回升 5 个百分点切段");
        check(trips.get(1).socDrop() == 4 && trips.get(0).socDrop() == 6, "充电前后独立统计");

        List<EnergyStats.Sample> trafficLight = Arrays.asList(
                new EnergyStats.Sample(min, 100, 90, 0),
                new EnergyStats.Sample(6 * min, 102, 87, 24),
                new EnergyStats.Sample(7 * min, 102, 86, 0),
                new EnergyStats.Sample(8 * min, 102, 86, 0),
                new EnergyStats.Sample(13 * min, 104, 83, 24),
                new EnergyStats.Sample(14 * min, 104, 82, 0));
        trips = TripAnalyzer.analyzeTrips(trafficLight, null);
        check(trips.size() == 1 && trips.get(0).socDrop() == 8, "短暂停车不切段，保留刚停稳的电量");

        List<EnergyStats.Sample> gap = Arrays.asList(
                new EnergyStats.Sample(min, 100, 90, 0),
                new EnergyStats.Sample(6 * min, 102, 86, 0),
                new EnergyStats.Sample(26 * min, 102.1, 84, 20),
                new EnergyStats.Sample(31 * min, 104.1, 80, 0));
        trips = TripAnalyzer.analyzeTrips(gap, null);
        check(trips.size() == 2 && trips.get(0).socDrop() == 4 && trips.get(1).socDrop() == 4,
                "长时间断采且位移极小时不把停车电量归入下次骑行");
    }

    private static void testDistanceThresholds() {
        List<EnergyStats.Sample> snaps = Arrays.asList(
                new EnergyStats.Sample(60_000, 100, 90, 0),
                new EnergyStats.Sample(90_000, 100.1, 89, 0),
                new EnergyStats.Sample(120_000, 100.2, 89, 0),
                new EnergyStats.Sample(150_000, 100.3, 88, 0));
        List<TripAnalyzer.Trip> trips = TripAnalyzer.analyzeTrips(snaps, null);
        check(trips.size() == 1, "0.1 km 连续增量达到 0.3 km 应成行");
        check(Math.abs(trips.get(0).per10Km - 1.5) < 1e-6, "每 10% 电 1.5 km 下界有效");
    }

    private static void testSplitOnRealStopButNotSparseRide() {
        long t = 1734150000_000L;
        // 0~10分骑5km，10~25分静止不动（停驻15分钟>=10分），25~35分再骑4km -> 必须准确切 2 段
        List<EnergyStats.Sample> snaps = Arrays.asList(
                new EnergyStats.Sample(t,                2910.0, 90, 0),
                new EnergyStats.Sample(t + 10 * 60_000L, 2915.0, 84, 30),
                new EnergyStats.Sample(t + 25 * 60_000L, 2915.0, 84, 0),
                new EnergyStats.Sample(t + 35 * 60_000L, 2919.0, 78, 28)
        );
        List<TripAnalyzer.Trip> trips = TripAnalyzer.analyzeTrips(snaps, Collections.<TripAnalyzer.GeoSample>emptyList());
        check(trips.size() == 2, "中间静止 15 分钟应切成 2 段行程，实际=" + trips.size());
        check(Math.abs(trips.get(0).distKm - 4.0) < 0.05, "后段里程 4.0km");
        check(Math.abs(trips.get(1).distKm - 5.0) < 0.05, "前段里程 5.0km");
    }

    private static void testFilterTinyJitter() {
        long t = 1734100000_000L;
        List<EnergyStats.Sample> snaps = Arrays.asList(
                new EnergyStats.Sample(t,              2900.0, 80, 0),
                new EnergyStats.Sample(t + 2 * 60_000L, 2900.1, 80, 0),
                new EnergyStats.Sample(t + 4 * 60_000L, 2900.1, 80, 0)
        );
        List<TripAnalyzer.Trip> trips = TripAnalyzer.analyzeTrips(snaps, Collections.<TripAnalyzer.GeoSample>emptyList());
        check(trips.isEmpty(), "不足 0.3km 原地抖动应被过滤");
    }
}
