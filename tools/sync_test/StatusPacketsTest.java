package com.yadea.odo.core;

import com.yadea.odo.data.OdoStore;

import org.json.JSONObject;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Arrays;

/** 从通知字节到车况快照和存档回放，使用实测帧和可执行的 org.json。 */
public final class StatusPacketsTest {
    private static byte[] load(String name) throws Exception {
        byte[] text = Files.readAllBytes(Paths.get("docs/analysis/frames", name));
        return TtpParser.unhex(new String(text, StandardCharsets.UTF_8));
    }

    private static void check(String name, boolean ok) {
        if (!ok) throw new AssertionError(name);
        System.out.println("通过  " + name);
    }

    private static boolean matches(TtpParser.Snap snap, byte[] frame, double soc) throws Exception {
        return matches(snap, frame, 2879.7, 0, soc);
    }

    private static boolean matches(TtpParser.Snap snap, byte[] frame, double odo, double trip,
                                   double soc) throws Exception {
        if (snap == null || !snap.valid || !TtpParser.hex(frame).equals(snap.raw)) return false;
        JSONObject json = new JSONObject(snap.json);
        return snap.odo == odo && snap.tripKnown() && snap.trip == trip && snap.soc == soc
                && !snap.rangeKnown() && snap.range == TtpParser.UNKNOWN && !json.has("range")
                && snap.speedKnown() && snap.speed == 0 && json.getDouble("speed") == 0
                && "yd".equals(json.getString("frame")) && json.getBoolean("checksum")
                && json.getDouble("odo") == snap.odo && json.getDouble("trip") == snap.trip
                && (soc == TtpParser.UNKNOWN ? !json.has("soc") : json.getDouble("soc") == soc);
    }

    private static byte[] checkSample(String name, double odo, double trip, double soc) throws Exception {
        byte[] frame = load(name);
        check(name + " 实测车速为零、续航未知，快照与 JSON 一致",
                matches(TtpParser.parse(frame), frame, odo, trip, soc));
        return frame;
    }

    private static void updateChecksum(byte[] frame) {
        int sum = 0;
        for (int i = Protocol.YD_CHECK_START; i < Protocol.YD_CHECK_POS; i++) sum += frame[i] & 0xFF;
        frame[Protocol.YD_CHECK_POS] = (byte) sum;
    }

    private static void checkMoving(byte[] full) throws Exception {
        byte[] frame = full.clone();
        ByteBuffer data = ByteBuffer.wrap(frame).order(ByteOrder.LITTLE_ENDIAN);
        data.putShort(Protocol.YD_OFF_RANGE, (short) 456);
        data.putShort(Protocol.YD_OFF_TRIP, (short) 321);
        data.putShort(Protocol.YD_OFF_SPEED, (short) 25);
        data.put(Protocol.YD_OFF_SOC, (byte) 125);
        updateChecksum(frame);

        TtpParser.Snap snap = StatusPackets.replay(TtpParser.hex(frame));
        check("合成行驶帧回放时车速不混入单次里程，保留小数续航和半格电量",
                snap != null && snap.valid && snap.odo == 2879.7
                        && snap.tripKnown() && snap.trip == 32.1 && snap.speedKnown() && snap.speed == 25
                        && snap.rangeKnown() && snap.range == 45.6 && snap.socKnown() && snap.soc == 62.5);
        JSONObject json = new JSONObject(snap.json);
        check("行驶帧 JSON 保留各字段精度", json.getDouble("trip") == snap.trip
                && json.getDouble("speed") == snap.speed && json.getDouble("range") == snap.range
                && json.getDouble("soc") == snap.soc);
        check("旧车速 2.5 按仪表读数修正为 25，已正确的记录不重复换算",
                TtpParser.recordedSpeed(snap.raw, 2.5) == 25
                        && TtpParser.recordedSpeed(snap.raw, 25) == 25
                        && TtpParser.recordedSpeed(snap.raw, 3) == 3);
        frame[Protocol.YD_CHECK_POS] ^= 1;
        check("校验不通过的历史帧保持原值", TtpParser.recordedSpeed(TtpParser.hex(frame), 2.5) == 2.5);
        data.putShort(Protocol.YD_OFF_SPEED, (short) 0xFFFF);
        updateChecksum(frame);
        snap = TtpParser.parse(frame);
        check("车速未上报时保持未知", snap != null && !snap.speedKnown()
                && !new JSONObject(snap.json).has("speed"));
        frame[6]++;
        data.putShort(Protocol.YD_OFF_SPEED, (short) 278);
        updateChecksum(frame);
        snap = TtpParser.parse(frame);
        check("其他版本保留十分之一换算", snap != null && snap.speed == 27.8
                && TtpParser.recordedSpeed(snap.raw, 27.8) == 27.8);
    }

    private static void checkInvalid(byte[] full) throws Exception {
        StatusPackets<String> packets = new StatusPackets<>();
        byte[] ack = {0x07, 0x02, (byte) 0x81, 0x01};
        byte[] bad = full.clone();
        bad[69] ^= 1;
        packets.accept("A", ack);
        packets.accept("A", bad);
        TtpParser.Snap raw = packets.raw();
        JSONObject json = new JSONObject(raw.json);
        check("无关应答和校验失败只留下诊断数据", packets.best() == null && !raw.valid
                && !json.getBoolean("parsed") && json.getInt("packets") == 2
                && json.getInt("len") == ack.length + bad.length && StatusPackets.replay(raw.raw) == null);
        packets.accept("A", full);
        check("坏帧后恢复解析", matches(packets.best(), full, 62));
        StatusPackets<String> noisy = new StatusPackets<>();
        noisy.accept("A", new byte[8192]);
        noisy.accept("A", full);
        check("诊断留存达到上限后继续统计接收长度和解析",
                new JSONObject(noisy.raw().json).getInt("len") == 8192 + full.length
                        && matches(noisy.best(), full, 62));
    }

    private static void checkSources(byte[] full, byte[] noSoc) throws Exception {
        byte[] head = Arrays.copyOf(full, 88);
        byte[] tail = Arrays.copyOfRange(full, 88, full.length);
        StatusPackets<String> split = new StatusPackets<>();
        split.accept("A", head);
        split.accept("B", tail);
        check("两个来源的互补半帧在接收和回放时都不能拼成车况",
                split.best() == null && StatusPackets.replay(split.raw().raw) == null);
        split.accept("A", tail);
        check("同一来源的分包可跨过其他来源的通知",
                matches(split.best(), full, 62) && matches(StatusPackets.replay(split.raw().raw), full, 62));
        String old = TtpParser.hex(head) + " | " + TtpParser.hex(tail);
        check("兼容单竖线分隔的旧存档", matches(StatusPackets.replay(old), full, 62));

        StatusPackets<String> mixed = new StatusPackets<>();
        mixed.accept("A", Arrays.copyOf(noSoc, 88));
        mixed.accept("B", head);
        mixed.accept("A", Arrays.copyOfRange(noSoc, 88, noSoc.length));
        check("只有无电量帧时保留有效里程，JSON 不写入虚假电量",
                matches(mixed.best(), noSoc, TtpParser.UNKNOWN)
                        && matches(StatusPackets.replay(mixed.raw().raw), noSoc, TtpParser.UNKNOWN));
        mixed.accept("B", tail);
        check("另一路收到电量后选用完整快照",
                matches(mixed.best(), full, 62) && matches(StatusPackets.replay(mixed.raw().raw), full, 62));
    }

    private static void checkJoined(byte[] full, byte[] noSoc) throws Exception {
        StatusPackets<String> packets = new StatusPackets<>();
        byte[] both = Arrays.copyOf(noSoc, noSoc.length + full.length);
        System.arraycopy(full, 0, both, noSoc.length, full.length);
        packets.accept("A", both);
        check("同一通知中两帧粘连时能读到后一帧的电量", matches(packets.best(), full, 62));
        packets.accept("A", noSoc);
        check("后续无电量帧不会覆盖带电量的结果",
                matches(packets.best(), full, 62) && matches(StatusPackets.replay(packets.raw().raw), full, 62));
    }

    private static void checkStoredSoc(byte[] full, byte[] noSoc) {
        TtpParser.Snap first = TtpParser.parse(full);
        TtpParser.Snap partial = TtpParser.parse(noSoc);
        first.time = 1000;
        partial.time = 2000;
        OdoStore.Snap empty = new OdoStore.Snap();
        OdoStore.Snap measured = OdoStore.fromReading(first, empty);
        check("实测电量带上采集时间", measured.soc == 62 && measured.socTime == 1000);
        check("首次无电量保持未知", OdoStore.fromReading(partial, empty).soc == TtpParser.UNKNOWN);
        OdoStore.Snap cached = OdoStore.fromReading(partial, measured);
        partial.time = 3000;
        OdoStore.Snap again = OdoStore.fromReading(partial, cached);
        check("连续缺电量不会刷新电量时间或改写历史实测值", again.soc == 62
                && again.time == 3000 && again.socTime == 1000 && partial.soc == TtpParser.UNKNOWN);
        partial.time = 500;
        check("历史回放不从未来借电量", OdoStore.fromReading(partial, measured).soc == TtpParser.UNKNOWN);
        first.time = 4000;
        first.soc = 0;
        OdoStore.Snap zero = OdoStore.fromReading(first, cached);
        check("实测零电量覆盖缓存", zero.soc == 0 && zero.socTime == 4000);
    }

    private static void checkAclStartup() {
        AclStartupGuard guard = new AclStartupGuard();
        check("未收到近车连接时照常处理断开",
                guard.onEvent(false, 0) == AclStartupGuard.Action.DISCONNECT);
        check("首次连接触发快刷，即使手机刚启动",
                guard.onEvent(true, 0) == AclStartupGuard.Action.START_PROBE);
        // 12-17 08:01:04.855 起，首两次断开均早于 3500ms 的快刷。
        long[] offsets = {9, 3448, 12166, 13697, 14525, 15359, 16247, 18472};
        for (long offset : offsets) {
            check("实机断开 +" + offset + "ms 不取消快刷或后续计划",
                    guard.onEvent(false, offset) == AclStartupGuard.Action.KEEP_SCHEDULE);
        }
        check("振荡期间重连不延长保护期，到期后真实断开立即生效",
                guard.onEvent(true, 29_999) == AclStartupGuard.Action.KEEP_SCHEDULE
                        && guard.onEvent(false, 30_000) == AclStartupGuard.Action.DISCONNECT
                        && guard.onEvent(true, 30_001) == AclStartupGuard.Action.START_PROBE);
        check("近车首次读不到车况仍守候，连续两次失败恢复低频",
                OdoStore.smartDelaySec(30, 30, 1, true, false, false, true) == 20
                        && OdoStore.smartDelaySec(30, 30, 2, true, false, false, true) == 1800);
    }

    public static void main(String[] args) throws Exception {
        checkAclStartup();
        checkSample("yd_185540.txt", 2865.4, 0, 82);
        checkSample("yd_190137.txt", 2866.1, 0.7, 81);
        checkSample("yd_1213_113957.txt", 2879.7, 1.8, 62);
        byte[] full = checkSample("yd_1213_120730_official.txt", 2879.7, 0, 62);
        byte[] noSoc = checkSample("yd_1213_120906_nosoc.txt", 2879.7, 0, TtpParser.UNKNOWN);
        checkMoving(full);
        checkInvalid(full);
        checkSources(full, noSoc);
        checkJoined(full, noSoc);
        checkStoredSoc(full, noSoc);
        check("第三次和第五次连续失败后降频，成功后恢复", OdoStore.nextIntervalMin(15, 2, true) == 15
                && OdoStore.nextIntervalMin(15, 3, true) == 60
                && OdoStore.nextIntervalMin(15, 5, true) == 120
                && OdoStore.nextIntervalMin(15, 0, true) == 15);
        check("关闭降频时遵循用户间隔", OdoStore.nextIntervalMin(30, 8, false) == 30);
        check("3 态智能调度按开关机与连接状态准确切换",
                OdoStore.smartIntervalMin(30, 0, true, true, true) == 2
                        && OdoStore.smartIntervalMin(30, 0, true, true, false) == 30
                        && OdoStore.smartIntervalMin(30, 3, true, false, true) == 60
                        && OdoStore.smartIntervalMin(30, 5, true, false, false) == 120);
        check("4 态秒级调度覆盖开机高频、单次容错、驻车守候与连续失败退避",
                OdoStore.smartDelaySec(30, 30, 0, true, true, true, false) == 30
                        && OdoStore.smartDelaySec(30, 30, 1, true, false, true, false) == 30
                        && OdoStore.smartDelaySec(30, 30, 2, true, false, true, false) == 1800
                        && OdoStore.smartDelaySec(30, 30, 0, true, true, false, true) == 20
                        && OdoStore.smartDelaySec(30, 30, 0, true, true, false, false) == 1800
                        && OdoStore.smartDelaySec(30, 30, 3, true, false, false, false) == 3600
                        && OdoStore.smartDelaySec(30, 30, 5, true, false, false, false) == 7200);
        check("通道冲突错误与真正离车超时准确区分",
                OdoStore.isConflictError("连接断开（卡在：连接中）status=133(GATT_ERROR)")
                        && OdoStore.isConflictError("指令未能发出")
                        && OdoStore.isConflictError("已连接并完成握手，但未收到车况，请在车旁重试")
                        && !OdoStore.isConflictError("超时（卡在：连接中），请确认车辆在附近且未被其它 App 占用"));

        java.util.List<EnergyStats.Sample> real = Arrays.asList(
                new EnergyStats.Sample(1_797_135_000_000L, 2879.7, 62, 0),
                new EnergyStats.Sample(1_797_243_600_000L, 2894.4, 41, 0),
                new EnergyStats.Sample(1_797_243_610_000L, 2894.4, 41, 0),
                new EnergyStats.Sample(1_797_244_920_000L, 2902.6, 30, 40),
                new EnergyStats.Sample(1_797_247_620_000L, 2909.1, 19, 41)
        );
        java.util.List<EnergyStats.CurvePoint> pts = EnergyStats.socOdoSeries(real, 100);
        check("电量-里程曲线合并静止重复点", pts.size() == 4 && !pts.get(0).charged);
        java.util.List<EnergyStats.Segment> segs = EnergyStats.energySegments(real, 8);
        EnergyStats.Summary sum = EnergyStats.summarize(real, 19);
        check("单放电周期自动按电量切段并准确推算能耗与估算续航",
                segs.size() == 3 && sum.hasEstimate()
                        && Math.abs(sum.avgPer10 - 6.837) < 0.05
                        && Math.abs(sum.estRangeKm - 12.99) < 0.2);

        java.util.List<EnergyStats.Sample> multiCycle = new java.util.ArrayList<>(real);
        multiCycle.add(new EnergyStats.Sample(1_797_290_000_000L, 2909.1, 100, 0));
        multiCycle.add(new EnergyStats.Sample(1_797_300_000_000L, 2925.1, 80, 30));
        java.util.List<EnergyStats.CurvePoint> cPts = EnergyStats.socOdoSeries(multiCycle, 100);
        java.util.List<EnergyStats.Segment> cSegs = EnergyStats.energySegments(multiCycle, 8);
        check("识别充电跳升并自动切换为多周期能耗监控",
                cPts.get(4).charged && cSegs.size() == 2
                        && Math.abs(cSegs.get(1).per10 - 8.0) < 0.05);

        // 保特征抽稀：200 点含 2 次充电跳升抽稀到 30 点，必须保留首尾与全部充电点及充电前最低点
        java.util.List<EnergyStats.Sample> dense = new java.util.ArrayList<>();
        long t0 = 1_797_000_000_000L;
        double odo = 2800.0, soc = 95.0;
        for (int i = 0; i < 200; i++) {
            if (i == 60 || i == 140) {
                soc = 98.0; // 两次明显充电跳升
            } else if (i > 0) {
                odo += 0.6;
                soc = Math.max(10.0, soc - 1.1);
            }
            dense.add(new EnergyStats.Sample(t0 + i * 600_000L, odo, soc, 25));
        }
        java.util.List<EnergyStats.CurvePoint> sampled = EnergyStats.socOdoSeries(dense, 30);
        int chargeKeep = 0;
        for (EnergyStats.CurvePoint p : sampled) if (p.charged) chargeKeep++;
        check("曲线保特征抽稀不截断历史首尾并保留全部充电跳升",
                sampled.size() == 30
                        && Math.abs(sampled.get(0).odo - 2800.0) < 0.05
                        && Math.abs(sampled.get(sampled.size() - 1).odo - odo) < 0.05
                        && chargeKeep == 2);

        // 明细静止折叠、充电标记、跨天隔离与前置基准
        // 用固定本地时间点避免跨日歧义：同一天 10:00..15:00 + 下一天 08:00
        java.util.Calendar cal = java.util.Calendar.getInstance();
        cal.set(2026, java.util.Calendar.DECEMBER, 13, 10, 0, 0);
        cal.set(java.util.Calendar.MILLISECOND, 0);
        long d1_1000 = cal.getTimeInMillis();
        long d1_1030 = d1_1000 + 30 * 60_000L;
        long d1_1100 = d1_1000 + 60 * 60_000L;
        long d1_1130 = d1_1000 + 90 * 60_000L;
        long d1_1200 = d1_1000 + 120 * 60_000L;
        long d1_1300 = d1_1000 + 180 * 60_000L;
        long d1_1400 = d1_1000 + 240 * 60_000L;
        cal.set(2026, java.util.Calendar.DECEMBER, 14, 8, 0, 0);
        long d2_0800 = cal.getTimeInMillis();
        long d2_0830 = d2_0800 + 30 * 60_000L;

        EnergyStats.HistoryReducer compact = new EnergyStats.HistoryReducer(true);
        compact.seedBaseline(2900.0, 40.0);
        compact.accept(d1_1000, 2905.2, 32.0, 36.0); // 相对基准骑行 +5.2 km（高亮保留，不可被吞）
        compact.accept(d1_1030, 2905.2, 32.0, 0.0);  // 静止第 1 次
        compact.accept(d1_1100, 2905.2, 32.0, 0.0);  // 静止第 2 次（合并）
        compact.accept(d1_1130, 2905.2, 32.0, 0.0);  // 静止第 3 次（合并）
        compact.accept(d1_1200, 2905.2, -1.0, 0.0);  // 丢电量单条（不并入有电静止，也不破充电检出）
        compact.accept(d1_1300, 2905.2, 85.0, 0.0);  // 充电 +53%（相对 lastValidSoc=32）
        compact.accept(d1_1400, 2905.2, 85.0, 0.0);  // 充完后第 1 次静止（不吞充电行）
        compact.accept(d2_0800, 2905.2, 85.0, 0.0);  // 次日静止（跨天不与昨日合并）
        compact.accept(d2_0830, 2908.7, 80.0, 28.0); // 次日骑行 +3.5 km
        java.util.List<EnergyStats.HistoryEntry> entries = compact.finishDesc();
        java.util.Map<String, Double> deltas = EnergyStats.dayDeltas(entries);
        check("明细精简模式正确折叠静止、保留骑行与隔空充电并隔离跨天",
                compact.totalAccepted() == 9
                        && entries.size() == 7
                        && Math.abs(entries.get(0).deltaOdo - 3.5) < 0.05     // d2_0830
                        && !entries.get(1).isIdleGroup()                      // d2_0800 跨天独立
                        && entries.get(3).charged && Math.abs(entries.get(3).deltaSoc - 53.0) < 0.1 // d1_1300
                        && entries.get(5).isIdleGroup() && entries.get(5).count == 3 // d1_1030~1130
                        && Math.abs(entries.get(6).deltaOdo - 5.2) < 0.05 && entries.get(6).count == 1
                        && Math.abs(deltas.get("2026-12-13") - 5.2) < 0.05
                        && Math.abs(deltas.get("2026-12-14") - 3.5) < 0.05);

        Protocol.OFF_ODO = 3;
        TtpParser.Snap legacy = StatusPackets.replay("07 01 8D | 00 7B");
        check("模拟器旧帧仍可分包补读，未配置的电量不记作零", legacy != null && legacy.odo == 12.3
                && !legacy.socKnown() && !legacy.rangeKnown() && !legacy.speedKnown());

        check("电量颜色只受电量控制：缓存态（关机后沿用上次电量）不变灰",
                com.yadea.odo.ui.SocRingView.colorFor(65, false) == 0xFF12B76A
                        && com.yadea.odo.ui.SocRingView.colorFor(65, true) == 0xFF12B76A
                        && com.yadea.odo.ui.SocRingView.colorFor(30, true) == 0xFFF79009
                        && com.yadea.odo.ui.SocRingView.colorFor(10, true) == 0xFFF04438
                        && com.yadea.odo.ui.SocRingView.colorFor(TtpParser.UNKNOWN, true) == 0xFF9CA3AF);
        com.yadea.odo.data.TtpData off = new com.yadea.odo.data.TtpData();
        off.put("onOffStatus", "已开机");
        off.put("parking", "行驶就绪");
        off.put("offMode", "关机自动设防");
        check("关机后车况快照立即改为已关机并设防，不再显示行驶中",
                off.markPowerOff() && "已关机".equals(off.get("onOffStatus"))
                        && "设防落锁".equals(off.get("parking"))
                        && !off.markPowerOff());
        com.yadea.odo.data.TtpData off2 = new com.yadea.odo.data.TtpData();
        off2.put("onOffStatus", "已开机");
        off2.put("offMode", "关机不设防");
        check("关机不设防时驻车状态为已关机 / 撤防",
                off2.markPowerOff() && "已关机 / 撤防".equals(off2.get("parking")));

        check("骑行 GNSS 省电门禁：红绿灯 <90s 保持搜星、长停满 90s 暂停、仅停车位档恒关",
                OdoStore.shouldListenRideGnss(true, true, true, 0, 10_000L, 65_000L)
                        && OdoStore.shouldListenRideGnss(true, true, false, 1, 10_000L, 99_999L)
                        && !OdoStore.shouldListenRideGnss(true, true, true, 0, 10_000L, 100_000L)
                        && !OdoStore.shouldListenRideGnss(false, true, true, 0, 10_000L, 20_000L)
                        && !OdoStore.shouldListenRideGnss(true, false, true, 0, 10_000L, 20_000L)
                        && !OdoStore.shouldListenRideGnss(true, true, false, 2, 10_000L, 20_000L));

        check("周期同步锚点防重刷：原地停放跳过定位，开关机跳变/缺车位/行驶位移照常更新",
                !OdoStore.shouldCaptureSyncAnchor(false, true, 3063.6, 3063.6, 0)
                        && OdoStore.shouldCaptureSyncAnchor(true, true, 3063.6, 3063.6, 0)
                        && OdoStore.shouldCaptureSyncAnchor(false, false, 3063.6, 3063.6, 0)
                        && OdoStore.shouldCaptureSyncAnchor(false, true, 3063.6, 3063.7, 0)
                        && OdoStore.shouldCaptureSyncAnchor(false, true, 3063.6, 3063.6, 15));
    }
}
