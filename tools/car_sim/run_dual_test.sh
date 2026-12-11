#!/bin/bash
# 双服务回归：模拟器同时发布 FFE0（收到查询不回包）和 FFF0（回包），
# 验证 App 在自动模式下会把候选服务逐个试探，第一个不回包也能拿到第二个的回包。
# 跑完会把手机的协议参数重置、绑定改回原样，并停掉模拟器。
#
# 用法：bash tools/car_sim/run_dual_test.sh
cd "$(dirname "$0")/../.." || exit 1
ADB=/opt/homebrew/share/android-commandlinetools/platform-tools/adb
S=$("$ADB" devices | awk 'NR>1 && $2=="device" && $1 !~ /^emulator-/ {print $1}' | head -1)
[ -z "$S" ] && { echo "未找到真机"; exit 1; }
A() { "$ADB" -s "$S" "$@" < /dev/null; }
mask() { sed -E 's/([0-9A-Fa-f]{2}:){4}([0-9A-Fa-f]{2}:[0-9A-Fa-f]{2})/XX:XX:XX:XX:\2/g'; }
BACKUP=/tmp/yadea_odo_prefs_backup_dual.xml
LOG=/tmp/yadea_carsim.log
KEYS='找到|没扫到|连接状态|自动选择|候选|试探|订阅 status|发送|写入 status|回包 #|解析成功|未解析出|都没有回包|SYNC|手机已订阅|收到写入|已通知|不回包|FATAL'

restore() {
    # 这几条不能走 A()：A() 把标准输入接到了 /dev/null，会把绑定文件写空
    "$ADB" -s "$S" shell am force-stop com.yadea.odo < /dev/null
    "$ADB" -s "$S" shell am start -f 0x10008000 -n com.yadea.odo/.DebugActivity --es auto NO-SUCH-DEVICE --ez parse false >/dev/null 2>&1
    sleep 3
    "$ADB" -s "$S" shell am force-stop com.yadea.odo < /dev/null
    if [ -s "$BACKUP" ]; then
        "$ADB" -s "$S" shell "run-as com.yadea.odo sh -c 'cat > shared_prefs/yadea_odo.xml'" < "$BACKUP"
    fi
    launchctl remove com.yadea.odo.carsim 2>/dev/null
}

echo "屏幕状态: $(A shell dumpsys power | grep -m1 -o 'mWakefulness=[A-Za-z]*')（必须是 Awake，息屏时扫不到设备）"
A shell am force-stop com.yadea.odo
A shell run-as com.yadea.odo cat shared_prefs/yadea_odo.xml > "$BACKUP"
echo "已备份手机上的绑定配置（$(wc -c < "$BACKUP" | tr -d ' ') 字节）"

bash tools/car_sim/build.sh >/dev/null || { echo "模拟器编译失败"; exit 1; }
APP=/tmp/YadeaCarSim.app
mkdir -p "$APP/Contents/MacOS"
cp /tmp/yadea_carsim "$APP/Contents/MacOS/YadeaCarSim"
P=$APP/Contents/Info.plist
[ -f "$P" ] || cp tools/car_sim/Info.plist "$P"
plutil -replace CFBundleExecutable -string YadeaCarSim "$P"
plutil -replace CFBundlePackageType -string APPL "$P"
plutil -replace LSUIElement -bool true "$P"
plutil -replace CFBundleVersion -string 1 "$P"
plutil -replace CFBundleShortVersionString -string 1.0 "$P"
plutil -replace CFBundleInfoDictionaryVersion -string 6.0 "$P"
codesign --force -s - "$APP" 2>/dev/null
launchctl remove com.yadea.odo.carsim 2>/dev/null
: > "$LOG"
launchctl submit -l com.yadea.odo.carsim -o "$LOG" -e "$LOG" -- "$APP/Contents/MacOS/YadeaCarSim" --name YD-SIM --dual
sleep 7
head -3 "$LOG" | cut -c1-150
if ! pgrep -f YadeaCarSim >/dev/null; then echo "!! 模拟器没起来"; cat "$LOG" | head -20; exit 1; fi

echo "=== App 自动模式读车况 ==="
A logcat -c
A shell am start -f 0x10008000 -n com.yadea.odo/.DebugActivity --es auto YD-SIM --ez parse false | head -1
for i in $(seq 1 45); do
    A logcat -d -s YadeaOdo:I | grep -q -E '\[SYNC\]|没扫到|蓝牙不可用|扫描失败' && break
    sleep 1
done
sleep 1
A logcat -d -s YadeaOdo:I | sed -E 's/^.*YadeaOdo *: //' | grep -E "$KEYS" | mask | cut -c1-190
echo "=== 崩溃 ==="
A logcat -d -b crash | grep -A3 'com.yadea.odo' | head -8
echo "=== 模拟器看到的过程 ==="
grep -E '订阅|收到写入|不回包|回车况|已通知|断开' "$LOG" | cut -c1-150 | head -20

restore
echo "=== 恢复后的状态 ==="
echo "协议偏移为 -1 的项数（应为 5）: $(A shell run-as com.yadea.odo cat shared_prefs/yadea_proto.xml | grep -c 'value="-1"')"
SIZE=$(A shell run-as com.yadea.odo wc -c shared_prefs/yadea_odo.xml | tr -d '\r' | awk '{print $1}')
if [ "${SIZE:-0}" -gt 0 ]; then
    A shell run-as com.yadea.odo cat shared_prefs/yadea_odo.xml | grep -E 'name="(name|mac)"' | mask
else
    echo "!! 绑定文件是空的（$SIZE 字节），备份在 $BACKUP，需要手工恢复"
fi
pgrep -f YadeaCarSim >/dev/null && echo '模拟器仍在运行' || echo '模拟器已停止'
