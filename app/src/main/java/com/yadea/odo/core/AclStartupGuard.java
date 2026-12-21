package com.yadea.odo.core;

/** 只处理目标车的外部 ACL 事件。使用 elapsedRealtime，重复广播不延长保护期。 */
final class AclStartupGuard {
    enum Action { START_PROBE, KEEP_SCHEDULE, DISCONNECT }

    private static final long WINDOW_MS = 30_000L;
    private long protectedUntil;

    Action onEvent(boolean connected, long now) {
        // 车钥匙建链时会连续断连、重连。保留首次快刷和后续重试，由实际车况决定频率。
        if (now < protectedUntil) return Action.KEEP_SCHEDULE;
        if (!connected) return Action.DISCONNECT;
        protectedUntil = now + WINDOW_MS;
        return Action.START_PROBE;
    }
}
