#!/usr/bin/env bash
# Full verification gate mirrored by .github/workflows/ci.yml.
# CI runs this after .github/actions/gradle-env constrains the runner heap.
# On Windows, run from WSL or Git Bash.
set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/.."

echo "==> Version policy guard"
bash scripts/check-version.sh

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
