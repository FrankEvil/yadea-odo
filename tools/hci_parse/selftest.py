#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""自测：脚本构造一份「扫描 → 连接 → 发现服务 → 配对 → 写指令 → 通知回包（含拆包）→ 断开」的 btsnoop 日志，
跑一遍解析器并检查解码结果。日志里的编号和格式取自小米 14 真实日志的样子。不依赖手机。

用法：python3 tools/hci_parse/selftest.py [导出的测试日志路径]
"""
import argparse
import os
import struct
import sys
import tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import btsnoop
import parse_hci


def u16(v):
    return struct.pack('<H', v)


def rec(us, recv, pkt):
    return struct.pack('>IIIIq', len(pkt), len(pkt), 1 if recv else 0, 0, us + btsnoop.EPOCH_OFFSET) + pkt


def cmd(ogf, ocf, params=b''):
    return bytes([1]) + struct.pack('<HB', (ogf << 10) | ocf, len(params)) + params


def evt(code, params=b''):
    return bytes([4, code]) + bytes([len(params)]) + params


def acl(handle, pb, body):
    return bytes([2]) + u16(handle | (pb << 12)) + u16(len(body)) + body


def l2cap(handle, cid, payload):
    return acl(handle, 2, u16(len(payload)) + u16(cid) + payload)


def att(handle, pdu):
    return l2cap(handle, 4, pdu)


PEER = bytes([0x44, 0x33, 0x22, 0x11, 0x00, 0xC1])           # 小端写入的 C1:00:11:22:33:44
H = 0x0009
FRAME = bytes.fromhex('07 0C 8D 30 3A 4E 02 6C 00 7B 00 00 D7')


def build():
    """返回 btsnoop 文件内容。每个元素是 (微秒, 是否车机→手机, 原始包)"""
    adv = bytes([2, 1, 6, 3, 3, 0xE0, 0xFF, 10, 9]) + b'YD0011223' + bytes([4, 0xFF, 0x5A, 0x01, 0x02])
    legacy = u16(0x10) + u16(0x10) + bytes([0, 0]) + PEER + bytes([0]) + struct.pack('<6H', 0x18, 0x28, 0, 0xC8, 0, 0)
    ext = bytes([0, 0, 0]) + PEER + bytes([1]) + struct.pack('<8H', 0x60, 0x30, 0x18, 0x28, 0, 0xC8, 0, 0)
    chars = (bytes([0x09, 7]) + u16(2) + bytes([0x0C]) + u16(3) + u16(0xFFE1)
             + u16(7) + bytes([0x02]) + u16(8) + u16(0x2A00))
    noti = bytes([0x1B]) + u16(3) + FRAME                                     # 一条通知 = 操作码 + 句柄 + 值
    conn_ok = bytes([0x0A, 0]) + u16(H) + bytes([0, 0]) + PEER + bytes(12) + struct.pack('<HHH', 0x18, 0, 0xC8) + bytes([0])
    conn_fail = bytes([0x0A, 0x02]) + bytes(29)                               # 发起连接被取消：状态 0x02，句柄 0
    ext_adv = (bytes([0x0D, 1]) + struct.pack('<H', 0x0013) + bytes([0]) + PEER + bytes([1, 0, 0xFF, 0x7F, 0xD8])
               + struct.pack('<H', 0) + bytes([0]) + bytes(6) + bytes([len(adv)]) + adv)   # 物理信道 1M、次信道无、广播集 0xFF、发射功率未知、RSSI -40
    diag = bytes([2]) + u16(0x0EDC) + u16(6) + bytes(6)                       # 高通固件调试日志，应被跳过
    pkts = [
        (0, 0, diag),
        (10000, 0, cmd(0x08, 0x0C, bytes([1, 0]))),
        (20000, 1, evt(0x03, bytes([1, 0x0C, 0x20, 0x00]))),
        (50000, 1, evt(0x3E, bytes([0x0A, 0x02]) + bytes(29))),               # 与 conn_fail 相同
        (100000, 1, evt(0x3E, bytes([0x02, 1, 0x00, 0x00]) + PEER + bytes([len(adv)]) + adv + bytes([0xD8]))),
        (150000, 1, evt(0x3E, ext_adv)),
        (900000, 0, cmd(0x08, 0x0D, legacy)),
        (1000000, 0, cmd(0x08, 0x43, ext)),
        (1200000, 1, evt(0x3E, conn_ok)),
        (1300000, 0, att(H, bytes([0x02]) + u16(527))),
        (1320000, 1, att(H, bytes([0x03]) + u16(247))),
        (1400000, 0, att(H, bytes([0x10]) + struct.pack('<HHH', 1, 0xFFFF, 0x2800))),
        (1410000, 1, att(H, bytes([0x11, 6]) + struct.pack('<HHH', 1, 5, 0xFFE0) + struct.pack('<HHH', 6, 9, 0x180A))),
        (1500000, 0, att(H, bytes([0x08]) + struct.pack('<HHH', 1, 9, 0x2803))),
        (1510000, 1, att(H, chars)),
        (1600000, 0, att(H, bytes([0x04]) + struct.pack('<HH', 1, 9))),
        (1610000, 1, att(H, bytes([0x05, 1]) + struct.pack('<HH', 4, 0x2902))),
        (1650000, 0, l2cap(H, 6, bytes([0x01, 3, 0, 0]) + bytes(13))),
        (1660000, 1, l2cap(H, 6, bytes([0x02, 3, 0, 0]) + bytes(13))),
        (1670000, 1, evt(0x06, bytes([0]) + u16(H) + bytes([1]))),
        (1700000, 0, att(H, bytes([0x12]) + u16(4) + bytes([1, 0]))),
        (1710000, 1, att(H, bytes([0x13]))),
        (1800000, 0, att(H, bytes([0x12]) + u16(3) + bytes([0x07, 0x01, 0x0D]))),
        (1810000, 1, att(H, bytes([0x13]))),
        (1900000, 1, acl(H, 2, u16(len(noti)) + u16(4) + noti[:10])),         # 长包第一段：L2CAP 头写总长
        (1900500, 1, acl(H, 1, noti[10:])),                                   # 长包后续分片：没有头
        (2000000, 0, att(H, bytes([0x52]) + u16(3) + bytes([0x07, 0x01, 0x03]))),
        (2100000, 1, att(H, bytes([0x1B]) + u16(3) + bytes([0x07, 0x01, 0x83, 0x00]))),
        (2200000, 0, att(H, bytes([0x12]) + u16(8) + bytes([1]))),
        (2210000, 1, att(H, bytes([0x01, 0x12]) + u16(8) + bytes([3]))),
        (3000000, 1, evt(0x05, bytes([0]) + u16(H) + bytes([0x13]))),
    ]
    header = b'btsnoop\0' + struct.pack('>II', 1, 1002)                    # 版本 1，数据链路类型 1002 = H4
    return header + b''.join(rec(us, recv, pkt) for us, recv, pkt in pkts)


MUST = [
    '已跳过高通固件调试日志 1 个',
    '广播 C1:00:11:22:33:44 RSSI=-40 标志=0x06; 服务=FFE0; 名字=YD0011223; 厂商数据=5A 01 02',
    '发起连接没有成功：status=0x02',
    '命令 LE 发起连接 目标 C1:00:11:22:33:44 间隔 30.00-50.00 ms 监督超时 2000 ms',
    '命令 LE 扩展发起连接 目标 C1:00:11:22:33:44',
    '连接建立 handle=0x0009 对端=C1:00:11:22:33:44 间隔=30.00 ms 监督超时=2000 ms',
    '手机→车机 交换 MTU 请求 MTU=527',
    '车机→手机 交换 MTU 响应 MTU=247，本次连接 MTU=247',
    '服务 0x0001-0x0005 FFE0',
    '服务 0x0006-0x0009 180A 设备信息',
    '特征 声明 0x0002 值句柄 0x0003 FFE1 属性=无应答写,写',
    '特征 声明 0x0007 值句柄 0x0008 2A00 设备名 属性=读',
    '描述符 0x0004 2902 通知开关(CCCD)',
    '配对方式=Just Works',
    '链路加密=1',
    '手机→车机 写请求 → 0x0004 (2902 通知开关(CCCD))  01 00',
    '车机→手机 写响应',
    '手机→车机 写请求 → 0x0003 (FFE1)  07 01 0D',
    '车机→手机 通知 ← 0x0003 (FFE1)  07 0C 8D 30 3A 4E 02 6C 00 7B 00 00 D7',
    '手机→车机 无应答写 → 0x0003 (FFE1)  07 01 03',
    'ATT 错误: 写请求 失败 handle=0x0008 (2A00 设备名) 原因=不允许写',
    '断开 handle=0x0009 原因=车机结束了连接',
    '特征 声明 0x0002 值 0x0003 FFE1 [无应答写,写]  ← 厂商特征',
    '厂商特征上的读写共 4 条',
]


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('out', nargs='?', help='把构造出来的测试日志存到这个路径')
    a = ap.parse_args()
    tmp = a.out or os.path.join(tempfile.gettempdir(), 'yadea_selftest_btsnoop.log')
    with open(tmp, 'wb') as f:
        f.write(build())
    opts = argparse.Namespace(adv=True, name='YD', handle=None, quiet=False)
    text = '\n'.join(parse_hci.Decoder(opts).run(tmp))
    print(text)
    print()
    miss = [m for m in MUST if m not in text]
    for m in miss:
        print('缺少:', m)
    print('自测 %s：%d 项检查，%d 项不通过。测试日志 %s' % ('失败' if miss else '通过', len(MUST), len(miss), tmp))
    sys.exit(1 if miss else 0)


if __name__ == '__main__':
    main()
