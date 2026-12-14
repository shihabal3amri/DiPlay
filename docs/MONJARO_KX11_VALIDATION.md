# Monjaro KX11 Android 9 validation plan

This downstream branch targets the 2025 Monjaro KX11 (Android 9), not the Android 11 G636 or KX11_A2. The exact firmware is not yet verified. Keep factory CarPlay installed and test parked.

## Source review

- Upstream DiPlay main (476e311): API 24 minimum; legacy Android 9 Wi-Fi Direct is firmware dependent. See ANDROID9_WIFI_DIRECT.md. Test car hotspot as fallback if P2P fails.
- GeePlay (05c85ef): separate product and vehicle adapter modules; API 28, but validated G636 Android 11 only.
- DiPlay-Geely (7ef61df): API 25, Xingyue L target, README states no vehicle validation for the current source candidate.
- DiPlay-GeeLy (f955b91): KX11_A2 Android 11 validation, companion vehicle bridge, shared upstream package ID. Do not assume compatibility with this firmware.
- Upstream issue [#1343](https://github.com/shihabal3amri/DiPlay/issues/1343): Monjaro Android 9 stock A2DP sink emits AVRCP pause when DiPlay takes focus. First reproduce and collect the upstream diagnostic report. Test disabling media audio via stock Bluetooth UI if available. Only after evidence consider an opt-in, scoped A2DP handoff; preserve HFP, pairing and factory controls. No automatic Bluetooth changes in this branch.

## Read-only host preflight

`python3 tools/monjaro_preflight.py`

Use `--serial` only if multiple ADB devices are attached. The probe reports selected firmware properties, declared features, radio settings and exact receiver package presence. It never installs, grants, roots, changes settings or logs the ADB serial. Review firmware values before sharing publicly. Missing or unknown features do not prove incompatibility.

Host tests: `python3 -m unittest discover -s tools -p test_monjaro_preflight.py`.

## Acceptance sequence

1. Record exact firmware/API/ABI and stock wired CarPlay baseline.
2. Test one receiver at a time; Wi-Fi Direct, then supported car hotspot if needed.
3. Check music, navigation prompts, calls, Siri, audio focus and reconnect after ignition cycle.
4. Verify stock CarPlay remains available; uninstall only the test application if needed.
5. Do not enable vehicle bridge, cluster/HUD integration or privileged vehicle APIs without separate validation.

## Build limitations

Upstream source-only builds omit accessory authentication material; this branch does not copy or publish such material. Android SDK 37 and the upstream build requirements are needed to build/test the app; this host utility does not require them. GPL-3.0 and retained third-party notices remain in force.

## HUD development branch

The reference implementation is described in upstream [#1194](https://github.com/shihabal3amri/DiPlay/issues/1194) and the community `geely-hudinfo` branch (23633b0). We use its reported 1920x1080 secondary canvas and 4x map resolution as research evidence, not as a validated profile for this firmware. Our separate overlay implementation uses the existing stream 111 mirror path; it never changes DIM mode, sends OEM broadcasts, or writes vehicle properties.

`MonjaroHudPolicy.approvedProfiles` is deliberately empty. Before adding an entry, obtain the exact build identity, display ID, real dimensions and rotation using the read-only preflight. Confirm the physical free region on the windshield while parked, including factory speed and warnings. Require a separate explicit local opt-in (the private setting defaults off; a user-facing enable control is not exposed yet) and existing overlay permission. The map window must fit inside the approved region and stay below the reference cluster boundary. Do not extrapolate to other firmware or automatically enable the route from a KX11 model string.

The preflight now also reports firmware fingerprint, logical display geometry and interface names without dumping IP/MAC addresses or Wi-Fi credentials. An empty display result can mean the firmware uses a different dumpsys format; it is not proof of missing HUD hardware.

Follow-up: validate the renderer and its cleanup on the exact vehicle, add an explicit in-app control only after profile approval, and run full Android CI. The JVM policy tests and Python host tests are not a substitute for Android integration testing. No authentication keys are included.
