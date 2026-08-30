# Third-party components

AtlasMock's own source license has not yet been selected. Building or distributing the app still
requires compliance with the licenses and service policies of its direct and transitive
dependencies.

| Component | Purpose | Declared license |
| --- | --- | --- |
| AndroidX / Jetpack Compose / Material 3 | Android UI and lifecycle | Apache License 2.0 |
| Kotlin | Language and Gradle plugin | Apache License 2.0 |
| osmdroid 6.1.20 | OpenStreetMap view | Apache License 2.0 |
| Xposed API 82 (`compileOnly`) | LSPosed/Xposed hook API surface | Apache License 2.0 (Maven POM declaration) |

OpenStreetMap map data is © OpenStreetMap contributors and licensed under ODbL. The app displays
the required on-map attribution. Public tile and Nominatim endpoints have separate usage policies;
a public release with substantial traffic should use an appropriate hosted or self-hosted service.

Before release, generate a complete transitive dependency report and bundle all notices required by
the resolved artifacts. This file is an inventory aid, not a substitute for their license texts.
