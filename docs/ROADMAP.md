# Roadmap

What is done, what comes next, and where each piece of work goes. Update this
when a phase lands. [ARCHITECTURE.md](ARCHITECTURE.md) explains the structure
this plan builds on.

## Done

**Phase 0: prototype.** Native MapLibre map with the base map, radar (coloured
on the phone), storms, mesocyclones, lightning, motion and the user's position;
a sheet with the nowcast and timeline playback.

**Phase 1: foundation.**
- Map, Alerts and Settings tabs in the redesign's blue theme.
- Koin, with one module per feature.
- Typed `AppSettings`, and a `TimelineState` that the map and the sheet share.
- A location provider with a permission flow on both platforms.
- Loading, error and offline states on the map.
- Strings in English and German.

## Next: phase 2, features in parallel

Each feature is its own branch off `feat/kmp_native_map` (later `main`) and its
own pull request. They can run at the same time; the conflict points are listed
below.

### a. Map features

- More layers and overlays (whatever the redesigned Android app has that this one lacks; see
  `docs/platform-parity.md` in meteocool/android).
- Adds files in `map/`, toggles as keys in `MapSettings.kt`, strings in `strings_map.xml`.
- Touches `MapScreen.kt` (the `rememberMapState` block) and `MapViewModel.kt` for new data.
- New endpoints go in `shared/api` with tests.

### b. Forecast sheet

- Radar product picker: extend `RadarProduct` in `shared/timeline/TimelineState.kt` (`hx`, `merged`, `dmax`,
  `colmax`, `echotop18/45/50`, `vil`, `cappi2/3/5/8km`) and make `MeteocoolApi.radarFrames()` take
  the product.
- A richer, draggable sheet matching the redesign.
- Works in `map/sheet/` and `strings_sheet.xml`. Touches the sheet's call site in `MapScreen.kt`.

### c. Alerts

- A real Alerts tab: places to watch, the alert list, an unread badge on `AlertsTabIcon`.
- Works in `alerts/` (screen, view model, `AlertsSettings`, `AlertsModule`) and `strings_alerts.xml`.
- Logic in a new `shared/alerts` with tests.
- One line in `di/AppModules.kt`.
- Push delivery needs `androidApp` (manifest, Firebase or similar) and Xcode capabilities. Agree
  the backend side with the maintainers first.

### d. Settings

- A real Settings tab: map, alert and widget preferences, about and licences.
- Reads the other features' `*Settings` keys. Works in `settings/` and `strings_settings.xml`.

### e. Widgets

- Android: a Glance widget in `androidApp` (manifest receiver, `androidApp/build.gradle.kts`).
- iOS: a WidgetKit extension target in `iosApp/iosApp.xcodeproj`.
- Both get their data through `shared`. The HTTP and settings wiring a widget needs may move from
  `composeApp/di` into `shared`.

### Expected conflict points

| File | Who touches it |
|---|---|
| `composeApp/.../di/AppModules.kt` | every feature with a Koin module (one line each) |
| `gradle/libs.versions.toml`, `composeApp/build.gradle.kts` | any new library |
| `composeApp/.../map/MapScreen.kt` | map features and forecast sheet |
| `composeApp/.../ui/shell/AppShell.kt` | only if a tab is added |
| `androidApp/src/main/AndroidManifest.xml`, `iosApp/iosApp.xcodeproj/project.pbxproj` | widgets, push |
| `THIRD_PARTY.md` | any new library or asset |
| `gradle.properties` (`app.versionName`) | every PR that ships app changes; rebase and recheck |

## Open from phase 1

- Drag the emulator and simulator screenshots into meteocool/mobile-native#1.
- Answers from the maintainers on the PR's questions: tile use and attribution, coloured or indexed radar tiles, rate limits.
- Check the German strings on a device, and tap through all tabs on iOS.
- Decide whether to trim the extra space below the iOS navigation bar.

## Later

- Release signing for Android and iOS, and store listings.
- CI: build, shared tests, and both apps.
- Radar archive and 3D view.
- Replacing the WebView Android app and the old iOS app in the stores.
