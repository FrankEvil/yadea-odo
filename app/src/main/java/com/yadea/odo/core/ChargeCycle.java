package com.yadea.odo.core;

import com.yadea.odo.core.EnergyStats.Sample;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** 一次充电峰值到下一次充电前（或最新采样）的净耗电，包含停车损耗。 */
public final class ChargeCycle {
    private static final double PARKED_KM = 0.05;

    public final long startTs, endTs;
    public final double startSoc, endSoc, km, drop;
    public final boolean current;

    private ChargeCycle(Sample start, Sample end, boolean current) {
        startTs = start.ts;
        endTs = end.ts;
        startSoc = start.soc;
        endSoc = end.soc;
        km = end.odo - start.odo;
        drop = Math.max(0, startSoc - endSoc);
        this.current = current;
    }

    /** 每公里消耗的电量百分点，样本不足或异常时返回 -1。 */
    public double percentPerKm() {
        return kmPer10() > 0 ? drop / km : -1;
    }

    public double kmPer10() {
        if (km < EnergyStats.MIN_SEG_KM || drop < EnergyStats.MIN_SEG_SOC) return -1;
        double per10 = km / drop * 10;
        return validKmPer10(per10) ? per10 : -1;
    }

    static boolean validKmPer10(double per10) {
        // 与 EnergyStats.buildSegment 的合理区间一致。
        return per10 >= 1 && per10 <= 30;
    }

    /** 输入按时间升序，输出最新在前。首个充电峰值之前的记录只用来识别充电。 */
    public static List<ChargeCycle> analyze(List<Sample> samples) {
        List<ChargeCycle> cycles = new ArrayList<>();
        scan(samples, new Observer() {
            @Override public void cycle(Sample start, Sample end, boolean current) {
                cycles.add(new ChargeCycle(start, end, current));
            }
        });
        Collections.reverse(cycles);
        return cycles;
    }

    /** 共用充电识别。区间统计还需接收首次充电前的样本，并在里程异常时断开。 */
    interface Observer {
        default void cycle(Sample start, Sample end, boolean current) {}
        default void point(Sample sample, boolean restart) {}
    }

    static void scan(List<Sample> samples, Observer observer) {
        if (samples == null) return;
        Sample start = null, prev = null, low = null, pending = null;
        for (Sample s : samples) {
            if (s == null || !Double.isFinite(s.odo) || s.odo <= 0 || !EnergyStats.isValidSoc(s.soc)) continue;
            if (prev == null) {
                low = prev = s;
                observer.point(s, true);
                continue;
            }
            boolean restart = pending != null;
            if (!continuous(prev, s)) {
                // 跳过孤立坏点。连续两点落在新的里程段时重新找充电，避免跨里程重置算平均。
                if (pending == null || !continuous(pending, s)) {
                    pending = s;
                    continue;
                }
                if (start != null) observer.cycle(start, prev, false);
                start = null;
                low = prev = pending;
                observer.point(pending, true);
                restart = false;
            }
            pending = null;
            Sample measured = s;
            if (s.odo < prev.odo) s = new Sample(s.ts, prev.odo, s.soc, s.speed);

            // 停车时从谷底累计小幅回升；发生骑行时仅识别相邻两次采样的明显跳升。
            boolean parked = s.odo - low.odo < PARKED_KM;
            Sample before = parked ? low : prev;
            if (start != null && s.odo - start.odo < PARKED_KM
                    && start.soc - low.soc < EnergyStats.CHARGE_JUMP_SOC && s.soc > start.soc) {
                // 连续充电只取首次达到最高电量的时间，同电量的重复同步不移动起点。
                start = low = s;
                restart = true;
            } else if (s.soc - before.soc >= EnergyStats.CHARGE_JUMP_SOC) {
                if (start != null) observer.cycle(start, before, false);
                start = low = s;
                restart = true;
            } else if (!parked || s.soc <= low.soc) {
                low = s;
            }
            observer.point(measured, restart);
            prev = s;
        }
        if (start != null) observer.cycle(start, prev, true);
    }

    private static boolean continuous(Sample a, Sample b) {
        double km = b.odo - a.odo;
        return km >= -0.5 && km <= EnergyStats.MAX_STEP_KM;
    }
}
