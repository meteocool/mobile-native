# Architecture

How the app is put together, and where a new feature's code, settings, strings
and state go. Read this before adding a feature; keep it current when the
structure changes.

## Modules

| Module | What it holds | Rule |
|---|---|---|
| `shared` | API clients, radar colouring, forecast, overlay GeoJSON, settings storage, the shared timeline | Pure Kotlin, no Android or iOS APIs. Tested on the JVM and the iOS simulator. |
| `composeApp` | All UI, in Compose Multiplatform, and the platform glue it needs (location, PNG decoding) | Platform code only in `androidMain` / `iosMain`, and only where there is no common API. |
| `androidApp` | Manifest and `MainActivity` | Starts Koin and shows `App()`. Nothing else. |
| `iosApp` | Xcode host project | `MainViewController()` starts Koin and shows `App()`. Swift stays minimal. |

Logic that can be tested without a screen goes in `shared`; `composeApp` turns
it into UI.

## Packages

`composeApp` (`com.meteocool.app`) has one package per feature, plus a few
shared ones:

| Package | Contents |
|---|---|
| `App.kt` | Theme around the shell. |
| `di` | `AppModules.kt`: the core Koin module and the list of feature modules; `initKoin`. Platform modules in `androidMain`/`iosMain` (`PlatformModule.*.kt`). |
| `ui.theme` | `MeteocoolTheme`: the redesigned Android app's colours (blue accent `#2A6FC4`, dark `#A9C7FF`). |
| `ui.shell` | `AppShell`: the `Tab` enum, bottom navigation, which screen each tab shows. |
| `core.location` | `LocationProvider` (permission and position as `StateFlow`s) and `rememberLocationPermissionRequest`; actuals per platform. |
| `map` | `MapScreen`, `MapViewModel` (polling, loading/error/offline status), `MapLayers`, `MapStyle`, `MapResources`, `MapSettings`, `MapModule`. |
| `map.sheet` | `ForecastSheet`, collapsible: nowcast headline, rain chart that scrubs the timeline, play and live pill, legend, overlay chips. `ForecastSheetViewModel` fetches the forecast for the device's place. |
| `alerts` | `AlertsScreen`, `AlertsTabIcon` (the tab's icon, so alerts can badge it). |
| `settings` | `SettingsScreen` (theme, units, map options, alerts link, data sources, licences, about), `Credits`, `AppVersion`. |
| `widget` | `WidgetLocationSync`: hands the app's position to the home-screen widgets. |

`shared` (`com.meteocool.shared`): `api`, `radar`, `forecast`, `overlays`,
`settings`, `timeline`, `units` (`RainRate`), `widget` (`NowcastLoader`,
`WidgetNowcast`, `WidgetSettings`; `WidgetBridge` for Swift in `iosMain`).
`SharedServices` builds the HTTP client, API and settings without Koin, for
the widgets, which run without the app.

## Home-screen widgets

Both widgets show the same nowcast, computed in `shared/widget`:

- Android: `androidApp/.../widget`, a Glance `NowcastWidget` with its receiver in
  the manifest. It refreshes every 30 minutes, on its refresh button and when
  the app goes to the background.
- iOS: the `MeteocoolWidget` WidgetKit extension in `iosApp/MeteocoolWidget`,
  linking the `MeteocoolShared` framework from `:shared`. The app reloads its
  timelines when it goes to the background.

The position comes from the system when the widget may ask for it, else from
the last fix the app saved (`WidgetSettings`). On iOS the app and the extension
share it through the App Group `group.com.meteocool.mobile`.

## Dependency injection

Koin. `di/AppModules.kt` declares `coreModule` (HttpClient, `MeteocoolApi`,
`AppSettings`, `TimelineState`) and the list `appModules`, one line per feature.
Each feature declares its own module in its own package (`map/MapModule.kt`).
What only a platform can build (`LocationProvider`) comes from the platform
module that `MainActivity` / `MainViewController` hand to `initKoin`.

Screens get their view model with `koinViewModel()` and singletons with
`koinInject()`.

## Settings

`AppSettings` in `shared/settings` stores typed `SettingKey`s on
multiplatform-settings (SharedPreferences on Android, NSUserDefaults on iOS).
`observe(key)` gives a `StateFlow` that updates on every write through
`AppSettings`.

Each feature declares its keys in its own file, named `<feature>.<name>`:

```kotlin
object MapSettings {
    val STORMS = SettingKey.boolean("map.overlay.storms", true)
}
```

Never reuse a key name with a different type. Renaming a key loses the stored
value; keep the old name or migrate it.

## Shared state

`TimelineState` in `shared/timeline` is the one timeline the map and the
forecast sheet share: the radar frames, the selected step (null follows the
newest observation), playback, and the radar product. The map view model feeds
it frames; the sheet drives it; the map draws `shown`. It is a Koin singleton,
so a widget or another screen can read the same state.

State only one screen needs stays in that screen's view model.

## Strings

Compose Multiplatform resources in `composeApp/src/commonMain/composeResources`.
One file per feature, English in `values/`, German in `values-de/`:
`strings_shell.xml`, `strings_map.xml`, `strings_sheet.xml`,
`strings_alerts.xml`, `strings_settings.xml`. Prefix every string name with its
feature (`map_retry`, `alerts_title`); names share one namespace across files.
Code uses `stringResource(Res.string.<name>)` from `com.meteocool.app.resources`.

Drawables (the tab icons) are Android vector XML in `composeResources/drawable`.

## Adding a feature

1. Create its package under `composeApp/.../com/meteocool/app/<feature>/`, with
   its screen, view model and `<Feature>Module.kt`.
2. Add the module to `appModules` in `di/AppModules.kt` (one line).
3. Put its keys in `<Feature>Settings.kt` in that package.
4. Add `strings_<feature>.xml` in `values/` and `values-de/`.
5. Logic that can be tested without a screen goes into a new package in
   `shared`, with tests in `shared/src/commonTest`.
6. A new tab: add an entry to `Tab` and a branch in `AppShell` (`ui/shell`).
7. New libraries: `gradle/libs.versions.toml` and the module's
   `build.gradle.kts`; list them in `THIRD_PARTY.md`.

Widgets live outside the shared UI: a Glance widget in `androidApp` and a
WidgetKit extension in `iosApp`, both reading data through `shared`.
