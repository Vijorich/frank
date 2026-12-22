#!/usr/bin/env bash
# Cheap version-policy guard that must hold at every commit (release-time
# equality and tag checks live in .github/workflows/release.yml):
#   - baseVersionName is strict MAJOR.MINOR.PATCH SemVer without leading zeros
#   - baseVersionCode is a valid positive Android versionCode (1..2100000000)
#   - baseVersionCode does not exceed this commit's commit count
#   - fastlane changelogs exist for baseVersionCode in every published locale
set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/.."

VERSION_NAME="$(sed -n 's/^val baseVersionName = "\([^"]*\)".*/\1/p' app/build.gradle.kts | head -n 1 | tr -d '\r')"
VERSION_CODE="$(sed -n 's/^val baseVersionCode = \([0-9][0-9]*\).*/\1/p' app/build.gradle.kts | head -n 1 | tr -d '\r')"

if ! printf '%s\n' "$VERSION_NAME" | grep -Eq '^(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)$'; then
  echo "::error::baseVersionName must be strict MAJOR.MINOR.PATCH SemVer (no leading zeros), got \"$VERSION_NAME\"" >&2
  exit 1
fi
if ! printf '%s\n' "$VERSION_CODE" | grep -Eq '^[1-9][0-9]*$' || [ "${#VERSION_CODE}" -gt 10 ] || [ "$VERSION_CODE" -gt 2100000000 ]; then
  echo "::error::baseVersionCode must be an integer in 1..2100000000, got \"$VERSION_CODE\"" >&2
  exit 1
fi

COMMIT_COUNT="$(git rev-list --count HEAD)"
if ! printf '%s\n' "$COMMIT_COUNT" | grep -Eq '^[1-9][0-9]*$'; then
  echo "::error::could not compute a positive commit count (got \"$COMMIT_COUNT\"); is the git history shallow?" >&2
  exit 1
fi
if [ "$VERSION_CODE" -gt "$COMMIT_COUNT" ]; then
  echo "::error::baseVersionCode $VERSION_CODE exceeds the current commit count $COMMIT_COUNT; set baseVersionCode to the release commit's count" >&2
  exit 1
fi

for locale in en-US ru-RU; do
  CHANGELOG="fastlane/metadata/android/${locale}/changelogs/${VERSION_CODE}.txt"
  if [ ! -s "$CHANGELOG" ]; then
    echo "::error::missing or empty $CHANGELOG (changelogs are named by versionCode)" >&2
    exit 1
  fi
done

# After a stable tag, the next commit on main must bump baseVersionName so
# nightlies sort above the released version. The tagged commit itself is exempt.
RELEASED_COMMIT="$(git rev-parse -q --verify "refs/tags/v${VERSION_NAME}^{commit}" 2>/dev/null || true)"
if [ -n "$RELEASED_COMMIT" ] && [ "$RELEASED_COMMIT" != "$(git rev-parse HEAD)" ]; then
  echo "::error::baseVersionName ${VERSION_NAME} was already released as v${VERSION_NAME}; bump it to the next planned version" >&2
  exit 1
fi

echo "Version policy OK: ${VERSION_NAME} (versionCode ${VERSION_CODE}, commit count ${COMMIT_COUNT})"
