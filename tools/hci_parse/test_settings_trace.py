"""只使用仓库车况样本和内存中合成的 HCI 记录，不访问蓝牙或手机。"""
import contextlib
import io
import struct
import unittest
from unittest.mock import patch
import zipfile
from pathlib import Path

import settings_trace as trace
from selftest import rec, att, acl, evt, u16

FRAMES = Path(__file__).resolve().parents[2] / 'docs/analysis/frames'
HEADER = b'btsnoop\0' + struct.pack('>II', 1, 1002)
SAMPLE = bytes.fromhex((FRAMES / 'yd_1213_120730_official.txt').read_text())
QUERY = bytes.fromhex((FRAMES / 'official_cmd_status_20261213.txt').read_text())
H = 9


def checked(data):
    return data[:-3] + bytes([sum(data[2:-3]) % 256]) + b'KJ'


def sample(code):
    frame = bytearray(SAMPLE)
    frame[52] = frame[52] & 0xfc | code
    return checked(bytes(frame))


def notify(t, frame, h=H):
    return rec(t, True, att(h, b'\x1b'+u16(0x39)+frame))


def write(t, data, h=H):
    return rec(t, False, att(h, b'\x12'+u16(0x37)+data))


# 仅为测试选择独立的虚拟载荷，不包含任何实际设置指令。
MOCK = checked(b'YD\x3e\x04test000')
FIRST = notify(0, SAMPLE) + notify(600000, SAMPLE)
LAST = notify(1200000, sample(0)) + notify(1800000, sample(0))


def sessions(body):
    return trace.analyze(io.BytesIO(HEADER + body))


def changed(session):
    return list(session.changes('自动大灯'))


class SettingsTest(unittest.TestCase):
    def test_receive_only(self):
        body = FIRST + write(900000, MOCK) + LAST
        with patch.object(trace, 'candidate_id', side_effect=AssertionError('不应解析发送内容')):
            s, = trace.analyze(io.BytesIO(HEADER + body), status_only=True)
        self.assertEqual(s.writes, [])
        self.assertEqual(len(s.samples), 4)
        report = '\n'.join(s.report())
        self.assertIn('仅核对车况', report)
        self.assertIn('1 → 0', report)
        self.assertNotIn('写入', report)

    def test_live_energy_is_independent_of_custom_settings(self):
        for value in range(32):
            raw = bytearray(SAMPLE)
            raw[38] = (raw[38] & ~31) | value
            raw[137] = 255
            s, = sessions(notify(0, checked(bytes(raw))))
            fields = s.samples[0][2]
            mode, level = value & 3, value >> 2
            self.assertEqual(fields['当前回收状态'], None if mode == 3 else mode)
            self.assertEqual(fields['当前回收强度'], None if level == 7 else level)
            self.assertIsNone(fields['自定义回收状态'])
            self.assertIsNone(fields['自定义回收强度'])

    def test_observed_tcs_sequence_with_delayed_status(self):
        # 合成接收帧，仅用历史读数和相对采样时间验证解析，不能充当原始记录。
        points = [(0,1), (593,1), (1190,0), (1799,0), (2395,0), (2997,0),
                  (3603,0), (4189,0), (4803,1), (5415,1)]
        data = bytearray(HEADER)
        for ms, mode in points:
            raw = bytearray(SAMPLE)
            raw[170] = (raw[170] & ~7) | mode
            data.extend(notify(ms*1000, checked(bytes(raw))))
        s, = trace.analyze(io.BytesIO(data), status_only=True)
        events = [(t, a, b) for t,a,b,*_ in s.changes('TCS 工作模式')]
        self.assertEqual(events, [(1190000,1,0), (4803000,0,1)])
        self.assertFalse(list(s.changes('自定义 TCS')))

    def test_two_cycles(self):
        other = checked(b'YD\x3e\x04next000')
        for payloads, expect in (((MOCK, other, MOCK, other), True),
                                 ((MOCK, MOCK, MOCK, MOCK), False),
                                 ((MOCK, other, MOCK, QUERY), False)):
            data = FIRST
            for i, payload in enumerate(payloads):
                start = i * 1200000
                data += write(start+900000, payload)
                data += notify(start+1200000, sample(i%2)) + notify(start+1800000, sample(i%2))
            session, = sessions(data)
            self.assertEqual('两轮往返' in '\n'.join(session.report()), expect)

    def test_tcs_compound(self):
        original = bytearray(SAMPLE)
        original[137] = original[138] = 0
        target = original.copy()
        target[137] = 0x51
        target[138] = 0x10
        before = checked(bytes(original))
        after = checked(bytes(target))
        s, = sessions(notify(0,before) + notify(600000,before) + write(900000, MOCK)
                      + notify(1200000,after) + notify(1800000,after))
        for name in ('自定义 TCS', '自定义回收状态', '自定义回收强度', '转把灵敏度'):
            event, = s.changes(name)
            self.assertFalse(event[-1])
        self.assertFalse(list(s.changes('TCS 工作模式')))

    def test_recorded(self):
        for path in sorted(FRAMES.glob('yd*.txt')):
            frame = bytes.fromhex(path.read_text())
            self.assertTrue(trace.valid(frame))
            s, = sessions(notify(0, frame))
            self.assertEqual(s.samples[0][2]['自动大灯'], 1)
            self.assertIsNone(s.samples[0][2]['实际大灯'])

    def test_toggle_and_restore(self):
        session, = sessions(FIRST + write(900000, MOCK) + LAST + write(2000000, MOCK)
                            + notify(2400000, SAMPLE) + notify(3000000, SAMPLE))
        self.assertEqual([(a,b,ok) for _,a,b,_,ok in changed(session)], [(1,0,True),(0,1,True)])
        text = '\n'.join(session.report())
        self.assertEqual(text.count('#1'), 2)
        self.assertNotIn('test', text)
        self.assertNotIn(MOCK.hex(), text)
        self.assertNotIn('成功', text)

    def test_no_cause(self):
        for middle in (b'', write(800000, QUERY), write(800000, MOCK, 11),
                       write(800000, MOCK) + write(900000, MOCK), write(800000, MOCK[:-1]),
                       write(800000, b'not a YD frame'), write(600000, MOCK)):
            s, = sessions(FIRST + middle + LAST)
            self.assertFalse(changed(s)[0][-1])

    def test_other_setting_also_changes(self):
        both = bytearray(sample(0))
        both[110] ^= 64
        f = checked(bytes(both))
        s, = sessions(FIRST + write(900000, MOCK) + notify(1200000,f) + notify(1800000,f))
        self.assertFalse(changed(s)[0][-1])

    def test_missing_and_bad(self):
        for data in (sample(3), SAMPLE[:-3]+b'\x00KJ', SAMPLE[:-1]):
            s, = sessions(FIRST + notify(800000,data) + LAST)
            self.assertEqual(changed(s), [])
        self.assertEqual(s.bad, 1)

    def test_brief_dropouts(self):
        f = bytearray(SAMPLE)
        f[110] = f[170] = f[171] = 255
        s, = sessions(FIRST + notify(900000,checked(bytes(f))) + notify(1200000,SAMPLE)
                      + notify(1800000,SAMPLE))
        for name in trace.FIELDS:
            self.assertFalse(list(s.changes(name)))

    def test_instability(self):
        for tail in (notify(1200000, sample(0)), notify(1200000,sample(0))+notify(1800000,SAMPLE),
                     notify(6000000,sample(0))+notify(6600000,sample(0)),
                     notify(600000,sample(0))+notify(1200000,sample(0))):
            s, = sessions(FIRST+tail)
            self.assertEqual(changed(s), [])

    def test_other_version(self):
        f = bytearray(SAMPLE)
        f[6] ^= 1
        other = notify(800000, checked(bytes(f)))
        self.assertEqual(sessions(other), [])
        s, = sessions(FIRST + other + LAST)
        self.assertEqual(changed(s), [])

    def test_packet_loss(self):
        body = bytearray(FIRST + LAST)
        offset = len(FIRST)
        while offset < len(body):
            struct.pack_into('>I',body,offset+12,1)
            offset += 24 + struct.unpack_from('>I',body,offset+4)[0]
        first, second = sessions(body)
        self.assertFalse(changed(first) or changed(second))

    def test_new_session(self):
        disc = rec(900000, True, evt(5, b'\x00'+u16(H)+b'\x13'))
        for body in (FIRST + disc + LAST, FIRST + notify(1200000,sample(0),8) + notify(1800000,sample(0),8)):
            first, second = sessions(body)
            self.assertFalse(changed(first) or changed(second))

    def test_fragments(self):
        n = b'\x1b' + u16(0x39) + SAMPLE
        split = rec(100, True, acl(H, 2, u16(len(n))+u16(4)+n[:78]))
        split += write(200, MOCK) + rec(300, True, acl(H,1,n[78:]))
        s, = sessions(split + notify(400, SAMPLE[:2]) + notify(500, SAMPLE[2:]+SAMPLE))
        self.assertEqual(len(s.samples), 3)
        self.assertEqual(len(s.writes), 1)

    def test_partial_tail_is_explicit_and_never_creates_a_sample(self):
        for suffix in (LAST[:12], notify(1200000, sample(0))[:-1]):
            data = HEADER + FIRST + suffix
            with self.assertRaises(ValueError):
                trace.analyze(io.BytesIO(data))
            warning = io.StringIO()
            with contextlib.redirect_stderr(warning):
                session, = trace.analyze(io.BytesIO(data), allow_partial_tail=True)
            self.assertIn("末条记录", warning.getvalue())
            self.assertEqual(len(session.samples), 2)
            self.assertFalse(changed(session))
        bad = HEADER + FIRST + struct.pack(">IIIIq", 100, 101, 0, 0, 200)
        with self.assertRaises(ValueError):
            trace.analyze(io.BytesIO(bad), allow_partial_tail=True)

    def test_zip(self):
        buf = io.BytesIO()
        with zipfile.ZipFile(buf, 'w', zipfile.ZIP_DEFLATED) as out:
            out.writestr('ignored.txt', HEADER+FIRST)
            out.writestr('FS/data/misc/bluetooth/logs/btsnoop_hci.log', HEADER+LAST)
            out.writestr('FS/data/misc/bluetooth/logs/btsnoop_hci.log.last', HEADER+LAST)
        buf.seek(0)
        s, = trace.read_sessions(buf)
        self.assertEqual([v['自动大灯'] for _,_,v in s.samples], [0,0])

    def test_malformed(self):
        for stream in (b'', HEADER+b'bad', HEADER+FIRST[:-1]):
            with self.assertRaises(ValueError):
                trace.analyze(io.BytesIO(stream))


if __name__ == '__main__':
    unittest.main()
