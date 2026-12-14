# KX11 parked acceptance test for 0.2.24-monjaro.3

Build artifact: `mobile/build/outputs/apk/monjaroTest/mobile-monjaroTest.apk`.
It has the existing `com.shihab.diplay` package and the same local signing certificate as the
0.2.23 Monjaro build. The private runtime accessory assets are supplied only when building the
local APK; do not commit or publish that APK.

## Changes in this build

- KX11 requests its CarPlay phone focus and communication route before creating call playback.
  A stopped call stream releases that route even if microphone setup never completes.
- The ECARX media center is told DiPlay's neutral source list and current source type after
  registration. It remains `-1`, since a real source type made the wheel select FM.
- The passenger media card is 1040 × 168 dp at most and shows cover, title, artist, controls,
  elapsed/total time and a progress bar that advances while playing. The center/cluster card sizes
  are unchanged.
- DiPlay can preview turn and lane symbols directly in the captured KX11 windshield strip
  for 30 seconds. The preview is restricted to the exact firmware and display geometry,
  requires overlay permission, and exists only in the Monjaro test build. It does not mirror a map.

## Acceptance sequence

1. Park and keep the factory applications/settings intact. Verify ADB identifies `KX11` /
   `kx11_high`; then update the installed DiPlay with the APK above.
2. Connect wirelessly and play one song. Check continuous sound, the passenger card's live
   progress, Geely's **own** media title/cover, and one wheel Next press. Record whether FM opens.
3. Make one short call to a consenting person. Check both directions separately, voice clarity,
   duplicate Geely/CarPlay ringing, and whether audio persists beyond the first second. Save a
   local DiPlay diagnostic report after the call; no number or conversation content is needed.
4. While still parked, grant DiPlay's overlay permission if necessary and send the shell-only
   `com.shihab.diplay.PREVIEW_KX11_HUD` broadcast. Confirm the sample or real turn/lane symbols
   appear on the windshield, that speed and assistance warnings remain readable, and that the
   preview disappears within 30 seconds. Do not enable a persistent overlay from this result
   until its placement is approved on the physical car.

The parked preview command is:

```sh
adb shell am broadcast -a com.shihab.diplay.PREVIEW_KX11_HUD \
  -n com.shihab.diplay/com.shilapi.xcertplay.MonjaroHudGuidancePreviewReceiver
```

The browser/emulator can verify parsing, rendering logic and package composition. It cannot
prove call audio, OEM media presentation or windshield optics; those are the acceptance checks.
