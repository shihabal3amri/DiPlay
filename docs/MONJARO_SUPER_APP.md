# Monjaro Super App

The `:superapp` APK is now a self-contained Monjaro Drive build: it embeds the existing DiPlay
engine and presents a vehicle feature hub in the same install. The original `com.shihab.diplay`
APK is not changed or replaced.

Included from the DiPlay source modules:

- wireless and USB CarPlay transport, selected-iPhone Bluetooth wake and automatic startup;
- call audio/microphone path, Siri routing, ECARX wheel-key handling and diagnostics;
- ECARX media-center registration for title/artwork/playback controls;
- KX11 display detection, HUD/cluster overlay code and navigation bridge;
- car Wi-Fi/hotspot setup, permissions and recovery helpers.

The Starter Pack's closed APKs are not copied into the APK. Their manifests, public actions and
observed behavior were audited to guide compatible adapters. System-signed ECARX providers and
vehicle-control permissions remain capability-gated; this build does not write ELKA, drive mode,
seats, HVAC, CAN or firmware state. Those features can only be added after a documented,
user-authorized KX11 interface is verified.

Ordinary `assembleDebug` is identity-free. A private car-test build must explicitly provide the
local provisioned assets through `DIPLAY_AUTH_ASSETS_DIR`; the assets are never committed or
included in reports.

## Public implementation cross-check

The current adapters were cross-checked against the public [GeePlay Geely receiver](https://github.com/lllhys/GeePlay),
[KrPlay](https://github.com/weianweigan/KrPlay), and the Monjaro compatibility reports in
[open-headunit issue 1363](https://github.com/andreknieriem/open-headunit/issues/1363).
The useful, non-signature-gated patterns are already represented here:

- profile-specific Bluetooth arbitration for the car's A2DP sink and HeadsetClient links;
- a vendor input adapter with reconnect/death handling, kept disabled unless the matching service
  is present;
- a public ECARX media-center adapter that publishes title, artist, album, artwork, progress and
  commands without pretending to be an OEM source;
- a KX11 call profile that uses the ECARX phone focus/stream and selects the factory call-rate offer
  for a fresh wired session only. Wireless keeps the normal Opus offer because PCM-only negotiation
  makes iOS retain call audio on the phone.

The KX11 media adapter now advertises a neutral source type (`-1`) instead of an empty source list.
This preserves the native media-center path without selecting a real ECARX source (which can make a
steering-wheel Next action switch to FM). The factory `com.ts.carplay` binder remains read-only: it
publishes OEM state to system clients but exposes no supported third-party session injection API.

DiPlay already parses CarPlay turn guidance and lane guidance. A direct KX11 windshield renderer
can use Android's secondary-display window path, but it is not enabled yet. The parked display
probe established where the windshield strip appears, not where navigation can safely sit without
covering factory speed or safety information. A direct renderer needs an approved layout for the
exact firmware and a parked optical test. The existing secondary map overlay remains disabled.

## Product ownership and verification

DiPlay is the CarPlay product. Its call routing, native media metadata and controls, steering
input, startup, and direct windshield guidance must work in the `com.shihab.diplay` build before
they are called complete. Parsing a CarPlay message or finding an ECARX service does not establish
that the corresponding vehicle output works.

Monjaro Drive is intended to be a separate Starter Pack tweak app. Its current prototype still
embeds the DiPlay engine, so it does not yet meet that target. It must only advertise a tweak as
available when it implements a verified control, rather than offering a launcher button for
another APK.
The current dashboard, comfort and climate cards are capability placeholders, not working tweaks.

Current KX11 gaps: two-way calls and microphone quality, Geely's native media recognition,
duplicate Bluetooth call UI and ringing, steering Next selecting FM, and direct HUD guidance.
The HUD work begins with turns and lanes; a map view is a later, separate feature. Direct HUD
rendering needs a parked optical check for the exact firmware before it can be enabled.
