#!/bin/bash
# 手机 + Mac 模拟车 自动联调，跑两轮：
#   第 1 轮：不填协议参数 -> 验证自动选特征 + 原始数据兜底
#   第 2 轮：填模拟器协议参数 -> 验证解析 + 落库
# 前提：模拟器已启动（launchctl submit -l com.yadea.odo.carsim -o /tmp/yadea_carsim.log -e /tmp/yadea_carsim.log -- /tmp/YadeaCarSim.app/Contents/MacOS/YadeaCarSim --name YD-SIM）
cd "$(dirname "$0")/../.."
ADB=/opt/homebrew/share/android-commandlinetools/platform-tools/adb
S=$("$ADB" devices | awk 'NR>1 && $2=="device" && $1 !~ /^emulator-/ {print $1}' | head -1)
[ -z "$S" ] && { echo "未找到真机"; exit 1; }
A() { "$ADB" -s "$S" "$@"; }
mask() { sed -E 's/([0-9A-Fa-f]{2}:){4}/XX:XX:XX:XX:/g'; }
SIMLOG=/tmp/yadea_carsim.log
pgrep -f YadeaCarSim >/dev/null || { echo "模拟器没在运行"; exit 1; }
echo "屏幕状态: $(A shell dumpsys power | grep -m1 -o 'mWakefulness=[A-Za-z]*')"

round() {
  echo; echo "=================== $1 ==================="
  A logcat -c
  local n; n=$(wc -l < "$SIMLOG")
  A shell am start -f 0x10008000 -n com.yadea.odo/.DebugActivity --es auto YD-SIM --ez parse "$2" 2>&1 | grep -v -E '^\s+at ' | head -5
  for i in $(seq 1 45); do
    A logcat -d -s YadeaOdo:I | grep -q -E '\[SYNC\]|没扫到|蓝牙不可用|扫描失败' && break
    sleep 1
  done
  sleep 2
  echo "--- App 日志"
  A logcat -d -s YadeaOdo:I | sed -E 's/^.*YadeaOdo *: //' | mask | cut -c1-200 | head -80
  echo "--- 模拟器日志"
  tail -n +$((n + 1)) "$SIMLOG" | head -25
  echo "--- 崩溃"
  A logcat -d -b crash | grep -A3 'com.yadea.odo' | head -8
}

round "第 1 轮：不填协议参数（自动选特征 + 原始数据兜底）" false
round "第 2 轮：填模拟器协议参数（解析 + 落库）" true

echo; echo "=================== 落库检查 ==================="
for f in yadea_raw.xml yadea_odo.xml yadea_proto.xml; do
  echo "--- $f"
  A shell run-as com.yadea.odo cat shared_prefs/$f 2>&1 | grep -v -E '<\?xml|<map|</map' | mask
done
