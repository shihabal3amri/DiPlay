#!/usr/bin/env bash
set -euo pipefail

repo_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
adb_bin="${ADB:-$HOME/Android/Sdk/platform-tools/adb}"
apk="$repo_dir/mobile/build/outputs/apk/debug/mobile-debug.apk"

if ! "$adb_bin" devices | awk 'NR > 1 && $2 == "device" { found = 1 } END { exit !found }'; then
  printf 'No running emulator/device found. Start Monjaro_KX11_MultiDisplay first.\n' >&2
  exit 1
fi

if [[ ! -f "$apk" ]]; then
  (cd "$repo_dir" && ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}" ./gradlew :mobile:assembleDebug)
fi

"$adb_bin" install -r "$apk" >/dev/null
package=com.shihab.diplay.hudtest
activity=com.shilapi.xcertplay.MonjaroDashboardSimulationActivity

start_surface() {
  local display="$1"
  local surface="$2"
  "$adb_bin" shell am start --display "$display" --activity-clear-task --activity-multiple-task \
    -n "$package/$activity" --es surface "$surface" >/dev/null
}

start_surface 2 dashboard
start_surface 1 passenger-a
start_surface 3 passenger-b
"$adb_bin" shell am start --display 0 -n "$package/com.shilapi.xcertplay.DiPlayActivity" >/dev/null

printf 'Monjaro simulation started.\n'
printf '  display 0: DiPlay app\n'
printf '  display 1: passenger A\n'
printf '  display 2: KX11 instrument + HUD simulator\n'
printf '  display 3: passenger B\n'
