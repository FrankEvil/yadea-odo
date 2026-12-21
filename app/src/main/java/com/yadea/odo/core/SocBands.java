package com.yadea.odo.core;

import com.yadea.odo.core.EnergyStats.Sample;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** 固定 10 个百分点的实测里程。仅纳入同一次放电中两端均有实测记录的区间。 */
public final class SocBands {
    private SocBands() {}

    public static final class Pass {
        public final long startTs, endTs;
        public final double km;

        private Pass(Sample start, Sample end) {
            startTs = start.ts;
            endTs = end.ts;
            km = end.odo - start.odo;
        }
    }

    public static final class Band {
        public final int high, low;
        public final double averageKm;
        public final List<Pass> passes;

        private Band(int high, List<Pass> passes) {
            this.high = high;
            low = high - 10;
            Collections.reverse(passes);
            this.passes = Collections.unmodifiableList(passes);
            double sum = 0;
            for (Pass pass : passes) sum += pass.km;
            averageKm = passes.isEmpty() ? -1 : sum / passes.size();
        }
    }

    /** 从全部升序样本识别区间，再按结束时间筛选。始终返回 100→90 到 10→0 共十档。 */
    public static List<Band> analyze(List<Sample> samples, long since) {
        List<List<Pass>> groups = new ArrayList<>(10);
        for (int i = 0; i < 10; i++) groups.add(new ArrayList<>());
        ChargeCycle.scan(samples, new ChargeCycle.Observer() {
            private Sample boundary;
            private double lowest;

            @Override public void point(Sample sample, boolean restart) {
                if (restart) boundary = null;
                // 只在放电首次降至边界时取值，排除同电量重复同步和回弹补点。
                if (!restart && sample.soc >= lowest) return;
                lowest = sample.soc;
                if (sample.soc % 10 != 0) return;
                if (boundary != null && boundary.soc - sample.soc == 10 && sample.ts >= since) {
                    Pass pass = new Pass(boundary, sample);
                    if (ChargeCycle.validKmPer10(pass.km)) {
                        groups.get((100 - (int) boundary.soc) / 10).add(pass);
                    }
                }
                boundary = sample;
            }
        });
        List<Band> result = new ArrayList<>(10);
        for (int i = 0; i < 10; i++) result.add(new Band(100 - i * 10, groups.get(i)));
        return result;
    }
}
