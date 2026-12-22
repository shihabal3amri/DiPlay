# Initial UI and map appearance

Author: 寒叙 (@Hanxu4131). Updated for #1159.

## Current behavior

By default both the main and the cluster display declare four fields in `/info`, all `0`: `uiAppearanceMode`, `uiAppearanceSetting`, `mapAppearanceMode` and `mapAppearanceSetting`.
In Apple's CarPlay Simulator (CarPlaySDK) an appearance mode of `0` is Light and `1` is Dark, and an appearance setting of `0` is Automatic (`1` User Choice, `2` Always).
So each display is declared Light, with an automatic setting; earlier versions of this page called all four values "automatic".
Every release since 0.2.16 (#346) has done this for every car, and the default has not changed.
By default, runtime theme changes go only through `setNightMode`, with or without the fields; see "Per-display appearance updates" below for the opt-in that also updates the fields.

A driver can turn the declaration off: Settings → Advanced → Display (experimental) → **Tell the iPhone that CarPlay appearance is automatic (experimental)**.
With it off, the display entries carry no appearance fields, as in 0.2.15.
Other `/info` fields (audio formats, safe areas, corner masks) have changed since 0.2.15, so only the appearance part matches that release.
The setting applies at the next connection.

## Why there is a setting

The fields came from #346 (0.2.16).
寒叙 tested the local BYD CarPlay implementation on a 2023 BYD Tang DM-i Champion Edition, platform/controller 21.
There, `setNightMode` alone did not make CarPlay follow the head unit's light/dark changes, and CarPlay followed them after the four fields were added.
That was the source implementation's vehicle result, not a vehicle test of the upstream port, and it is not a claim of CarPlay Ultra support.

Three later reports say that CarPlay did not follow, or followed only in part, while the fields were declared:

- #1159, 2024 BYD Yuan Plus (ATTO 3), DiLink 4.0, iPhone 16 Pro Max on iOS 18.7.2.
  The reporter says 0.2.15 followed the head unit's automatic theme changes, and also followed manual light/dark switches made in daylight, including CarPlay's navigation screen and map.
  0.2.16 did not follow, and 0.2.22 still does not.
  In a 0.2.22 diagnostic report, DiPlay wrote `setNightMode` dark and light (`THEME_DIAGNOSTIC send … commandWritten=true`), and only DiPlay's own screens changed. Nothing inside CarPlay did.
  Between 0.2.15 and 0.2.16, these four fields are the only change in what DiPlay sends the iPhone about appearance, and `setNightMode` itself did not change.
  The 0.2.15 and 0.2.22 results were not taken back to back, so this points at the fields but does not prove they are the cause.
- #1021, Harman head unit, iPhone on iOS 26.1, DiPlay 0.2.21.
  There `setNightMode` did darken the map, and the rest of CarPlay followed the iPhone's clock.
  #1021 was never tested without the fields, so it shows neither that the fields block `setNightMode` nor that the iOS version is irrelevant.
- #675, Xpeng P7 (SA8295), iOS 18, DiPlay 0.2.18: CarPlay did not follow the head unit's day/night mode.
  There is no diagnostic report, so the head unit may simply not report the change. This is weak evidence.

On the other side, a driver with a workaround in #779 said on 2026-10-16, after 0.2.16 was out, that DiPlay's day/night switching worked.
They named neither the car nor the DiPlay version, and may have meant DiPlay's own screens.

So the fields are known to matter on one car and are suspected of doing harm on another, and nobody has compared the two states on the same car.
DiPlay cannot tell which cars need them: the Tang's platform is not detected, and there is not enough data to say whether the iOS version matters.
The default therefore stays as it was, and the setting lets a driver compare.

## Per-display appearance updates (#1445)

#1445: Fangchengbao Bao 5 (DiLink 5.0), iPhone 15 Pro Max, DiPlay 0.2.22. Since iOS 27.3, Apple Maps on the dashboard stays light while the main screen follows `setNightMode`.
On iOS 27.2 the dashboard map followed it, and a third-party map on the dashboard still does.
The report shows `setNightMode` written for both dark and light.

CarPlaySDK has two car commands that go with the four fields, built by `AirPlayReceiverSessionUIAppearanceUpdate` and `AirPlayReceiverSessionMapAppearanceUpdate`:
`{type: uiAppearanceUpdate | mapAppearanceUpdate, params: {uuid: <display>, appearanceMode, appearanceSetting}}`.
`setNightMode` has no display UUID.
Apple's WWDC23 session "Optimize CarPlay for vehicle systems" says that UI and map have separate appearance controls, and that a car showing CarPlay on the instrument cluster should give the appearance for each display.
The public iOS 27.3 beta 1 diff of `DashBoard` (591.6.1 → 592.7.0) adds an appearance per display (`ownAppearanceByDisplayID`; "latching the other displays to appearanceMode") and `DBInstrumentCluster environmentConfiguration:mapsAppearanceStyleDidChange:`, and drops the log line "DBInstrumentCluster updating map style".
That suggests the cluster now takes its map style from its own display's appearance.
DiPlay declares the cluster Light and never updates it, which would fit a dashboard map that stays light from iOS 27.3 on.
This is an inference from symbol names: nobody has tested it on a car.

An opt-in tries the fix: Settings → Advanced → Display (experimental) → **Send day or night to each screen (experimental)**, off by default, applied at the next connection.
With it on, while the declaration above is also on:

- `/info` declares mode `1` (Dark) for UI and map on both displays when DiPlay applies night at connection; in daylight `/info` is unchanged. The setting stays `0` (Automatic).
- Every `setNightMode` is followed by `uiAppearanceUpdate` and `mapAppearanceUpdate` for the main display and, when there is one, the cluster, with the same mode. A failed write leaves all of it pending until the event channel is ready again.
- The report shows `Display appearance updates: on`, `airplay /info appearance displays=… mode=… updates=true` and `airplay appearance updates mode=… displays=… written=n/n`. A written command is not proof that the iPhone applied it.

With the declaration off, no display declares an appearance, so the opt-in sends nothing extra.

## Still to test

None of this has been tested in a car.

- The Yuan Plus from #1159: with the setting on (the default), switch the head unit light → dark → light during a CarPlay session. Then turn the setting off, reconnect, and repeat. Note separately whether CarPlay's home screen, the navigation screen and the map follow. The `airplay /info displays=[…]` line of a diagnostic report shows whether the fields were sent.
- A Tang (platform 21): whether CarPlay still follows the head unit with the setting off.
- One car with iOS 26 (for example the #1021 setup): whether CarPlay follows with the setting off.
- Forced Day and Night modes and the instrument (cluster) display with the setting both on and off.
- #1445 (iOS 27.3): with "Send day or night to each screen" on, whether Apple Maps on the dashboard turns dark with CarPlay, and whether the main screen still follows. Then the same switch on the #1159 Yuan Plus, whose CarPlay did not follow `setNightMode` while the fields were declared.

Changing the default needs at least the Yuan Plus and a Tang to agree.

The four fields describe each display's initial UI and map appearance: Light, automatic, unless the per-display updates are on.
They are not a substitute for runtime theme updates, and a written `setNightMode` is not evidence that the iPhone applied it.
