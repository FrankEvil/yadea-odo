#!/usr/bin/env python3
"""真车帧字段定位工具。

用法：
    python3 tools/frame_analyzer.py            # 用内置样本自检
    python3 tools/frame_analyzer.py labels.json

labels.json 格式：
[
  {"file": "frames/a.txt", "note": "静止", "odo": 2879.7, "soc": 62, "trip": 0.0, "range": 45, "speed": 0},
  {"file": "frames/b.txt", "note": "骑行", "odo": 2885.2, "soc": 61, "trip": 5.5, "range": 41, "speed": 18},
  ...
]

对每个字段，穷举 (偏移, 宽度, 字节序, 缩放)，找出在所有样本上都与真值吻合的组合。
宽度 1/2/3/4 字节，字节序 LE/BE，缩放从候选集合里取。
同时过滤掉「值恒定」的假命中——真值必须有变化才有区分度。
"""
import json
import os
import sys
import struct

WIDTHS = [1, 2, 3, 4]
SCALES = [1, 0.1, 0.01, 0.5, 2, 10, 0.25]
BIG_ENDIAN = [False, True]

# payload 区：索引 4 到 len-4（校验位前）
START = 4


def load_frame(path):
    with open(path) as f:
        return [int(x, 16) for x in f.read().split()]


def read_val(b, off, width, be):
    chunk = bytes(b[off:off + width])
    if len(chunk) < width:
        return None
    if width == 1:
        return chunk[0]
    if be:
        return int.from_bytes(chunk, "big")
    return int.from_bytes(chunk, "little")


def consider(b, off, width):
    """跳过 FF 填充区：含 FF 的原始值视为无效数据"""
    chunk = b[off:off + width]
    return not any(x == 0xFF for x in chunk)


def search(field, samples):
    """samples: [(frame, truth_value)]"""
    truths = [t for _, t in samples if t is not None]
    if len(truths) < 2:
        print("  %-8s 样本不足（至少 2 个有真值）" % field)
        return []
    if max(truths) == min(truths):
        print("  %-8s 真值全相同，无法区分" % field)
        return []

    n = len(samples[0][0])
    hits = []
    for off in range(START, n - 3):
        for width in WIDTHS:
            for be in BIG_ENDIAN:
                for scale in SCALES:
                    ok = True
                    for b, truth in samples:
                        if truth is None:
                            continue
                        if not consider(b, off, width):
                            ok = False
                            break
                        raw = read_val(b, off, width, be)
                        if raw is None or abs(raw * scale - truth) > max(0.051, abs(truth) * 0.001):
                            ok = False
                            break
                    if ok:
                        hits.append((off, width, "BE" if be else "LE", scale))
    return hits


def report(field, samples, expect=None):
    hits = search(field, samples)
    if not hits:
        print("  %-8s 未找到一致解" % field)
        return
    print("  %-8s 命中 %d 个解:" % (field, len(hits)))
    for off, width, endian, scale in hits[:8]:
        mark = ""
        if expect and (off, width, endian, scale) == expect:
            mark = "   <== 已知正确解"
        print("      偏移 %3d  宽度 %d  %s  缩放 %g%s" % (off, width, endian, scale, mark))
    if len(hits) > 8:
        print("      ... 其余 %d 个" % (len(hits) - 8))


def main():
    base = os.path.join(os.path.dirname(__file__), "..", "docs", "analysis")

    if len(sys.argv) > 1:
        labels = json.load(open(sys.argv[1]))
        samples_src = []
        for it in labels:
            p = it["file"]
            if not os.path.isabs(p):
                p = os.path.join(base, p)
            samples_src.append((load_frame(p), it))
    else:
        # 内置自检：用 20261213 那批已知真值
        builtin = [
            ("yd_185540.txt", {"odo": 2865.4, "soc": 82, "trip": 0.0}),
            ("yd_190137.txt", {"odo": 2866.1, "soc": 81, "trip": 0.7}),
            ("yd_1213_113957.txt", {"odo": 2879.7, "soc": 62, "trip": 1.8}),
            ("yd_1213_120730_official.txt", {"odo": 2879.7, "soc": 62, "trip": 0.0}),
            ("yd_1213_120906_nosoc.txt", {"odo": 2879.7, "soc": None, "trip": 0.0}),
        ]
        samples_src = []
        for fn, meta in builtin:
            samples_src.append((load_frame(os.path.join(base, "frames", fn)), meta))

    keys = set()
    for _, meta in samples_src:
        keys.update(k for k in meta if k != "note")
    print("样本数 %d，字段 %s\n" % (len(samples_src), sorted(keys)))

    expect = {
        "odo": (69, 4, "LE", 0.1),
        "soc": (87, 1, "LE", 0.5),   # soc 实际是 >>1，等价于 *0.5
        "trip": (73, 4, "LE", 0.1),
    }

    for field in sorted(keys):
        samples = [(b, meta.get(field)) for b, meta in samples_src]
        report(field, samples, expect.get(field))


if __name__ == "__main__":
    main()
