#!/usr/bin/env bash
set -euo pipefail

repo_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
sdk_dir="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}"
avd_name="Monjaro_KX11_MultiDisplay"
image="system-images;android-29;google_apis;x86_64"

export ANDROID_HOME="$sdk_dir"
export ANDROID_SDK_ROOT="$sdk_dir"

if [[ ! -x "$sdk_dir/emulator/emulator" || ! -d "$sdk_dir/system-images/android-29/google_apis/x86_64" ]]; then
  yes | "$sdk_dir/cmdline-tools/latest/bin/sdkmanager" --sdk_root="$sdk_dir" emulator platform-tools "platforms;android-29" "$image"
fi

if ! "$sdk_dir/emulator/emulator" -list-avds | rg -qx "$avd_name"; then
  printf 'no\n' | "$sdk_dir/cmdline-tools/latest/bin/avdmanager" create avd \
    --name "$avd_name" --package "$image" --device "pixel_2" --force
fi

avd_dir="$HOME/.android/avd/${avd_name}.avd"
config="$avd_dir/config.ini"

set_config() {
  local key="$1"
  local value="$2"
  if rg -q "^${key}=" "$config"; then
    sed -i "s|^${key}=.*|${key}=${value}|" "$config"
  else
    printf '%s=%s\n' "$key" "$value" >> "$config"
  fi
}

# The KX11 uses one logical 1920x1080 panel containing both the instrument area and the HUD
# strip. The two 1280x720 displays provide passenger-screen surfaces. This keeps display 2's
# identity compatible with the captured car geometry while still exposing two passenger displays.
set_config hw.lcd.width 1920
set_config hw.lcd.height 1080
set_config hw.lcd.density 160
set_config hw.multi_display_window yes
set_config hw.display1.width 1280
set_config hw.display1.height 720
set_config hw.display1.density 160
set_config hw.display1.flag 0
set_config hw.display2.width 1920
set_config hw.display2.height 1080
set_config hw.display2.density 160
set_config hw.display2.flag 0
set_config hw.display3.width 1280
set_config hw.display3.height 720
set_config hw.display3.density 160
set_config hw.display3.flag 0

printf 'Configured %s\n' "$avd_name"
printf '  display 0: center screen 1920x1080\n'
printf '  display 1: passenger screen 1280x720\n'
printf '  display 2: instrument + HUD panel 1920x1080 (HUD strip y=720..906)\n'
printf '  display 3: passenger screen 1280x720\n'
printf '\nStart it with:\n  %q @%s -no-snapshot -no-boot-anim -gpu swiftshader_indirect\n' "$sdk_dir/emulator/emulator" "$avd_name"
printf 'Then install the local app with:\n  adb install -r %q\n' "$repo_dir/mobile/build/outputs/apk/debug/mobile-debug.apk"
