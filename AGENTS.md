# Agent instructions

## What this repository is

The meteocool mobile apps for Android and iOS, from one Kotlin Multiplatform
codebase. It replaces the WebView-based [meteocool/android](https://github.com/meteocool/android)
app and the separate iOS app over time. The web app (`core`) and the backend stay
in their own repositories; this app only talks to them over HTTP.

- `shared`: pure Kotlin, no Android or iOS APIs. Data, API clients, radar colouring.
  Keep it that way, so its logic is tested once for both platforms.
- `composeApp`: Compose Multiplatform UI. Platform code goes in `androidMain` /
  `iosMain` only where there is no common API.
- `iosApp`: the Xcode host project. Keep Swift to the minimum needed to start the
  shared UI.

## Build

<!-- The commands below are filled in by whoever sets up the build. Keep them working. -->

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
