package com.yadea.odo.core;

import java.util.ArrayDeque;
import java.util.Objects;

/** 单线程串行执行。调用方须把提交、换车取消、超时和传输回调派发到同一线程。 */
public final class VehicleSettingsManager {
    public interface Listener {
        void onResult(SettingRequest request, boolean verified, String message);
    }

    public interface Reply {
        void complete(boolean ok, String value);
    }

    /** 离线约定。异步操作必须绑定请求车辆，切车或断连时调用 cancelAll。 */
    public interface Transport {
        String vehicleId();
        /** 仅允许已验证的车型、设置项和目标值组合。 */
        boolean supports(SettingRequest request);
        /** 只返回本次读取的新数据，禁止复用缓存或上次会话的通知。 */
        void readFresh(SettingRequest request, Reply reply);
        void write(SettingRequest request, Reply reply);
        boolean saveVerified(SettingRequest request, String value);
        /** 返回移除定时任务的操作。 */
        Runnable scheduleTimeout(long delayMs, Runnable action);
        /** 有在途操作时，终止该请求并释放资源。 */
        default void cancel(SettingRequest request) {}
    }

    private enum Step { BEFORE, WRITE, AFTER }
    private static final long TIMEOUT_MS = 15_000L;
    private final Transport transport;
    private final ArrayDeque<Job> queue = new ArrayDeque<>();
    private Job active;
    private boolean draining;

    public VehicleSettingsManager(Transport transport) {
        this.transport = Objects.requireNonNull(transport);
    }

    public boolean busy() {
        return active != null || !queue.isEmpty();
    }

    public void submit(SettingRequest request, Listener callback) {
        Objects.requireNonNull(request);
        Objects.requireNonNull(callback);
        String reason = rejection(request);
        if (reason != null) {
            callback.onResult(request, false, reason);
            return;
        }
        if (active != null && active.sameSetting(request)) {
            callback.onResult(request, false, "该设置正在处理");
            return;
        }
        for (Job job : queue) {
            if (job.sameSetting(request)) {
                callback.onResult(request, false, "该设置已排队");
                return;
            }
        }
        queue.add(new Job(request, callback));
        drain();
    }

    private String rejection(SettingRequest request) {
        try {
            if (!request.vehicleId.equals(transport.vehicleId())) return "车辆已切换或断开";
            return transport.supports(request) ? null : "此车尚未验证该设置";
        } catch (RuntimeException e) {
            return "无法确认车辆或设置能力";
        }
    }

    public void cancelAll() {
        ArrayDeque<Job> pending = new ArrayDeque<>(queue);
        queue.clear();
        if (active != null) {
            pending.addFirst(active);
            active.stop();
        }
        for (Job job : pending) job.listener.onResult(job.request, false, "已取消");
    }

    private void drain() {
        if (draining) return;
        draining = true;
        try {
            // 模拟传输允许同步回调，避免每个排队请求再递归一层。
            while (active == null && !queue.isEmpty()) {
                active = queue.remove();
                active.run(Step.BEFORE);
            }
        } finally {
            draining = false;
        }
    }

    private final class Job {
        final SettingRequest request;
        final Listener listener;
        Step step;
        String before;
        Runnable cancelTimer;
        long started;

        Job(SettingRequest request, Listener listener) {
            this.request = request;
            this.listener = listener;
        }

        boolean sameSetting(SettingRequest other) {
            return request.vehicleId.equals(other.vehicleId) && request.setting.equals(other.setting);
        }

        void run(Step next) {
            step = next;
            try {
                if (next == Step.BEFORE) {
                    started = System.nanoTime();
                    cancelTimer = Objects.requireNonNull(transport.scheduleTimeout(TIMEOUT_MS, this::timeout));
                    if (!ready()) return;
                }
                Reply reply = (ok, value) -> complete(next, ok, value);
                if (next == Step.WRITE) transport.write(request, reply);
                else transport.readFresh(request, reply);
            } catch (RuntimeException e) {
                if (active != this) throw e;
                finish(false, "设置操作异常，无法确认结果");
            }
        }

        boolean ready() {
            if (active != this) return false;
            if (System.nanoTime() - started >= TIMEOUT_MS * 1_000_000L) {
                timeout();
                return false;
            }
            String reason = rejection(request);
            if (reason == null) return true;
            finish(false, reason);
            return false;
        }

        void complete(Step source, boolean ok, String value) {
            // 同一设置可能再次提交。旧请求、旧阶段的迟到或重复回调均无效。
            if (active != this || step != source) return;
            step = null;
            if (!ready()) return;
            if (!ok) {
                finish(false, source == Step.WRITE ? "写入失败" : "读取失败");
            } else if (source == Step.BEFORE) {
                before = value;
                if (SettingVerifier.missing(before) || request.expected.equals(before)) {
                    finish(false, SettingVerifier.describe(before, before, request.expected));
                } else run(Step.WRITE);
            } else if (source == Step.WRITE) {
                run(Step.AFTER);
            } else {
                SettingVerifier.Verdict verdict = SettingVerifier.verify(before, value, request.expected);
                if (verdict != SettingVerifier.Verdict.MATCH) {
                    finish(false, verdict.message);
                    return;
                }
                boolean saved;
                try {
                    saved = transport.saveVerified(request, value);
                } catch (RuntimeException e) {
                    saved = false;
                }
                if (ready()) finish(saved, saved ? "已核验并保存" : "读回一致，但保存失败");
            }
        }

        void timeout() {
            if (active == this) finish(false, "设置超时，无法确认结果");
        }

        void stop() {
            active = null;
            if (cancelTimer != null) cancelTimer.run();
            if (step != null) transport.cancel(request);
        }

        void finish(boolean verified, String message) {
            stop();
            try {
                listener.onResult(request, verified, message);
            } finally {
                drain();
            }
        }
    }
}
