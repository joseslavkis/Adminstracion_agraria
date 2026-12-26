#!/bin/sh
# Local guardrails; actual environment protection must be checked on GitHub.
set -eu
grep -Fq 'only as environment secrets' docs/operations/ci-cd.md
if grep -Eq 'repository secrets work too' docs/operations/ci-cd.md ||
    grep -Eq 'secrets\.|pull_request_target|continue-on-error:' .github/workflows/ci.yml; then
    echo 'Unsafe signing scope or CI configuration' >&2
    exit 1
fi
grep -q '^      name: release$' .github/workflows/release.yml
grep -q '^  workflow_dispatch:' .github/workflows/release.yml
for workflow in .github/workflows/*.yml; do
    grep -q '^  contents: read$' "$workflow"
    if grep -E '^[[:space:]]*run: ./gradlew ' "$workflow" |
        grep -Ev 'run: ./gradlew --dependency-verification strict (resolveDependencies ktlintCheck detekt lint test assembleDebug|:app:assembleRelease :app:bundleRelease)$'; then
        echo "Unexpected Gradle invocation in $workflow" >&2
        exit 1
    fi
    grep -Fq 'run: ./gradlew --dependency-verification strict resolveDependencies ktlintCheck detekt lint test assembleDebug' "$workflow"
    if grep -Eq -- '--write-verification-metadata|--dependency-verification[= ]+(off|lenient)|continue-on-error:' "$workflow"; then
        echo "Unsafe verification override in $workflow" >&2
        exit 1
    fi
    if grep 'uses:' "$workflow" | grep -Ev '@[0-9a-f]{40}([[:space:]]|$)'; then
        echo "Unpinned action in $workflow" >&2
        exit 1
    fi
done
