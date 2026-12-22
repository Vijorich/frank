#!/usr/bin/env bash
# Full verification gate mirrored by .github/workflows/ci.yml.
# CI runs this after .github/actions/gradle-env constrains the runner heap.
# On Windows, run from WSL or Git Bash.
# `--version-only` runs only the version-policy guard (used before tagging).
set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/.."

# Cheap version-policy guard that must hold at every commit (release-time
# equality and tag checks live in .github/workflows/release.yml):
#   - baseVersionName is strict MAJOR.MINOR.PATCH SemVer without leading zeros
#   - baseVersionCode is a valid positive Android versionCode (1..2100000000)
#   - baseVersionCode does not exceed this commit's commit count
#   - fastlane changelogs exist for baseVersionCode in every published locale
#   - a baseVersionName already tagged on an older commit was bumped
check_version() {
  local version_name version_code commit_count released_commit locale changelog
  version_name="$(sed -n 's/^val baseVersionName = "\([^"]*\)".*/\1/p' app/build.gradle.kts | head -n 1 | tr -d '\r')"
  version_code="$(sed -n 's/^val baseVersionCode = \([0-9][0-9]*\).*/\1/p' app/build.gradle.kts | head -n 1 | tr -d '\r')"

  if ! printf '%s\n' "$version_name" | grep -Eq '^(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)$'; then
    echo "::error::baseVersionName must be strict MAJOR.MINOR.PATCH SemVer (no leading zeros), got \"$version_name\"" >&2
    exit 1
  fi
  if ! printf '%s\n' "$version_code" | grep -Eq '^[1-9][0-9]*$' || [ "${#version_code}" -gt 10 ] || [ "$version_code" -gt 2100000000 ]; then
    echo "::error::baseVersionCode must be an integer in 1..2100000000, got \"$version_code\"" >&2
    exit 1
  fi

  commit_count="$(git rev-list --count HEAD)"
  if ! printf '%s\n' "$commit_count" | grep -Eq '^[1-9][0-9]*$'; then
    echo "::error::could not compute a positive commit count (got \"$commit_count\"); is the git history shallow?" >&2
    exit 1
  fi
  if [ "$version_code" -gt "$commit_count" ]; then
    echo "::error::baseVersionCode $version_code exceeds the current commit count $commit_count; set baseVersionCode to the release commit's count" >&2
    exit 1
  fi

  for locale in en-US ru-RU; do
    changelog="fastlane/metadata/android/${locale}/changelogs/${version_code}.txt"
    if [ ! -s "$changelog" ]; then
      echo "::error::missing or empty $changelog (changelogs are named by versionCode)" >&2
      exit 1
    fi
  done

  released_commit="$(git rev-parse -q --verify "refs/tags/${version_name}^{commit}" 2>/dev/null || true)"
  if [ -n "$released_commit" ] && [ "$released_commit" != "$(git rev-parse HEAD)" ]; then
    echo "::error::baseVersionName ${version_name} was already released as tag ${version_name}; bump it to the next planned version" >&2
    exit 1
  fi

  echo "Version policy OK: ${version_name} (versionCode ${version_code}, commit count ${commit_count})"
}

if [ "${1:-}" = "--version-only" ]; then
  check_version
  exit 0
fi

echo "==> Version policy guard"
check_version

echo "==> Unit tests"
./gradlew testDebugUnitTest --stacktrace

echo "==> Lint (no baseline; aborts on lint errors, warnings reported only)"
./gradlew lintDebug --stacktrace

echo "==> Assemble debug"
./gradlew assembleDebug --stacktrace

echo "==> Room codegen guard (AppDatabase_Impl must be generated)"
./gradlew :app:kspDebugKotlin --rerun --stacktrace
test -f app/build/generated/ksp/debug/kotlin/app/frank/db/AppDatabase_Impl.kt

echo "==> Assemble benchmark module"
./gradlew :benchmark:assemble

echo "==> Assemble release (R8/keep-rules gate, unsigned)"
./gradlew assembleRelease --stacktrace

echo "Verification gate passed."
