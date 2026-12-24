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

## Development workflow

Frank uses trunk-based development. `main` is the only long-lived branch and is
always releasable; every push to `main` publishes a signed nightly build. Never
commit directly to `main`, rewrite published `main` history, or force-push it.

1. Branch from up-to-date `main` using `<type>/<topic>`, where `<type>` is a
   Conventional Commit type (`feat`, `fix`, `docs`, `refactor`, `test`, `perf`,
   `chore`, `ci`, `build`, `revert`), or `release/x.y.z` for release
   preparation.
2. Keep one logical change per PR. Branch commits can be reorganized while
   reviewing; they are squashed on merge, so one PR adds exactly one commit and
   advances the Android `versionCode` by exactly one.
3. Give the PR a Conventional Commits title (`type(scope): imperative summary`;
   for example `fix(nutrition): keep meal totals after timezone change`). The PR
   title becomes the squash commit subject and the description supplies the
   squash commit body by default, so keep both to a proper commit message in
   English.
4. Fill in the PR template: what/why, SemVer impact, how it was tested, and the
   checklist. User-visible changes go under `## [Unreleased]` in
   [CHANGELOG.md](CHANGELOG.md) in the same PR.
5. Require a green `build-and-test` CI run, an up-to-date branch, resolved
   conversations and review before merging. Merge only with squash and delete
   the head branch afterward.

## Pull requests

1. Keep the change scoped: one area per PR, split unrelated themes.
2. Review the full diff, run the full verification, and stage only the
   intended files.
3. Run the hand-off minimum and paste the commands with their exit statuses.
4. Fill in the PR template (what, why, SemVer impact, how tested).
5. Never put `docs/`, `AGENTS.md`, `REVIEW.md`, local agent files, keystores,
   generated build output or unrelated screenshots into a public commit.

## Releases and versioning

Frank uses [Semantic Versioning 2.0.0](https://semver.org/) as the basis for
planning and releasing `versionName`. Android `versionCode` is an independent,
monotonically increasing counter based on the git commit count. Both live in
`app/build.gradle.kts`:

- `baseVersionName` is the next planned or released stable version;
- `baseVersionCode` is the stable release's Android `versionCode` and must equal
  the release commit's git commit count (`git rev-list --count HEAD`); it never
  decreases or reuses a published value.

### Public contract

Frank is an app, not a library. Its public contract is what users and other
apps can rely on:

- Android entry points: package `app.frank`, the launcher activity,
  `frank://app/...` deep links, the `log_weight` launcher shortcut and the
  exported Health Connect rationale actions.
- User data: opening and migrating the Room database from every released
  version without data loss, the encrypted full backup/restore format and
  `full-backup.json`, documented CSV import/export compatibility, and Health
  Connect read/write data types.
- Explicit privacy and product guarantees documented in
  [README.md](README.md) and [PRIVACY.md](PRIVACY.md) (local-first storage, no
  accounts, no servers, no analytics, no advertising).

Kotlin packages and classes, Compose layout/copy, DataStore keys and diagnostic
formats are implementation details, not public API.

### Choosing the next version

Stable versions are exact `MAJOR.MINOR.PATCH` SemVer strings; stable git tags
use the same string without a `v` prefix and are immutable once released.
Nightly pre-releases are `MAJOR.MINOR.PATCH-nightly.<commit count>` and sort
below the associated stable version. Build metadata (`+...`) is not used.

While `MAJOR` is `0` (`0.y.z` is initial development; `0.0.1` is the first
public release and the public contract is not frozen yet), Frank uses a stricter
policy than SemVer's minimum:

- `PATCH`: backwards-compatible bug fixes, internal/docs/CI changes with no
  new user-facing behavior, and cosmetic/asset-only changes with no behavior
  change (call user-visible ones out in the CHANGELOG).
- `MINOR`: new backwards-compatible functionality, or a deliberate
  backwards-incompatible public-contract change; reset `PATCH` to `0` and call
  breaking changes out explicitly in the CHANGELOG.
- `MAJOR` stays `0` until `1.0.0` declares the public contract stable.

From `1.0.0` onward, standard SemVer applies: `MAJOR` for backwards-incompatible
public-contract changes (resetting `MINOR` and `PATCH` to `0`), `MINOR` for
backwards-compatible functionality or deprecations (resetting `PATCH` to `0`),
and `PATCH` for backwards-compatible bug fixes. Keep deprecated public-contract
behavior working through at least one `MINOR` before removal in a `MAJOR`, and
never remove a migration/restore path for user data. Released versions are never
modified; ship a new version instead.

### Releasing

- Every push to `main` triggers the `Nightly` workflow, which builds and publishes
  a signed GitHub pre-release as `MAJOR.MINOR.PATCH-nightly.<commit count>` under
  the single rolling tag `nightly` (the previous nightly release is replaced).
  Both `-PnightlyBuild` and `-PversionCodeOverride` receive the commit count of
  `HEAD`; commits carrying a stable SemVer tag, the release commit itself
  (`versionCode == baseVersionCode`), and stale refs are skipped. It uses the
  `RELEASE_*` secrets in the `nightly` environment. Nightly runs in parallel with
  CI, so keep `main` CI-green through protected PRs.
- When cutting a stable release, open a release PR from up-to-date `main`:
  classify changes since the last tag with the table above, set
  `baseVersionName` to the exact target `X.Y.Z`, set `baseVersionCode` to the
  commit count that the squash-merged release commit will have (`N + 1`), update
  [CHANGELOG.md](CHANGELOG.md), and add
  `fastlane/metadata/android/{en-US,ru-RU}/changelogs/<versionCode>.txt`. Merge
  the release PR, freeze `main`, wait for green CI, then push the exact `X.Y.Z`
  tag. The `Release` workflow verifies tag/baseVersionName/baseVersionCode,
  changelogs and main ancestry, then builds and publishes the signed APK with
  its R8 mapping (Obtainium and direct download). F-Droid builds the same tagged
  source itself and repeats the same `versionCode`.
- Immediately after tagging, the first commit on `main` must bump
  `baseVersionName` to at least the next `PATCH` (for example `0.0.1` ->
  `0.0.2`) so following nightlies sort above the release; never lower it. If the
  next release is known to require `MINOR`/`MAJOR`, the release PR raises it at
  release time. Keep `baseVersionCode` at the released value until the next
  release.
- Because commit count is the `versionCode` sequence, never rewrite `main` history
  (force-push/amend/rebase) after publishing. A hotfix is a new fix/revert PR on
  `main`, followed by a patch release; there are no long-lived release branches.

Store metadata (title, descriptions, changelogs, icons, screenshots) lives in
`fastlane/metadata/android/` for `en-US` and `ru-RU`; changelog files are named
by `versionCode` (e.g. `1.txt` for 0.0.1).
