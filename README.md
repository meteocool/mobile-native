# meteocool - mobile

The mobile apps of the [meteocool project](https://github.com/v4lli/meteocool)
for Android and iOS, built from one Kotlin Multiplatform codebase.

The map is native ([MapLibre](https://maplibre.org)) and draws the radar,
lightning and storm data straight from the meteocool backend
(`api.meteocool.com`, `map.meteocool.com`) instead of embedding the web app.

> **Status: prototype.** This repository is the multiplatform successor to
> [meteocool/android](https://github.com/meteocool/android) and the iOS app.
> It is not released yet. The current Android app stays the shipped one
> until this one reaches parity.

## Layout

| Module | What lives there |
|---|---|
| `shared` | Pure Kotlin: API clients, radar colour map, forecast, settings, timeline. No platform code. |
| `composeApp` | Compose Multiplatform UI shared by Android and iOS, including the map. |
| `androidApp` | The Android application: manifest, launcher activity, version. |
| `iosApp` | The Xcode project that hosts the shared UI on iOS. |

See [AGENTS.md](AGENTS.md) for build commands and conventions, and
[docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) for how the code is organised.

## Licence

The code is licensed under the AGPL-3.0 (see [LICENSE](LICENSE)).
Third-party material (fonts, artwork, bundled open-source packages) is not
covered by it and stays under its authors' own terms; see [THIRD_PARTY.md](THIRD_PARTY.md).

Contributions are welcome under the project's
[Contributor Licence Agreement](CLA.md); see [CONTRIBUTING.md](CONTRIBUTING.md).
