# AtlasMock

An independently written Android virtual-location debugger built with Material Design 3,
OpenStreetMap, Root, and LSPosed.

[简体中文说明](README.zh-CN.md) · [Changelog](CHANGELOG.md) · [GitHub Releases](https://github.com/ACLaniakea/AtlasMock/releases)

Licensed under [GPL-3.0-only](LICENSE).

> **Testing-only notice.** This project is for lawful, authorized device and application testing only.
> Do not use it to bypass access controls, misrepresent real-world activity, evade platform rules,
> or affect third-party services. You are solely responsible for complying with applicable law,
> service terms, and consent requirements.

## Features

### Core & Per-App Simulation
- **Global fixed location and route playback**: Supports General mode (`0–1000 km/h` with bike, car, train, and plane presets) and Walking/Running mode (`2–20 min/km` with derived cadence and synthetic motion sensors), plus optional natural variation.
- **Per-app independent rules**: Configure `FIXED`, `ROUTE`, or `BYPASS` rules per package without affecting other apps. Fixed and bypass rules are stored in reboot-volatile `debug.atlasmock.app.*` properties and work without background app residency.

### Unified Multi-Route Floating Overlay & Lifecycle
- **Material 3 capsule overlay**: Collapses into a compact capsule with a target count badge (tap to cycle active targets) and expands into a control panel with horizontally scrollable target tabs (live running dots), directional joystick, speed multipliers (`0.5×–2×`), prepare/start/pause/stop controls, and quick saved locations.
- **Unified multi-route management**: Concurrent global and per-app route simulations (plus the currently opened target app) share one overlay window. Stopping a target removes only that tab while keeping other active simulations open.
- **Target-app lifecycle**:
  - Automatically pops up when opening a configured target app, regardless of whether the overlay was previously opened or closed manually.
  - Stays open when backgrounding the target app so the user controls dismissal manually while simulation keeps running.
  - Monitors target-app main process death (ignoring `:child` processes and hot restarts) to automatically stop that target's simulation and remove its overlay tab.
- **OEM-resilient synchronous IPC**: Uses an unexported `AtlasControlProvider` Binder channel so OEM background freezers (e.g., ColorOS Hans) cannot defer or drop foreground and process-death notifications.

### System-Level Isolation & Compatibility
- **Per-caller Wi-Fi & cell isolation**: Deep-clones `Parcelable` responses in system services, supporting Android 11–16 Mainline APEX `WifiServiceImpl`, `com.android.phone` cell info, `Location.CREATOR`, and `WorkSource` fused-location resolution.
- **Android 12–16 compatibility**: Hooks `setLastResumedActivityUncheckLocked` and `onTopResumedActivityChanged` for top-app tracking and filters out abstract/native/bridge methods before hooking.

### Map, Datum & GPX Tools
- OpenStreetMap view, Nominatim search, satellite layer toggle, and terrain elevation lookup with fallback altitude.
- `WGS-84 / GCJ-02 / BD-09` datum conversion and optional output offset.
- GPX import/export with route distance and estimated duration.
- Concurrent indoor real-location lookup (`FUSED` / `NETWORK` / `GPS` with separate `CancellationSignal`s) and IP geolocation fallback inside AtlasMock, with self-bypass so AtlasMock always displays the device's real location.

### Power & Thermal Optimizations
- Single-`setprop` compact `debug.atlasmock.pos` ticks, `/dev/null` child output redirection, and idle `su` shell cleanup.
- Adaptive demand-driven schedulers (skipping `PASSIVE`, inactive, and screen-off stationary pushes), UID/state TTL caches, memoized map redraws, and skipping duplicate client hooks inside the shared `system` process.

### Cloud Sync & Local Security
- **WebDAV cloud sync with optional E2EE**: Syncs saved points, routes, per-app rules, and app/Hook/theme settings (excluding credentials) with Jianguoyun, Nextcloud, AList, or NAS servers. Supports automatic `MKCOL`, **Smart Merge / Overwrite** restore preview, optional 5s debounced auto-upload, HTTPS-by-default with LAN-only HTTP opt-in, and optional `PBKDF2WithHmacSHA256` + `AES-256-GCM` E2EE sync passphrase.
- **Local Keystore encryption & biometric lock**: Encrypts local data and WebDAV credentials at rest via Android Keystore `AES-256-GCM` (auto-migrating legacy plaintext, `allowBackup="false"`), with optional `BiometricPrompt` app lock (configurable timeout) and `FLAG_SECURE` screenshot/recents protection.

### UI, Keep-Alive & Updates
- Complete Material 3 light/dark/system color schemes with optional Monet dynamic colors and Chinese/English/system language selection.
- Settings include a unified Root/LSPosed environment card (with scope shortcut), an OEM-tailored background keep-alive & lock-in-recents guide, an About card with open-source notices, one-tap diagnostics copy, and GitHub Releases update checking.

## Build

Requirements: JDK 17+, Android SDK 35, and an internet connection for Gradle dependencies.

```shell
./gradlew testDebugUnitTest assembleDebug
```

Debug APK output: `app/build/outputs/apk/debug/app-debug.apk`

## Device setup

1. Install the APK on a rooted device with LSPosed.
2. Enable AtlasMock in LSPosed. Select **System Framework** (`android`) and **Phone Services** (`com.android.phone`) as the recommended minimum scope; add an individual target app if its client-side fused location wrapper or motion sensors also need interception.
3. **Reboot the device** (required whenever updating `system_server` hooks so LSPosed loads the new code).
4. Open AtlasMock, grant Root, notification, and overlay access, follow the background keep-alive guide if needed, and start a global simulation or configure per-app rules.

Control properties intentionally disappear after reboot under `debug.atlasmock.*`. AtlasMock marks rewritten locations with the `atlasmock.active` extra; it does not implement mock-detection concealment.

## Simulation modes

- **General**: Advances route coordinates at a selectable speed from `0` to `1000 km/h` and does not synthesize step events.
- **Walking/running**: Uses a pace from `2` to `20 min/km`, derives a reasonable cadence, and synthesizes step-counter, step-detector, accelerometer, linear-acceleration, and gyroscope state.
- **Natural variation**: Enabled by default to introduce small, continuous position and cadence changes; configurable in Settings.

Motion-sensor synthesis requires the target app itself to be included in the LSPosed scope.

## Versioning & Releases

- **Stable (`vX.Y.Z`)**: Verified builds published as normal GitHub Releases. Published tags are never force-overwritten, and the in-app updater notifies only for stable releases.
- **Pre-release (`vX.Y.Z-beta.N`)**: Any tag containing `-` is automatically published as a GitHub **Pre-release** by `.github/workflows/release.yml` for field testing.
- See [CHANGELOG.md](CHANGELOG.md) for detailed release notes and fixes.

## Notices & Disclaimer

- Disclaimer: [DISCLAIMER.md](DISCLAIMER.md)
- Implementation audit: [INDEPENDENT_IMPLEMENTATION.md](INDEPENDENT_IMPLEMENTATION.md)
- Third-party components & services: [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)

AtlasMock is provided **as is**, without warranty of any kind. It is a debugging and test tool, not a guarantee that any app, service, device, or platform will accept simulated data.
