#!/usr/bin/env bash
# Exercise the same public guards as CI against a disposable checkout subset.
set -euo pipefail
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
mkdir -p "$work/gradle/wrapper"
cp -R .github scripts gradle.properties "$work/"
cp gradle/wrapper/gradle-wrapper.properties "$work/gradle/wrapper/"
cd "$work"

reject() {
    if "$@" >/dev/null 2>&1; then
        echo "Unexpected acceptance: $*" >&2
        exit 1
    fi
}

sh scripts/check-delivery.sh
bash scripts/check-toolchain.sh
for file in .github/workflows/{ci,release}.yml; do
    cp "$file" original
    for override in '--dependency-verification off' '--dependency-verification lenient' '--write-verification-metadata sha256'; do
        sed "s/--dependency-verification strict/$override/g" original > "$file"
        reject sh scripts/check-delivery.sh
    done
    sed 's/assembleDebug$/assembleDebug --dependency-verification=off/' original > "$file"
    reject sh scripts/check-delivery.sh
    mv original "$file"
done

mutate_workflow() {
    local file=$1 change=$2
    cp "$file" original
    sed "$change" original > "$file"
    if cmp -s original "$file"; then
        echo "Workflow mutation did not apply: $file" >&2
        exit 1
    fi
    reject sh scripts/check-delivery.sh
    mv original "$file"
}

ci=.github/workflows/ci.yml
release=.github/workflows/release.yml
mutate_workflow "$ci" 's/pull_request:/pull_request_target:/'
mutate_workflow "$ci" '/^on:/,/^  workflow_dispatch:$/c\
on: [pull_request_target, push, workflow_dispatch]
'
mutate_workflow "$ci" '/^on:/,/^  workflow_dispatch:$/c\
on: pull_request_target
'
mutate_workflow "$ci" 's/persist-credentials: false/persist-credentials: true/'
mutate_workflow "$ci" 's/contents: read/contents: write/'
mutate_workflow "$ci" 's/actions\/checkout@[^ ]*/actions\/checkout@v7/'
mutate_workflow "$ci" 's/timeout-minutes: 45/continue-on-error: true/'
mutate_workflow "$ci" "s/sh scripts\\/check-delivery.sh/echo \"\${{ toJSON(secrets) }}\"/"
mutate_workflow "$ci" 's/if: always()/if: secrets.DELIVERY_TEST_PLACEHOLDER != null/'
mutate_workflow "$ci" '/pull_request:/,/push:/{s/      - dev/      - staging/;}'
mutate_workflow "$ci" '/^  push:/,/workflow_dispatch:/{s/      - dev/      - staging/;}'
mutate_workflow "$ci" '/pull_request:/,/push:/{s/      - main/      - staging/;}'
mutate_workflow "$ci" '/^  push:/,/workflow_dispatch:/{s/      - main/      - staging/;}'
mutate_workflow "$ci" 's/  workflow_dispatch:/  workflow_call:/'
mutate_workflow "$ci" 's/    runs-on: ubuntu-24.04/    runs-on: ubuntu-24.04\n    environment: release/'
mutate_workflow "$ci" "s/sh scripts\\/check-delivery.sh/bash scripts\\/publish-release.sh/"
mutate_workflow "$ci" 's/resolveDependencies ktlintCheck/:app:bundleRelease ktlintCheck/'
mutate_workflow "$ci" "s/bash scripts\\/test-delivery.sh/apksigner sign app.apk/"
mutate_workflow "$release" 's/^      - main$/      - main\n      - dev/'
mutate_workflow "$release" '/^  push:$/,/^      - main$/d'
mutate_workflow "$release" '/^  workflow_dispatch:$/,/^$/d'
mutate_workflow "$release" 's/^      - main$/      - feature/'
mutate_workflow "$release" 's/^  workflow_dispatch:$/  pull_request:\
  workflow_dispatch:/'
mutate_workflow "$release" 's/^        default: false$/        default: true/'
mutate_workflow "$release" "s/if: github.ref == 'refs\/heads\/main'/if: true/"
mutate_workflow "$release" "s/ || (github.event_name == 'workflow_dispatch' \\&\\& inputs.publish)//"
mutate_workflow "$release" 's/cancel-in-progress: false/cancel-in-progress: true/'
mutate_workflow "$release" 's/^permissions:/concurrency:\
  group: release-main\
  cancel-in-progress: false\
permissions:/'
mutate_workflow "$release" "s/ && needs.release.outputs.publish == 'true'//"
mutate_workflow "$release" "s/if: steps.preflight.outputs.enabled == 'true'/if: always()/"
mutate_workflow "$release" 's/main_sha="$(gh api .*/main_sha="$GITHUB_SHA"/'
mutate_workflow "$release" 's/needs: release/needs: verify/'
mutate_workflow "$release" 's/name: release$/name: staging/'
mutate_workflow "$release" 's/needs: verify/needs: verify\
    permissions: write-all/'
mutate_workflow "$release" "s/PUBLISH_REQUESTED: .*/PUBLISH_REQUESTED: \${{ secrets[\"ANDROID_KEYSTORE_BASE64\"] }}/"
mutate_workflow "$release" "s/vars.ANDROID_RELEASE_PUBLICATION_ENABLED/inputs.publish/"
mutate_workflow "$release" "s/if: steps.gate.outputs.enabled == 'true'/if: always()/"
mutate_workflow "$release" 's/AUTHORIZED_COMMIT: \${{ inputs.authorized_commit }}/AUTHORIZED_COMMIT: \${{ github.sha }}/'
mutate_workflow "$release" 's/bash scripts\/publish-release.sh "\$artifacts"/echo skip/'

cp gradle.properties original
for invalid in appVersionName=1.2.3-01 appVersionCode=0; do
    sed "s/^${invalid%%=*}=.*/$invalid/" original > gradle.properties
    reject bash scripts/check-toolchain.sh
done
cp original gradle.properties
echo 'appVersionCode=1' >> gradle.properties
reject bash scripts/check-toolchain.sh
mv original gradle.properties
wrapper=gradle/wrapper/gradle-wrapper.properties
cp "$wrapper" original
sed '/^distributionSha256Sum=/d' original > "$wrapper"
reject bash scripts/check-toolchain.sh
