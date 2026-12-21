import com.yadea.odo.core.EnergyStats.Sample;
import com.yadea.odo.core.SocBands;
import com.yadea.odo.core.SocBands.Band;
import com.yadea.odo.core.SocBands.Pass;

import java.util.Arrays;
import java.util.List;

public class SocBandsTest {
    private static int passed;

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        passed++;
    }

    private static void km(double actual, double expected) {
        check(Math.abs(actual - expected) < 1e-9, "期望 " + expected + " km，实际 " + actual);
    }

    private static Sample s(long ts, double odo, double soc) {
        return new Sample(ts, odo, soc, 0);
    }

    public static void main(String[] args) {
        List<Band> empty = SocBands.analyze(null, 0);
        check(empty.size() == 10, "空数据仍保留十档");
        for (int i = 0; i < 10; i++) {
            Band b = empty.get(i);
            check(b.high == 100 - i * 10 && b.low == b.high - 10, "档位按电量倒序");
            check(b.passes.isEmpty() && b.averageKm == -1, "无样本");
        }
        testMeasuredDistances();
        testBoundaries();
        testInterruptions();
        System.out.println("SocBands ALL_PASS (" + passed + " checks)");
    }

    private static void testMeasuredDistances() {
        // 用三段实测的区间里程重建样本，省略无关的中间点。
        List<Sample> samples = Arrays.asList(
                s(1, 120, 62), s(2, 135, 40), s(3, 142.5, 30), s(4, 148.9, 20), s(5, 150, 19),
                s(6, 150, 80), s(7, 150, 100), s(8, 157.3, 90), s(9, 164.7, 80),
                s(10, 173.4, 70), s(11, 179.5, 60), s(12, 186.3, 50), s(13, 192.6, 40),
                s(14, 200.4, 30), s(15, 206.7, 20),
                s(16, 206.7, 100), s(17, 215.9, 90), s(18, 216, 89));
        List<Band> bands = SocBands.analyze(samples, 0);
        double[][] expected = {{9.2, 7.3}, {7.4}, {8.7}, {6.1}, {6.8}, {6.3}, {7.8, 7.5}, {6.3, 6.4}, {}, {}};
        for (int i = 0; i < 10; i++) {
            Band b = bands.get(i);
            check(b.passes.size() == expected[i].length, "区间样本数 " + b.high);
            for (int j = 0; j < expected[i].length; j++) km(b.passes.get(j).km, expected[i][j]);
        }
        km(bands.get(0).averageKm, 8.25);
        km(bands.get(6).averageKm, 7.65);
        km(bands.get(7).averageKm, 6.35);
        Band filtered = SocBands.analyze(samples, 17).get(0);
        check(filtered.passes.size() == 1 && filtered.passes.get(0).startTs == 16, "窗口按结束时间含边界");
        km(filtered.averageKm, 9.2);
        check(SocBands.analyze(samples, 18).get(0).passes.isEmpty(), "排除窗前完成的区间");
    }

    private static void testBoundaries() {
        List<Band> bands = SocBands.analyze(Arrays.asList(
                s(1, 100, 100), s(2, 101, 100), s(3, 108, 90), s(4, 109, 91), s(5, 110, 90),
                s(6, 115, 80), s(7, 121, 70.1), s(8, 122, 69.9), s(9, 127, 60),
                s(10, 128, 50), s(11, 158, 40), s(12, 158.9, 30), s(13, 190, 20),
                s(14, 195, 10), s(15, 202, 0)), 0);
        Pass first = bands.get(0).passes.get(0);
        check(first.startTs == 1 && first.endTs == 3, "两端首次实测");
        check(bands.get(1).passes.size() == 1 && bands.get(1).passes.get(0).startTs == 3, "回弹不重复计");
        km(bands.get(0).averageKm, 8);
        km(bands.get(1).averageKm, 7);
        check(bands.get(2).passes.isEmpty() && bands.get(3).passes.isEmpty(), "缺精确边界不插值");
        km(bands.get(4).averageKm, 1);
        km(bands.get(5).averageKm, 30);
        check(bands.get(6).passes.isEmpty() && bands.get(7).passes.isEmpty(), "超出合理范围");
        km(bands.get(9).averageKm, 7);
    }

    private static void testInterruptions() {
        List<Band> bands = SocBands.analyze(Arrays.asList(
                s(1, 100, 100), s(2, 102, 93), s(3, 102, 96), s(4, 102, 98), s(5, 107, 90),
                s(6, 109, 82), s(7, 109, 88), s(8, 114, 80),
                s(9, 90, 78), s(10, 121, 70), s(11, 500, 68), s(12, 129, 60),
                s(13, 5, 50), s(14, 13, 40), s(15, 400, 30), s(16, 403, 20)), 0);
        check(bands.get(0).passes.isEmpty() && bands.get(1).passes.isEmpty(), "累计或单次充电不跨段");
        check(bands.get(2).passes.isEmpty() && bands.get(3).passes.isEmpty(), "异常回退和跳点断开");
        km(bands.get(5).averageKm, 8);
        km(bands.get(7).averageKm, 3);
    }
}
