#!/bin/bash
# 测完之后用：导出手机系统日志，只回答一个问题——这段时间的操作有没有被蓝牙日志记下来。
# 不做协议分析，分析用 parse_hci.py。
#
# 用法：bash tools/hci_parse/check_capture.sh 起始时间 [结束时间]
#   例：bash tools/hci_parse/check_capture.sh 09:40          （09:40 到现在）
#       bash tools/hci_parse/check_capture.sh 09:40 09:52    （指定一段）
cd "$(dirname "$0")/../.." || exit 1
ADB=/opt/homebrew/share/android-commandlinetools/platform-tools/adb
S=$("$ADB" devices | awk 'NR>1 && $2=="device" && $1 !~ /^emulator-/ {print $1}' | head -1)
[ -z "$S" ] && { echo "未找到手机"; exit 2; }
export ANDROID_SERIAL="$S"
SINCE=${1:?用法: check_capture.sh HH:MM [HH:MM]}
UNTIL=${2:-}
D=/tmp/yadea_capture_check
mkdir -p "$D/logs"

echo "手机时间: $($ADB shell date < /dev/null | tr -d '\r')"
echo "蓝牙进程: $($ADB shell 'ps -A -o PID,ETIME,NAME | grep -E "com.android.bluetooth$"' < /dev/null | awk '{print "pid " $1 "，已运行 " $2}')"
echo "正在导出系统日志（约 4 分钟）…"
$ADB bugreport "$D" < /dev/null 2>&1 | grep -E 'Bug report copied' | tail -1
Z=$(ls -t "$D"/*.zip 2>/dev/null | head -1)
[ -z "$Z" ] && { echo "没有拿到导出包"; exit 2; }
unzip -o -j -q "$Z" 'FS/data/misc/bluetooth/logs/*' -d "$D/logs" 2>/dev/null
echo
if [ -n "$UNTIL" ]; then
    python3 tools/hci_parse/capture_check.py "$D/logs" "$SINCE" "$UNTIL"
else
    python3 tools/hci_parse/capture_check.py "$D/logs" "$SINCE"
fi
