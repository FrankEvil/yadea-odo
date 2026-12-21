import com.yadea.odo.core.ChargeCycle;
import com.yadea.odo.core.EnergyStats.Sample;

import java.util.Arrays;
import java.util.List;

public class ChargeCycleTest {
    private static int passed;

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        passed++;
    }

    private static Sample s(long ts, double odo, double soc) {
        return new Sample(ts, odo, soc, 0);
    }

    private static List<ChargeCycle> cycles(Sample... samples) {
        return ChargeCycle.analyze(Arrays.asList(samples));
    }

    public static void main(String[] args) {
        check(ChargeCycle.analyze(null).isEmpty() && cycles().isEmpty(), "空输入");
        check(cycles(s(1, 100, 100), s(2, 120, 70), s(3, 120, 74)).isEmpty(), "没有首次充电依据");
        check(cycles(s(1, 100, 40), s(2, 101, 43), s(3, 102, 45)).isEmpty(), "行驶中不累计回升");
        testCycles();
        testThresholds();
        testBadSamples();
        System.out.println("ALL_PASS (" + passed + " checks)");
    }

    private static void testCycles() {
        List<ChargeCycle> result = cycles(
                s(1, 100, 40), s(2, 100, 42), s(3, 100, 45), s(4, 100, 80),
                s(5, 100, 83), s(6, 100, 83), s(7, 108, 70), s(8, 108, 68),
                s(9, 108, 70), s(10, 108, 73), s(11, 108, 98), s(12, 108, 98));
        check(result.size() == 2, "累计小幅充电并合并连续充电");
        ChargeCycle latest = result.get(0), old = result.get(1);
        check(latest.current && !old.current, "倒序且仅最新周期进行中");
        check(latest.startTs == 11 && latest.endTs == 12, "停车采样保留首次峰值");
        check(latest.km == 0 && latest.drop == 0 && latest.percentPerKm() == -1, "刚充电未骑行");
        check(old.startTs == 5 && old.endTs == 8, "准确截止于下次充电前");
        check(old.startSoc == 83 && old.endSoc == 68 && old.drop == 15 && old.km == 8, "包含停车损耗");
        check(old.percentPerKm() == 1.875 && Math.abs(old.kmPer10() - 80.0 / 15) < 1e-9, "整段净耗电");

        result = cycles(s(1, 100, 20), s(2, 100, 85), s(3, 105, 77), s(4, 105, 79),
                s(5, 108, 84), s(6, 110, 79));
        check(result.size() == 2 && result.get(1).drop == 6, "小幅回弹算净耗电，跨里程跳升另起");
        check(result.get(0).km == 2 && result.get(0).percentPerKm() == 2.5, "不混入跨充电未采样里程");

        result = cycles(s(1, 100, 60), s(2, 100, 90), s(3, 100, 85), s(4, 100, 90));
        check(result.size() == 2 && result.get(1).drop == 5, "停车明显耗电后再次补电");
        check(result.get(1).kmPer10() == -1 && result.get(0).percentPerKm() == -1, "纯停车周期不估算平均");
    }

    private static void testThresholds() {
        double[][] cases = {{1, 5, 2}, {1, 10, 1}, {15, 5, 30},
                {0.9, 5, -1}, {2, 4, -1}, {1, 11, -1}, {16, 5, -1}};
        for (double[] c : cases) {
            ChargeCycle cycle = cycles(s(1, 100, 0), s(2, 100, 100), s(3, 100 + c[0], 100 - c[1])).get(0);
            check(cycle.kmPer10() == c[2], "有效区间 " + Arrays.toString(c));
            if (c[2] == -1) check(cycle.percentPerKm() == -1, "不可计算时统一返回 -1");
        }
    }

    private static void testBadSamples() {
        List<ChargeCycle> result = cycles(null, s(1, 0, 12), s(2, 100, 20), s(3, 100, 90),
                s(4, 105, 80), s(5, 105, -1), s(6, 105, 101), s(7, 105, Double.NaN),
                s(8, Double.NaN, 100), s(9, Double.POSITIVE_INFINITY, 100),
                s(10, 99, 100), s(11, 500, 100), s(12, 105, 78), s(13, 104.9, 77));
        check(result.size() == 1 && result.get(0).km == 5 && result.get(0).drop == 13, "跳过坏点并抑制里程抖动");
        result = cycles(s(1, 900, 20), s(2, 900, 95), s(3, 910, 80),
                s(4, 5, 10), s(5, 5, 60), s(6, 8, 55));
        check(result.size() == 2 && result.get(1).endTs == 3, "里程重置隔离旧周期");
        check(result.get(0).startTs == 5 && result.get(0).km == 3, "重置后重新识别充电");
        result = cycles(s(1, 100, 10), s(2, 100, 95), s(3, 101, 85), s(4, 401, 100), s(5, 402, 96));
        check(result.size() == 1 && !result.get(0).current && result.get(0).endTs == 3, "持续大跳不作为充电");
    }
}
