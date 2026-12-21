package com.yadea.odo.core;

import java.util.ArrayList;
import java.util.List;

/** 每条通知流单独使用一个实例，按接收顺序喂入数据，最多缓存一帧。 */
public final class YdFrameDecoder {
    private final byte[] pending = new byte[Protocol.YD_LEN];
    private int size;

    /** 返回本次收齐且校验通过的所有 YD 车况帧。 */
    public List<byte[]> feed(byte[] part) {
        List<byte[]> frames = new ArrayList<>();
        if (part == null) return frames;
        for (byte b : part) {
            if (size == 0 && (b & 0xFF) != Protocol.YD_HEAD0) continue;
            pending[size++] = b;
            if (size < pending.length) continue;
            if (TtpParser.ydChecksumOk(pending)) {
                frames.add(pending.clone());
                size = 0;
            } else {
                realign();
            }
        }
        return frames;
    }

    /** 坏帧里可能已经有下一帧的开头，连最后一个单独的 Y 也要保留。 */
    private void realign() {
        for (int i = 1; i < size; i++) {
            if ((pending[i] & 0xFF) == Protocol.YD_HEAD0
                    && (i + 1 == size || (pending[i + 1] & 0xFF) == Protocol.YD_HEAD1)) {
                size -= i;
                System.arraycopy(pending, i, pending, 0, size);
                return;
            }
        }
        size = 0;
    }
}
