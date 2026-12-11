#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""只回答一个问题：某一段时间里的操作，有没有被手机的系统蓝牙日志记下来。

由 check_capture.sh 调用，不单独使用。
用法：capture_check.py <日志目录> <起始 HH:MM> [结束 HH:MM]
"""
import collections
import datetime
import glob
import os
import re
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import argparse

import btsnoop
import parse_hci

EPOCH = btsnoop.EPOCH_OFFSET


def local(us):
    return datetime.datetime.fromtimestamp((us - EPOCH) / 1e6)


def clock(us):
    return local(us).strftime('%H:%M:%S')


def main():
    folder, since_s = sys.argv[1], sys.argv[2]
    until_s = sys.argv[3] if len(sys.argv) > 3 else '23:59'
    mask = lambda s: re.sub(r'(?:[0-9A-Fa-f]{2}:){4}([0-9A-Fa-f]{2}:[0-9A-Fa-f]{2})\b', r'…\1', s)

    files = []
    for f in glob.glob(os.path.join(folder, '*')):
        try:
            dl, pkts = btsnoop.read(f)
        except Exception:
            continue
        if pkts:
            files.append((pkts[0][0], pkts[-1][0], f, pkts))
    files.sort()
    if not files:
        print('结论：没有拿到任何蓝牙日志文件。')
        return 2

    day = local(files[-1][1]).date()
    since = datetime.datetime.combine(day, datetime.datetime.strptime(since_s, '%H:%M').time())
    until = datetime.datetime.combine(day, datetime.datetime.strptime(until_s, '%H:%M').time())
    if until <= since:
        until += datetime.timedelta(days=1)
    lo, hi = since.timestamp() * 1e6 + EPOCH, until.timestamp() * 1e6 + EPOCH

    print('手机里现有的蓝牙日志：')
    for a, b, f, _ in files[-4:]:
        print('  %s  %s ~ %s' % (os.path.basename(f), clock(a), clock(b)))

    covered = [(a, b, f, pkts) for a, b, f, pkts in files if b >= lo and a <= hi]
    if not covered:
        print()
        print('结论：没有记录。%s ~ %s 这段时间不在任何日志文件的范围内。' % (since_s, until_s))
        print('      多半是蓝牙进程重启过，日志停止了记录。')
        return 1

    kinds = collections.Counter()
    conns, ops = [], []
    opts = argparse.Namespace(adv=False, name='YD', handle=None, quiet=True)
    for a, b, f, pkts in covered:
        h = btsnoop.Hci(lambda kind, ts, **kw: kinds.update([kind]) if lo <= ts <= hi else None)
        for ts, flags, pkt in pkts:
            h.feed(ts, flags, pkt)
        d = parse_hci.Decoder(opts)
        d.run(f)
        mine = [c for c in d.done if c.start <= hi and (c.end or hi + 1) >= lo]
        conns += mine
        ops += [(ts, how, hdl, u, v, c) for c in mine for (ts, how, hdl, u, v) in c.ops
                if lo <= d.t0 + ts * 1e6 <= hi]

    # ATT 包数（按通道 4 统计，收发都算）
    att = 0
    for a, b, f, pkts in covered:
        for ts, flags, pkt in pkts:
            if lo <= ts <= hi and pkt[0] == 2 and (btsnoop.u16(pkt, 1) & 0x0FFF) != 0x0EDC:
                cid = btsnoop.u16(pkt, 7)
                if cid == 4:
                    att += 1

    print()
    print('%s ~ %s 这段时间：' % (since_s, until_s))
    print('  蓝牙数据包 %d 个，其中 GATT 读写 %d 个' % (kinds['l2cap'], att))
    by = collections.Counter(c.peer for c in conns)
    if by:
        print('  连接 %d 次：%s' % (len(conns), '，'.join('%s ×%d' % (mask(p), n) for p, n in by.most_common(4))))
    else:
        print('  没有连接记录')
    print('  厂商特征上的读写 %d 条' % len(ops))

    if conns and att > 0:
        print('结论：已记录。')
        return 0
    if conns:
        print('结论：连上了，但没有收发数据。')
        return 1
    print('结论：这段时间没有车的连接记录。')
    return 1


if __name__ == '__main__':
    sys.exit(main())
