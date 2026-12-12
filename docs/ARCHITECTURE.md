# Architecture

How the app is put together, and where a new feature's code, settings, strings
and state go. Read this before adding a feature; keep it current when the
structure changes.

## Modules

| Module | What it holds | Rule |
|---|---|---|
| `shared` | API clients, radar colouring, forecast, overlay GeoJSON, settings storage, the shared timeline | Pure Kotlin, no Android or iOS APIs. Tested on the JVM and the iOS simulator. |
| `composeApp` | All UI, in Compose Multiplatform, and the platform glue it needs (location, sharing, alerts) | Platform code only in `androidMain` / `iosMain`, and only where there is no common API. |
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
| `ui.shell` | `AppShell`: the `Tab` enum, bottom navigation, which screen each tab shows; first-start onboarding before the tabs. `SystemBack`: Android's Back key (no-op on iOS). |
| `links` | `AppLinks`: the one way in from outside. A `meteocool://map?…` or shared `https://app.meteocool.com/?…` link, or a tapped alert notification (`AlertPayload` extras / userInfo), becomes a pending `MapTarget`; the shell shows the map, which applies it and only then marks it consumed, so a map torn down meanwhile leaves it for the next. Android hands intents over in `LinkIntents.kt`, iOS in `MainViewController`. |
| `onboarding` | `OnboardingScreen`: welcome, location and alert permission pages, shown once (`OnboardingSettings.DONE`). |
| `weather` | `RainStatus`: the Rain Status page under Settings › Weather Tools, `RainForecast.phase` at the reader's place, refreshed every minute and on demand. |
| `core.location` | `LocationProvider` (permission and position as `StateFlow`s) and `rememberLocationPermissionRequest`; actuals per platform. |
| `map` | `MapScreen`, `MapViewModel` (polling, loading/error/offline status), `MapLayers`, `MapStyle`, `MapResources`, `MapSettings`, `MapModule`. |
| `map.sheet` | `ForecastSheet`, collapsible: nowcast headline with the place name, rain chart that scrubs the timeline, play and live pill, legend, overlay chips, and the actions Share, Earlier days and, while alerts are off, Alert me here. `ForecastSheetViewModel` fetches the forecast for the device's place and names it through the device geocoder (`DeviceGeocoder`, `PlaceName` in shared: only for a real fix with the permission granted, never asking for it; a name that arrives after location was turned off is dropped). |
| `alerts` | Rain alerts: `AlertsScreen` (history), `AlertsSettings` (switch, threshold, lead time, mute), `AlertsViewModel`, `AlertRepository` (history, seen mark, mute), `RainAlertMonitor` (the on-device check), `AlertKeys` (its settings keys), `AlertsTabIcon` (the badged tab icon). `AlertsPlatform` / `PushProvider` are the platform seams. |
| `settings` | `SettingsScreen` (theme, units, map options, alerts link, data sources, licences, about), `Credits`, `AppVersion`. |
| `widget` | `WidgetLocationSync`: hands the app's position to the home-screen widgets. `setup`: `WidgetSetup` (a configured widget's place and options) and `PlacePicker` (pick a place on the map). |

`shared` (`com.meteocool.shared`): `api`, `radar`, `forecast`, `overlays`,
`settings`, `timeline`, `units` (`RainRate`), `widget` (`NowcastLoader`,
`WidgetNowcast`, `WidgetSettings`, `WidgetConfig`, `WidgetForecast`, `PlaceSearch`; `WidgetBridge` for Swift in `iosMain`), `alerts`
(alert rules and thresholds, history, mute, the push registration payload and
`PushApi`).
`SharedServices` builds the HTTP client, API and settings without Koin, for
the widgets, which run without the app.

## Home-screen widgets

The nowcast widget shows rain at the current position, computed in `shared/widget`:

- Android: `androidApp/.../widget`, a Glance `NowcastWidget` with its receiver in
  the manifest. It refreshes every 30 minutes, on its refresh button and when
  the app goes to the background.
- iOS: the `MeteocoolWidget` WidgetKit extension in `iosApp/MeteocoolWidget`,
  linking the `MeteocoolShared` framework from `:shared`. The app reloads its
  timelines when it goes to the background.

Its position comes from the system when the widget may ask for it, else from
the last fix the app saved (`WidgetSettings`). On iOS the app and the extension
share it through the App Group `group.com.meteocool.mobile`.

### Configured widgets

Each configured widget has its own place, chosen when it is added:

| Widget | Shows | Android | iOS |
|---|---|---|---|
| Radar | the radar map around the place | yes | yes |
| Forecast | rain summary, bar chart, optional map | yes | yes |
| Clock | the next one or two hours as a rain dial | yes | no |
| Places | one summary line for each of several places | yes | no |

A place comes from one of three sources:
- the current location, used only while the location permission is granted;
- a place picked on the map;
- a forward search with the platform geocoder, which needs no permission.

Shared logic sits in `shared/widget`: `WidgetConfig` (the per-widget settings),
`WidgetForecast` (summary, steps, `WidgetMap` for the preview image URL) and
`PlaceSearch`. `MeteocoolApi.mapPreview` downloads the map image.

- Android: `ConfiguredWidget.kt` holds one Glance widget and receiver per kind,
  refreshed by `ConfiguredWidgetsWorker` every 15 minutes, on the refresh button
  and when the app goes to the background. `WidgetSetupActivity` is the
  configure activity. It shows the Compose `WidgetSetup` screen, which includes
  the map picker. `WidgetDrawing` draws the chart, dial and map into bitmaps.
- iOS: `PlaceWidgets.swift` holds AppIntent widgets for Radar and Forecast.
  Their place is set in the system's widget edit sheet:
  - "Current location";
  - or a search through `CLGeocoder`.

  The edit sheet cannot show a map, so iOS has no map picking. Clock and
  Places are Android only for now.

## Backend environment

`shared/api/BackendEnvironment.kt` holds the meteocool hosts: `api`, `data` and
`assets` for `PRODUCTION` and `EXPERIMENTAL` (api-next, data-staging,
assets-staging). `Backend.current` is the one place that `MeteocoolApi`'s
defaults and `TileUrls` read from.

The setting, *Settings › Experimental › Backend*, takes effect on the next
start. `Backend.start` fixes the environment once per process, so a running map
never mixes one environment's tile ids with the other's tiles. When the
environment differs from the previous start, the stored widget forecast is
dropped. Tile caches stay apart because the host is part of every tile URL.

Always production, whatever the setting:
- push registration (`PushApi`);
- shared links (`MapLink`);
- the base map (`TileUrls.BASEMAP`).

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

## Radar tiles

The map draws every radar frame, of every product and of the archive, as one
raster source: `app://radar/<signature>/{z}/{x}/{y}` (`TileUrls.composed`).
`FramePlan` in `shared/radar` turns a frame into a `ComposedFrame`: DWD's tiles
and the national networks' on top (`RadarLayerPlan`, `TileCut`). DWD is laid
whole; a network is laid over it on its own ground, and under it within 40 km
past that ground, where DWD has nothing, so rain doesn't end at a border. Both
in the product's palette (`RadarProducts.paletteFor`). `MapResources` in `composeApp/map`
answers those URLs: `ComposedTileStore` fetches the value tiles
(`TileUrls.value`), and `FrameComposer` colours, masks and stacks them into one
PNG per tile. The map never asks for a value tile itself.

What a frame is made of comes from `RadarFrames.parse` (`shared/radar`). The
`hx` product is DWD's frames (`frames` in `/v3/radar/timeseries`) with the 16
national networks on top. Live, the app asks for `products=merged&products=nowcast`;
a past window asks for `products=merged` and has no forecast.

- **Observed frames** carry each network's observation (`networks.<code>`) at
  the frame's step, or the network's newest step before it within
  `RadarFrames.NETWORK_LAG` (10 minutes). That lag covers a network that arrives a
  poll after DWD; an older composite is left out.
- **Forecast frames** are DWD's nowcast (`source` other than `observation`).
  Each also carries every network's own nowcast (`products.nowcast_<code>`), by
  the same rule. The networks' runs start up to 10 minutes apart, so a run that
  ends earlier still covers the last steps. A network's timeline is its
  observations, then its nowcast steps after its newest observation. A network
  without a nowcast shows its last observation for at most 10 minutes.
- **Buckets.** Observations are in `meteoradar`; DWD's and the networks' nowcast
  tiles are in `meteonowcast` (`TileUrls.RADAR_BUCKET`, `NOWCAST_BUCKET`). A frame
  knows its own bucket (`RadarFrame.bucket`) and each network's
  (`RadarFrame.bucketOf`, from `networkBuckets`). The bucket travels through
  `RadarLayerPlan` and `FrameInput` to the value tile URL, and it is part of
  `ComposedFrame.signature`.

The camera stops at zoom 2.6 (`MapScreen`): the radar tiles start at z3, and a
raster source asks for the rounded zoom, so z3 tiles still draw there. Not 2.5:
a clamped 2.4999… would round to z2 and lose the radar. At 2.6 the whole of
Europe, Ireland to Finland, fits a phone in portrait; at 3 it does not.

Playback and scrubbing draw every frame capped at
`ZoomPolicy.PLAYBACK_MAX_ZOOM`; the frame resting on screen sharpens to its full
depth (`Sharpener`). `FramePreloader` fetches the frames around the one on
screen ahead, at the playback zoom where the map is: the loop after it while
playing, the nearest frames while paused. `PreloadWindow` in `shared/timeline`
plans which frames and in what order, cut by a byte budget (a share of the
composed tile cache), and how many frames stay mounted for the texture budget.
Once the window is in, a second pass keeps a preview of every frame of the
timeline: its coarse tiles for the view, nearest the needle first. They are
the places `PreviewPlan` in `shared/radar` keeps for a scrub (three zooms above
the one drawn), led by those of them the map has already asked for with a frame
it mounted. Previews may fill a third of the byte budget and no more than the
window left of it. Every tile fetched ahead, window or preview, shares one
concurrency limit; a new frame, view, zoom, palette or refresh cancels what has
not started and plans again. What to fetch is asked of the store each time, not
remembered.

A third pass, under the same limit, makes each frame's preview image
(`PreviewImage` in `shared/radar`) from those tiles as the store holds them: one
picture of the view grown by half its diagonal each way, at the preview tiles'
own resolution, kept as palette indices (`IndexedPng` reads a composed tile
back). `PreviewStore` keeps one per frame, 8 MB at most (a Germany view is about
64 KB), and answers an image only while the view stays inside its area and
within a zoom level of where it was made; past that it is made again.

While a finger drags the needle, `ScrubPreview` shows each frame it crosses as
its image: one `setImage` on an image source in the base style
(`MapStyle.PREVIEW_SOURCE`, between the radar and the labels, no fade), with the
radar layers hidden under it. No source is mounted while the needle moves. Once
it rests on a frame for 80 ms, that frame is mounted, waited for as a step is,
drawn, and the image taken away. A frame with no image yet is drawn at once, as
before. The platforms only turn the image's colours into a bitmap
(`previewBitmap`).

## Strings

Compose Multiplatform resources in `composeApp/src/commonMain/composeResources`.
One file per feature, English in `values/`, German in `values-de/`:
`strings_shell.xml`, `strings_map.xml`, `strings_sheet.xml`,
`strings_alerts.xml`, `strings_settings.xml`. Prefix every string name with its
feature (`map_retry`, `alerts_title`); names share one namespace across files.
Code uses `stringResource(Res.string.<name>)` from `com.meteocool.app.resources`.

Drawables (the tab and alert icons) are Android vector XML in `composeResources/drawable`.

## Rain alerts

Two ways an alert can reach the phone, behind one switch in `AlertsSettings`:

- **On device (on today).** `RainAlertMonitor.check()` reads the nowcast for the
  last known position, applies `RainAlertRules` (the Android app's thresholds:
  intensity in dBZ, lead time 5 to 45 minutes) and posts a local notification
  through `AlertsPlatform.notify`. Android runs it from a WorkManager job
  (`RainAlertWorker`, unique periodic work `rain-alerts`, every 15 minutes, only
  with a network connection). iOS runs it from a `BGAppRefreshTask`
  (`com.meteocool.mobile.rain-alerts`, registered in `iOSApp.init` through
  `registerRainAlerts()`); the task queues its next run before it checks, iOS
  decides when that runs, and never on the simulator. The schedule is renewed
  at every launch, and switching alerts on runs a first check straight away.
  Without "Allow all the time" location, the check uses the place where the
  app was last opened, and the Alerts tab says so once that place is over an
  hour old.
- **One alert per rain spell.** The monitor stores the end of the spell it last
  alerted for (`alerts.alertedUntil`), not a flag. Rain that starts more than
  15 minutes after that end is a new spell and alerts again, so a showery day
  gets one alert per shower; a dry forecast forgets the stored end. Rain still
  falling counts from when it began (from the radar observations), so a late
  check during long rain extends the stored end instead of alerting again.
  When the observations don't reach back to the start (rain at the oldest
  frame, or a missing frame), the earliest frame known to be raining stands in
  for it: rain known from before that end is the same spell, rain known only
  from later alerts.
- **Held back.** While muted, an alert is recorded in the history as held back
  and its spell counts as alerted. While notifications are blocked it is
  recorded as held back once per spell (`alerts.heldUntil`, extended while the
  rain lasts) but the spell is not marked as alerted, so it still alerts once
  notifications are allowed again; the badge counts only delivered alerts. A mute ends on its own when its time is up.
- **Outside radar coverage.** There the backend still sends the frames, but
  none carries a reflectivity (`RainForecast.outsideCoverage`). The monitor
  stores that per check (`alerts.outsideCoverage`); the Alerts tab and the
  alert settings then say that alerts stay on but start only inside coverage.
  So the note follows the user, `RainAlertMonitor.refreshCoverage` looks again,
  while alerts are on, on a foreground location fix that moved about 10 km from
  the last lookup, and on opening the Alerts screen when there is no live fix
  yet (then from where a check would run). Both go through `CoverageCheck`, one
  lookup at a time: each lookup is recorded as it starts, so fixes during it
  start none, and after a failed one the next waits five minutes. Turning
  alerts on starts the record afresh; with push, where the on-device check does
  not run, it also looks once when there is no fix. The lookup does not move
  the place the alerts check (`alerts.lastAt` stays as it was).
  This uses no background location beyond what the checks already use.
  The response has no coverage field, so a radar outage that leaves every
  frame without a reflectivity looks the same and shows the same note until
  the radar is back.
- **Location downgraded.** When "Allow all the time" (iOS "Always") is taken
  back while alerts are on, `LocationDowngrade` warns once, as the Android app
  does (`alerts.alwaysSeen` remembers the earlier grant). A background check
  posts a notice notification through `AlertsPlatform.notifyNotice`, but only
  when notifications are allowed; otherwise the warning stays unseen for the
  app. In the app, `AlertsTabIcon` shows a dialog on resume with a link to the
  app's system settings. Once "all the time" is back, the notice is removed.
- **On resume** `AlertsTabIcon` also clears the app's delivered notifications
  (`AlertsPlatform.clearDelivered`), as the Android app does.
- **Details.** "Show Meteorological Details" (`alerts.details`, off by
  default) adds the spell's peak reflectivity in dBZ to the alert text.
- **Tap payload.** An alert notification carries its id, place and time to the
  app (`AlertPayload`: Android launch-intent extras, iOS `userInfo`), for the
  shell to open the alert.
- **Push from the backend (off).** `PushProvider` is stubbed on both platforms:
  `FcmPushProvider` and `ApnsPushProvider` report `available = false`. The
  monitor skips its own check while push is available, so the backend's alerts
  are not doubled.

### Switching push on

Android, Firebase Cloud Messaging:

1. Register the app id `com.meteocool.mobile` in the meteocool Firebase
   project and download its `google-services.json` into `androidApp/`.
2. Add the Google services Gradle plugin and `com.google.firebase:firebase-messaging`
   to `androidApp` (and to `THIRD_PARTY.md`).
3. Add a `FirebaseMessagingService` that stores new tokens and hands incoming
   data messages to `AlertRepository` and `AlertsPlatform.notify`.
4. In `FcmPushProvider`, return the token from `FirebaseMessaging.getInstance().token`
   and set `available = true`.

iOS, Apple Push Notification service:

1. An Apple developer account with the app id `com.meteocool.mobile`, the Push
   Notifications capability, and an APNs auth key (`.p8`) given to the backend.
2. Set `TEAM_ID` in `iosApp/Configuration/Config.xcconfig` and add the
   `aps-environment` entitlement to the Xcode target.
3. Call `registerForRemoteNotifications()` at launch; pass the device token, as
   lower-case hex, to `ApnsPushProvider`, and set `available = true`.

Then, on both: register with the backend by posting
`PushRegistration.payload(...)` through `PushApi.register` whenever the token,
the position or the alert settings change, and `PushApi.unregister` when alerts
are switched off. The payload already carries the backend's fields (`source`,
`ahead`, `intensity`, `pausedUntil` for the mute). Nothing calls `PushApi` yet.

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
