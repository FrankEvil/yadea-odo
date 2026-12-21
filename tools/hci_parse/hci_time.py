"""离线 HCI 提取器共用的本地时间转换。"""
import datetime

from btsnoop import EPOCH_OFFSET


def local_time(us):
    """兼容 Android btsnoop 微秒和 Unix 微秒，沿用运行环境的本地时区。"""
    if us >= EPOCH_OFFSET:
        us -= EPOCH_OFFSET
    # 分开处理整秒和微秒，避免浮点舍入把午夜前的记录推到次日。
    seconds, micros = divmod(us, 1_000_000)
    return datetime.datetime.fromtimestamp(seconds).replace(microsecond=micros)
