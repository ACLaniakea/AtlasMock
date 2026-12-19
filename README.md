# AtlasMock

An independently written Android virtual-location debugger using Material Design 3,
OpenStreetMap, Root, and LSPosed.

[简体中文说明](README.zh-CN.md)

Licensed under [GPL-3.0-only](LICENSE).

> **Testing-only notice.** This project is for lawful, authorized device and application testing only.
> Do not use it to bypass access controls, misrepresent real-world activity, evade platform rules,
> or affect third-party services. You are solely responsible for complying with applicable law,
> service terms, and consent requirements.

The source is organized around an explicit Root boundary, reboot-volatile control state, LSPosed
location rewriting, fixed-location mode, and a time-stepped route engine. See
`INDEPENDENT_IMPLEMENTATION.md` for the implementation-separation audit and
`THIRD_PARTY_NOTICES.md` for the current dependency inventory.

Settings group Root and LSPosed status in one environment card (with a shortcut to this module's
scope settings), a background keep-alive & lock-in-recents guide tailored by OEM, and an About card
with GitHub Releases update checking, repository/issue links, open-source notices, and diagnostic
copying. Framework and permission status refresh when returning to the app.

## Features

- Fixed location and route simulation, plus **per-app independent rules** (`FIXED`, `ROUTE`, and `BYPASS`).
- Collapsible Material 3 **capsule floating overlay** with joystick, speed multipliers (`0.5×–2×`), quick saved locations, and automatic popup when launching configured apps.
- Per-caller system-service isolation for Wi-Fi (including Android 11–16 APEX `WifiServiceImpl`) and cell info (`com.android.phone`) using deep-cloned `Parcelable` responses.
- `WGS-84 / GCJ-02 / BD-09` datum conversion and optional output offset, plus GPX import/export with route distance and duration estimates.
- Concurrent indoor real-location lookup (`FUSED` / `NETWORK` / `GPS`) inside the AtlasMock map, with self-bypass so AtlasMock always displays the device's real location.
- Power and thermal optimizations: compact single-`setprop` `debug.atlasmock.pos` ticks, idle `su` cleanup, adaptive demand-driven schedulers, UID/state caching, and memoized map redraws.

Pages, map markers, and the route overlay share complete Material 3 light/dark color
schemes, including wallpaper-derived dynamic colors when Monet is enabled.

## Build

Requirements: JDK 17, Android SDK 35, and an internet connection for Gradle dependencies.

```shell
./gradlew assembleDebug
```

## Device setup

1. Install the APK on a rooted device with LSPosed.
2. Enable AtlasMock in LSPosed. Select **System Framework** (`android`) and **Phone Services** (`com.android.phone`) as the recommended minimum scope; add an individual target app if its client-side fused location wrapper or motion sensors also need interception.
3. Reboot or restart the selected scopes.
4. Open AtlasMock, grant Root, notification, and overlay access, choose a point/route or configure per-app rules, and start simulation.

The control properties intentionally disappear after reboot. AtlasMock marks rewritten locations
with the `atlasmock.active` extra; it does not implement mock-detection concealment.

## Disclaimer

AtlasMock is provided **as is**, without warranty of any kind. It is a debugging and test tool,
not a guarantee that any app, service, device, or platform will accept simulated data. Use only on
devices and software you own or are explicitly authorized to test. See [DISCLAIMER.md](DISCLAIMER.md).

## Simulation modes

- General: advances route coordinates at a selectable speed from `0` to `1000 km/h` and does not
  synthesize step events.
- Walking/running: uses a pace from `2` to `20 min/km`, derives a reasonable cadence, and generates
  step-counter, step-detector, accelerometer, linear-acceleration, and gyroscope state. Optional
  natural variation introduces small, continuous position and cadence changes.

When enabled, system-side delivery hooks rewrite GPS, network, passive, and fused `LocationResult`
objects before clients receive them. GNSS callbacks can be populated with synthetic GPS, BeiDou,
and Galileo satellite state. Motion-sensor synthesis requires the target app itself to be included
in the LSPosed scope.
