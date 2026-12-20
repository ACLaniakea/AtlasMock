# Changelog / 更新日志

## Versioning Convention / 版本号规范

AtlasMock follows Semantic Versioning (`vX.Y.Z`) with monotonically increasing Android `versionCode`:

- **Stable releases (`vX.Y.Z`) / 正式版**：Verified builds published as normal GitHub Releases (e.g., `v1.8.0`, `v1.8.1`). Published tags are never force-overwritten. The in-app update checker queries `/releases/latest` and only notifies for stable releases.
- **Pre-releases (`vX.Y.Z-beta.N`) / 测试版**：Any tag containing `-` is automatically marked as a GitHub **Pre-release** by `.github/workflows/release.yml` so testers can evaluate fixes without interrupting stable users. Once verified on-device, the build is promoted to `vX.Y.Z`.
- **Reboot notice / 重启提示**：Updates that change `system_server` hooks (such as `ForegroundAppHook` or `SystemLocationDeliveryHook`) require **rebooting the device once** so LSPosed reloads the updated module.

---

## Unreleased / 开发中（`1.8.1-beta.2`, `versionCode 33`）

> 提示：为放缓版本号增长节奏，本阶段改动先合并在 `1.8.1-beta.2` 开发构建并直接提交到 `main`，待实机集中验证后再统一打正式版标签。

### Added / 新增
- **WebDAV cloud sync with optional E2EE / WebDAV 云同步与可选端到端加密**：
  - Syncs `history`, `routes`, `appRules`, and app/Hook/theme `settings` (excluding WebDAV credentials and runtime properties) via `OkHttp 4.12.0` (`WebDavClient`, `WebDavSyncManager`, `SyncSnapshotCodec`, `WebDavCard`).
  - Supports presets (`坚果云` / `Nextcloud` / `自定义`), connection test with auto `MKCOL`, manual upload/restore with **Smart Merge** vs **Overwrite Local** preview dialog, and optional 5-second debounced auto-upload after edits.
  - Enforces HTTPS by default with an opt-in **Allow LAN HTTP** switch strictly restricted to RFC1918 / loopback / link-local / `.local` / `.lan` / single-label hosts.
  - Optional sync passphrase encrypts cloud backups with `PBKDF2WithHmacSHA256` (120,000 iterations) + `AES-256-GCM` (`SyncCrypto`, envelope `atlasmock-e2ee-v1`), including one-tap random passphrase generation and copy.
- **Local Keystore encrypted storage / 本机 Keystore 加密存储**：
  - Encrypts `atlas_mock_data` (`history`, `routes`, `app_rules`) and stored WebDAV password/passphrase at rest using an Android Keystore `AES-256-GCM` key (`LocalCryptoVault`, `enc:v1:` prefix) with seamless automatic migration from legacy plaintext preferences.
  - Sets `android:allowBackup="false"` in `AndroidManifest.xml`.
- **Biometric app lock & privacy controls / 生物识别应用锁与隐私保护**：
  - Adds `BiometricPrompt` lock screen supporting `BIOMETRIC_STRONG | BIOMETRIC_WEAK | DEVICE_CREDENTIAL`, configurable auto-lock delay (`立即` / `1 分钟` / `5 分钟`), biometric verification required before toggling the lock, and optional `FLAG_SECURE` screenshot/recents blocking (`SecurityCard`, `BiometricAuthHelper`, `SecurityPreferences`).
- **Unit tests / 单元测试**：Added `SyncCryptoTest`, `SyncSnapshotCodecTest`, and `WebDavClientTest`.

---

## v1.8.1-beta.1 — 2026-12-20 (Pre-release / 测试版, `versionCode 32`)

### Added / 新增
- **Unified multi-target floating overlay / 多路线统一悬浮窗**：Merges concurrent global and per-app route/fixed simulations into a single Material 3 overlay (`RouteOverlayController`, `LocationSimulationService`).
  - Collapsed capsule shows a compact target count badge (tap to cycle between active targets).
  - Expanded panel displays horizontally scrollable target tabs with live running status dots.
  - Clicking Stop / 结束 stops only the currently selected target while keeping other active targets open.
- **Pre-release CI automation / 预发布标签自动化**：`.github/workflows/release.yml` now detects `-*` tags and automatically sets `prerelease: true` on GitHub Releases.

### Changed / 变更
- **Overlay lifecycle on app switch / 切后台保持弹窗与手动关闭**：Switching away from a target app no longer hides its floating overlay; both the overlay and simulation stay active until the user closes the overlay or stops that target. Regardless of whether the user previously opened or closed the overlay manually, the next entry into a configured target app automatically pops it up again.
- **Auto-stop on target main process death / 目标应用主进程被杀自动关闭**：Hooks `ActivityManagerService.cleanUpApplicationRecordLocked` (filtering out `:child` processes and `restarting == true` hot restarts) so killing a configured target app stops its simulation and removes its overlay tab.

### Fixed / 修复
- **Android 12–16 foreground detection / 修复 Android 12–16 前台识别失效**：Added hooks for `ActivityTaskManagerService.setLastResumedActivityUncheckLocked` and `ActivityRecord.onTopResumedActivityChanged(true)`, and removed false-trigger-prone `ActivityRecord.setState("RESUMED")` hooks while ignoring transient system/permission overlays.
- **OEM background broadcast deferral / 修复 ColorOS Hans 冻结导致弹窗不灵敏**：Added unexported synchronous `AtlasControlProvider` (`content://dev.aclaniakea.atlasmock.control`) so `system_server` wakes and notifies AtlasMock directly via Binder RPC instead of relying on broadcasts deferred by `DEFER_BY_OPLUS SUB_REASON: FROZEN` or blocked duplicate external `startForegroundService` calls.
- **Cold-start slot preservation & overlay state cleanup / 修复冷启动覆盖槽位与失败状态残留**：Hydrates `appSessions` from saved rules on cold start so preparing a route does not wipe other enabled per-app slots; tracks `RouteOverlayController.isShowing` so failed `show()` calls do not leak `overlay` / `overlayTargetKey` or block retries.

---

## v1.8.0 — 2026-12-20 (`versionCode 31`)

### Added / 新增
- **Per-app independent mock rules / 分应用独立模拟**：Configure `FIXED`, `ROUTE`, or `BYPASS` rules per package using compact (`<=91`-char) reboot-volatile `debug.atlasmock.app.*` slot properties (`MockSlotCodec`, `AppRulesPage`). Fixed and bypass rules remain active without requiring background app residency.
- **Collapsible Material 3 capsule overlay / 可折叠胶囊悬浮窗**：Compact capsule ↔ expanded panel with directional joystick, speed multipliers (`0.5×–2×`), quick saved-location chips, theme/Monet sync, and per-app popup-on-open (`RouteOverlayController`).
- **System-service radio isolation / 系统层 Wi-Fi 与基站隔离**：Per-caller deep-cloned `Parcelable` isolation for Wi-Fi (including Android 11–16 Mainline APEX `WifiServiceImpl` via `SystemServiceManager.startService` hook) and cell info (`com.android.phone`).
- **Coordinate datum conversion & GPX / 坐标系转换与 GPX 导入导出**：Supports `WGS-84 / GCJ-02 / BD-09` conversion, optional output offset, and GPX import/export with route distance and duration estimates (`CoordinateTransform`, `GpxCodec`).
- **OEM keep-alive guide, About & Update checker / 保活向导、关于与检查更新**：OEM-aware battery optimization / auto-launch / lock-in-recents guide (full-width stacked action buttons), About card with open-source notices, one-tap diagnostics copy, and GitHub Releases update checking (`BackgroundGuideCard`, `AboutCard`, `UpdateChecker`).
- **Automated release workflow / 自动发布流水线**：Added `.github/workflows/release.yml` to run JDK 17 unit tests, build `app-debug.apk`, and publish GitHub Releases on `v*` tag pushes.

### Fixed / 修复
- **Fused location client support / 融合定位与 `WorkSource` 兼容**：Added `Location.CREATOR.createFromParcel` and `CallerIdentityResolver` `WorkSource` resolution so obfuscated GMS fused clients receive the correct per-app coordinates.
- **Android 16 abstract method hook crash / 修复抽象方法 Hook 崩溃**：Filtered out abstract, native, synthetic, and bridge methods via `HookSupport.hookConcreteMethods`.
- **Indoor real-location lookup / 修复室内无法定位自身真实位置**：Used separate `CancellationSignal` instances per provider (`FUSED` / `NETWORK` / `GPS`), `QUALITY_HIGH_ACCURACY`, IP geolocation fallback (`IpLocationLookup`), and `SELF_PACKAGE` bypass so AtlasMock always displays the device's real position.
- **UI button truncation / 修复保活按钮文字显示不全**：Stacked action buttons full-width in `BackgroundGuideCard`.

### Performance / 性能与功耗优化
- Single-`setprop` `debug.atlasmock.pos` ticks, stdout/stderr redirect to `/dev/null` in `RootBridge`, and automatic idle `su` shell cleanup.
- Adaptive demand-driven schedulers skipping `PASSIVE`, inactive, and screen-off stationary pushes.
- UID and state TTL caches, memoized map redraws in `AtlasMap`, and skipping duplicate client hooks when `param.processName == "system"`.

---

## v1.7.0 — 2026-08-30

- Initial public release under `GPL-3.0-only`.
- Material Design 3 Jetpack Compose UI with light/dark/system themes, Monet dynamic colors, and Chinese/English/system language options.
- OpenStreetMap view with Nominatim search, satellite layer toggle, history/saved routes, and terrain elevation lookup with fallback altitude.
- Fixed location and time-stepped route engine (`General` `0–1000 km/h` and `Walking/Running` `2–20 min/km` with optional natural variation).
- LSPosed hooks for location delivery, GNSS satellite synthesis, and motion sensors (step counter/detector, accelerometer, linear acceleration, gyroscope), marking rewritten locations with `atlasmock.active = true`.
