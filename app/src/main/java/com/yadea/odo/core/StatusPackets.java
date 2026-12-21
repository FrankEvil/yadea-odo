package com.yadea.odo.core;

import java.util.LinkedHashMap;
import java.util.Map;

/** 一次查询的接收区。一个通知特征一条字节流，其他特征的应答不能插进车况分包。 */
final class StatusPackets<K> {
    private static final int MAX_DEBUG_BYTES = 4096;
    private final Map<K, Stream> streams = new LinkedHashMap<>();
    private int receivedBytes;
    private int count;
    private TtpParser.Snap best;

    private static final class Stream {
        final YdFrameDecoder decoder = new YdFrameDecoder();
        final StringBuilder hex = new StringBuilder();
        byte[] legacy;
    }

    void accept(K source, byte[] bytes) {
        if (bytes == null || bytes.length == 0) return;
        Stream stream = streams.computeIfAbsent(source, key -> new Stream());
        count++;
        // 只限制调试留存，达到上限后仍继续接收和解析本次会话。
        receivedBytes += bytes.length;
        if (receivedBytes <= MAX_DEBUG_BYTES) {
            if (stream.hex.length() > 0) stream.hex.append(" | ");
            stream.hex.append(TtpParser.hex(bytes));
        }
        for (byte[] frame : stream.decoder.feed(bytes)) consider(TtpParser.parse(frame));
        // 旧版模拟器的 07 帧靠配置的偏移识别，只在明确配置里程位置时尝试拼接。
        if (Protocol.parseReady()) {
            if ((bytes[0] & 0xFF) == Protocol.FRAME_HEAD) stream.legacy = bytes;
            else if (stream.legacy != null && stream.legacy.length + bytes.length <= MAX_DEBUG_BYTES) {
                byte[] joined = java.util.Arrays.copyOf(stream.legacy, stream.legacy.length + bytes.length);
                System.arraycopy(bytes, 0, joined, stream.legacy.length, bytes.length);
                stream.legacy = joined;
            }
            if (TtpParser.isStatusFrame(stream.legacy)) {
                TtpParser.Snap s = TtpParser.parse(stream.legacy);
                if (s != null) {
                    consider(s);
                    stream.legacy = null;
                }
            }
        }
    }

    private void consider(TtpParser.Snap s) {
        if (s == null || !s.valid) return;
        if (best == null || s.socKnown() || !best.socKnown()) best = s;
    }

    TtpParser.Snap best() { return best; }

    boolean received() { return count > 0; }

    TtpParser.Snap raw() {
        // 单竖线为同一特征的分包，双竖线隔开不同特征，兼容旧版单来源记录。
        StringBuilder record = new StringBuilder();
        for (Stream stream : streams.values()) {
            if (stream.hex.length() == 0) continue;
            if (record.length() > 0) record.append(" || ");
            record.append(stream.hex);
        }
        return TtpParser.raw(receivedBytes, record.toString(), count);
    }

    static TtpParser.Snap replay(String raw) {
        if (raw == null || raw.isEmpty()) return null;
        StatusPackets<Integer> packets = new StatusPackets<>();
        int key = 0;
        for (String stream : raw.split("\\|\\|")) {
            for (String part : stream.split("\\|")) packets.accept(key, TtpParser.unhex(part));
            key++;
        }
        return packets.best();
    }
}
