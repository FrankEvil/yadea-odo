#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""列出 btsnoop 中指定时间窗内所有 ATT 写入（含句柄与原始字节）。

用法：
    python3 tools/hci_parse/extract_writes.py btsnoop.log
    python3 tools/hci_parse/extract_writes.py btsnoop.log --from 08:00 --to 08:50
    python3 tools/hci_parse/extract_writes.py btsnoop.log --min-len 4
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
    return local_time(us).strftime('%H:%M:%S.%f')[:-3]


def in_window(hm, start, end):
    """按本地 HH:MM 筛选，包含首尾整分钟，起始晚于结束表示跨午夜。"""
    if start and end and start > end:
        return hm >= start or hm <= end
    return (not start or hm >= start) and (not end or hm <= end)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('log')
    ap.add_argument('--from', dest='t_from', default=None, help='起始 HH:MM')
    ap.add_argument('--to', dest='t_to', default=None, help='结束 HH:MM（含该分钟，早于起始时跨午夜）')
    ap.add_argument('--min-len', type=int, default=2)
    a = ap.parse_args()

    rows = []

    def sink(kind, ts, **f):
        if kind != 'l2cap' or f.get('cid') != 4:
            return
        d = f.get('data') or b''
        if len(d) < 3:
            return
        op = d[0]
        if op not in (ATT_WRITE_REQ, ATT_WRITE_CMD):
            return
        if not in_window(ts_str(ts)[:5], a.t_from, a.t_to):
            return
        hdl = u16(d, 1)
        val = d[3:]
        if len(val) < a.min_len:
            return
        rows.append((ts, hdl, 'REQ' if op == ATT_WRITE_REQ else 'CMD', val))

    link, pkts = btsnoop.read(a.log)
    hci = btsnoop.Hci(sink)
    for ts, flags, raw in pkts:
        hci.feed(ts, flags, raw)

    if not rows:
        print('时间窗内没有任何 ATT 写入。')
        return

    print('共 %d 条 ATT 写：' % len(rows))
    for ts, hdl, kind, val in rows:
        print('%s  h=0x%04X %s len=%2d  %s' % (ts_str(ts), hdl, kind, len(val), hx(val)))


if __name__ == '__main__':
    main()
