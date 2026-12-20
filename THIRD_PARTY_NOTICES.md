# Third-party components

AtlasMock is licensed under **GPL-3.0-only** (see [LICENSE](LICENSE)). Building or distributing the
app also requires compliance with the licenses and service policies of its direct and transitive
dependencies.

## Dependencies

| Component | Purpose | Declared license |
| --- | --- | --- |
| AndroidX / Jetpack Compose / Material 3 | Android UI and lifecycle | Apache License 2.0 |
| Kotlin | Language and Gradle plugin | Apache License 2.0 |
| osmdroid 6.1.20 | OpenStreetMap view | Apache License 2.0 |
| OkHttp 4.12.0 | WebDAV cloud sync HTTP client | Apache License 2.0 |
| AndroidX Biometric 1.1.0 | Biometric / device-credential app lock | Apache License 2.0 |
| Xposed API 82 (`compileOnly`) | LSPosed/Xposed hook API surface | Apache License 2.0 (Maven POM declaration) |
| JUnit 4.13.2 (`testImplementation`) | Unit testing | Eclipse Public License 1.0 |
| org.json 20240303 (`testImplementation`) | Pure-JVM JSON unit testing | The JSON License |

## External online services

These endpoints are contacted only when triggered by corresponding features or user actions:

| Service | Purpose | Notes |
| --- | --- | --- |
| OpenStreetMap tiles | Base map rendering | © OpenStreetMap contributors (ODbL); on-map attribution displayed |
| Nominatim | Place search and reverse geocoding | Subject to public usage policy |
| Open-Elevation / terrain API | Route and fixed-point altitude lookup | Falls back to configured default altitude on error |
| IP geolocation fallback (`IpLocationLookup`) | Optional indoor real-location fallback inside AtlasMock map | Used only when OS location providers return `null` |
| GitHub Releases API | Manual update check from Settings → About | Queries `releases/latest` on user request |
| User-configured WebDAV server | Optional cloud sync of settings, points, routes, and rules | HTTPS enforced by default (LAN HTTP opt-in only); optional E2EE (`PBKDF2WithHmacSHA256` + `AES-256-GCM`) |

Public tile, search, and elevation endpoints have separate usage policies; a high-traffic public
distribution should use an appropriate hosted or self-hosted service.

Before distributing release builds publicly, generate a complete transitive dependency report and
bundle all notices required by the resolved artifacts. This file is an inventory aid, not a
substitute for full license texts.
