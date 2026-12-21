import com.yadea.odo.core.SettingRequest;
import com.yadea.odo.core.SettingVerifier;
import com.yadea.odo.core.VehicleSettingsManager;
import com.yadea.odo.core.VehicleSettingsManager.Reply;

import java.util.ArrayList;
import java.util.List;

/** 不加载 Android 或蓝牙库，手动推进每次回调及超时。 */
public final class SettingsFlowTest {
    private static int checks;

    private static void check(boolean ok, String message) {
        checks++;
        if (!ok) throw new AssertionError(message);
    }

    private static final class Fake implements VehicleSettingsManager.Transport {
        final VehicleSettingsManager manager = new VehicleSettingsManager(this);
        final List<String> results = new ArrayList<>();
        String vehicle = "A";
        boolean supported = true, save = true, throwOnSave, synchronous, throwOnWrite;
        int reads, writes, saves, cancellations;
        Reply reply;
        Runnable timer;

        void submit(String key) {
            manager.submit(new SettingRequest("A", key, "1"), (request, ok, message) ->
                    results.add(request.setting + ":" + ok + ":" + message));
        }
        void respond(String value) { reply.complete(true, value); }
        void failed(String reason) {
            check(results.size() == 1 && results.get(0).startsWith("light:false:")
                    && results.get(0).contains(reason), "预期 " + reason + "，实际 " + results);
            check(!manager.busy() && timer == null, "未释放队列或定时器");
        }

        public String vehicleId() { return vehicle; }
        public boolean supports(SettingRequest request) { return supported; }
        public void readFresh(SettingRequest request, Reply callback) {
            reads++;
            reply = callback;
            if (synchronous) callback.complete(true, reads % 2 == 1 ? "0" : "1");
        }
        public void write(SettingRequest request, Reply callback) {
            writes++;
            if (throwOnWrite) throw new IllegalStateException();
            reply = callback;
            if (synchronous) callback.complete(true, null);
        }
        public boolean saveVerified(SettingRequest request, String value) {
            check(vehicle.equals(request.vehicleId) && request.expected.equals(value), "保存了错误车辆或读数");
            saves++;
            if (throwOnSave) throw new IllegalStateException();
            return save;
        }
        public Runnable scheduleTimeout(long delayMs, Runnable action) {
            check(timer == null && delayMs > 0, "操作并发或未设置超时");
            timer = action;
            return () -> timer = null;
        }
        public void cancel(SettingRequest request) { cancellations++; }
    }

    private static Fake start(int step) {
        Fake f = new Fake();
        f.submit("light");
        if (step >= 1) f.respond("0");
        if (step >= 2) f.respond("1"); // 写入应答即使等于目标，也不能代替写后读数。
        check(f.results.isEmpty() && f.manager.busy() && f.saves == 0, "提前确认");
        return f;
    }

    private static void verifyValues() {
        check(SettingVerifier.describe("0", "1", null).contains("缺少"), "缺少目标");
        for (String invalid : new String[] { null, "", "  ", "--", "未上报" }) {
            try {
                new SettingRequest("A", "light", invalid);
                throw new AssertionError("接受了空目标");
            } catch (IllegalArgumentException expected) {
                // 应在创建请求时拒绝无效目标。
            }
            Fake f = start(0);
            f.respond(invalid);
            f.failed("缺少");
            check(f.writes == 0, "缺少写前读数仍执行写入");
            f = start(2);
            f.respond(invalid);
            f.failed("缺少");
            check(f.saves == 0, "缺少写后读数仍保存");
        }
        Fake f = start(0);
        f.respond("1");
        f.failed("无需写入");
        check(f.writes == 0 && f.saves == 0, "重复写入目标");
        f = start(2);
        f.respond("0");
        f.failed("未变化");
        f = start(2);
        f.respond("2");
        f.failed("不符");
        f = start(2);
        f.save = false;
        f.respond("1");
        f.failed("保存失败");
        f = start(2);
        f.throwOnSave = true;
        f.respond("1");
        f.failed("保存失败");
    }

    private static void interruption() {
        Fake f = new Fake();
        f.supported = false;
        f.submit("light");
        f.failed("尚未验证");
        check(f.reads == 0 && f.writes == 0, "未验证车辆执行了读写");
        for (int step = 0; step <= 2; step++) {
            f = start(step);
            f.reply.complete(false, "1");
            f.failed(step == 1 ? "写入失败" : "读取失败");
            f = start(step);
            f.vehicle = "B";
            f.respond(step == 0 ? "0" : "1");
            f.failed("车辆");
            check(f.saves == 0 && f.writes == (step == 0 ? 0 : 1), "跨车操作");
            f = start(step);
            f.supported = false;
            f.respond(step == 0 ? "0" : "1");
            f.failed("尚未验证");
            f = start(step);
            f.timer.run();
            f.respond("1");
            f.failed("超时");
            check(f.saves == 0 && f.cancellations == 1, "超时后未终止");
        }
    }

    private static void queue() {
        Fake f = start(0);
        f.submit("light");
        f.submit("mode");
        f.submit("mode");
        check(f.reads == 1 && f.results.size() == 2, "未串行或未去重");
        Runnable oldTimer = f.timer;
        Reply before = f.reply;
        f.respond("0");
        Reply write = f.reply;
        before.complete(true, "0");
        f.respond(null);
        write.complete(false, null);
        Reply after = f.reply;
        check(f.reads == 2 && f.writes == 1 && f.saves == 0, "旧阶段回调干扰读回");
        f.respond("1");
        check(f.results.get(2).startsWith("light:true:") && f.saves == 1 && f.reads == 3, "未核验并推进队列");
        oldTimer.run();
        after.complete(true, "1");
        check(f.results.size() == 3 && f.saves == 1, "旧回调影响后续请求");
        f.respond("0");
        f.respond(null);
        f.respond("1");
        check(!f.manager.busy() && f.results.get(3).startsWith("mode:true:") && f.saves == 2, "排队请求失败");

        f = start(2);
        f.submit("mode");
        Reply cancelled = f.reply;
        f.manager.cancelAll();
        check(!f.manager.busy() && f.results.size() == 2 && f.timer == null, "取消未清空队列");
        f.submit("light");
        cancelled.complete(true, "1");
        check(f.manager.busy() && f.saves == 0 && f.results.size() == 2, "同项旧回调污染重提请求");
        f.manager.cancelAll();
    }

    private static void handoff() {
        Fake f = start(0);
        f.submit("mode");
        f.vehicle = "B";
        f.respond("0");
        check(f.reads == 1 && f.writes == 0 && f.saves == 0, "换车后执行了已排队的设置");
        check(f.results.size() == 2 && !f.manager.busy(), "切车后队列未清空");
        f.submit("light");
        check(f.timer == null && f.reads == 1, "跨车请求进入了队列");

        f = start(0);
        f.throwOnWrite = true;
        f.submit("mode");
        f.respond("0");
        check(f.results.get(0).startsWith("light:false:") && f.reads == 2, "异常阻塞队列");
        f.manager.cancelAll();

        f = new Fake();
        f.synchronous = true;
        f.submit("light");
        check(!f.manager.busy() && f.results.get(0).startsWith("light:true:")
                && f.reads == 2 && f.writes == 1 && f.saves == 1
                && f.cancellations == 0 && f.timer == null, "同步回调流程异常");
    }

    public static void main(String[] args) {
        verifyValues();
        interruption();
        queue();
        handoff();
        System.out.println("SettingsFlowTest OK (" + checks + " checks)");
    }
}
