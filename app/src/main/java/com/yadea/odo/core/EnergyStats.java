package com.yadea.odo.core;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 电量-总里程关系曲线与分段能耗监控算法（纯 Java，无 Android 依赖，可在电脑单测）。
 *
 * 设计要点：
 * 1. 只使用同时包含有效总里程（>0）与有效电量（0..100）的实测记录。
 * 2. 相邻两点电量上升 >= 5% 自动识别为一次充电跳升，把历史切成独立的充放电周期。
 * 3. 过滤极短距离噪声：仅统计耗电 >= 5% 且行驶 >= 1.0 km 的有效放电段。
 * 4. 长期有多个有效充放电周期时按周期聚合；仅 1 个周期时自动按约 10% 电量切片，
 *    让用户刚使用几天就能直观看到高电量段与低电量末段的能耗差异。
 */
public final class EnergyStats {

    public static final double CHARGE_JUMP_SOC = 5.0;
    public static final double MIN_SEG_SOC = 5.0;
    public static final double MIN_SEG_KM = 1.0;
    public static final double MAX_STEP_KM = 200.0;

    private EnergyStats() {}

    /** 输入采样点（按时间升序） */
    public static final class Sample {
        public final long ts;
        public final double odo;
        public final double soc;
        public final double speed;

        public Sample(long ts, double odo, double soc, double speed) {
            this.ts = ts;
            this.odo = odo;
            this.soc = soc;
            this.speed = speed;
        }
    }

    /** 电量-总里程图上的单个点 */
    public static final class CurvePoint {
        public final long ts;
        public final double odo;
        public final double soc;
        public final double speed;
        /** true 表示相对前一点发生了充电跳升 */
        public final boolean charged;

        public CurvePoint(long ts, double odo, double soc, double speed, boolean charged) {
            this.ts = ts;
            this.odo = odo;
            this.soc = soc;
            this.speed = speed;
            this.charged = charged;
        }
    }

    /** 能耗监控柱状图的一根有效放电段 */
    public static final class Segment {
        public final String label;
        public final double km;
        public final double dSoc;
        /** 每 10% 电可行驶公里数（越高越省电） */
        public final double per10;
        public final double maxSpeed;
        public final long startTs;
        public final long endTs;

        public Segment(String label, double km, double dSoc, double maxSpeed, long startTs, long endTs) {
            this.label = label;
            this.km = km;
            this.dSoc = dSoc;
            this.per10 = dSoc > 0 ? (km / dSoc) * 10.0 : 0;
            this.maxSpeed = maxSpeed;
            this.startTs = startTs;
            this.endTs = endTs;
        }
    }

    /** 汇总统计（供首页估算续航与记录页能耗复盘卡片共用） */
    public static final class Summary {
        /** 加权平均每 10% 电可跑公里数；样本不足时为 -1 */
        public final double avgPer10;
        /** 基于当前电量推算的参考续航（km）；无法推算时为 -1 */
        public final double estRangeKm;
        public final double totalDisKm;
        public final double totalDisSoc;
        public final int segmentCount;

        public Summary(double avgPer10, double estRangeKm, double totalDisKm, double totalDisSoc, int segmentCount) {
            this.avgPer10 = avgPer10;
            this.estRangeKm = estRangeKm;
            this.totalDisKm = totalDisKm;
            this.totalDisSoc = totalDisSoc;
            this.segmentCount = segmentCount;
        }

        public boolean hasEstimate() { return avgPer10 > 0; }
    }

    /** 清洗并生成「电量-总里程」曲线点（合并静止重复采样，保留充电跳升点） */
    public static List<CurvePoint> socOdoSeries(List<Sample> raw, int maxPoints) {
        List<CurvePoint> out = new ArrayList<>();
        if (raw == null || raw.isEmpty()) return out;
        for (Sample s : raw) {
            if (s.odo <= 0 || s.soc < 0 || s.soc > 100) continue;
            if (out.isEmpty()) {
                out.add(new CurvePoint(s.ts, s.odo, s.soc, s.speed, false));
                continue;
            }
            CurvePoint prev = out.get(out.size() - 1);
            double dOdo = s.odo - prev.odo;
            if (dOdo < -0.5 || dOdo > MAX_STEP_KM) continue; // 忽略明显坏点
            double dSoc = s.soc - prev.soc;
            boolean charged = dSoc >= CHARGE_JUMP_SOC;
            // 同里程静止重复点且电量无明显变化：用最新时间戳与电量覆盖，避免横轴堆叠
            if (!charged && Math.abs(dOdo) < 0.05 && Math.abs(dSoc) < 0.5) {
                out.set(out.size() - 1, new CurvePoint(s.ts, s.odo, s.soc, Math.max(prev.speed, s.speed), prev.charged));
            } else {
                out.add(new CurvePoint(s.ts, Math.max(prev.odo, s.odo), s.soc, s.speed, charged));
            }
        }
        if (maxPoints > 0 && out.size() > maxPoints) {
            return downsampleCurve(out, maxPoints);
        }
        return out;
    }

    /**
     * 保特征抽稀：当有效节点超过上限时，不直接切掉早期历史，而是保留首尾点、
     * 全部充电跳升点及其前一点（保证绿虚线起点精准）与电量拐点，其余均匀抽样。
     */
    public static List<CurvePoint> downsampleCurve(List<CurvePoint> pts, int maxPoints) {
        if (pts == null || maxPoints <= 0 || pts.size() <= maxPoints) {
            return pts == null ? new ArrayList<>() : new ArrayList<>(pts);
        }
        int n = pts.size();
        boolean[] keep = new boolean[n];
        keep[0] = true;
        keep[n - 1] = true;
        int kept = 2;

        // 1. 必留：充电跳升点及其前一点（充电前最低点）
        for (int i = 1; i < n - 1; i++) {
            if (pts.get(i).charged) {
                if (!keep[i - 1]) { keep[i - 1] = true; kept++; }
                if (!keep[i]) { keep[i] = true; kept++; }
            }
        }
        // 2. 若关键点已超上限，只从关键点中按尾优先保首尾回退
        if (kept >= maxPoints) {
            List<CurvePoint> keyOnly = new ArrayList<>();
            for (int i = 0; i < n; i++) if (keep[i]) keyOnly.add(pts.get(i));
            if (keyOnly.size() <= maxPoints) return keyOnly;
            List<CurvePoint> trimmed = new ArrayList<>(maxPoints);
            trimmed.add(keyOnly.get(0));
            trimmed.addAll(keyOnly.subList(keyOnly.size() - (maxPoints - 1), keyOnly.size()));
            return trimmed;
        }
        // 3. 剩余名额均匀撒在全区间（同时优先吸附未保留的邻近点）
        int need = maxPoints - kept;
        double step = (double) (n - 1) / (need + 1);
        for (int k = 1; k <= need; k++) {
            int idx = (int) Math.round(k * step);
            idx = Math.max(1, Math.min(n - 2, idx));
            if (!keep[idx]) {
                keep[idx] = true;
                kept++;
            } else {
                // 就近找一个未保留点，避免浪费名额
                for (int d = 1; d < n && kept < maxPoints; d++) {
                    if (idx + d < n - 1 && !keep[idx + d]) { keep[idx + d] = true; kept++; break; }
                    if (idx - d > 0 && !keep[idx - d]) { keep[idx - d] = true; kept++; break; }
                }
            }
        }
        List<CurvePoint> out = new ArrayList<>(kept);
        for (int i = 0; i < n; i++) if (keep[i]) out.add(pts.get(i));
        return out;
    }

    /** 提取有效放电分段供「能耗监控」柱状图展示（最多返回最近 maxBars 根） */
    public static List<Segment> energySegments(List<Sample> raw, int maxBars) {
        List<CurvePoint> pts = socOdoSeries(raw, 0);
        List<Segment> result = new ArrayList<>();
        if (pts.size() < 2) return result;

        // 1. 按充电跳升切成若干个连续放电周期
        List<List<CurvePoint>> cycles = new ArrayList<>();
        List<CurvePoint> cur = new ArrayList<>();
        for (CurvePoint p : pts) {
            if (p.charged && !cur.isEmpty()) {
                cycles.add(cur);
                cur = new ArrayList<>();
            }
            cur.add(p);
        }
        if (!cur.isEmpty()) cycles.add(cur);

        // 2. 先按周期统计，筛出有效周期（耗电 >=5% 且行驶 >=1km）
        SimpleDateFormat dayFmt = new SimpleDateFormat("MM-dd", Locale.US);
        List<List<CurvePoint>> validCycles = new ArrayList<>();
        List<Segment> cycleSegs = new ArrayList<>();
        for (List<CurvePoint> cyc : cycles) {
            Segment seg = buildSegment(cyc, dayFmt.format(new Date(cyc.get(cyc.size() - 1).ts)));
            if (seg != null) {
                validCycles.add(cyc);
                cycleSegs.add(seg);
            }
        }

        if (cycleSegs.size() >= 2) {
            // 长期多周期模式：每个充放电周期一根柱子
            result = cycleSegs;
        } else if (validCycles.size() == 1) {
            // 只有 1 个放电周期时，按约 10% 电量切分，立刻看到高/低电量段能耗差异
            List<CurvePoint> only = validCycles.get(0);
            result = sliceSingleCycle(only);
            if (result.isEmpty()) result = cycleSegs;
        }

        if (maxBars > 0 && result.size() > maxBars) {
            return new ArrayList<>(result.subList(result.size() - maxBars, result.size()));
        }
        return result;
    }

    /** 将单个放电周期按耗电 ~10% 切分为多个有效段 */
    private static List<Segment> sliceSingleCycle(List<CurvePoint> cyc) {
        List<Segment> out = new ArrayList<>();
        if (cyc.size() < 2) return out;
        int start = 0;
        while (start < cyc.size() - 1) {
            int end = -1;
            for (int i = start + 1; i < cyc.size(); i++) {
                double dSoc = cyc.get(start).soc - cyc.get(i).soc;
                double dKm = cyc.get(i).odo - cyc.get(start).odo;
                if (dSoc >= 10.0 && dKm >= MIN_SEG_KM) {
                    end = i;
                    break;
                }
            }
            if (end < 0) {
                // 剩余尾段：若自身满足有效门槛则独立成段，否则并入上一段
                List<CurvePoint> tail = cyc.subList(start, cyc.size());
                Segment tailSeg = buildSegment(tail, socRangeLabel(cyc.get(start).soc, cyc.get(cyc.size() - 1).soc));
                if (tailSeg != null) {
                    out.add(tailSeg);
                } else if (!out.isEmpty()) {
                    // 尾段太短，合并到前一段
                    Segment prev = out.remove(out.size() - 1);
                    CurvePoint last = cyc.get(cyc.size() - 1);
                    double totalKm = prev.km + Math.max(0, last.odo - cyc.get(start).odo);
                    double totalSoc = prev.dSoc + Math.max(0, cyc.get(start).soc - last.soc);
                    double maxSpd = prev.maxSpeed;
                    for (int k = start; k < cyc.size(); k++) maxSpd = Math.max(maxSpd, cyc.get(k).speed);
                    double startSoc = last.soc + totalSoc;
                    out.add(new Segment(socRangeLabel(startSoc, last.soc), totalKm, totalSoc, maxSpd, prev.startTs, last.ts));
                }
                break;
            }
            List<CurvePoint> sub = cyc.subList(start, end + 1);
            Segment seg = buildSegment(sub, socRangeLabel(cyc.get(start).soc, cyc.get(end).soc));
            if (seg != null) out.add(seg);
            start = end;
        }
        return out;
    }

    private static String socRangeLabel(double fromSoc, double toSoc) {
        return Math.round(fromSoc) + "→" + Math.round(toSoc) + "%";
    }

    private static Segment buildSegment(List<CurvePoint> pts, String label) {
        if (pts.size() < 2) return null;
        CurvePoint first = pts.get(0);
        CurvePoint last = pts.get(pts.size() - 1);
        double km = last.odo - first.odo;
        double dSoc = first.soc - last.soc;
        if (km < MIN_SEG_KM || dSoc < MIN_SEG_SOC) return null;
        double per10 = (km / dSoc) * 10.0;
        // 过滤明显不物理的异常值（<1.0 或 >30.0 km/10%）
        if (per10 < 1.0 || per10 > 30.0) return null;
        double maxSpd = 0;
        for (CurvePoint p : pts) if (p.speed > maxSpd) maxSpd = p.speed;
        return new Segment(label, km, dSoc, maxSpd, first.ts, last.ts);
    }

    /** 汇总实测能耗与当前电量估算续航 */
    public static Summary summarize(List<Sample> raw, double currentSoc) {
        List<Segment> segs = energySegments(raw, 12);
        double km = 0, dSoc = 0;
        for (Segment s : segs) {
            km += s.km;
            dSoc += s.dSoc;
        }
        double avgPer10 = (dSoc >= MIN_SEG_SOC && km >= MIN_SEG_KM) ? (km / dSoc) * 10.0 : -1;
        double est = (avgPer10 > 0 && currentSoc >= 0 && currentSoc <= 100)
                ? (currentSoc / 10.0) * avgPer10 : -1;
        return new Summary(avgPer10, est, km, dSoc, segs.size());
    }

    // ==================== 同步明细归并（静止折叠 / 充电标记 / 按天聚合） ====================

    /** 记录页同步明细的一条展示项（既可代表单次同步，也可代表同一天连续静止折叠段） */
    public static final class HistoryEntry {
        public final long startTs;
        public final long endTs;
        public final double odo;
        /** 有效范围 0..100；未知时为负值（如 -1） */
        public final double soc;
        /** 相对前一条的有效正向里程增量（km） */
        public final double deltaOdo;
        /** 相对前一条有效电量的变化（充电为正，放电为负，未知为 0） */
        public final double deltaSoc;
        public final double maxSpeed;
        /** 包含的原始同步次数（>=2 时表示折叠的静止段） */
        public final int count;
        public final boolean charged;
        /** 本地日期键（yyyy-MM-dd），供按天分组展示 */
        public final String dayKey;

        public HistoryEntry(long startTs, long endTs, double odo, double soc,
                            double deltaOdo, double deltaSoc, double maxSpeed,
                            int count, boolean charged, String dayKey) {
            this.startTs = startTs;
            this.endTs = endTs;
            this.odo = odo;
            this.soc = soc;
            this.deltaOdo = deltaOdo;
            this.deltaSoc = deltaSoc;
            this.maxSpeed = maxSpeed;
            this.count = count;
            this.charged = charged;
            this.dayKey = dayKey;
        }

        public boolean isIdleGroup() { return count >= 2; }
        public boolean hasSoc() { return isValidSoc(soc); }
    }

    public static boolean isValidSoc(double soc) {
        return soc >= 0 && soc <= 100;
    }

    /**
     * 流式明细归并器（按时间升序逐条喂入，O(有效条数) 内存）：
     * - 支持先通过 seedBaseline(...) 注入时间窗之前最后一条记录，确保窗内首条也能算出准确增量与夜间充电。
     * - compact=true 时，同一天内连续里程无变化、电量无变化且车速为 0 的静止同步自动折叠成一条，
     *   但不会吞并前一条带骑行增量、车速或充电标记的关键节点。
     */
    public static final class HistoryReducer {
        private final boolean compact;
        private final SimpleDateFormat dayFmt = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        private final List<HistoryEntry> asc = new ArrayList<>();
        private boolean hasPrev;
        private double lastValidOdo = -1;
        private double lastValidSoc = -1;
        private int totalAccepted;

        public HistoryReducer(boolean compact) {
            this.compact = compact;
        }

        /** 注入时间范围之前最后一条记录作为基准（不计入展示列表，也不计入 totalAccepted） */
        public void seedBaseline(double odo, double soc) {
            if (odo > 0) lastValidOdo = odo;
            if (isValidSoc(soc)) lastValidSoc = soc;
            if (odo > 0 || isValidSoc(soc)) hasPrev = true;
        }

        /** 按时间升序喂入一条同步样本 */
        public void accept(long ts, double odo, double soc, double speed) {
            totalAccepted++;
            double dOdo = (hasPrev && odo > 0 && lastValidOdo > 0) ? (odo - lastValidOdo) : 0;
            double posOdo = (dOdo > 0.05 && dOdo <= MAX_STEP_KM) ? dOdo : 0;
            boolean curHasSoc = isValidSoc(soc);
            double dSoc = (hasPrev && curHasSoc && isValidSoc(lastValidSoc)) ? (soc - lastValidSoc) : 0;
            boolean charged = dSoc >= CHARGE_JUMP_SOC;
            double cleanSpd = speed > 0.5 ? speed : 0;
            String day = dayFmt.format(new Date(ts));

            boolean merged = false;
            if (compact && !asc.isEmpty()) {
                HistoryEntry prev = asc.get(asc.size() - 1);
                boolean curIdle = cleanSpd == 0 && posOdo == 0 && Math.abs(dOdo) < 0.05
                        && !charged && Math.abs(dSoc) < 0.5;
                boolean prevIsPlainIdle = prev.deltaOdo == 0 && prev.maxSpeed == 0
                        && !prev.charged && Math.abs(prev.deltaSoc) < 0.5
                        && prev.hasSoc() == curHasSoc;
                boolean sameDay = day.equals(prev.dayKey);
                boolean sameOdo = (odo <= 0 && prev.odo <= 0) || Math.abs(odo - prev.odo) < 0.05;
                boolean sameSoc = (!curHasSoc && !prev.hasSoc()) || (curHasSoc && prev.hasSoc() && Math.abs(soc - prev.soc) < 0.5);
                if (curIdle && prevIsPlainIdle && sameDay && sameOdo && sameSoc) {
                    asc.set(asc.size() - 1, new HistoryEntry(
                            prev.startTs, ts, odo > 0 ? odo : prev.odo, curHasSoc ? soc : prev.soc,
                            0, 0, 0, prev.count + 1, false, day));
                    merged = true;
                }
            }
            if (!merged) {
                asc.add(new HistoryEntry(ts, ts, odo, curHasSoc ? soc : -1,
                        posOdo, dSoc, cleanSpd, 1, charged, day));
            }
            if (odo > 0) lastValidOdo = odo;
            if (curHasSoc) lastValidSoc = soc;
            hasPrev = true;
        }

        public int totalAccepted() { return totalAccepted; }

        /** 输出按时间降序排列（最新在前）的展示列表 */
        public List<HistoryEntry> finishDesc() {
            List<HistoryEntry> out = new ArrayList<>(asc);
            Collections.reverse(out);
            return out;
        }
    }

    /** 便捷方法：直接从时间降序样本生成明细展示列表（供测试与内存场景使用） */
    public static List<HistoryEntry> buildHistoryEntries(List<Sample> descSamples, boolean compact) {
        HistoryReducer r = new HistoryReducer(compact);
        if (descSamples != null) {
            for (int i = descSamples.size() - 1; i >= 0; i--) {
                Sample s = descSamples.get(i);
                r.accept(s.ts, s.odo, s.soc, s.speed);
            }
        }
        return r.finishDesc();
    }

    /** 按天累加正向里程增量（供跨天分组小标题展示当天骑行公里数） */
    public static Map<String, Double> dayDeltas(List<HistoryEntry> entries) {
        Map<String, Double> out = new LinkedHashMap<>();
        if (entries == null) return out;
        for (HistoryEntry e : entries) {
            Double old = out.get(e.dayKey);
            out.put(e.dayKey, (old == null ? 0.0 : old) + e.deltaOdo);
        }
        return out;
    }
}
