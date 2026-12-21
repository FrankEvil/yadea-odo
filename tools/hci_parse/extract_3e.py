#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""从 btsnoop 日志提取 YD 3E 帧。0x30 只表示声明的载荷长度，帧用途待确认。

用法：
    python3 tools/hci_parse/extract_3e.py btsnoop_hci_xxx.log        # 默认排除声明长度 0x1E
    python3 tools/hci_parse/extract_3e.py btsnoop_hci_xxx.log --cfg  # 只看声明长度 0x30
    python3 tools/hci_parse/extract_3e.py btsnoop_hci_xxx.log --diff # 比较相邻的 0x30 长度帧
"""
import argparse
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import btsnoop
from btsnoop import hx, u16
from hci_time import local_time

ATT_WRITE_REQ = 0x12
ATT_WRITE_CMD = 0x52


def ts_str(us):
    return local_time(us).strftime('%m-%d %H:%M:%S.%f')[:-3]


def find_3e(buf):
    """在字节流里找 59 44 3E <len>，按声明长度切帧。"""
    out = []
    i = buf.find(b'\x59\x44\x3e')
    while i >= 0:
        if i + 4 > len(buf):
            break
        declared = buf[i + 3]
        # 帧结构：59 44 3E | len | len 字节 payload | 1 字节校验和 | 4B 4A 帧尾
        total = 4 + declared + 3
        out.append((i, bytes(buf[i:i + total])))
        i = buf.find(b'\x59\x44\x3e', i + 4)
    return out


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('log')
    ap.add_argument('--cfg', action='store_true', help='仅按声明载荷长度 0x30（48 字节）筛选，用途待确认')
    ap.add_argument('--diff', action='store_true', help='比较声明载荷长度为 0x30 的相邻帧')
    ap.add_argument('--all', action='store_true', help='同时显示声明载荷长度为 0x1E 的帧')
    a = ap.parse_args()

    frames = []

    def sink(kind, ts, **f):
        if kind != 'l2cap' or f.get('cid') != 4:
            return
        data = f.get('data') or b''
        if not data:
            return
        op = data[0]
        if op not in (ATT_WRITE_REQ, ATT_WRITE_CMD):
            return
        d = data[1:]
        if len(d) < 2:
            return
        hdl = u16(d, 0)
        val = d[2:]
        for _, fr in find_3e(val):
            frames.append((ts, hdl, fr, bool(f.get('tx'))))

    datalink, pkts = btsnoop.read(a.log)
    hci = btsnoop.Hci(sink)
    for ts, flags, raw in pkts:
        hci.feed(ts, flags, raw)

    if not frames:
        print('没找到 3E 帧。确认抓包时确实连上了车。')
        return

    cfg = [x for x in frames if x[2][3] == 0x30]
    print('3E 帧总数 %d，其中声明载荷长度为 0x30 的有 %d 帧（用途待确认）' % (len(frames), len(cfg)))
    print()

    if a.diff:
        sel = cfg
    elif a.cfg:
        sel = cfg
    elif a.all:
        sel = frames
    else:
        sel = [x for x in frames if x[2][3] != 0x1E]

    for ts, hdl, fr, tx in sel:
        print('%s  h=0x%04X  %s  len=%d  %s' % (ts_str(ts), hdl, '手机→车' if tx else '车→手机', len(fr), hx(fr)))

    if a.diff and len(cfg) >= 2:
        print()
        print('==== 相邻帧差异（声明载荷长度 0x30） ====')
        for i in range(len(cfg) - 1):
            t1, _, f1, _ = cfg[i]
            t2, _, f2, _ = cfg[i + 1]
            n = min(len(f1), len(f2))
            d = [(k, f1[k], f2[k]) for k in range(n) if f1[k] != f2[k]]
            if not d:
                print('%s -> %s  完全相同' % (ts_str(t1), ts_str(t2)))
                continue
            print('%s -> %s  差异 %d 字节:' % (ts_str(t1), ts_str(t2), len(d)))
            for k, x, y in d:
                print('    pos %3d (0x%02X): %02X -> %02X   xor=0b%s' % (k, k, x, y, bin(x ^ y)[2:].zfill(8)))


if __name__ == '__main__':
    main()
