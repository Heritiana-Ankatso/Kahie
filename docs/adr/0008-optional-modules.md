# ADR-0008: A basic Kahie with optional, separately downloaded modules

- **Status:** Accepted (2026-12-17: the owner chose option A, "Split APKs Kahie installs")
- **Date:** 2026-12-16
- **Related:** [ADR-0006](0006-pluggable-adapters.md) (engines behind interfaces), `Updates.kt` / `Delta.kt` (in-app updater), `.github/workflows/android-release.yml`

## Context

The owner wants a basic Kahie, with advanced features (Maths mode, automatic recognition, maths tools, advanced shapes, …) as optional modules downloaded separately.

Kahie is not on the Play Store. It is published as an APK on GitHub Releases and updates itself with `PackageInstaller` (full install session, delta patches since alpha.9).

### What the APK holds today (alpha.10, 128.7 MB)

Measured by listing `kahie-android-0.1.0-alpha.10.apk`:

| Part | Size | Note |
|---|---|---|
| Native libraries for **x86_64, x86, armeabi-v7a, mips** | ≈ 67 MB | Emulator and old-phone ABIs. The owner's tablet (Lenovo Idea Tab) only uses arm64. |
| `libnb_ffi.so` arm64 (Rust core) | 33.8 MB | **Not stripped**: 23.9 MB once stripped. Giac (CAS) is ≈ 11 MB of the code. |
| `libdigitalink.so` arm64 (ML Kit handwriting) | 11.3 MB | Languages are downloaded by ML Kit at first use. |
| `classes.dex` + `classes2.dex` | 11.4 MB | R8 shrinking is off (`isMinifyEnabled = false`). |
| `assets/mathjax` | 2.2 MB | Draws every maths block, also existing ones. |
| `assets/pdfjs` | 1.8 MB | **Unused on Android** (pulled in with `app/web/vendor`; Android uses `PdfRenderer`). |
| `assets/glyph-v1.f16.json` | 1.2 MB | Maths-symbol recognition model. |
| Jetpack Ink, fonts, icons, resources | ≈ 3 MB | |

So about **80 MB of the 128 MB is packaging, not features**. That part is fixed without any module system (step 0 below). After it, a full arm64 Kahie is about 45 MB, and the parts that a module system can move out are:

| Candidate module | Moves out (arm64) | What it contains |
|---|---|---|
| Maths tools (CAS) | ≈ 11 MB | Giac: Compute / Solve / Factor / d/dx / ∫ buttons |
| Recognition | ≈ 13 MB | ML Kit (text, auto transcript) + maths-symbol model |
| Maths mode editor | < 1 MB | `MathEditor`, handwriting → LaTeX; MathJax stays in the base (it draws existing maths) |
| Advanced shapes | < 1 MB | Conics and their parameters, other shapes being built now |
| Plots, analysis, constructions | < 1 MB | `nb_math` plot / analysis / geo / solve |

Basic app keeps: ink (pen, highlighter, eraser, palm rejection), selection, text, pages and paper, layers, images, PDF import and annotation, basic shapes and instruments, library, search, export, sync, the updater, and the **display** of everything a module made (maths, plots, shapes, computed results), so a notebook never breaks when a module is missing or removed, or when it comes from another device.

### Android constraints that decide the options

- **Play Feature Delivery does not work here.** `SplitInstallManager` installs modules only through the Play Store. Outside Play, the same split APKs can still be installed by the app itself with `PackageInstaller.SessionParams.MODE_INHERIT_EXISTING`: Android checks that they are signed with Kahie's key and have the same `versionCode`, then loads their code and native libraries as part of Kahie. Each install asks for the same system confirmation as an update, and Android restarts Kahie.
- **A full update removes splits.** `MODE_FULL_INSTALL` with only a new base APK drops every installed split, so the updater would have to install base + installed modules together in one session.
- **Downloaded native code** (`System.load` of a `.so` saved in app storage) still works on Android 12–15, but the file has to be read-only (Android 14 rule for dynamically loaded files), and nothing but our own check proves where it came from: a tampered download runs inside Kahie with access to every notebook. Libraries loaded by name by someone else's Java code (ML Kit loads `libdigitalink` with `System.loadLibrary`) cannot be moved out this way.
- **Kotlin code cannot be downloaded safely** at all (`DexClassLoader` from storage); only splits or separate apps can carry Kotlin.

## Options considered

### Step 0 (in every option): packaging

arm64-only release APK, strip the Rust library, drop `pdfjs` from Android assets, turn on R8. 128.7 MB → about 45 MB, no visible change. One catch: the emulator smoke test runs x86_64, so CI would test an x86_64 build of the same commit and publish its arm64 twin (or run the smoke test on an arm64 emulator if the runner allows it).

### Option A: modules as split APKs that Kahie installs itself (recommended)

AGP `com.android.dynamic-feature` modules; `assembleRelease` gives the base APK plus one split APK per module (the files Android Studio installs with `adb install-multiple`), all signed with the release key; the release publishes them with `update.json` listing them.

- Size: the base about 20 MB, each module downloaded only if wanted (CAS ≈ 11 MB, recognition ≈ 13 MB).
- Safety: Android itself checks the signature and version of every split; nothing outside the normal install path runs.
- Works for everything, including ML Kit and Kotlin UI.
- Updates: the updater installs base + every installed module in one session, with delta patches per file (`delta.py` already works per APK). Adding or removing a module is one system prompt and a restart.
- Effort: high. Gradle restructure (ML Kit, CAS, maths editor, shapes into their own modules, called from the base through small interfaces), the CAS moves from `libnb_ffi` into its own library (`libkahie_cas.so`, loaded when present), CI builds AAB + splits, updater and release workflow learn splits.
- Risk: medium. Splits installed outside Play are supported but less common; must be tried on the tablet early.

### Option B: separate add-on apps

Each module is its own small app (`app.kahie.cas`, `app.kahie.recognition`), signed with the same key, no launcher icon. Kahie talks to it through a bound service (strokes in, text out; LaTeX in, result out), and checks its signature first.

- Size: same savings as A.
- Safety: good (Android installs and verifies each app; Kahie checks the signer).
- Updates: each add-on has its own version and release asset; the updater handles several apps. A Kahie / add-on version mismatch must be handled.
- Effort: medium-high; every call becomes IPC (slower for recognition while writing).
- Risk: add-ons show up as separate apps in Settings and the app list; uninstalling one from there must not break notebooks.

### Option C: switches in the app + downloaded data packs

Everything stays in one APK (after step 0). A Modules screen turns features on and off (menus, tools and settings disappear when off), and only data is downloaded: the maths-symbol model, ML Kit languages (already downloaded), later fonts or templates.

- Size: about 45 MB for everyone; only ≈ 1–2 MB moves out.
- Safety: best (no code is ever downloaded).
- Updates: unchanged.
- Effort: low; risk: low.
- It gives a simpler basic app, not a smaller one.

### Not chosen: downloaded native libraries (`.so` packs)

Would move the CAS out (11 MB) with a signed manifest, but not ML Kit or any Kotlin, and its safety rests only on our own signature check. Worse than A on every point except effort.

## Decision

Step 0 and option A (the owner's choice, 2026-12-17). The first two modules:

| Module | Split | What moves out of the base | Base keeps |
|---|---|---|---|
| Maths tools (`cas`) | `split_cas.apk` | Giac, as `libkahie_cas.so` (crate `nb-cas`, C ABI `kahie_cas_abi` / `kahie_cas_eval2` / `kahie_cas_free`, `PLUGIN_ABI` 1) | `nb-ffi` without Giac; `nb_math::cas::plugin` loads the library with `dlopen` from the path the class loader gives for `kahie_cas` (`…/split_cas.apk!/lib/<abi>/libkahie_cas.so`) |
| Handwriting to text (`recognition`) | `split_recognition.apk` | ML Kit digital ink, `MlKitReader` | the interface `HandwritingReader`; the class is loaded by name when the split is installed |
| Graphs (`graphs`, 2026-12-22) | `split_graphs.apk` | Graph mode: `app.kahie.graphs.GraphTool` (gestures, overlay, menus) | the interface `GraphMode`; the graph engine in the core (`nb_recog::figure::graph`), so graphs already drawn show, move and export without the module |

How it is built and shipped:

- `app/android/{cas,recognition}`: dynamic-feature modules, `dist:onDemand`, not fused. The base has no ABI, density or language splits, so it works alone. `cas` has no code (`android:hasCode="false"`). ML Kit's start-up provider is removed from the merged manifest (it would point at a class the base does not have); `MlKitReader` starts ML Kit itself.
- CI (`android.yml`) builds the release twice from the same commit: arm64-v8a (published) and x86_64 (emulator test only). Each split must carry the release signer. `update-json.py --module NAME=DIR` copies each split beside the APK as `NAME.module` and lists it.
- Release (`android-release.yml`): assets `kahie-android-<v>.apk` (base), `kahie-android-<v>-<module>.module`, and patches for both (`…-<module>-from-<versionCode>.patch`). Modules do not end in `.apk` because updaters from before the modules install the first `.apk` of a release.
- `update.json` gains `"apk"` (the base asset's name) and `"modules": [{name, file, sha256, patches}]`.
- Updater (`Updates.kt`): an update installs base + every installed module (new versions, patched where possible) in one `MODE_FULL_INSTALL` session (a full install of the base alone would drop the splits). Adding a module of the installed version is a `MODE_INHERIT_EXISTING` session with only that split; adding one when a newer Kahie is out offers the update with the module. Removing is `removeSplit` in an inherit session. Android checks signer and versionCode of every split.
- The Modules screen (More menu, and *Settings → Modules*) lists each module with Add / Remove; features of a missing module offer to add it where they are used (Compute, convert to text). After an update from an all-in-one version, Kahie offers once to add all modules back.

Not done yet: Maths mode's editor and advanced shapes as modules (they are being reworked in other branches; they move once those land), R8.

## Consequences (option A)

- Positive: the basic download is small; modules are verified by Android; one update path for app and modules.
- Negative / costs: bigger CI and Gradle setup; each module change needs its split published; installs and removals ask a system confirmation and restart Kahie.
- Follow-up work: split the CAS out of `libnb_ffi`; interfaces for recognition and the maths editor; Modules screen; updater and release workflow for splits; device test of split installs on the tablet.

## Validation

On the tablet: install base, add and remove each module, update across two releases with modules installed, open notebooks that use a removed module (everything still shows). Base download under 25 MB.
