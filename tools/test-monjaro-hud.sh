#!/usr/bin/env bash
set -euo pipefail

repo_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
sdk_dir="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}"

if [[ ! -d "$sdk_dir/platforms" ]]; then
  printf 'Android SDK not found at %s\n' "$sdk_dir" >&2
  exit 1
fi

export ANDROID_HOME="$sdk_dir"
export ANDROID_SDK_ROOT="$sdk_dir"
cd "$repo_dir"

./gradlew \
  :common:testDebugUnitTest \
  :shared:testDebugUnitTest \
  --tests 'com.shilapi.xcertplay.MonjaroHudPolicyTest' \
  --tests 'com.shilapi.xcertplay.MonjaroKx11HudFixtureTest' \
  --tests 'com.shilapi.xcertplay.hud.BydHudRouteStateTest' \
  --tests 'com.shilapi.xcertplay.hud.MonjaroWazeHudFixtureTest' \
  --tests 'com.shilapi.xcertplay.hud.RouteGuidanceTallyTest'

./gradlew :mobile:assembleDebug

apk="$repo_dir/mobile/build/outputs/apk/debug/mobile-debug.apk"
printf '\nLocal HUD and app test passed.\nAPK: %s\n' "$apk"
