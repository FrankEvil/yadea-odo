#!/usr/bin/env python3
"""离线复核 A209 设置变化。只输出原始状态码、时间与写入计数，不导出地址或报文。"""
import argparse
import collections
import hashlib
import struct
import sys
import zipfile
from pathlib import Path

import btsnoop
from hci_time import local_time

# 对照官方 TtpInfo 位域表。相关字段分开列出，保留未知枚举。
FIELDS = {
    "自动大灯": (52, 0, 2), "实际大灯": (64, 0, 2),
    "助力推行": (110, 6, 2), "陡坡缓降": (171, 2, 2), "坡道驻停": (171, 4, 2),
    "pushModeStatus": (37, 4, 2), "pushModeAfterStatus": (26, 2, 2),
    "关机设防": (29, 0, 2), "密码解锁": (49, 2, 2), "后装报警音": (26, 0, 2),
    "长续航状态": (136, 6, 2), "TCS 工作模式": (170, 0, 3), "自定义 TCS": (138, 4, 2),
    # 当前回收读数与自定义驾驶配置分别上报，不能用一组替代另一组。
    "当前回收状态": (38, 0, 2), "当前回收强度": (38, 2, 3),
    "自定义回收状态": (137, 6, 2), "自定义回收强度": (137, 3, 3), "转把灵敏度": (137, 0, 3),
    "报警音量": (51, 3, 3), "声浪音量": (146, 3, 5),
    "报警灵敏度": (28, 2, 3), "报警主题": (50, 0, 2), "模拟声浪": (109, 0, 2),
    "报警模式": (51, 0, 3), "密码解锁设置结果": (49, 4, 2),
    "自动下电": (31, 0, 2), "离车落锁": (36, 2, 2),
    "自动下电时间": (31, 2, 6), "离车落锁时间": (36, 4, 3),
    "校时结果": (171, 6, 2), "校时状态码": (172, 0, 2),
}
# 车况约每 0.6 秒一帧。长间隔、掉线、坏帧或缺值两端不做关联。
WINDOW_US = 3_000_000
STATUS = b'YD\x2a\xaa'
# 仓库样本的协议 2.26 和软件 1.9。仅核对数据格式，不能据此推断车辆身份。
SAMPLE_VERSION = bytes.fromhex('1A 02 09 01')
WRITE_HANDLE, NOTIFY_HANDLE = 0x37, 0x39


def stamp(t):
    return local_time(t).isoformat(' ', timespec='milliseconds')


def value(frame, spec):
    pos, shift, width = spec
    mask = (1 << width) - 1
    code = frame[pos] >> shift & mask
    return None if code == mask else code


def valid(frame):
    return (len(frame) >= 7 and frame[:2] == b'YD' and len(frame) == frame[3] + 7
            and frame[-2:] == b'KJ' and sum(frame[2:-3]) % 256 == frame[-3])


def candidate_id(payload):
    """只比较完整帧的同一性，不留存写入内容。排除已知查询、快捷操作。"""
    if not valid(payload) or payload[2] != 0x3e:
        return None
    if len(payload) == 37 and payload[8] == 0xc8 and payload[12:-3] == b'\xff' * 22:
        if payload[9:11] == b'\xff\xff' and payload[11] in (0, 1, 2, 3, 4, 7, 13):
            return None
        if payload[9:12] == b'\xff\xfd\xff':
            return None
    return len(payload), hashlib.sha256(payload).digest()


class Session:
    def __init__(self, *, status_only=False):
        self.status_only = status_only
        self.samples = []
        self.writes = []
        self.bad = 0
        self.epoch = 0
        self.pending = bytearray()
        self.last = None

    def gap(self):
        self.pending.clear()
        self.epoch += 1

    def feed(self, ts, tx, data):
        if len(data) < 4:
            return
        op, handle, payload = data[0], btsnoop.u16(data, 1), data[3:]
        if not self.status_only and tx and op in (0x12, 0x52) and handle == WRITE_HANDLE:
            self.writes.append((ts, candidate_id(payload)))
        if tx or op not in (0x1b, 0x1d) or handle != NOTIFY_HANDLE:
            return
        if self.last is not None and not 0 <= ts - self.last <= WINDOW_US:
            self.gap()
        self.last = ts
        self.pending.extend(payload)
        while self.pending:
            start = self.pending.find(STATUS)
            if start < 0:
                # 保留拆在通知边界上的帧头。
                for n in (3, 2, 1, 0):
                    if self.pending.endswith(STATUS[:n]):
                        del self.pending[:len(self.pending)-n]
                        break
                return
            del self.pending[:start]
            if len(self.pending) < 177:
                return
            frame = self.pending[:177]
            if not valid(frame):
                self.bad += 1
                self.epoch += 1
                del self.pending[0]
                continue
            del self.pending[:177]
            if frame[4:8] != SAMPLE_VERSION:
                self.epoch += 1
                continue
            self.samples.append((ts, self.epoch, {k: value(frame, v) for k, v in FIELDS.items()}))

    def changes(self, name):
        # 变化两边各需两个连续有效观测，且时间严格递增，排除单帧抖动。
        for i in range(2, len(self.samples)-1):
            a, b, c, d = self.samples[i-2:i+2]
            old, new = b[2][name], c[2][name]
            if old is None or new is None or old == new or a[1] != d[1]:
                continue
            if a[2][name] != old or d[2][name] != new:
                continue
            if not all(0 < y[0]-x[0] <= WINDOW_US for x,y in ((a,b),(b,c),(c,d))):
                continue
            writes = [(t, v) for t, v in self.writes if b[0] <= t <= c[0]]
            isolated = all(a[2][k] == b[2][k] == c[2][k] == d[2][k] for k in FIELDS if k != name)
            unique = (len(writes) == 1 and writes[0][1] is not None
                      and b[0] < writes[0][0] < c[0] and isolated)
            yield c[0], old, new, writes, unique

    def report(self):
        traffic = '仅核对车况' if self.status_only else f'车控通道写入 {len(self.writes)}'
        yield (f'{stamp(self.samples[0][0])} 至 {stamp(self.samples[-1][0])}  '
               f'有效车况 {len(self.samples)}，坏帧 {self.bad}，{traffic}')
        ids = {}
        for name in FIELDS:
            counts = collections.Counter(row[2][name] for row in self.samples)
            stats = '，'.join(f'{"未上报" if k is None else k} × {n}' for k, n in counts.items())
            yield f'  {name}  {stats}'
            events = list(self.changes(name))
            for t, old, new, writes, unique in events:
                if self.status_only:
                    yield f'    {stamp(t)}  {old} → {new}'
                    continue
                if unique:
                    when, frame = writes[0]
                    number = ids.setdefault(frame, len(ids)+1)
                    note = f'时间相邻的写入 #{number}（{stamp(when)}，{frame[0]} 字节），需人工核对'
                else:
                    note = f'期间 {len(writes)} 次写入，无法单独归因'
                yield f'    {stamp(t)}  {old} → {new}  {note}'
            if self.repeated_cycle(name, events):
                yield '    观察到两轮往返，两个方向各自的报文一致。请对照官方操作记录复核。'

    def repeated_cycle(self, name, events):
        # 只报告完整往返。方向和实际开关含义必须由操作记录标定。
        if len(events) != 4 or not all(row[-1] for row in events):
            return False
        a, b, c, d = events
        if a[1:3] != c[1:3] or b[1:3] != d[1:3] or a[1:3] != (b[2], b[1]):
            return False
        signatures = [row[3][0][1] for row in events]
        if signatures[0] == signatures[1] or signatures[:2] != signatures[2:]:
            return False
        readings = [(epoch, values[name]) for t, epoch, values in self.samples if a[0] <= t <= d[0]]
        return (len({epoch for epoch, _ in readings}) == 1
                and all(v in (a[1], a[2]) for _, v in readings)
                and sum(x != y for x, y in zip(readings, readings[1:])) == 3)


def analyze(stream, *, allow_partial_tail=False, status_only=False):
    header = stream.read(16)
    if header != b'btsnoop\0' + struct.pack('>II', 1, 1002):
        raise ValueError('需要 Android H4 btsnoop 日志')
    active, finished = {}, []

    def accept(kind, ts, **f):
        if kind == 'l2cap' and f['cid'] == 4:
            h = f['handle']
            if h not in active:
                active[h] = Session(status_only=status_only)
            active[h].feed(ts, f['tx'], f['data'])

    # 收发两方向可以交错分片，不能共用重组缓冲。
    decoders = [btsnoop.Hci(accept), btsnoop.Hci(accept)]
    last_drops = 0

    def close(h):
        session = active.pop(h, None)
        if session and session.samples:
            finished.append(session)
        for decoder in decoders:
            decoder.frag.pop((h, 4), None)

    while True:
        record = stream.read(24)
        if not record:
            break
        if len(record) != 24:
            if allow_partial_tail and not stream.read(1):
                print('末条记录头不完整，仅统计此前完整记录。', file=sys.stderr)
                break
            raise ValueError('记录头不完整')
        original, size, flags, drops, ts = struct.unpack('>IIIIq', record)
        if size > 65540 or size > original:
            raise ValueError('记录长度异常')
        data = stream.read(size)
        if len(data) != size:
            if allow_partial_tail and not stream.read(1):
                print(f'{stamp(ts)} 末条记录被截断，仅统计此前完整记录。', file=sys.stderr)
                break
            raise ValueError('记录被截断')
        if ts >= btsnoop.EPOCH_OFFSET:
            ts -= btsnoop.EPOCH_OFFSET
        if drops != last_drops:
            for h in list(active):
                close(h)
            for decoder in decoders:
                decoder.frag.clear()
            last_drops = drops
        if len(data) < 5:
            continue
        if data[0] == 4:
            if data[1] == 5 and len(data) >= 7:
                close(btsnoop.u16(data, 4))
            elif (data[1] == 0x3e and len(data) >= 21 and data[3] in (1, 9, 10)
                  and data[4] == 0 and data[7] <= 1 and data[8] <= 3):
                close(btsnoop.u16(data, 5))
            continue
        if data[0] != 2 or (status_only and not (flags & 1)):
            continue
        hf = btsnoop.u16(data, 1)
        h, pb = hf & 0xfff, (hf >> 12) & 3
        decoder = decoders[flags & 1]
        if pb != 1:
            if decoder.frag.pop((h, 4), None) and h in active:
                active[h].gap()
            if len(data) < 9 or btsnoop.u16(data, 7) != 4:
                continue
        if size != original or btsnoop.u16(data, 3)+5 != size:
            close(h)
            continue
        decoder.acl(ts, flags, data)
    for h in list(active):
        close(h)
    return sorted(finished, key=lambda x: x.samples[0][0])


def read_sessions(path, *, allow_partial_tail=False, status_only=False):
    if zipfile.is_zipfile(path):
        with zipfile.ZipFile(path) as archive:
            seen = set()
            for info in archive.infolist():
                name = Path(info.filename).name
                if not name.startswith('btsnoop_hci') or (info.CRC, info.file_size) in seen:
                    continue
                seen.add((info.CRC, info.file_size))
                with archive.open(info) as stream:
                    if stream.peek(8)[:8] == b'btsnoop\0':
                        yield from analyze(stream, allow_partial_tail=allow_partial_tail, status_only=status_only)
    else:
        with open(path, 'rb') as stream:
            yield from analyze(stream, allow_partial_tail=allow_partial_tail, status_only=status_only)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('log', help='本地 btsnoop 文件或 Android 错误报告 zip')
    parser.add_argument('--status-only', action='store_true', help='只解析车机通知，跳过手机发出的数据')
    parser.add_argument('--allow-partial-tail', action='store_true',
                        help='系统报告在写入期间截取时，允许忽略最后一条不完整的记录并提示')
    args = parser.parse_args()
    found = False
    try:
        for session in read_sessions(args.log, allow_partial_tail=args.allow_partial_tail,
                                     status_only=args.status_only):
            found = True
            print('\n'.join(session.report()))
    except (OSError, ValueError, zipfile.BadZipFile, EOFError) as error:
        parser.error(str(error))
    if not found:
        print('没有 A209 已知通知通道的有效车况，无法判断设置是否发生变化。')
        return 1
    print('仅统计车机上报，不能据此确认控制执行结果。' if args.status_only
          else '仅供对照官方操作时间。写入与状态相邻不能证明因果关系。')
    return 0


if __name__ == '__main__':
    raise SystemExit(main())
