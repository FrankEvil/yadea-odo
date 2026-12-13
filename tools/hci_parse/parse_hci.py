#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""解析 Android 的蓝牙 HCI 抓包日志（btsnoop_hci.log），还原手机与车机之间的 GATT 通信。

用法：
    python3 tools/hci_parse/parse_hci.py btsnoop_hci.log            # 时间线 + 汇总
    python3 tools/hci_parse/parse_hci.py btsnoop_hci.log --adv      # 连广播包也打印
    python3 tools/hci_parse/parse_hci.py btsnoop_hci.log --quiet    # 只看汇总
    python3 tools/hci_parse/parse_hci.py btsnoop_hci.log --handle 0x0003
    python3 tools/hci_parse/parse_hci.py btsnoop_hci.log --name YD  # 广播名包含这个词才打印

日志怎么拿：
    1. 手机开发者选项 → 打开蓝牙 HCI 日志开关，关一次蓝牙再打开
    2. 用雅迪官方 App 连一次车：进车辆页读车况，再做一两次控制
    3. adb bugreport bugreport.zip，解压后搜 btsnoop_hci*.log

已在小米 14（高通芯片）的真实日志上验证过。只依赖 Python 3 标准库。
"""
import argparse
import os
import sys
import uuid

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import btsnoop
from btsnoop import hx, mac, u16

BASE_SUFFIX = '-0000-1000-8000-00805f9b34fb'
SIG = {0x1800: 'GAP', 0x1801: 'GATT', 0x180A: '设备信息', 0x180F: '电池', 0x1812: 'HID', 0x1811: '提醒通知',
       0xFE59: 'Nordic DFU', 0x2A00: '设备名', 0x2A01: '外观', 0x2A05: '服务变更', 0x2A19: '电量', 0x2A23: '系统 ID',
       0x2A24: '型号', 0x2A25: '序列号', 0x2A26: '固件版本', 0x2A27: '硬件版本', 0x2A28: '软件版本', 0x2A29: '厂商名',
       0x2A4A: 'HID 信息', 0x2A4B: 'HID 报告映射', 0x2A4C: 'HID 控制点', 0x2A4D: 'HID 报告', 0x2A4E: 'HID 协议模式',
       0x2B29: '客户端支持特征', 0x2B2A: '数据库哈希', 0x2902: '通知开关(CCCD)'}
# ATT 操作码（蓝牙核心规范 ATT 的编号，不是 GATT 过程的编号）
ATT = {0x01: '错误', 0x02: '交换 MTU 请求', 0x03: '交换 MTU 响应', 0x04: '查找信息请求', 0x05: '查找信息响应',
       0x08: '按类型读请求', 0x09: '按类型读响应', 0x0A: '读请求', 0x0B: '读响应', 0x0C: '读 blob 请求',
       0x0D: '读 blob 响应', 0x0E: '读多个请求', 0x0F: '读多个响应', 0x10: '按组类型读请求', 0x11: '按组类型读响应',
       0x12: '写请求', 0x13: '写响应', 0x14: '准备写请求', 0x15: '准备写响应', 0x16: '执行写请求', 0x17: '执行写响应',
       0x18: '按值查找请求', 0x19: '按值查找响应',
       0x1B: '通知', 0x1D: '指示', 0x1E: '指示确认', 0xD2: '签名写', 0x52: '无应答写'}
ATT_ERR = {0x01: '句柄无效', 0x02: '不允许读', 0x03: '不允许写', 0x05: '需要认证', 0x06: '不支持该请求',
           0x07: '偏移无效', 0x08: '需要授权', 0x0A: '属性不存在', 0x0B: '属性不是长属性', 0x0C: '密钥长度不足',
           0x0D: '值长度无效', 0x0F: '需要加密', 0x10: '不支持的组类型', 0x11: '资源不足', 0x13: '值不允许',
           0xFD: '通知开关配置不当', 0xFE: '上一操作还在进行', 0xFF: '超出范围'}
PROPS = [(0x01, '广播'), (0x02, '读'), (0x04, '无应答写'), (0x08, '写'), (0x10, '通知'), (0x20, '指示'), (0x40, '签名写')]
IOCAP = {0: '只显示', 1: '显示+是否', 2: '仅键盘', 3: '无输入输出'}
SMP = {0x01: '配对请求', 0x02: '配对响应', 0x03: '确认值', 0x04: '随机值', 0x05: '配对失败', 0x06: 'LTK',
       0x07: 'EDIV+随机数', 0x08: 'IRK', 0x09: '身份地址', 0x0B: '公钥', 0x0C: 'DHKey 检查'}
L2CAP_SIG = {0x12: '连接参数更新请求', 0x13: '连接参数更新响应', 0x14: 'LE 信用连接请求', 0x15: 'LE 信用连接响应'}


def uuid_id(b):
    """UUID 字节（小端）→ 规范化的短名字；16 位蓝牙基址 UUID 取 4 位十六进制"""
    if len(b) == 2:
        return '%04x' % int.from_bytes(b, 'little')
    if len(b) == 4:
        return '%08x' % int.from_bytes(b, 'little')
    s = str(uuid.UUID(bytes_le=bytes(b)))
    if s.endswith(BASE_SUFFIX):
        first = s.split('-')[0]
        return first[4:] if first.startswith('0000') else first
    return s


def uuid_label(b):
    u = uuid_id(b)
    return u.upper() + (' ' + SIG[int(u, 16)] if len(u) == 4 and int(u, 16) in SIG else '')


def is_vendor(u):
    """不是蓝牙标准属性（2A00-2AFF）也不是描述符的，当作厂商自定义特征"""
    try:
        v = int(u, 16)
        return not (len(u) == 4 and (0x2900 <= v <= 0x29FF or 0x2A00 <= v <= 0x2AFF or 0x2B00 <= v <= 0x2BFF))
    except ValueError:
        return True


def props_text(p):
    return ','.join(n for bit, n in PROPS if p & bit) or '无'


def ad_structs(data):
    out, i = [], 0
    while i + 1 < len(data):
        n = data[i]
        if n == 0:
            break
        out.append((data[i + 1], data[i + 2:i + 1 + n]))
        i += 1 + n
    return out


def ad_text(data):
    parts = []
    for t, v in ad_structs(data):
        if t in (0x08, 0x09):
            parts.append('名字=%s' % v.decode('utf-8', 'replace'))
        elif t == 0x01:
            parts.append('标志=0x%02X' % v[0])
        elif t in (0x02, 0x03):
            parts.append('服务=' + ','.join(uuid_label(v[k:k + 2]) for k in range(0, len(v) - 1, 2)))
        elif t in (0x04, 0x05):
            parts.append('服务=' + ','.join(uuid_label(v[k:k + 4]) for k in range(0, len(v) - 3, 4)))
        elif t in (0x06, 0x07):
            parts.append('服务=' + ','.join(uuid_label(v[k:k + 16]) for k in range(0, len(v) - 15, 16)))
        elif t == 0xFF:
            parts.append('厂商数据=%s' % hx(v))
        elif t in (0x16, 0x20, 0x21):
            parts.append('服务数据=%s' % hx(v))
    return '; '.join(parts)


def ad_name(data):
    i = 0
    while i + 1 < len(data):
        n = data[i]
        if n == 0:
            break
        t, v = data[i + 1], data[i + 2:i + 1 + n]
        i += 1 + n
        if t in (0x08, 0x09):
            return v.decode('utf-8', 'replace')
    return ''


class Conn:
    def __init__(self, ts, handle, peer):
        self.start, self.handle, self.peer, self.end, self.why = ts, handle, peer, None, ''
        self.mtu, self.mtu_req, self.mtu_rsp = 23, 23, 23
        self.svc, self.chars, self.descs, self.pending, self.long = {}, {}, {}, {}, {}
        self.ops, self.pairing = [], []

    def label(self, h):
        if h in self.chars:
            return '0x%04X (%s)' % (h, self.chars[h][0])
        if h in self.descs:
            return '0x%04X (%s)' % (h, self.descs[h])
        return '0x%04X' % h if h >= 0 else '未知句柄'

    def uuid_of(self, h):
        if h in self.chars:
            return self.chars[h][0].split(' ')[0]
        if h in self.descs:
            return self.descs[h].split(' ')[0]
        return ''


class Decoder:
    def __init__(self, opts):
        self.o = opts
        self.lines, self.live, self.done, self.t0 = [], {}, [], None
        self.npkt = self.adv_n = self.adv_hit = 0
        self.hci = btsnoop.Hci(self.sink)

    def line(self, ts, text):
        self.lines.append('%9.3fs  %s' % ((ts - self.t0) / 1e6, text))

    def sink(self, kind, ts, **f):
        if self.t0 is None:
            self.t0 = ts
        try:
            getattr(self, 'k_' + kind)(ts, **f)
        except Exception as e:                       # 单个包解错不影响后面的
            self.line(ts, '!! 解析 %s 出错: %r' % (kind, e))

    def sel(self, handle):
        return self.o.handle is None or handle == self.o.handle

    def k_cmd(self, ts, op, name, text):
        if not self.o.quiet and op in (0x200D, 0x2043, 0x200E, 0x2013, 0x2022, 0x2032):
            self.line(ts, '命令 %s %s' % (name, text))

    def k_note(self, ts, text):
        if not self.o.quiet:
            self.line(ts, text)

    def k_conn(self, ts, status, handle, role, peer, interval, timeout):
        if status != 0:                               # 状态非 0（如 0x08 超时、0x3E 建立失败）不算连上
            if self.sel(handle) and not self.o.quiet:
                self.line(ts, '== 连接没成功 handle=0x%04X 对端=%s status=0x%02X' % (handle, peer, status))
            return
        self.live[handle] = Conn(ts, handle, peer)
        self.done.append(self.live[handle])
        if self.sel(handle) and not self.o.quiet:
            self.line(ts, '== 连接建立 handle=0x%04X 对端=%s 间隔=%.2f ms 监督超时=%d ms' % (handle, peer, interval, timeout))

    def k_disc(self, ts, handle, reason, text):
        c = self.live.pop(handle, None)
        if c:
            c.end, c.why = ts, text
        if self.sel(handle) and not self.o.quiet:
            self.line(ts, '== 断开 handle=0x%04X 原因=%s' % (handle, text))

    def k_ltk(self, ts, handle):
        if self.sel(handle) and not self.o.quiet:
            self.line(ts, '车机请求 LTK（之前配对过，手机回 LTK 后链路加密）handle=0x%04X' % handle)

    def k_adv(self, ts, addr, atype, rssi, data):
        self.adv_n += 1
        name = ad_name(data)
        if not self.o.adv and self.o.name not in name:
            return
        self.adv_hit += 1
        if not self.o.quiet:
            self.line(ts, '广播 %s RSSI=%d %s' % (addr, rssi, ad_text(data)))

    def k_l2cap(self, ts, handle, cid, data, tx):
        if not self.sel(handle):
            return
        if cid == 4:
            self.att(ts, handle, data, tx)
        elif cid == 6 and not self.o.quiet:
            self.smp(ts, handle, data, tx)
        elif cid == 5 and not self.o.quiet and data and data[0] in L2CAP_SIG:
            self.line(ts, 'L2CAP %s' % L2CAP_SIG[data[0]])

    def conn(self, handle, ts):
        if handle not in self.live:                   # 日志从连接中间开始：补一个
            self.live[handle] = Conn(ts, handle, '?')
            self.done.append(self.live[handle])
        return self.live[handle]

    def smp(self, ts, handle, data, tx):
        code = data[0]
        c = self.conn(handle, ts)
        extra = ''
        if code in (0x01, 0x02) and len(data) >= 4:
            extra = ' IO能力=%s 带外数据=%d 认证要求=0x%02X' % (IOCAP.get(data[1], data[1]), data[2], data[3])
            c.pairing.append(data[1])
            if code == 0x02:
                extra += ' 配对方式=' + ('Just Works' if 3 in c.pairing else '需要确认/输入')
        self.line(ts, '[0x%04X] SMP %s %s%s' % (handle, '手机→车机' if tx else '车机→手机', SMP.get(code, '0x%02X' % code), extra))

    def vendor(self, c, ts, how, h, v):
        u = c.uuid_of(h).split(' ')[0]
        if is_vendor(u):                              # 句柄来历不明时也算进来，汇总里单独标出
            c.ops.append(((ts - self.t0) / 1e6, how, h, u or '未知', hx(v)))

    def att(self, ts, handle, data, tx):
        c = self.conn(handle, ts)
        q = self.o.quiet
        op, d = data[0], data[1:]
        who = '手机→车机' if tx else '车机→手机'
        P = c.pending

        def out(text):
            if not q:
                self.line(ts, '[0x%04X] %s' % (handle, text))

        def cut(v):
            return hx(v[:64]) + (' …' if len(v) > 64 else '')

        if op == 0x02:
            c.mtu_req = u16(d)
            out('%s 交换 MTU 请求 MTU=%d' % (who, c.mtu_req))
        elif op == 0x03:
            c.mtu_rsp = u16(d)
            c.mtu = min(c.mtu_req, c.mtu_rsp)
            out('%s 交换 MTU 响应 MTU=%d，本次连接 MTU=%d' % (who, c.mtu_rsp, c.mtu))
        elif op == 0x01 and len(d) >= 4:
            out('ATT 错误: %s 失败 handle=%s 原因=%s' % (ATT.get(d[0], '0x%02X' % d[0]), c.label(u16(d, 1)), ATT_ERR.get(d[3], '0x%02X' % d[3])))
        elif op == 0x10:
            out('手机→车机 按组类型读请求 0x%04X-0x%04X 类型 %s' % (u16(d), u16(d, 2), uuid_label(d[4:])))
        elif op == 0x11:
            n = d[0]
            for i in range(1, len(d) - n + 1, n):
                c.svc[u16(d, i)] = (u16(d, i + 2), uuid_label(d[i + 4:i + n]))
                out('车机→手机 按组类型读响应: 服务 0x%04X-0x%04X %s' % (u16(d, i), u16(d, i + 2), c.svc[u16(d, i)][1]))
        elif op == 0x08:
            P['type'], P['type_b'] = uuid_id(d[4:]), bytes(d[4:])
            out('手机→车机 按类型读请求 0x%04X-0x%04X 类型 %s' % (u16(d), u16(d, 2), uuid_label(d[4:])))
        elif op == 0x09:
            n, tb = d[0], P.get('type_b', b'')
            for i in range(1, len(d) - n + 1, n):
                h, v = u16(d, i), d[i + 2:i + n]
                if P.get('type') == '2803' and len(v) >= 5:
                    c.chars[u16(v, 1)] = (uuid_label(v[3:]), v[0], h)
                    out('车机→手机 按类型读响应: 特征 声明 0x%04X 值句柄 0x%04X %s 属性=%s' % (h, u16(v, 1), c.chars[u16(v, 1)][0], props_text(v[0])))
                else:
                    c.descs[h] = uuid_label(tb)
                    out('车机→手机 按类型读响应: 句柄 0x%04X %s = %s' % (h, uuid_label(tb), cut(v)))
        elif op == 0x04:
            out('手机→车机 查找信息请求 0x%04X-0x%04X' % (u16(d), u16(d, 2)))
        elif op == 0x05 and len(d) >= 2:               # 格式 1：句柄 2 字节 + UUID 2 字节；格式 2：句柄 2 字节 + UUID 16 字节
            step = 4 if d[0] == 1 else 18
            for i in range(1, len(d) - step + 1, step):
                c.descs[u16(d, i)] = uuid_label(d[i + 2:i + step])
                out('车机→手机 查找信息响应: 描述符 0x%04X %s' % (u16(d, i), c.descs[u16(d, i)]))
        elif op in (0x0A, 0x0C):
            P['read'] = u16(d)
            out('手机→车机 %s → %s' % (ATT[op], c.label(P['read'])))
        elif op in (0x0B, 0x0D):
            h = P.get('read', -1)
            self.vendor(c, ts, ATT[op], h, d)
            out('车机→手机 %s %s %d 字节 %s' % (ATT[op], c.label(h), len(d), cut(d)))
        elif op in (0x12, 0x52):
            h, v = u16(d), d[2:]
            self.vendor(c, ts, ATT[op], h, v)
            out('手机→车机 %s → %s  %s' % (ATT[op], c.label(h), cut(v)))
        elif op == 0x13:
            out('车机→手机 写响应')
        elif op == 0x14 and len(d) >= 4:
            h, off = u16(d), u16(d, 2)
            c.long[h] = c.long.get(h, b'')[:off] + d[4:]
        elif op == 0x16:
            if d and d[0] == 1:
                for h, v in c.long.items():
                    self.vendor(c, ts, '长写', h, v)
                    out('手机→车机 长写完成 → %s %d 字节 %s' % (c.label(h), len(v), cut(v)))
            c.long = {}
        elif op == 0x1B:
            h, v = u16(d), d[2:]
            self.vendor(c, ts, ATT[op], h, v)
            out('车机→手机 通知 ← %s  %s' % (c.label(h), cut(v)))
        elif op == 0x1D:
            h, v = u16(d), d[2:]
            self.vendor(c, ts, ATT[op], h, v)
            out('车机→手机 指示 ← %s  %s' % (c.label(h), cut(v)))
        elif op == 0x1E:
            out('手机→车机 指示确认')

    def summary(self):
        L = self.lines
        L.append('')
        L.append('=' * 20 + ' 汇总 ' + '=' * 20)
        span = (self.last - self.t0) / 1e6 if getattr(self, 'last', None) else 0
        L.append('包数 %d，时长 %.1f 秒，广播 %d 条（名字含「%s」的 %d 条）' % (self.npkt, span, self.adv_n, self.o.name, self.adv_hit))
        L.append('连接 %d 次：' % len(self.done))
        by = {}
        for c in self.done:
            k = (c.peer, c.why or '(未断开)')
            by[k] = by.get(k, 0) + 1
        for (peer, why), n in sorted(by.items(), key=lambda kv: -kv[1])[:12]:
            L.append('  对端 %s  %d 次  断开: %s' % (peer, n, why))
        seen = set()
        for c in self.done:
            if c.peer in seen or not (c.chars or c.svc or c.descs):
                continue
            seen.add(c.peer)
            L.append('GATT 表（对端 %s，MTU %d）：' % (c.peer, c.mtu))
            for sh in sorted(c.svc):
                L.append('  服务 0x%04X-0x%04X %s' % (sh, c.svc[sh][0], c.svc[sh][1]))
            for vh in sorted(c.chars):
                u, p, dh = c.chars[vh]
                tag = '  ← 厂商特征' if is_vendor(u.split(' ')[0]) else ''
                L.append('    特征 声明 0x%04X 值 0x%04X %s [%s]%s' % (dh, vh, u, props_text(p), tag))
            for h in sorted(c.descs):
                L.append('    句柄 0x%04X %s' % (h, c.descs[h]))
            if c.pairing:
                L.append('  SMP 配对 IO 能力: %s' % ', '.join(IOCAP.get(x, str(x)) for x in c.pairing))
        ops = [(ts, how, h, u, v, c) for c in self.done for (ts, how, h, u, v) in c.ops]
        L.append('厂商特征上的读写共 %d 条：' % len(ops))
        for ts, how, h, u, v, c in ops:
            L.append('  %8.3fs  [0x%04X %s]  %s  %s  %s' % (ts, c.handle, c.peer, how, u, v))
        return L

    def run(self, path):
        datalink, pkts = btsnoop.read(path)
        self.lines.append('读取 %s：%d 个包，数据链路类型 %d%s' % (
            path, len(pkts), datalink, '' if datalink in (1000, 1002) else '（不是 H4，解码可能不准）'))
        for ts, flags, pkt in pkts:
            self.npkt += 1
            self.last = ts
            self.hci.feed(ts, flags, pkt)
        if self.hci.diag:
            self.lines.insert(1, '（已跳过高通固件调试日志 %d 个，这类包的句柄固定为 0x0EDC，不是蓝牙数据）' % self.hci.diag)
        return self.summary()


def main():
    ap = argparse.ArgumentParser(description='解析蓝牙 HCI 抓包日志（btsnoop），还原 GATT 通信')
    ap.add_argument('file', help='btsnoop_hci*.log')
    ap.add_argument('--adv', action='store_true', help='打印所有广播包（默认只打印名字含 --name 的）')
    ap.add_argument('--name', default='YD', help='广播名包含这个词才打印，默认 YD')
    ap.add_argument('--handle', type=lambda x: int(x, 0), help='只看某个连接句柄，如 0x0009')
    ap.add_argument('--quiet', action='store_true', help='只输出汇总')
    ap.add_argument('--out', help='结果写到这个文本文件')
    o = ap.parse_args()
    lines = Decoder(o).run(o.file)
    text = '\n'.join(lines)
    print(text)
    if o.out:
        with open(o.out, 'w', encoding='utf-8') as f:
            f.write(text + '\n')


if __name__ == '__main__':
    main()
