# Contributing to Frank

Frank is a local-first Android nutrition and health coach: Jetpack Compose
(Material 3 Expressive), Kotlin, Room + DataStore, no accounts, no analytics.
Issues and pull requests are welcome. This project follows the
[Code of Conduct](CODE_OF_CONDUCT.md); report unacceptable behavior through the
private channel described there.

Contributions are accepted under the project's license: by submitting a patch
you agree it is licensed under the GNU GPL-3.0-or-later (see [LICENSE](LICENSE)).

## Prerequisites

- **JDK 17+** on your PATH to bootstrap the Gradle wrapper. The build itself
  auto-provisions the pinned JDK 25 daemon toolchain via
  `gradle/gradle-daemon-jvm.properties` (downloaded from the foojay metadata
  over TLS; a different local `JAVA_HOME` is fine and needs no fixing).
- **Android SDK** with `compileSdk 37` (AGP accepts the license and fetches
  the platform automatically when `ANDROID_HOME`/`local.properties` is set).
- **First test run downloads ~100 MB** of Robolectric `android-all` jars into
  your local m2 repository; an offline first run fails with an opaque resolver
  error. Let it download once.
- **The unit-test suite is heavy by design**: parallel forks use 2 GB heaps
  (`app/build.gradle.kts`), 2 forks, a fresh JVM every 15 classes. On an 8 GB
  machine expect swap pressure; reduce forks locally if needed.
- **Gradle dependency verification is on** (`gradle/verification-metadata.xml`,
  checksum-only). An unexpected mirror/proxy in front of Maven Central or
  Google fails the build with a verification error; that is the supply-chain
  control working, not a bug. Escape hatch for air-gapped experiments:
  `--dependency-verification=lenient`.

## Everyday commands

```
./gradlew compileDebugKotlin        # fast compile check
./gradlew assembleDebug            # debug APK
./gradlew testDebugUnitTest        # all unit tests (Robolectric + JVM),
                                    # then the serial real-activity suite
./gradlew lintDebug                # lint: no baseline, errors abort
./gradlew serialActivityTest --tests "app.frank.<package>.<Class>"
                                    # one serial (startup-chain) test class
bash scripts/check.sh              # full CI gate (WSL or Git Bash on Windows)
bash scripts/check.sh --version-only  # version policy + fastlane changelog guard
```

- The real-activity screen tests cannot be selected via `--tests` on
  `testDebugUnitTest`; they run serially in fresh JVMs because a parallel
  fork's sqlite/nativeruntime init race can wedge them. The class list is
  `app/serial-activity-tests.txt`.
- The visual-review screenshot pack (PNGs into `app/build/visual-review/`) is
  env-gated and counts zero tests in CI:
  `VISUAL_REVIEW=1 ./gradlew testDebugUnitTest --tests "app.frank.visual.*"`.
  The env var must reach the Gradle daemon: run `./gradlew --stop` first.

## House rules that reviews will hold you to

- **Hand-off minimum**: `compileDebugKotlin` green plus the tests covering
  what you touched. No change is "too small" for its test.
- **Language**: docs, comments, commit messages and the default
  `values/strings.xml` are English. Russian lives only in `values-ru/`;
  Cyrillic test fixtures exist to exercise that localization and Unicode input
  paths.
- **Strings**: every user-facing string goes to `values/strings.xml` and
  `values-ru/strings.xml` (Russian). Raw `Text("...")` literals fail
  `StringExtractionCompletenessTest`. Prompt-facing text (system prompts,
  tool descriptions) is English-in-code on purpose.
- **Schema changes**: Frank is post-release. Every entity change bumps
  `AppDatabase.VERSION`, adds a `Migration`, and commits the newly exported
  schema; never rewrite a released schema or rely on clearing user data.
- **Motion**: screens are motion-free outside `ui/Motion.kt` and
  `nav/NavTransitions.kt`. Do not add `animate*AsState`, `AnimatedVisibility`,
  `AnimatedContent` or springs without documenting the design decision.
- **testTags**: Robolectric screen tests select through them; never rename an
  existing tag.
- **Debug-only tooling** (LeakCanary, StrictMode, Timber debug tree) stays
  debug-only; release ships no logging by design.
- **Formatting and static checks**: Kotlin official style plus `.editorconfig`;
  `lintDebug` is the enforced static gate (errors abort, warnings are reported).
  There is no ktlint/detekt baseline on purpose: the codebase predates those
  gates and a new one would flag hundreds of historical lines. New code is
  expected to match the file it lives in.

## Pull requests

1. Keep the change scoped: one area per PR.
2. Review the full diff, run the full verification, and stage only the
   intended files.
3. Run the hand-off minimum and paste the commands with their exit statuses.
4. Fill in the PR template (what, why, how tested).

## Releases and versioning

Frank uses [Semantic Versioning](https://semver.org/) for the user-visible
`versionName` and an independent, monotonically increasing `versionCode` based on
the git commit count. Both live in `app/build.gradle.kts`:

- `baseVersionName` is the SemVer string (`MAJOR.MINOR.PATCH`); stable tags are
  the exact SemVer string `MAJOR.MINOR.PATCH` (no `v` prefix) and must match it.
- `baseVersionCode` is the stable release's Android `versionCode` and must equal
  the release commit's git commit count (`git rev-list --count HEAD`). The
  `Release` workflow verifies both before building and publishing the signed APK
  with its R8 mapping (Obtainium and direct download). F-Droid builds the same
  tagged source itself from the metadata in `fastlane/metadata/android/` and
  repeats the same `versionCode`.
- Every push to `main` triggers the `Nightly` workflow, which builds and publishes
  a signed GitHub pre-release as `MAJOR.MINOR.PATCH-nightly.<commit count>` under
  the single rolling tag `nightly` (the previous nightly release is replaced).
  Both `-PnightlyBuild` and `-PversionCodeOverride` receive the commit count of
  `HEAD`; commits carrying a stable SemVer tag, the release commit itself
  (`versionCode == baseVersionCode`), and stale refs are skipped. It uses the
  `RELEASE_*` secrets in the `nightly` environment. Nightly runs in parallel with
  CI, so keep `main` CI-green through protected PRs.

Because commit count is the `versionCode` sequence, never rewrite `main` history
(force-push/amend) after publishing. When cutting a stable release, bump
`baseVersionName` per SemVer, set `baseVersionCode` to the commit count of the new
release commit, and add
`fastlane/metadata/android/{en-US,ru-RU}/changelogs/<versionCode>.txt`. Push
`main` and the tag together (or push `main` first, wait for CI, then the tag;
Nightly skips the release commit either way). Immediately after tagging, bump
`baseVersionName` to the next planned version in the first commit on `main` so
nightlies sort above the released version.

Store metadata (title, descriptions, changelogs, icons, screenshots) lives in
`fastlane/metadata/android/` for `en-US` and `ru-RU`; changelog files are named
by `versionCode` (e.g. `1.txt` for 0.0.1).
