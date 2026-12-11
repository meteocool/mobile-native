# Third-party material

The app's own code is AGPL-3.0 (see [LICENSE](LICENSE)). The material below is
bundled with the app or linked into it, and stays under its authors' licences.

## Bundled files

| What | Where | Licence |
|---|---|---|
| Noto Sans Regular and Medium, as MapLibre SDF glyph ranges rendered by [Protomaps basemaps-assets](https://github.com/protomaps/basemaps-assets) | `composeApp/src/commonMain/composeResources/files/glyphs/` | [SIL Open Font License 1.1](https://openfontlicense.org/open-font-license-official-text/), Copyright 2022 The Noto Project Authors. See `NOTICE.txt` there. |
| The app icon (the meteocool cloud), artwork designed by [Freepik](https://www.freepik.com) as used in [meteocool/android](https://github.com/meteocool/android) | `androidApp/src/main/res/drawable*/ic_launcher_*.xml`, `androidApp/src/main/res/values*/ic_launcher_background.xml`, `androidApp/src/main/res/mipmap-anydpi/`, `iosApp/iosApp/Assets.xcassets/AppIcon.appiconset/`, `iosApp/MeteocoolWidget/Assets.xcassets/AppIcon.appiconset/` | Freepik licence, attribution required. Credited in the app under Settings → Licences. |
| Navigation and alert icons (map, alerts, settings, back, mute), from [Material Symbols](https://github.com/google/material-design-icons) as used in the redesigned meteocool Android app | `composeApp/src/commonMain/composeResources/drawable/` | Apache 2.0 |

## Libraries linked into the app

| Library | Licence |
|---|---|
| [MapLibre Native](https://github.com/maplibre/maplibre-native), through [maplibre-native-ffi](https://github.com/maplibre/maplibre-native-ffi) (OpenGL runtime on Android, Metal runtime on iOS) | BSD 2-Clause |
| [MapLibre Compose](https://github.com/maplibre/maplibre-compose) | BSD 3-Clause |
| [Protomaps basemaps](https://github.com/protomaps/basemaps): the vector tile schema and the map style the base map is drawn after | BSD 3-Clause |
| [Compose Multiplatform](https://github.com/JetBrains/compose-multiplatform), AndroidX Core, Activity, Lifecycle, Glance and WorkManager | Apache 2.0 |
| [Kotlin standard library, kotlinx.coroutines, kotlinx.serialization, kotlinx-io](https://github.com/Kotlin) | Apache 2.0 |
| [Ktor client](https://github.com/ktorio/ktor), with the OkHttp engine on Android and the Darwin engine on iOS | Apache 2.0 |
| [OkHttp](https://github.com/square/okhttp) and [Okio](https://github.com/square/okio) | Apache 2.0 |
| [Koin](https://github.com/InsertKoinIO/koin) | Apache 2.0 |
| [Multiplatform Settings](https://github.com/russhwolf/multiplatform-settings) | Apache 2.0 |

MapLibre Native bundles further open-source components (ICU among them) under
their own permissive licences; their notices ship inside the MapLibre packages.

## Map data

The base map and radar tiles come from the meteocool backend at runtime and are
not part of this repository. Base map data © [OpenStreetMap](https://www.openstreetmap.org/copyright)
contributors, under the ODbL.
