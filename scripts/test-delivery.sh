#!/usr/bin/env bash
# Exercise the same public guards as CI against a disposable checkout subset.
set -euo pipefail
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
mkdir -p "$work/gradle/wrapper" "$work/docs/operations"
cp -R .github scripts gradle.properties "$work/"
cp docs/operations/ci-cd.md "$work/docs/operations/"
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
