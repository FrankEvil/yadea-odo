#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""btsnoop 日志读取 + HCI / L2CAP 层解码。ATT、GATT、SMP、广播数据的解读在 parse_hci.py。"""
import struct

EPOCH_OFFSET = 0x00DCDDB30F2F8000  # btsnoop 时间戳从 0000-01-01 起算，这里换算到 1970


def u16(b, o=0):
    return struct.unpack_from('<H', b, o)[0]


def mac(b):
    return ':'.join('%02X' % x for x in b[::-1])


def hx(b):
    return ' '.join('%02X' % x for x in b)


def read(path):
    """返回 (datalink, [(时间戳微秒, 标志位, 原始包)])"""
    data = open(path, 'rb').read()
    if data[:8] != b'btsnoop\0':
        raise SystemExit('不是 btsnoop 文件: %s（文件头 %r）' % (path, data[:8]))
    datalink = struct.unpack('>I', data[12:16])[0]
    pos, pkts = 16, []
    while pos + 24 <= len(data):
        _, ilen, flags, _, ts = struct.unpack('>IIIIq', data[pos:pos + 24])
        pos += 24
        pkts.append((ts, flags, data[pos:pos + ilen]))
        pos += ilen
    return datalink, pkts


CMD = {
    0x0C03: 'Reset', 0x1001: '读本地版本', 0x1003: '读本地支持的特征', 0x1009: '读本地地址',
    0x0C1A: '开启简单配对', 0x0C1F: '开启安全连接支持', 0x0C6D: '开启 LE 主机支持',
    0x2001: 'LE 事件掩码', 0x2005: 'LE 设置随机地址', 0x2008: 'LE 广播数据', 0x200B: 'LE 扫描响应数据',
    0x2009: 'LE 扫描参数', 0x200A: 'LE 广播开关', 0x200C: 'LE 扫描开关',
    0x200D: 'LE 发起连接', 0x200E: 'LE 取消连接', 0x2010: 'LE 清空白名单', 0x2011: 'LE 加白名单',
    0x2013: 'LE 连接参数更新', 0x2016: 'LE 读远端特征', 0x2017: 'LE 加密', 0x2018: 'LE 随机数',
    0x2019: 'LE 开始加密', 0x201A: 'LE 回复 LTK', 0x201B: 'LE 拒绝 LTK',
    0x2020: 'LE 回复远端连接参数请求', 0x2022: 'LE 设置数据长度', 0x2024: 'LE 写默认数据长度',
    0x2027: 'LE 加解析列表', 0x2029: 'LE 清空解析列表', 0x202D: 'LE 地址解析开关',
    0x2030: 'LE 读物理信道', 0x2031: 'LE 默认物理信道', 0x2032: 'LE 设置物理信道',
    0x2041: 'LE 扩展扫描参数', 0x2042: 'LE 扩展扫描开关', 0x2043: 'LE 扩展发起连接',
    0x204E: 'LE 隐私模式',
}

REASON = {
    0x00: '成功', 0x02: '连接标识未知（发起连接被取消或超时）', 0x05: '认证失败', 0x06: 'PIN 或密钥缺失',
    0x08: '连接超时', 0x13: '车机结束了连接', 0x14: '车机资源不足', 0x15: '车机关机', 0x16: '手机结束了连接',
    0x29: '连接建立失败', 0x3B: '连接参数不可接受', 0x3D: 'MIC 校验失败', 0x3E: '连接建立失败',
}


def cmd_text(op, p):
    try:
        if op == 0x200D and len(p) >= 21:
            return '目标 %s 间隔 %.2f-%.2f ms 监督超时 %d ms' % (
                mac(p[6:12]), u16(p, 13) * 1.25, u16(p, 15) * 1.25, u16(p, 19) * 10)
        if op == 0x2043 and len(p) >= 9:
            return '目标 %s' % mac(p[3:9])
        if op == 0x2019 and len(p) >= 28:
            return 'handle=0x%04X LTK=<16 字节，已省略>' % u16(p, 0)
        if op == 0x201A and len(p) >= 18:
            return 'handle=0x%04X LTK=<16 字节，已省略>' % u16(p, 0)
        if op == 0x201B:
            return 'handle=0x%04X 拒绝' % u16(p, 0)
        if op == 0x2022 and len(p) >= 6:
            return 'handle=0x%04X 发送 %d 字节 / %d us' % (u16(p, 0), u16(p, 2), u16(p, 4))
        if op == 0x2013 and len(p) >= 10:
            return 'handle=0x%04X 间隔 %.2f-%.2f ms 超时 %d ms' % (
                u16(p, 0), u16(p, 2) * 1.25, u16(p, 4) * 1.25, u16(p, 8) * 10)
        if op == 0x200C:
            return '扫描 %s' % ('开' if p[0] else '关')
    except Exception:
        pass
    return hx(p) if 0 < len(p) <= 24 else ''


class Hci:
    """feed() 喂原始包，解出来的东西通过 sink(kind, ts, **字段) 回调给上层。"""

    def __init__(self, sink):
        self.sink = sink
        self.frag = {}  # (handle, cid) -> [还需多少字节, bytearray]
        self.diag = 0   # 高通固件调试日志包的个数（句柄 0x0EDC，不是真实的蓝牙数据）

    def feed(self, ts, flags, pkt):
        if not pkt:
            return
        if pkt[0] == 1:
            self.cmd(ts, pkt)
        elif pkt[0] == 2:
            self.acl(ts, flags, pkt)
        elif pkt[0] == 4:
            self.evt(ts, pkt)

    def cmd(self, ts, pkt):
        op = u16(pkt, 1)
        p = pkt[4:4 + pkt[3]]
        self.sink('cmd', ts, op=op, name=CMD.get(op, 'OGF 0x%02X OCF 0x%03X' % (op >> 10, op & 0x3FF)),
                  text=cmd_text(op, p))

    def evt(self, ts, pkt):
        code, d = pkt[1], pkt[3:3 + pkt[2]]
        if code == 0x05 and len(d) >= 4:          # 断开完成
            self.sink('disc', ts, handle=u16(d, 1), reason=d[3], text=REASON.get(d[3], '原因 0x%02X' % d[3]))
        elif code == 0x06 and len(d) >= 4:        # 加密状态变化
            self.sink('note', ts, text='链路加密=%d handle=0x%04X' % (d[3], u16(d, 1)))
        elif code == 0x03:                        # 命令完成
            op, q = u16(d, 1), d[4:]
            if op == 0x2022 and len(q) >= 7:
                self.sink('note', ts, text='MTU 协商完成 handle=0x%04X 最大 %d 字节 / %d us' % (u16(q, 1), u16(q, 3), u16(q, 5)))
            elif op == 0x2030 and len(q) >= 5:
                self.sink('note', ts, text='物理信道 发=%d 收=%d handle=0x%04X' % (q[3], q[4], u16(q, 1)))
            elif op == 0x200E:
                self.sink('note', ts, text='已取消发起连接')
        elif code == 0x3E:                        # LE 元事件
            self.le(ts, d[0], d[1:])

    def le(self, ts, sub, d):
        # LE 增强连接完成：规范里是 0x09，小米 14（高通芯片）的日志里实际用 0x0A。
        # 用字段取值把它和同样可能是 0x0A 的「定向广播报告」区分开：状态码小、角色和地址类型只有 0~4。
        if sub in (0x09, 0x0A) and len(d) >= 30:
            if u16(d, 1) == 0 and d[0] != 0:      # 发起连接没成功（被取消或超时），控制器报一个句柄为 0 的事件
                self.sink('note', ts, text='发起连接没有成功：status=0x%02X' % d[0])
            elif d[0] < 0x20 and d[3] <= 4 and d[4] <= 3:
                self.sink('conn', ts, status=d[0], handle=u16(d, 1), role=d[3], peer=mac(d[5:11]),
                          interval=u16(d, 23) * 1.25, timeout=u16(d, 27) * 10)
        elif sub == 0x01 and len(d) >= 17:        # LE 连接完成（旧版事件）
            self.sink('conn', ts, status=d[0], handle=u16(d, 1), role=d[3], peer=mac(d[5:11]),
                      interval=u16(d, 11) * 1.25, timeout=u16(d, 15) * 10)
        elif sub == 0x02:                         # LE 广播报告
            n, off = d[0], 1
            for _ in range(n):
                if off + 10 > len(d):
                    break
                ln = d[off + 8]
                data = d[off + 9:off + 9 + ln]
                rssi = struct.unpack_from('<b', d, off + 9 + ln)[0] if off + 9 + ln < len(d) else 0
                self.sink('adv', ts, addr=mac(d[off + 2:off + 8]), atype=d[off + 1], rssi=rssi, data=data)
                off += 10 + ln
        elif sub == 0x0D:                         # LE 扩展广播报告
            n, off = d[0], 1
            for _ in range(n):
                if off + 24 > len(d):
                    break
                ln = d[off + 23] & 0x3F
                data = d[off + 24:off + 24 + ln]
                self.sink('adv', ts, addr=mac(d[off + 3:off + 9]), atype=d[off + 2], rssi=struct.unpack_from('<b', d, off + 13)[0], data=data)
                off += 24 + ln
        elif sub == 0x04 and len(d) >= 12:        # 车机请求 LTK
            self.sink('ltk', ts, handle=u16(d, 0))
        elif sub == 0x06 and len(d) >= 11:        # 数据长度变化
            self.sink('note', ts, text='数据长度变化 handle=0x%04X 发 %d 字节 / %d us，收 %d 字节' % (u16(d, 0), u16(d, 2), u16(d, 4), u16(d, 6)))
        elif sub == 0x05:
            self.sink('note', ts, text='车机请求调整连接参数')
        elif sub == 0x0B:
            self.sink('note', ts, text='物理信道更新完成')

    def acl(self, ts, flags, pkt):
        hf, dlen = u16(pkt, 1), u16(pkt, 3)        # 第 0 字节是 H4 类型，ACL 头从第 1 字节起
        handle, pb = hf & 0x0FFF, (hf >> 12) & 0x3
        if handle == 0x0EDC:                       # 高通芯片的固件调试日志，不是蓝牙数据
            self.diag += 1
            return
        body = pkt[5:5 + dlen]
        if pb in (0, 2):                          # 起始分片：带 L2CAP 头
            if len(body) < 4:
                return
            cid, total = u16(body, 2), u16(body, 0)
            self.frag[(handle, cid)] = [total, bytearray()]
            body = body[4:]
        elif pb == 1:                             # 后续分片
            cid = 0
            for key, st in self.frag.items():
                if key[0] == handle:
                    cid = key[1]
                    break
            if not cid:
                return
        else:
            return
        st = self.frag[(handle, cid)]
        st[1] += body
        if len(st[1]) >= st[0]:
            self.sink('l2cap', ts, handle=handle, cid=cid, data=bytes(st[1][:st[0]]), tx=(flags & 1) == 0)
            del self.frag[(handle, cid)]
