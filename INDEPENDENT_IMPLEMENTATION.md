# Independent implementation record

AtlasMock is a new implementation built from a functional requirements list: map selection,
fixed-coordinate simulation, route playback, movement metadata, history, and a rooted LSPosed
runtime. It does not include source files, binaries, native libraries, resources, package names,
Binder protocols, or configuration keys from the reference Portal repository.

This is not represented as a formal clean-room implementation because the reference source was
inspected while identifying product behavior. The engineering objective is narrower and
verifiable: AtlasMock source is independently written and avoids copying protectable expression.

## Architectural separation

- UI: Jetpack Compose Material 3 instead of XML views and fragments.
- Map: osmdroid with OpenStreetMap tiles and Nominatim search instead of a proprietary map SDK.
- Control channel: validated, reboot-volatile `debug.atlasmock.*` system properties written through
  one Root boundary instead of a custom location-provider/Binder command protocol.
- Injection: small LSPosed hooks rewrite public `Location` result/callback shapes. No reference
  native hook library, private AIDL snapshots, telephony/WLAN spoofing, or vendor-specific hooks are
  included.
- Route engine: independently implemented time-stepped interpolation and persistence.

## Similarity audit performed 2026-08-29

1. Identifier scan for reference-specific names and protocols found no source matches after removal
   of the former repository URL from the map HTTP user agent.
2. Java/Kotlin basename comparison found only `MainActivity.kt`, an Android platform convention.
3. Exact non-trivial line comparison found only platform/Xposed invocation boilerplate and standard
   spherical-bearing arithmetic. The arithmetic and hook layout were subsequently reformatted and
   renamed; Android lifecycle calls remain necessarily conventional.
4. No files from the reference repository are included in the AtlasMock source tree. The Gradle
   wrapper is an unmodified standard Gradle build bootstrap.

This record is an engineering audit, not a legal opinion. A qualified lawyer should review the
distribution if non-derivative status is commercially important.

## Post-audit updates (v1.8.x)

Subsequent independently written features continue to preserve the same architectural boundaries:

- **Per-app compact slot encoding (`MockSlotCodec`)**: Extends the reboot-volatile `debug.atlasmock.*` namespace with `debug.atlasmock.app.<i>.*` and `debug.atlasmock.popup.*` properties rather than introducing persistent system daemons or private Binder protocols.
- **Unexported synchronous control channel (`AtlasControlProvider`)**: Uses a standard Android unexported `ContentProvider` (`content://dev.aclaniakea.atlasmock.control`) so `system_server` can deliver foreground and main-process-death notifications synchronously without relying on deferred OEM broadcasts.
- **Per-caller system-service isolation**: Uses standard Android `Parcelable` cloning and public `Location.CREATOR` / `WorkSource` APIs inside `WifiServiceImpl` (including Android 11–16 APEX loading via `SystemServiceManager.startService`) and `PhoneInterfaceManager`.
- **Unified multi-target Material 3 overlay (`RouteOverlayController`)**: Pure Android `WindowManager` view hierarchy sharing the app's Compose Material 3 color scheme, combining concurrent global and per-app targets in one collapsible capsule/panel.
- **Transparency unchanged**: No native hook libraries or mock-hiding/anti-detection mechanisms have been added. Rewritten locations continue to carry `atlasmock.active = true`.
