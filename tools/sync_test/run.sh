#!/bin/bash
# bash tools/sync_test/run.sh，可通过 ANDROID_JAR 和 JSON_JAR 指定本地依赖。
set -euo pipefail
cd "$(dirname "$0")/../.."
ANDROID_JAR="${ANDROID_JAR:-${ANDROID_HOME:-/opt/homebrew/share/android-commandlinetools}/platforms/android-34/android.jar}"
JSON_JAR="${JSON_JAR:-$HOME/.m2/repository/com/vaadin/external/google/android-json/0.0.20131108.vaadin1/android-json-0.0.20131108.vaadin1.jar}"
for jar in "$ANDROID_JAR" "$JSON_JAR"; do
  if [[ ! -r "$jar" ]]; then
    echo "缺少本地依赖 ${jar}，请指定 ANDROID_JAR 和 JSON_JAR。" >&2
    exit 1
  fi
done

# SDK 中的 org.json 是空实现，编译和运行时都先加载可执行的 JSON 库。
classpath="$JSON_JAR:$ANDROID_JAR"
out="$(mktemp -d "${TMPDIR:-/tmp}/yadea_sync.XXXXXXXX")"
trap 'rm -rf "$out"' EXIT
cat > "$out/R.java" <<'EOF'
package com.yadea.odo;
public final class R {
    public static final class drawable {
        public static final int ic_power_dark = 1, ic_power_off_dark = 2, ic_lock_dark = 3,
                ic_unlock_dark = 4, ic_seat_dark = 5, ic_find_dark = 6, ic_tcs_dark = 7,
                ic_eco_dark = 8, ic_light_dark = 9, ic_walk_dark = 10, ic_descent_dark = 11,
                ic_hold_dark = 12, ic_alarm_dark = 13, ic_shield_dark = 14, ic_volume_dark = 15,
                ic_clock_dark = 16;
    }
}
EOF
core=app/src/main/java/com/yadea/odo/core
javac -encoding UTF-8 -classpath "$classpath" -d "$out" \
  "$out/R.java" \
  "$core/AclStartupGuard.java" \
  "$core/Protocol.java" "$core/TtpParser.java" "$core/YdFrameDecoder.java" \
  "$core/StatusPackets.java" "$core/EnergyStats.java" "$core/../data/OdoStore.java" \
  "$core/../data/TtpData.java" "$core/../data/OdoDb.java"   "$core/../ui/SocRingView.java" tools/sync_test/StatusPacketsTest.java \
  "$core/VehicleCapabilities.java" "$core/VehicleSettings.java" "$core/SettingChange.java" \
  "$core/AutoLightChange.java" "$core/MeterTimeChange.java" "$core/VehicleVolumeChange.java" \
  "$core/VehicleSwitchChange.java" "$core/GuardModeChange.java" "$core/WidgetSettingChange.java" \
  "$core/../widget/WidgetAction.java" \
  "$core/AutoMeterTime.java" tools/sync_test/AutoMeterTimeTest.java \
  tools/sync_test/VehicleVolumeChangeTest.java \
  tools/sync_test/RemainingSettingsChangeTest.java \
  tools/sync_test/WidgetSettingChangeTest.java \
  tools/sync_test/AutoLightChangeTest.java tools/sync_test/MeterTimeChangeTest.java
java -classpath "$out:$classpath" com.yadea.odo.core.StatusPacketsTest
java -classpath "$out:$classpath" com.yadea.odo.core.AutoLightChangeTest
java -classpath "$out:$classpath" com.yadea.odo.core.MeterTimeChangeTest
java -classpath "$out:$classpath" com.yadea.odo.core.AutoMeterTimeTest
java -classpath "$out:$classpath" com.yadea.odo.core.VehicleVolumeChangeTest "$@"
java -classpath "$out:$classpath" com.yadea.odo.core.RemainingSettingsChangeTest
java -classpath "$out:$classpath" com.yadea.odo.core.WidgetSettingChangeTest
