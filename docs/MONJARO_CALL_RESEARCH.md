# Monjaro CarPlay call research

Checked public Geely/KX11 forks and upstream DiPlay notes on 2026-12-07. No public project
contains a proven, drop-in fix for a Geely KX11 running Android 9 with the exact dual-routing
conflict seen in this car. The useful parts are below and are now reflected in DiPlay.

## Public implementations checked

- [DiPlay-GeeLy](https://github.com/tianwenbro/DiPlay-GeeLy) is a KX11-oriented fork with a
  vehicle bridge, steering controls and HUD work. Its published validation is KX11_A2 on
  Android 11, so it is a reference rather than a binary to install on this Android 9 unit.
- [GeePlay release notes](https://github.com/lllhys/GeePlay/blob/geely/main/docs/RELEASE-NOTES-0.2.18.md)
  document Geely/Lynk wheel-media/Siri routing and an experimental phone-audio path. The notes
  explicitly limit the measured call behavior to another head unit, so they do not establish a
  Monjaro call fix.
- [DiPlay 0.2.22 notes](https://github.com/shihabal3amri/DiPlay/blob/main/docs/RELEASE-NOTES-0.2.22.md)
  report a Geely Monjaro wired-call improvement at 32 kHz. That is not a wireless-call recipe.
- [BYD/navigation notes](https://github.com/shihabal3amri/DiPlay/blob/main/docs/BYD_NAVIGATION.md)
  are the clearest audio constraint: wired Geely calls can be stable at the call's negotiated
  rate (observed 32 kHz), while wireless sessions must keep the normal 48 kHz Opus offer. A
  PCM-only wireless call offer caused the iPhone not to open a CarPlay audio stream.
- [open-headunit issue 1363](https://githubhelp.com/andreknieriem/open-headunit/issues/1363)
  confirms that KX11 Android 9 can use the car's own Bluetooth HFP for Android Auto calls. It
  does not provide a supported CarPlay audio API and helps explain why Geely's internal HFP and
  DiPlay can compete for the same call.

## Changes in this checkout

- `GeelyFactoryCarPlay` reads only public `ManufacturerInfo` and `AudioAttrs` from
  `/vendor/etc/carplay/carplay_config.json`. It never reads certificates, accessory identities,
  or authentication material.
- The microphone path tries a public factory CarPlay source hint first and falls back to DiPlay's
  existing ECARX/Android sources if the HAL rejects it. This is deliberately a runtime fallback,
  not a private-interface dependency.
- Wireless calls continue to use the existing 48 kHz/Opus negotiation; the wired 32 kHz lesson
  is not copied into wireless mode.
- Existing Wi-Fi can now be device-managed: selecting that mode uses the station Wi-Fi already
  active in Android settings and stores neither its SSID nor password. The manual-details dialog
  remains available as a fallback.

## What remains car-side

The stock Geely Bluetooth phone profile can still win or duplicate call ownership. A real parked
call test on the KX11 is required to decide whether the public factory source hint selects the
same microphone route as the factory app. Native media recognition and second-screen projection
are separate factory-service integration problems; this change does not claim that DiPlay is now
recognized by the stock media app.
