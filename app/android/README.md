# Kahie Android

The native Android app is built on the Rust core in [`core/`](../../core). Gradle runs `build-core.sh`, which:

1. cross-compiles `nb-ffi` for `arm64-v8a` and `x86_64` with `cargo ndk`;
2. generates the Kotlin bindings with UniFFI (library mode) from a host build of the same crate.

The app loads the core through JNA (`net.java.dev.jna:jna` AAR). It requires **Android 12 (API 31)** or newer (decision D4).

Wet ink (the stroke being drawn) is the core's own geometry, `PageDoc.currentGeometry`: the core applies the same smoothing, simplification, quantisation and outline as when it stores the stroke, so the ink does not change when the pen lifts. All samples of each event (historical ones and the lift) go to the core. **Fast ink** (`FastInk.kt`, `androidx.graphics` `LowLatencyCanvasView` from graphics-core 1.1.0-beta01, which fixes the layer's inverted rotation on some devices) puts that same geometry on Android's front-buffered layer at every pen event, so it reaches the screen within about a frame instead of the normal view pipeline's two to three; `InkPredictor` adds half a frame of prediction there (a frame and a half when `InkView` draws the stroke itself). Each ink tool has its own switch (Settings → Pen, prefs `fastInk_pen`, `fastInk_pencil`, `fastInk_brush`, `fastInk_highlighter`, all on by default). Pencil and highlighter multiply with the page: the layer first draws a recording of the page under the stroke (`InkView.frontStroke`), so the blend is the same as on the page. On lift the layer is cleared in the same step as the page's update; `LowLatencyCanvasView.clear` moves it off screen in step with the next frame, so the hand-over shows no gap and no double ink. Predicted points are never stored (`inkPrediction`, on by default). **Jetpack Ink** (`JetpackWetInk.kt`, shared preference `jetpackInk`, off by default) is an older option with its own brush.

## Prerequisites

| Tool | Notes |
|---|---|
| Rust (stable) | `rustup target add aarch64-linux-android x86_64-linux-android` |
| cargo-ndk | `cargo install cargo-ndk --locked` |
| Android SDK | Platform 35 and build tools. Set `ANDROID_HOME` or create `local.properties` with `sdk.dir=…` |
| Android NDK | Any version under `$ANDROID_HOME/ndk/`; the newest is picked, or set `ANDROID_NDK_HOME` |
| JDK 17+ | The project targets Java 17 |

Gradle downloads the Android Gradle Plugin from Google's Maven repository (`maven.google.com`, served from `dl.google.com`), so that host must be reachable.

## Build

```bash
cd app/android
./gradlew assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
```

## Check the core without the Android SDK

```bash
cd core
cargo test --workspace
cargo check -p nb-ffi --target aarch64-linux-android --release
```

## CI

`.github/workflows/android.yml` runs Rust lint and tests, then builds the debug APK (artifact `kahie-debug-apk`) and the release APK (artifact `kahie-release-apk`, only when the release key is available).

## Release signing

CI signs release builds with the Kahie release key, kept in three repository secrets: `KAHIE_KEYSTORE_B64` (the PKCS12 keystore, base64), `KAHIE_KEYSTORE_PASSWORD` (store and key password) and `KAHIE_KEY_ALIAS`. The `android` workflow uploads that APK, with `update.json`, as the `kahie-release-apk` artifact, with `versionCode` set to the workflow run number, so every build installs as an update over the previous one. Hand testers this APK, not the debug one (CI debug keys change on every run).

Locally, set `KAHIE_KEYSTORE` (path to the keystore), `KAHIE_KEYSTORE_PASSWORD` and `KAHIE_KEY_ALIAS` before `./gradlew assembleRelease`; without them, release builds fall back to the debug key. Keep a backup of the keystore and password outside the repository: losing them means every tester has to uninstall once more.

## Publishing a release

Run **Actions > android-release > Run workflow** (`.github/workflows/android-release.yml`). It takes the signed APK of the latest successful `android` run on `main` (or the run id you give), checks it against the certificate in `signing.sha256`, and creates the release `android-v<versionName>` (a normal release, marked as the repository's "Latest"; web releases are created with `--latest=false` so they never take that spot) with the APK, `update.json`, `SHA256SUMS.txt` and update patches: one `kahie-android-<versionName>-from-<versionCode>.patch` from each of the three newest Android releases, made with `ci/delta.py` (bsdiff 4 streams in zlib, about 1 % of the APK) and listed in `update.json` under `patches`.

Each release also carries the optional modules ([ADR-0008](../../docs/adr/0008-optional-modules.md)): `kahie-android-<versionName>-<module>.module` (a split APK of the same version and signer; not named `.apk` so that older updaters, which install the first `.apk` asset, ignore them), listed in `update.json` under `modules` with their own patches from the same module in older releases. `update.json`'s `apk` names the base APK. To try modules by hand: `adb install kahie-android-<v>.apk`, then copy a module to a name ending in `.apk` and `adb install-multiple -r -p app.kahie split_<module>.apk`.

Before running it, raise `versionName` in `app/build.gradle.kts` and write `docs/releases/android-v<versionName>.md` (the release notes), both on `main`.

The app's new-version check (*Settings → Updates*, `Updates.kt`) finds a release only if its tag starts with `android-v` (pre-releases and full releases count, drafts do not), it has an asset named exactly `update.json`, and it is among the 100 newest releases.

How the app updates (`Updates.kt`): from the second launch on it asks once whether to check by itself; if yes, it checks when it opens or comes back, at most once a day (*Check now* checks at once). It shows the new version, the download size and the release notes; *Update* downloads inside the app with progress, the patch from the installed version when the release has one (rebuilt by `Delta.kt` from the installed APK), otherwise the full APK, and falls back to the full APK if the rebuilt file's SHA-256 is not the one in `update.json`. The file must also be `app.kahie`, the announced versionCode and signed with the installed app's key. It is then handed to Android's package installer (permission `REQUEST_INSTALL_PACKAGES`; the first time, the app sends the user to "Install unknown apps" for Kahie and resumes when they come back). Releases made before patches existed simply have no `patches` key.

The versionCode is the `android` workflow's run number. Renaming or replacing that workflow file restarts the numbering, and installed apps would then see no update (and Android would refuse to install it). `versionName` is set in `app/build.gradle.kts`; the app shows it in the title of its update message, so raise it when releases should read differently.
