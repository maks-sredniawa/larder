# Larder

Private cloud storage on the owner's own computer: a small Go server (`server/`) that shares one folder,
and an Android app that reaches it from anywhere once the two are paired by QR. The constraint that
shapes everything: **the files go to the owner's computer and nowhere else**. No account, no company
server, no analytics.

- **Vocabulary:** [`CONTEXT.md`](CONTEXT.md) — use these terms in code and UI.
- **Decisions and why:** [`docs/adr/`](docs/adr/) — read before changing anything they cover.
- **What's still open:** [`docs/DOD.md`](docs/DOD.md) — the live checklist. **Read this one first.**
- **The arc, in phases:** [`docs/PLAN.md`](docs/PLAN.md) — sequence only; a phase being built gets
  its own `docs/phase-N.md`. Read the phase you're in, not the file.
- **How to work here:** invoke the `lean-loop` skill at the start of every session and keep it
  active. This repo is written before it is built — plans, ADRs and phase documents are long on
  purpose — so the waste is re-reading what is already in the transcript and testing code whose
  shape has not settled.
- **Commits & releasing:** [`docs/RELEASING.md`](docs/RELEASING.md). Commit subjects **must** be
  [Conventional Commits](https://www.conventionalcommits.org) (`feat:`, `fix:`, `feat!:`, `docs:`, …)
  — a `commit-msg` hook rejects anything else, and release-please derives the version and
  `CHANGELOG.md` from them. `versionName` and `versionCode` are automated; never hand-edit either.

Don't restate ADR reasoning here; link to it. This file is loaded every session and must stay short.

## Working with the person who owns this repo

Fluent in JavaScript and TypeScript, new to Kotlin and Go. Prefer explicit and readable over clever, and
say when a constraint comes from Android rather than from this codebase.

## Stack

| Choice | Note |
| --- | --- |
| Kotlin, Jetpack Compose, Material 3 | Android only, `minSdk` 26 |
| **Navigation 3** (`androidx.navigation3`) | Replaces Navigation Compose 2.x — don't reintroduce the old one |
| DataStore, **no database** | Paired servers and transfers are JSON under one key each — `docs/optional-modules.md`, *How to decide* |
| Manual DI via `AppContainer`, **not Hilt** | Constructor injection is clearer at this size and easy to migrate later |
| WorkManager with a `dataSync` foreground service | One worker drains the transfer queue |
| OkHttp 5.4 | The newest that accepts `compileSdk` 36 |
| Media3 ExoPlayer, fed by `media/ServerFileSource` | Its own network code would skip the server's key check |
| ZXing (`zxing-android-embedded`), **not Google's scanner** | Reads the QR on the phone; ML Kit reports usage to Google |
| Photo Picker and the system file picker | No storage permission |
| Play Billing (`tip/`), for the tip only | Unlocks nothing — ADR-0007 |
| Go 1.26 for the server | One file to run, on Linux, macOS and Windows. Not installed here: use Docker (`server/README.md`) |

## House rules

- **No fault may destroy a file.** An upload never replaces one, and nothing partial appears under its real
  name, on either side (ADR-0009).
- **The app talks only to paired servers**, through `server/ServerApi.kt`, which trusts one key per server
  (ADR-0008). A library that opens its own connection makes the privacy policy false.
- **Servers and transfers stay out of backups** (`res/xml/data_extraction_rules.xml`): the keys live in
  this phone's Keystore.
- **A branch merges with every shipped language complete.** Adding an English string does *not*
  redden your build — completeness is a merge gate (`scripts/translation-gate.py`), not a test, so
  copy is translated **once** rather than against draft wording and again after review. Everything
  else about a translation — format arguments, plural categories per CLDR, orphans,
  `translatable="false"` — is `TranslationTest` and holds continuously. Translate from **English
  only**, per [`docs/translator-brief.md`](docs/translator-brief.md).
- **Enums with `TypeConverter`s, not loose strings**, for closed vocabularies. Store enums by
  **name, never ordinal**, so adding a value can't rewrite history.
- **A new preference follows *Adding a preference* in `data/AppPreferences.kt`.** A list the user
  makes is JSON under one key, not a table — [`docs/optional-modules.md`](docs/optional-modules.md),
  *How to decide*.
- One `ViewModel` per screen, UI state as a single immutable data class.
- **Colours come from `MaterialTheme`, never literals.** The palette is generated from four seeds by
  `scripts/gen_scheme.py`; edit the seeds and regenerate, never a single role.
- **Spacing comes from `theme/Spacing.kt`.** Six steps on a 4dp grid; no screen invents a seventh.

## Commands

```bash
./gradlew assembleDebug          # build
./gradlew installDebug           # build + install on the connected phone
./gradlew test                   # JVM unit tests
./gradlew connectedAndroidTest   # instrumented tests — needs a device
./gradlew lint
./gradlew spotlessApply          # format (the CI gate is spotlessCheck)
./gradlew assembleDebug -PreleaseShapedDebug   # debug id, R8 on — find minification bugs early

python3 scripts/project.py                      # what the toolchain thinks this app is called
python3 scripts/translation-gate.py --report    # what translations does this branch still owe?
python3 scripts/translation-gate.py origin/main # the gate itself — would this merge?
python3 scripts/notes-gate.py
adb devices                                     # confirm the phone is attached
```

## Layout

```
app/src/main/java/<namespace>/
  MainActivity.kt, ShareActivity.kt, MainApplication.kt, AppContainer.kt, Navigation.kt,
  NavigationKeys.kt
               the app shell and Nav3 wiring stay at the package root, not under ui/ — they describe
               how the app hangs together rather than any one screen
  server/      pairing link, the phone's key, the pinned connection, the book of paired servers
  transfer/    the queue, the worker that drains it, and the phone's side of a file
  backup/      photo backup: what the phone has, what the server has, and the worker that closes the gap (ADR-0010)
  picker/      the computer's files in Android's own file picker, lent to other apps to read (ADR-0012)
  demo/        sample files and the stand-in that answers for a server from this phone (ADR-0011)
  media/       what the viewer can open: the player's source, the photo decoder, what can go wrong
  data/        preferences
  theme/       generated palette, type scale, spacing, the night-mode window half
  tip/         the tip through Play Billing, held by AppContainer so a purchase finishes after its
               screen is gone, and the rule for its one ask on the home screen (ADR-0007)
  ui/          Compose screens + ViewModels, one package per area
  ui/support/  Help and feedback, Credits and Settings' About rows — shared by every app. Only
               SupportConfig.kt is this app's; the rest, and each strings.xml's shared:support block,
               arrive from android-starter's scripts/sync-support.py, so change them there
  work/        the notification and photo library permission asks, and ending a notification that outlived its work

server/           the Go server, its CLI and its tests (server/README.md)
scripts/          the Python toolchain. project.py is the one place the app's identity lives
art/             mark.py is the identity; both generators derive from it
```

## Versions

Pinned in `gradle/libs.versions.toml`: **AGP 9.0.1, Kotlin 2.3.20, Gradle 9.1.0, Compose BOM
2026.03.01**. `compileSdk`/`targetSdk` 36, `minSdk` 26, JDK 21 toolchain.

`compileSdk` stays at **36**: it is the combination AGP 9.0.1 validates against. Bump deliberately,
with a build to prove it.

## Environment notes

<Fill this in for the machine and phone you actually develop on — it is the section that saves the
most time, and none of it is discoverable from the code. What belongs here:>

- Whether there is an Android Studio, or everything is CLI against a physical phone over USB.
- **More than one device attached: name one.** Gradle and adb both reach every attached device;
  set `ANDROID_SERIAL` (both honour it) or pass `adb -s <serial>`. List each phone here with its
  serial, API level, and whether it is a test phone to drive at will or someone's phone in use.
- **A screenshot of a sleeping phone is its lock screen.** `adb shell svc power stayon usb` keeps it
  awake on USB, and `adb shell wm dismiss-keyguard` gets past a swipe lock.
- **On Xiaomi/HyperOS, MIUI optimisation decides whether adb installs work.** Off, they are
  tap-free; the toggle is at the bottom of Developer options, revealed by tapping "Reset to default
  values" a few times, and an OS update can turn it back on, so check
  `adb shell getprop persist.sys.miui_optimization` reads `false`. On, installs fail
  `INSTALL_FAILED_USER_RESTRICTED`: a split-APK install (`connectedAndroidTest`) prompts on the phone
  and a missed prompt fails the run, and the first install of a brand-new `applicationId` is refused
  outright with no dialog. "Install via USB" lifts that but wants a Mi account and a SIM. With
  neither, install both APKs plain and run the instrumentation directly:
  ```bash
  adb install -r -t app/build/outputs/apk/debug/app-debug.apk
  adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
  adb shell am instrument -w <applicationId>.debug.test/androidx.test.runner.AndroidJUnitRunner
  ```
  and for a brand-new `applicationId`, `adb push` the APK to `/sdcard/Download/` and tap it in the
  file manager.
- **Xiaomi kills background work aggressively.** Scheduled notifications need battery-optimisation
  exemption and **autostart**, and autostart is the load-bearing one: without it the ROM does not
  start the process for a broadcast at all. It has no appop, it is a Settings toggle, and the grant
  **lapses on its own** — re-read it before any run that depends on it. `scripts/device-gate.py`
  reads and sets it.
- **Two device readings look identical to a pass when they are nothing at all.** A database pulled
  without its `-wal` sidecar is **stale** — the app's most recent writes sit in the WAL, so a deleted
  row still reads as present. Pull both and `PRAGMA wal_checkpoint(TRUNCATE)` on the host. And
  `cmd jobscheduler run -f -n androidx.work.systemjobscheduler <pkg> <id>` answers *"Could not find
  job N"* on stderr and **exits 0**: `am force-stop` cancels the app's jobs and WorkManager
  re-enqueues under a new id at the next launch, so read the id from `dumpsys jobscheduler` and
  confirm `WM-WorkerWrapper: Starting work for …` in logcat before believing any sweep result.
