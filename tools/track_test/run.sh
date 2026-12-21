#!/bin/bash
set -e
P="$(cd "$(dirname "$0")/../.." && pwd)"
OUT="$P/build_standalone/track_test"
rm -rf "$OUT" && mkdir -p "$OUT"
javac --release 8 -Xlint:-options -d "$OUT" \
  "$P/app/src/main/java/com/yadea/odo/core/CoordTransform.java" \
  "$P/app/src/main/java/com/yadea/odo/core/EnergyStats.java" \
  "$P/app/src/main/java/com/yadea/odo/core/TripAnalyzer.java" \
  "$P/tools/track_test/TripAnalyzerTest.java"
java -cp "$OUT" TripAnalyzerTest
