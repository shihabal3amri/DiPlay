# Local Monjaro HUD and app testing

The car is not required for the offline test. Run this from the repository:

```sh
./tools/test-monjaro-hud.sh
```

The test uses the KX11 capture from 2 December 2026. It models Android 9 on panel 2 at 1920×1080 and confines the preview to the observed windshield strip at x=0..728, y=720..906. The fixture uses a smaller 720×184 window inside that strip so the stream has bounded dimensions and cannot reach the cluster region.

Synthetic iAP2 route frames pass through the same `BydHudRouteState` parser used by the app. The fixture checks left and right arrows, distance, road name and route clearing. It does not claim that Waze sent those frames. A live Waze route is still needed to confirm the iPhone's actual route-guidance messages.

The script also builds the mobile debug APK. It contains no accessory identity and is for local app-path testing. It does not install anything or change car settings.

## Multi-display emulator

After installing the emulator components, configure the vehicle-shaped display layout with:

```sh
./tools/setup-monjaro-emulator.sh
```

The configured device exposes the center display, two passenger displays, and a combined instrument/HUD panel. Display 2 is 1920×1080 so the app can see the same logical panel as the car. The captured HUD strip remains the lower-left 728×186 region at y=720..906. The emulator does not reproduce the windshield optics or Geely's system services, so the route fixture remains the authoritative offline check for arrow, distance and safety bounds.

To open all four local surfaces after starting the emulator and building the debug APK:

```sh
./tools/launch-monjaro-simulation.sh
```

This opens DiPlay on display 0, passenger simulations on displays 1 and 3, and a KX11 instrument/HUD simulation on display 2. The simulator draws the reserved speed/ADAS area, the observed 728×186 HUD strip, and a synthetic Waze-style turn card. It is debug-only and does not alter the release APK or the car.

## Phone-to-emulator networking

The Android emulator uses private NAT. To expose one TCP test port through the laptop to a phone on the same Wi-Fi/LAN, run:

```sh
./tools/phone-emulator-bridge.sh --remote 7000 --listen 7000
```

Use one of the printed laptop LAN addresses from the phone. Stop it with Ctrl-C; the ADB forward is removed automatically. USB is still useful for ADB and file transfer, but this bridge does not forward multicast Bonjour, UDP/RTP, dynamic AirPlay session ports, Bluetooth/iAP2, or MFi. It therefore supports app/network fixtures only; it cannot turn the emulator into a native iPhone CarPlay receiver. A real CarPlay session still needs the physical head-unit transport or a dedicated protocol simulator.
