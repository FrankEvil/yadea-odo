#!/bin/bash
set -eu
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
CORE="$ROOT/app/src/main/java/com/yadea/odo/core"
OUT="$(mktemp -d "${TMPDIR:-/tmp}/odo-energy.XXXXXXXX")"
trap 'rm -rf "$OUT"' EXIT
javac --release 8 -Xlint:-options -d "$OUT" \
  "$CORE/EnergyStats.java" "$CORE/ChargeCycle.java" "$CORE/SocBands.java" \
  "$ROOT/tools/energy_test/ChargeCycleTest.java" "$ROOT/tools/energy_test/SocBandsTest.java"
java -cp "$OUT" ChargeCycleTest
java -cp "$OUT" SocBandsTest
