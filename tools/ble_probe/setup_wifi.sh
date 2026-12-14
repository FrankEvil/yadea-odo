#!/bin/bash
# 用 WiFi 把 root 手机接上 frida，一条命令搞定。
#
# 用法：
#   bash tools/ble_probe/setup_wifi.sh 192.168.1.23:5555      # adb over WiFi（老系统）
#   bash tools/ble_probe/setup_wifi.sh 192.168.1.23:41234     # 无线调试端口（Android 11+）
set -e

TARGET="$1"
if [ -z "$TARGET" ]; then echo "用法: setup_wifi.sh <IP:端口>"; exit 1; fi
ADB=/opt/homebrew/share/android-commandlinetools/platform-tools/adb

echo "== 1. 连接 $TARGET =="
$ADB connect "$TARGET" || true
sleep 2
DEV=$($ADB devices | grep -F "$TARGET" | grep device | head -1 | cut -f1)
if [ -z "$DEV" ]; then
    echo "连接失败。请确认：手机与电脑同 WiFi、已开无线调试、端口正确"
    $ADB devices -l
    exit 1
fi
echo "  设备: $DEV"

echo "== 2. 架构与系统 =="
ABI=$($ADB -s "$DEV" shell getprop ro.product.cpu.abi | tr -d '\r')
REL=$($ADB -s "$DEV" shell getprop ro.build.version.release | tr -d '\r')
MODEL=$($ADB -s "$DEV" shell getprop ro.product.model | tr -d '\r')
echo "  $MODEL  Android $REL  ABI=$ABI"
case "$ABI" in
    arm64-v8a) FS=arm64 ;;
    armeabi-v7a|armeabi) FS=arm ;;
    x86_64) FS=x86_64 ;;
    x86) FS=x86 ;;
    *) echo "  不支持的架构 $ABI"; exit 1 ;;
esac
echo "  frida-server 需要 $FS 版"

echo "== 3. 确认 root =="
if ! $ADB -s "$DEV" shell "su -c id" 2>/dev/null | grep -q "uid=0"; then
    echo "  su 不可用。请在 Magisk 里给 shell 授权 root"
    exit 1
fi
echo "  root 可用"

echo "== 4. 准备 frida-server =="
VER=$(/tmp/fv3/bin/frida --version 2>/dev/null || echo 16.7.19)
CACHE=/tmp/frida-server-$VER-android-$FS
if [ ! -f "$CACHE" ]; then
    echo "  下载 $VER / $FS ..."
    curl -sL -o "$CACHE.xz" "https://github.com/frida/frida/releases/download/$VER/frida-server-$VER-android-$FS.xz"
    unxz -f "$CACHE.xz"
fi
SZ=$(stat -f%z "$CACHE" 2>/dev/null || echo ?)
echo "  大小 $SZ 字节"

echo "== 5. 推送并启动 =="
$ADB -s "$DEV" push "$CACHE" /data/local/tmp/fsrv >/dev/null
$ADB -s "$DEV" shell "su -c 'chmod 755 /data/local/tmp/fsrv'"
$ADB -s "$DEV" shell "su -c 'pkill -f fsrv'" 2>/dev/null || true
sleep 1
$ADB -s "$DEV" shell "su -c 'setsid /data/local/tmp/fsrv >/dev/null 2>&1 < /dev/null &'"
sleep 4

echo "== 6. 验证 frida 连通 =="
FRIDA=/tmp/fv3/bin/frida
[ -x "$FRIDA" ] || FRIDA=frida
if $FRIDA -D "$DEV" list-processes >/dev/null 2>&1; then
    echo "  OK，frida 已连通 $DEV"
    echo
    echo "下一步：手机打开官方 App 登录并确认能连车，然后运行"
    echo "  bash tools/ble_probe/run_dump.sh $DEV"
else
    echo "  frida 连不上，先试：$FRIDA -D $DEV list-processes"
    exit 1
fi
