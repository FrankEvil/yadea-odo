#!/bin/bash
# 在电脑上跑不依赖 Android 的两部分测试，不需要手机：
#   1) 用真车回包（docs/analysis/frames/）测 YD 帧的组装和解析
#   2) 设备信息服务各个特征的读法
# TtpParser.parse() 里用到的 org.json 在电脑上只有 Android SDK 里的空壳，所以测试只碰纯计算的几个函数。
set -e
P="$(cd "$(dirname "$0")/../.." && pwd)"
AJ="${ANDROID_HOME:-/opt/homebrew/share/android-commandlinetools}/platforms/android-34/android.jar"
OUT=/tmp/yadea_ttp
mkdir -p "$OUT"
cd "$P"
javac -encoding UTF-8 -classpath "$AJ" -d "$OUT" \
  app/src/main/java/com/yadea/odo/core/Protocol.java \
  app/src/main/java/com/yadea/odo/core/TtpParser.java \
  app/src/main/java/com/yadea/odo/core/YdFrameDecoder.java \
  app/src/main/java/com/yadea/odo/core/DeviceInfoCodec.java \
  tools/ttp_test/TtpParserTest.java \
  tools/ttp_test/DeviceInfoCodecTest.java
java -cp "$OUT:$AJ" TtpParserTest
java -cp "$OUT:$AJ" DeviceInfoCodecTest
