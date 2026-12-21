#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
CORE="$ROOT/app/src/main/java/com/yadea/odo/core"
OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT
javac --release 8 -Xlint:-options -encoding UTF-8 -d "$OUT" \
  "$CORE/SettingRequest.java" "$CORE/SettingVerifier.java" "$CORE/VehicleSettingsManager.java" \
  "$CORE/VehicleCapabilities.java" "$CORE/VehicleSettings.java" "$CORE/SettingComparison.java" \
  "$ROOT/tools/settings_flow_test/SettingsCatalogTest.java" "$ROOT/tools/settings_flow_test/SettingsFlowTest.java"
java -cp "$OUT" SettingsCatalogTest
java -cp "$OUT" SettingsFlowTest
