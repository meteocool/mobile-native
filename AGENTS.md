# Agent instructions

## What this repository is

The meteocool mobile apps for Android and iOS, from one Kotlin Multiplatform
codebase. It replaces the WebView-based [meteocool/android](https://github.com/meteocool/android)
app and the separate iOS app over time. The web app (`core`) and the backend stay
in their own repositories; this app only talks to them over HTTP.

- `shared`: data, API clients, radar colouring. `commonMain` is pure Kotlin, with no
  Android or iOS APIs; the platform source sets hold only the settings storage and
  the widget bridge.
  Keep it that way, so its logic is tested once for both platforms.
- `composeApp`: Compose Multiplatform UI. Platform code goes in `androidMain` /
  `iosMain` only where there is no common API.
- `androidApp`: the Android application module. Keep it to the manifest and the
  launcher activity that starts the shared UI.
- `iosApp`: the Xcode host project. Keep Swift to the minimum needed to start the
  shared UI.

Packages per feature, DI, settings, strings and shared state, and how to add a
feature: [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).

## Build

Gradle, `adb`, `xcodebuild` and anything that downloads dependencies need network access.

Prerequisites:

- **JDK 21.** Newer JDKs are not supported by the Android Gradle Plugin yet. Point
  `JAVA_HOME` at a JDK 21, for example
  `export JAVA_HOME=~/.sdkman/candidates/java/21.0.13.1+2-tem`.
- **Android SDK** with platform `android-37.2`
  (`sdkmanager "platforms;android-37.2"`). Compose Multiplatform 1.13 and
  maplibre-compose 0.21 need `compileSdk` 37.2; `targetSdk` stays 36.
- **Xcode** with an iOS simulator runtime, for the iOS app only.

Commands, from the repository root:

```sh
# Shared logic tests, on the JVM and on the iOS simulator
./gradlew :shared:testAndroidHostTest :shared:iosSimulatorArm64Test

# Android debug APK -> androidApp/build/outputs/apk/debug/androidApp-debug.apk
./gradlew :androidApp:assembleDebug
adb -s <emulator-serial> install -r androidApp/build/outputs/apk/debug/androidApp-debug.apk

# iOS simulator app; the Xcode build phase runs Gradle for the ComposeApp framework
xcodebuild -project iosApp/iosApp.xcodeproj -scheme iosApp -configuration Debug \
  -sdk iphonesimulator -destination 'id=<simulator-udid>' \
  -derivedDataPath build/ios CODE_SIGNING_ALLOWED=NO build
xcrun simctl install <simulator-udid> build/ios/Build/Products/Debug-iphonesimulator/iosApp.app
xcrun simctl launch <simulator-udid> com.meteocool.mobile
```

Only the iOS framework, without Xcode:
`./gradlew :composeApp:linkDebugFrameworkIosSimulatorArm64`.

The app id is `com.meteocool.mobile` on both platforms. The version lives in
`gradle.properties` (`app.versionName`, `app.versionCode`): Android reads it in
`androidApp/build.gradle.kts`, and an Xcode build phase copies it into the iOS
app's `Info.plist`. A physical iPhone needs `TEAM_ID` in
`iosApp/Configuration/Config.xcconfig`; the simulator needs none.

## Commits

Commit messages and pull request titles follow
[Conventional Commits v1.0.0](https://www.conventionalcommits.org/en/v1.0.0/).
Pull requests are squash-merged, so the PR title becomes the commit on `main`.

## Versioning

The app version follows [Semantic Versioning 2.0.0](https://semver.org/) and is
defined once, for both platforms. A pull request that changes what ships in the
app bumps it in the same pull request, following the Conventional Commit type:

| Change in the PR | Bump |
|---|---|
| Breaking: `!` after the type, or a `BREAKING CHANGE:` footer | MAJOR |
| `feat` | MINOR |
| `fix`, `perf`, `refactor`, `build` or a dependency bump that changes the app | PATCH |
| Only `docs`, `ci`, `test`, `style` or `chore` that leaves the app untouched | none |

One bump per pull request, measured from `main`; the highest bump wins.
Rebase onto the latest `main` before merging and recheck the number.

## Backend

The app relies on the meteocool backend only (`api.meteocool.com`,
`map.meteocool.com`). Don't add third-party tile or weather services without
agreeing it with the maintainers first. Anything that will become a paid feature
must be enforceable on the server, not only in the app (the code is AGPL).
