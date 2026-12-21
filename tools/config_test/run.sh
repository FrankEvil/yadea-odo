#!/bin/bash
# 配置帧构造器回归：校验 Java 实现与官方 CrcUtils 逆向结果一致。
# 用法：bash tools/config_test/run.sh
set -e
P="$(cd "$(dirname "$0")/../.." && pwd)"
OUT="$P/build_standalone/config_test"
rm -rf "$OUT" && mkdir -p "$OUT"
javac --release 8 -Xlint:-options -d "$OUT" \
  "$P/app/src/main/java/com/yadea/odo/core/ConfigFrames.java" \
  "$P/tools/config_test/ConfigFramesTest.java"
java -cp "$OUT" ConfigFramesTest