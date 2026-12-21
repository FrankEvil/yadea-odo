"""仅用合成时间验证离线提取器。运行 python3 tools/hci_parse/test_hci_time.py。"""
import datetime
import os
import sys
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import extract_3e
import extract_writes
from btsnoop import EPOCH_OFFSET
from hci_time import local_time


class ExtractorTimeTests(unittest.TestCase):
    def test_epoch_boundary(self):
        self.assertEqual(local_time(EPOCH_OFFSET), datetime.datetime.fromtimestamp(0))
        self.assertEqual(local_time(0), datetime.datetime.fromtimestamp(0))

    def test_midnight_precision(self):
        midnight = int(datetime.datetime(2026, 1, 4).timestamp()) * 1_000_000
        for offset in (0, EPOCH_OFFSET):
            with self.subTest(offset=offset):
                ts = midnight + offset
                self.assertEqual(extract_3e.ts_str(ts - 1), '01-03 23:59:59.999')
                self.assertEqual(extract_writes.ts_str(ts - 1), '23:59:59.999')
                self.assertEqual(extract_3e.ts_str(ts), '01-04 00:00:00.000')
                self.assertEqual(extract_writes.ts_str(ts + 123456), '00:00:00.123')

    def test_windows(self):
        times = ['00:00', '00:01', '00:02', '12:00', '23:58', '23:59']
        for start, end, expected in [
            ('23:59', '00:01', ['00:00', '00:01', '23:59']),
            ('00:01', '00:02', ['00:01', '00:02']),
            ('12:00', '12:00', ['12:00']),
            ('23:58', None, ['23:58', '23:59']),
            (None, '00:01', ['00:00', '00:01']),
            (None, None, times),
        ]:
            with self.subTest(start=start, end=end):
                selected = [t for t in times if extract_writes.in_window(t, start, end)]
                self.assertEqual(selected, expected)


if __name__ == '__main__':
    unittest.main()
