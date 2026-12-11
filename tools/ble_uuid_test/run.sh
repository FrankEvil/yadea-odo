#!/bin/bash
# 在电脑上跑「自动挑选服务」规则的测试，不需要手机。
set -e
P="$(cd "$(dirname "$0")/../.." && pwd)"
OUT=/tmp/yadea_uuidtest
mkdir -p "$OUT"
javac -encoding UTF-8 -d "$OUT" "$P/app/src/main/java/com/yadea/odo/core/BleUuid.java" "$P/tools/ble_uuid_test/BleUuidTest.java"
java -cp "$OUT" BleUuidTest
