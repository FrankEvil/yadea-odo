#!/bin/bash
# 把给外援的材料打成一个压缩包：docs/analysis/yadea_handoff.zip
# 用法：bash tools/handoff/pack.sh [--with-asm]
#   --with-asm  连 Dart 反汇编（18 MB）一起打包
# 车的真实 MAC 地址不会被打进去：发现材料里有任何 MAC 地址就直接报错退出。
set -e
P="$(cd "$(dirname "$0")/../.." && pwd)"
A="$P/docs/analysis"
OUT="$A/yadea_handoff.zip"
STAGE="$(mktemp -d /tmp/yadea_handoff.XXXXXX)"

FILES=(
  "外援需求.md"
  "frames/yd_185540.txt"
  "frames/yd_190137.txt"
  "handoff/session_log_20261211_evening.txt"
  "blecontrol.json"
  "ble_commands.txt"
  "ble_fields.txt"
  "sdk_deps.txt"
  "native_libs.txt"
  "AndroidManifest.decoded.xml"
  "real_car_frame_20261211.md"
  "ble_protocol_findings.md"
)
[ "$1" = "--with-asm" ] && FILES+=("asm_disassembly.zip")

cd "$P/docs"
for f in "${FILES[@]}"; do
  mkdir -p "$STAGE/$(dirname "$f")"
  cp "analysis/$f" "$STAGE/$f"
done
cp REVERSE_ANALYSIS.md "$STAGE/"

# 只放行日志摘录里用的假地址
LEAK=$(grep -r -n -o -E "([0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}" "$STAGE" | grep -v "AA:BB:CC:DD:EE:FF" || true)
if [ -n "$LEAK" ]; then
  echo "材料里有 MAC 地址，已停止，没有生成压缩包："
  echo "$LEAK"
  rm -rf "$STAGE"
  exit 1
fi

(cd "$STAGE" && find . -type f ! -name MANIFEST.txt | sort | xargs shasum -a 256 > MANIFEST.txt)
rm -f "$OUT"
# 用 Python 的 zip 库打包：macOS 自带的 zip 不给中文文件名打 UTF-8 标记，在 Windows 上解压会乱码
python3 - "$STAGE" "$OUT" <<'PY'
import os, sys, zipfile
stage, out = sys.argv[1], sys.argv[2]
with zipfile.ZipFile(out, 'w', zipfile.ZIP_DEFLATED) as z:
    for root, _, names in os.walk(stage):
        for n in sorted(names):
            path = os.path.join(root, n)
            z.write(path, os.path.relpath(path, stage))
PY
rm -rf "$STAGE"
echo "已生成 $OUT"
unzip -l "$OUT" | tail -n +4
