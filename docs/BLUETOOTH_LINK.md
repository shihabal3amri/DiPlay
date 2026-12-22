# A head unit's own Bluetooth link (experimental)

Some head units run calls and music on the maker's own Bluetooth module. Android's Bluetooth is then off, missing, or reaches no phone, and wireless CarPlay cannot start: its first step is an iAP2 channel over Bluetooth. If software on the head unit can open that channel through the maker's module, a small separate app can hand it to DiPlay. DiPlay contains no code for any maker's module and does not ship such an app.

Off by default. Without the setting below, DiPlay uses Android's Bluetooth exactly as before. **Not tested on a car.**

## Setting it up

The setting names the link app's service. Writing it takes ADB or a system app, so an installed app cannot offer itself:

```
adb shell settings put global diplay_bluetooth_link com.example.link/com.example.link.LinkService
adb shell settings delete global diplay_bluetooth_link
```

The second command returns DiPlay to Android's Bluetooth. Name only an app you trust: the channel carries the car hotspot's name and password to the iPhone.

## What the link app provides

An exported service that DiPlay can bind by name, with an intent filter for `com.shihab.diplay.action.WIRELESS_BLUETOOTH_LINK`, implementing [IWirelessBluetoothLink.aidl](../shared/src/main/aidl/com/shilapi/xcertplay/transport/IWirelessBluetoothLink.aidl):

- `version()` returns 1.
- `localAddress()` returns the head unit's own Bluetooth address.
- `phoneAddresses()` and `phoneName(address)` list the iPhones it can reach now.
- `open(address)` opens the iAP2 channel and returns one end of a connected stream socket (`ParcelFileDescriptor.createSocketPair()`), not a pipe. The bytes are passed on unchanged in both directions. When DiPlay closes its end, the app closes the channel.

DiPlay binds the service for each call, and for `open` until the channel is closed. The app should check the caller's package and signature before it opens the channel.

DiPlay still does the iAP2 session, accessory authentication, hotspot and AirPlay. The link must open within 15 seconds. DiPlay does not look at Android's Bluetooth during such a start, so **Turn on Bluetooth automatically** has no effect. Features that look up the iPhone in Android's Bluetooth find nothing.
