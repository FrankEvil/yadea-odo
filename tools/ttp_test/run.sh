#!/bin/bash
# 在电脑上用真车回包（docs/analysis/frames/）测 YD 帧的解析，不需要手机。
# TtpParser 里用到的 org.json 在电脑上只有 Android SDK 里的空壳，所以测试只碰纯计算的几个函数。
set -e
P="$(cd "$(dirname "$0")/../.." && pwd)"
AJ="${ANDROID_HOME:-/opt/homebrew/share/android-commandlinetools}/platforms/android-34/android.jar"
OUT=/tmp/yadea_ttp
mkdir -p "$OUT"
cd "$P"
javac -encoding UTF-8 -classpath "$AJ" -d "$OUT" \
  app/src/main/java/com/yadea/odo/core/Protocol.java \
  app/src/main/java/com/yadea/odo/core/TtpParser.java \
  tools/ttp_test/TtpParserTest.java
java -cp "$OUT:$AJ" TtpParserTest
