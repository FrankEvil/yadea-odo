#!/bin/bash
# 在已接好的 root 手机上抓官方 App 的字段表。
# 用法：bash tools/ble_probe/run_dump.sh 192.168.1.23:5555
set -e

DEV="$1"
if [ -z "$DEV" ]; then echo "用法: run_dump.sh <IP:端口>"; exit 1; fi
ADB=/opt/homebrew/share/android-commandlinetools/platform-tools/adb
DIR="$(cd "$(dirname "$0")" && pwd)"
FRIDA=/tmp/fv3/bin/frida
[ -x "$FRIDA" ] || FRIDA=frida

$ADB -s "$DEV" shell true || { echo "设备 $DEV 不在线"; exit 1; }
MODEL=$($ADB -s "$DEV" shell getprop ro.product.model | tr -d '\r')
echo "设备: $MODEL"

$ADB -s "$DEV" shell pm list packages | grep -q com.yadea.smartmoto \
    || { echo "未安装 com.yadea.smartmoto"; exit 1; }

$ADB -s "$DEV" shell "su -c 'rm -f /sdcard/ttp_table.json'" 2>/dev/null || true

echo "== 启动官方 App 并注入脚本 =="
echo "   请在手机上进入「爱车」页，等电量/里程刷出来"
echo
$FRIDA -D "$DEV" -f com.yadea.smartmoto -l "$DIR/dump_field_table.js" --no-pause

OUT="$DIR/../../docs/analysis/ttp_table.json"
$ADB -s "$DEV" pull /sdcard/ttp_table.json "$OUT" && echo "已保存到 $OUT"