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
#   - baseVersionName never decreases from the parent commit or origin/main
#     (when run locally on a branch), and is not below any stable tag reachable
#     from HEAD
#   - baseVersionCode is a valid positive Android versionCode (1..2100000000)
#   - baseVersionCode never decreases from the parent commit or any released
#     stable tag reachable from HEAD, and does not exceed this commit's commit count
#   - fastlane changelogs exist for baseVersionCode in every published locale
#   - a baseVersionName already tagged on an older commit was bumped
#
# Returns 0 when $1 > $2 for strict MAJOR.MINOR.PATCH strings.
semver_gt() {
  local a_major a_minor a_patch b_major b_minor b_patch
  IFS=. read -r a_major a_minor a_patch <<< "$1"
  IFS=. read -r b_major b_minor b_patch <<< "$2"
  if (( a_major > b_major )); then return 0; fi
  if (( a_major < b_major )); then return 1; fi
  if (( a_minor > b_minor )); then return 0; fi
  if (( a_minor < b_minor )); then return 1; fi
  if (( a_patch > b_patch )); then return 0; fi
  return 1
}

strict_semver() {
  printf '%s\n' "$1" | grep -Eq '^(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)$'
}

valid_version_code() {
  local value="$1"
  printf '%s\n' "$value" | grep -Eq '^[1-9][0-9]*$' &&
    [ "${#value}" -le 10 ] &&
    [ "$value" -le 2100000000 ]
}

check_version() {
  local version_name version_code commit_count released_commit locale changelog
  local parent_commit parent_gradle parent_version_name parent_version_code
  local origin_gradle origin_version_name origin_version_code
  local latest_tag latest_tag_code tag tag_code
  version_name="$(sed -n 's/^val baseVersionName = "\([^"]*\)".*/\1/p' app/build.gradle.kts | head -n 1 | tr -d '\r')"
  version_code="$(sed -n 's/^val baseVersionCode = \([0-9][0-9]*\).*/\1/p' app/build.gradle.kts | head -n 1 | tr -d '\r')"

  if ! strict_semver "$version_name"; then
    echo "::error::baseVersionName must be strict MAJOR.MINOR.PATCH SemVer (no leading zeros), got \"$version_name\"" >&2
    exit 1
  fi
  if ! valid_version_code "$version_code"; then
    echo "::error::baseVersionCode must be an integer in 1..2100000000, got \"$version_code\"" >&2
    exit 1
  fi

  parent_commit="$(git rev-parse -q --verify HEAD^ 2>/dev/null || true)"
  if [ -n "$parent_commit" ]; then
    if ! parent_gradle="$(git show "${parent_commit}:app/build.gradle.kts" 2>/dev/null)"; then
      echo "::error::could not read app/build.gradle.kts at parent commit ${parent_commit}" >&2
      exit 1
    fi
    parent_version_name="$(printf '%s\n' "$parent_gradle" | sed -n 's/^val baseVersionName = "\([^"]*\)".*/\1/p' | head -n 1 | tr -d '\r')"
    parent_version_code="$(printf '%s\n' "$parent_gradle" | sed -n 's/^val baseVersionCode = \([0-9][0-9]*\).*/\1/p' | head -n 1 | tr -d '\r')"
    # A future refactor may change how the version constants are declared: warn
    # and skip the parent comparison instead of blocking that refactor commit.
    # The current commit's shape is still checked above, and every other commit
    # with the same shape enforces the ordering.
    if ! strict_semver "$parent_version_name"; then
      echo "::warning::could not extract strict SemVer baseVersionName from parent commit ${parent_commit} (got \"${parent_version_name}\"); skipping parent baseVersionName comparison" >&2
    elif semver_gt "$parent_version_name" "$version_name"; then
      echo "::error::baseVersionName ${version_name} is lower than ${parent_version_name} in HEAD^; never move baseVersionName backwards" >&2
      exit 1
    fi
    if ! valid_version_code "$parent_version_code"; then
      echo "::warning::could not extract valid baseVersionCode from parent commit ${parent_commit} (got \"${parent_version_code}\"); skipping parent baseVersionCode comparison" >&2
    elif [ "$version_code" -lt "$parent_version_code" ]; then
      echo "::error::baseVersionCode ${version_code} is lower than ${parent_version_code} in HEAD^; never decrease versionCode" >&2
      exit 1
    fi
  fi

  # Locally on a branch compare against the fetched main tip too: a stale branch
  # must update instead of passing locally while the PR merge commit fails CI.
  # Skipped in GitHub Actions: its HEAD^ comparison above is authoritative, and
  # a stale queued Nightly run must not fail this check. Fetch origin/main first.
  if [ -z "${GITHUB_ACTIONS:-}" ] && git symbolic-ref -q HEAD >/dev/null 2>&1 && git rev-parse -q --verify refs/remotes/origin/main >/dev/null 2>&1; then
    if ! origin_gradle="$(git show refs/remotes/origin/main:app/build.gradle.kts 2>/dev/null)"; then
      echo "::error::could not read app/build.gradle.kts at refs/remotes/origin/main" >&2
      exit 1
    fi
    origin_version_name="$(printf '%s\n' "$origin_gradle" | sed -n 's/^val baseVersionName = "\([^"]*\)".*/\1/p' | head -n 1 | tr -d '\r')"
    origin_version_code="$(printf '%s\n' "$origin_gradle" | sed -n 's/^val baseVersionCode = \([0-9][0-9]*\).*/\1/p' | head -n 1 | tr -d '\r')"
    if ! strict_semver "$origin_version_name"; then
      echo "::warning::could not extract strict SemVer baseVersionName from origin/main (got \"${origin_version_name}\"); skipping origin/main baseVersionName comparison" >&2
    elif semver_gt "$origin_version_name" "$version_name"; then
      echo "::error::baseVersionName ${version_name} is lower than origin/main ${origin_version_name}; update the branch and never move baseVersionName backwards" >&2
      exit 1
    fi
    if ! valid_version_code "$origin_version_code"; then
      echo "::warning::could not extract valid baseVersionCode from origin/main (got \"${origin_version_code}\"); skipping origin/main baseVersionCode comparison" >&2
    elif [ "$version_code" -lt "$origin_version_code" ]; then
      echo "::error::baseVersionCode ${version_code} is lower than origin/main ${origin_version_code}; update the branch and never decrease versionCode" >&2
      exit 1
    fi
  fi

  latest_tag=""
  latest_tag_code=""
  while IFS= read -r tag; do
    if strict_semver "$tag"; then
      if [ -z "$latest_tag" ] || semver_gt "$tag" "$latest_tag"; then
        latest_tag="$tag"
      fi
      tag_code="$(git rev-list --count "refs/tags/${tag}")"
      if [ -z "$latest_tag_code" ] || [ "$tag_code" -gt "$latest_tag_code" ]; then
        latest_tag_code="$tag_code"
      fi
    fi
  done < <(git tag --merged HEAD)
  if [ -n "$latest_tag" ] && semver_gt "$latest_tag" "$version_name"; then
    echo "::error::baseVersionName ${version_name} is lower than released stable tag ${latest_tag} reachable from HEAD; keep versions increasing per SemVer" >&2
    exit 1
  fi
  if [ -n "$latest_tag_code" ] && [ "$version_code" -lt "$latest_tag_code" ]; then
    echo "::error::baseVersionCode ${version_code} is lower than a released stable tag reachable from HEAD (highest released versionCode ${latest_tag_code}); never reuse or decrease versionCode" >&2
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
