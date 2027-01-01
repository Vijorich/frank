<p align="center">
  <img src="fastlane/metadata/android/en-US/images/icon.png" alt="Frank app icon" width="128">
</p>

# Frank

The name comes from **"to be frank"** — being honest with yourself, your habits and
your body. No cheerleading and no hidden scoring: the app shows what you actually
logged, so you can make clear decisions about food, movement and rest.

Frank is a local-first nutrition and health coach for Android. Jetpack Compose (Material 3
Expressive), Kotlin. Your data stays on your device unless you use a feature that sends it
to a provider you chose: there are no Frank accounts, servers or analytics. The network
calls are the LLM provider APIs you configure, Open Food Facts barcode and product-name
lookups, and Android speech recognition when you use voice input. Frank requests an
on-device speech recognizer when the device provides one.

> Status: an early public build (SemVer `0.y.z`, public contract not frozen yet).
> Expect rough edges, and use the built-in backup before reinstalling or updating.

## What it does

- **Diary** — meals with calories and macros, water, body measurements, weight trends with
  smoothing, projections and streaks; daily goals and limits (fiber, sugar, caffeine).
- **Household (Kitchen in the Health tab)** — menu plan, shopping list and recipes in one place: plan
  the week, send what the plan needs to the shopping list, keep the recipes.
- **Coach chat** — bring your own model provider (any OpenAI-compatible endpoint or a local
  model). The chat context is transparent: you can see exactly what the model is told, and
  edit or disable each context block. Coach memory is inspectable and editable.
- **Reminders** — meal, water, evening-reminder and weekly-digest reminders, each on its own
  notification channel so you can silence any type independently.
- **Widgets in chat** — the coach answers with live Compose data panels, not screenshots.
- **PDF diary export** — print or archive any day from Settings → Diary and data.
- **CSV import** — bring your history from MyFitnessPal or Cronometer; duplicates are
  detected by idempotency keys, nothing double-logs.
- **Deep links & shortcuts** — `frank://app/...` targets (the diary is
  `frank://app/nutrition`, plus weight, backup, chats and more; the full list is in
  `nav/AppDeepLinks.kt`) and a `log_weight` launcher shortcut land you where you need
  to be.

## Screenshots

<table>
  <tr>
    <td align="center"><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/01-health-dark.jpg" width="220" alt="Health dashboard, dark theme"><br><sub>Health dashboard · dark</sub></td>
    <td align="center"><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/02-health-light.jpg" width="220" alt="Health dashboard, light theme"><br><sub>Health dashboard · light</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/03-diary-dark.jpg" width="220" alt="Food diary, dark theme"><br><sub>Food diary · dark</sub></td>
    <td align="center"><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/04-diary-light.jpg" width="220" alt="Food diary, light theme"><br><sub>Food diary · light</sub></td>
  </tr>
</table>

Recapture the set before a release so the README and store listing match the
shipped screens.

## Install

Frank 0.0.1 targets F-Droid and signed APKs on the GitHub Releases page
(Obtainium / direct download).

- **F-Droid**: package `app.frank` (the listing is prepared from the `fastlane/`
  metadata in this repository; it appears on F-Droid once the inclusion request
  is merged). F-Droid signs with its own key, so switching between F-Droid and
  the GitHub/Obtainium APK requires uninstall + reinstall.
- **Obtainium**: add a new app → GitHub → the Frank repository
  (app id `app.frank`). Obtainium tracks releases and installs/updates the APK
  directly. Enable pre-releases to follow the rolling `nightly` pre-release
  (versions `MAJOR.MINOR.PATCH-nightly.<commit count>`, replaced on each push to
  `main`; stable-tagged and release commits are skipped, and queued runs may be
  coalesced).
- **Direct**: download `Frank-X.Y.Z.apk` from Releases and sideload it.
- Requires Android 10 (API 29) or newer and a 64-bit device (`arm64-v8a` or
  `x86_64`). The app ships only 64-bit code, so a 32-bit-only device shows a
  "device not supported" screen at startup.

## Support

Bugs and feature requests go to the GitHub issue tracker. Include your device
model, Android version and the app version from Settings → About. For crashes,
Settings → About → Share crash log appears once a crash has been recorded and
exports the last report from the device. Release stack traces are minified by
R8, so they are obfuscated; every release also publishes `mapping-X.Y.Z.txt.gz`
and the maintainer retraces shared logs with it. `adb logcat` around the crash
is still the fuller option.

## Build

```
./gradlew assembleDebug            # debug APK
./gradlew testDebugUnitTest        # unit tests (Robolectric + JVM)
./gradlew lintDebug                # lint (no baseline; errors abort, warnings do not)
```

minSdk 29, 64-bit only (`arm64-v8a` and `x86_64`). CI runs `assembleRelease` as an
unsigned R8/keep-rules gate, and a tag push (`X.Y.Z`, the exact SemVer string
without a `v` prefix) builds the signed APK and publishes the GitHub Release that
Obtainium consumes. F-Droid builds the same tagged source itself.

Versioning follows [Semantic Versioning 2.0.0](https://semver.org/): stable
versions are `MAJOR.MINOR.PATCH` tags matching `baseVersionName` in
`app/build.gradle.kts`. `0.y.z` is initial development (`0.0.1` is the first
public release), with `MINOR` for new functionality or intentional
backwards-incompatible contract changes and `PATCH` for backwards-compatible
bug fixes; from `1.0.0` the standard rules apply. The public contract covers
Android entry points and deep links, user-data migration, backup/CSV and Health
Connect interoperability, and the documented privacy guarantees; see
[CONTRIBUTING.md](CONTRIBUTING.md) for the full policy and branch/PR workflow.

Android `versionCode` is an independent monotonic counter: `baseVersionCode` on
a release commit equals that commit's git commit count, and pre-releases publish
through the Nightly workflow on pushes to `main` as
`MAJOR.MINOR.PATCH-nightly.<commit count>` (rolling pre-release tag `nightly`)
with the same commit count as their `versionCode`. After a stable tag,
`baseVersionName` is bumped (never downwards) so following pre-releases sort
above the release. Do not rewrite `main` history after publishing. Release
signing uses only `RELEASE_*` environment variables; no keystore is committed.

## Your data

The full privacy policy is in [PRIVACY.md](PRIVACY.md) ([Russian](PRIVACY.ru.md));
the same text is always available inside the app.

Everything is stored in the app's private Room database (`frank.db`), chat photos
under `filesDir/chats/`, progress photos under `filesDir/progress_photos/`, and
DataStore preference files for settings. Nothing is synced. Uninstalling the app
deletes all of it — export before you do.

### Export everything (phone → phone migration)

1. On the **old phone**: Settings → Diary and data → Data and backup → *Share backup*.
   Choose a password of at least 8 characters. The encrypted file is produced against the
   repository layer and contains every domain:
   - nutrition diary (meals, water, weight, measurements, goals, nutrition settings, coach
     memory);
   - **full backup** — `full-backup.json`: everything above **plus** the health profile,
     chat sessions and messages, chat photos (`photos/`), progress photos
     (`progress-photos/`), personas, the whole household (products, shopping list, recipes,
     menu plan) and app settings (reminders, theme/language, prompt-context blocks);
   - `README.txt` describing every file.

   Human-readable CSVs are a separate export (the CSV action on the same screen).

2. Share the file anywhere private (file manager, USB, encrypted chat) — or use Android
   "Send to device" transfer. The app never uploads it. Manual-export passwords are not
   stored: without the password, the backup cannot be restored.
3. On the **new phone**: install the app, skip or finish onboarding, then open
   Settings → Diary and data → Data and backup → *Restore* → *From a backup file*. Pick
   the file, enter the same password and choose *Continue*. Confirm with *Restore*.
   The app restores every domain from `full-backup.json`.

**Automatic backups** (Settings → Diary and data → Data and backup) can write the same
encrypted archive into a folder you pick — daily or weekly, keeping 3, 5 or 7 copies —
or just remind you when the last backup is over a week old. Unlike a manual-export
password, an automatic-backup password persists in the Keystore-backed vault so scheduled
exports can run.

**Not exported on purpose:** model-provider API keys and provider connection records.
After restoring on a new device, re-add your key under Settings → AI and models.

> Restore replaces existing data. Every database-backed domain is applied in one Room
> transaction: a crash mid-restore leaves the previous data untouched. Chat photos and
> settings are written after the commit (missing photos are tolerated by the UI).

### Privacy checklist

- No account, no telemetry, no ad SDKs.
- LLM requests go only to the provider(s) you configure; the "What do you know about me"
  context preview shows exactly what is sent. Coach tools can also retrieve imported
  Health Connect metrics when the model calls them.
- Barcodes and typed product or brand names are looked up against Open Food Facts.
- Voice input uses Android speech recognition. Frank prefers the on-device recognizer;
  devices without one may use the system's network recognizer.

## Repository layout

- `app/src/main/java/app/frank/` — one package per domain:
  `nutrition`, `goals`, `household`, `chat`, `chatvm`, `backup`, `notify`, `health`, `healthconnect`,
  `personas`, `context`, `providers`, `connections`, `nav`, `onboarding`, `settings`,
  `nutritionui`, `householdui`, `chatwidgets`, `widgetpayload`, `ui`, `capture`,
  `progressphotos`,
  `tools`, `llm`, `models`, `db`, `di`, `crash`. `settings` hosts the shared UI prefs and the
  Diary and data hub; `nutritionui` owns `BackupScreen` and the automatic-backup UI;
  `goals` owns the goals editor form, its sections and the weight-target dialogs;
  `widgetpayload` owns the widget payload models both the tool emitters and the chat
  renderers share;
  `backup` owns backup codecs, transfer operations, scheduling and secret storage.
  `providers` carries provider URL validation. Tests mirror the same packages under
  `app/src/test/java/app/frank/`.
- Data layer: Room-backed stores (`db/AppDatabase`, per-domain DAOs, exported schema
  in `app/schemas/`) with an in-memory StateFlow read-model and debounced diff writes;
  `ChatStore` writes eagerly. UI is Compose-only, no XML layouts.
- `CONTRIBUTING.md` is the guide for contributors, with the build commands,
  verification gate and house rules.
- `:benchmark` — the Macrobenchmark/baseline-profile harness (Gradle-managed
  emulator, no rooted device needed); `app/src/release/generated/baselineProfiles/`
  holds the committed startup profile.
- `fastlane/metadata/android/` holds store listing texts for en-US and ru-RU and
  the icon, feature graphic and phone screenshots in en-US (F-Droid falls back to
  en-US for other locales).

## License

Frank is free software: you can redistribute it and/or modify it under the terms
of the GNU General Public License as published by the Free Software Foundation,
either version 3 of the License, or (at your option) any later version. See
[LICENSE](LICENSE) and [NOTICE](NOTICE).

Copyright (C) 2026 Viktor Antonov (Vijorich).

The launcher icon and launcher art in `app/src/main/res/`, and the store icon,
feature graphic and screenshots in `fastlane/`, are original project assets
released under the same license.

## Third-party notices

- **Rubik** (`app/src/main/res/font/rubik.ttf`, `rubik_italic.ttf`), Copyright
  2015 The Rubik Project Authors, is bundled under the SIL Open Font License 1.1
  (`app/src/main/assets/licenses/OFL-1.1.txt`).
- **JTokkit** (`com.knuddels:jtokkit`), Copyright (c) 2023 Knuddels, Philip
  Muller, **SLF4J API** (`org.slf4j:slf4j-api`), Copyright (c) 2004-2023 QOS.ch,
  and **Checker Framework qualifiers** (`org.checkerframework:checker-qual`),
  Copyright 2004-present by the Checker Framework developers, are MIT-licensed;
  the notices are in `app/src/main/assets/licenses/MIT.txt`.
- **Open Food Facts** product data is used under ODbL / CC BY-SA and attributed
  in the app (About and the food-search surfaces).
