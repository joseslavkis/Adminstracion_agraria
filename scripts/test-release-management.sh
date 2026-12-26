#!/usr/bin/env bash
# Exercises release metadata with real tooling and publication with a local fake.
set -euo pipefail

work=$(mktemp -d "${TMPDIR:-/tmp}/agro-release-test.XXXXXX")
trap 'rm -rf "$work"' EXIT
export TMPDIR="$work/tmp"
mkdir "$TMPDIR"
sdk=${ANDROID_HOME:?}
platform="$sdk/platforms/android-37/android.jar"
[[ -f $platform ]] || platform="$sdk/platforms/android-37.0/android.jar"
aapt="$sdk/build-tools/36.0.0/aapt"
root=$PWD
export GITHUB_REPOSITORY=example/agro GITHUB_SHA=0123456789abcdef0123456789abcdef01234567
export GITHUB_REF=refs/heads/main GITHUB_EVENT_NAME=workflow_dispatch
export AUTHORIZED_COMMIT=$GITHUB_SHA PUBLICATION_ENABLED=true
export VERSION_NAME=0.1.0 VERSION_CODE=2
artifact_dir="$work/artifacts"
mkdir -p "$artifact_dir" "$work/bin"

cat > "$work/AndroidManifest.xml" <<'EOF'
<manifest xmlns:android="http://schemas.android.com/apk/res/android"
    package="com.joseslavkis.agro.mobile" android:versionCode="2" android:versionName="0.1.0">
    <uses-sdk android:minSdkVersion="28" />
    <application android:label="Agro"/>
</manifest>
EOF
"$aapt" package -f -M "$work/AndroidManifest.xml" -I "$platform" -F "$work/unsigned.apk"
keytool -genkeypair -keystore "$work/test.p12" -storepass test-only -alias fixture \
    -dname 'CN=Agro fixture' -keyalg RSA -keysize 2048 -validity 1 > "$work/keytool.log" 2>&1
apksigner="$sdk/build-tools/36.0.0/apksigner"
"$apksigner" sign --ks "$work/test.p12" --ks-pass pass:test-only --v4-signing-enabled false \
    --out "$artifact_dir/app-release-signed.apk" "$work/unsigned.apk"
"$apksigner" verify --print-certs "$artifact_dir/app-release-signed.apk" |
    sed -n 's/^Signer #1 certificate SHA-256 digest: //p' |
    tr '[:lower:]' '[:upper:]' > "$artifact_dir/signing-cert.sha256"
export EXPECTED_CERT
EXPECTED_CERT=$(cat "$artifact_dir/signing-cert.sha256")

meta() { python3 "$root/scripts/release-metadata.py" "$artifact_dir"; }
reject() {
    local expected=$1
    shift
    if "$@" > "$work/rejected" 2>&1 || ! grep -Fq "$expected" "$work/rejected"; then
        cat "$work/rejected" >&2
        echo "Expected rejection: $expected" >&2
        exit 1
    fi
}

cd "$work"
export RELEASE_NOTES='- Novedades de prueba.'
meta
apk=agro-v0.1.0.apk
jq -e --arg commit "$GITHUB_SHA" --arg notes '- Novedades de prueba.' --arg name "$apk" '
  .schemaVersion == 1 and .versionName == "0.1.0" and .versionCode == 2 and .minSdk == 28
  and .applicationId == "com.joseslavkis.agro.mobile" and .sourceCommit == $commit
  and .releaseNotes == $notes and .downloadUrl == ("https://github.com/example/agro/releases/download/v0.1.0/" + $name)
  and (.publishedAt | test("^20[0-9]{2}-[0-9]{2}-[0-9]{2}T"))
' "$artifact_dir/update.json" >/dev/null
[[ $(jq -r .sizeBytes "$artifact_dir/update.json") == "$(wc -c < "$artifact_dir/$apk" | tr -d ' ')" ]]
[[ $(jq -r .sha256 "$artifact_dir/update.json") == "$(shasum -a 256 "$artifact_dir/$apk" | cut -d ' ' -f 1)" ]]
(cd "$artifact_dir" && shasum -a 256 -c "$apk.sha256")
RELEASE_NOTES=' ' reject 'Release notes are empty' meta
VERSION_CODE=3 reject 'APK version does not match Gradle' meta
mkdir debug
sed 's/com.joseslavkis.agro.mobile/com.joseslavkis.agro.mobile.debug/' \
    AndroidManifest.xml > debug/AndroidManifest.xml
"$aapt" package -f -M debug/AndroidManifest.xml -I "$platform" -F "$artifact_dir/app-release-signed.apk"
reject 'Refusing a non-production APK' meta

cat > "$work/bin/gh" <<'EOF'
#!/usr/bin/env bash
set -euo pipefail
case "$*" in
    "api repos/example/agro/git/ref/heads/main "*) echo "${REMOTE_HEAD:-$GITHUB_SHA}" ;;
    "api repos/example/agro/git/ref/tags/v0.1.0 "*) echo "${REMOTE_TAG:-$GITHUB_SHA}" ;;
    "api --paginate repos/example/agro/releases?per_page=100 "*) printf '%s\n' "${RELEASES:-}" ;;
    "api --method POST repos/example/agro/git/refs "*)
        printf 'tag %s\n' "$*" >> "$GH_LOG"
        exit "${POST_EXIT:-0}" ;;
    "release download --pattern update.json --output - -- v0.0.9") cat "$PREVIOUS_METADATA" ;;
    "release create v0.1.0 "*)
        metadata=${!#}
        if [[ $metadata != "$TMPDIR"/*/update.json || ! -f $metadata ]]; then
            echo "Staged metadata is outside the isolated temporary directory" >&2
            exit 1
        fi
        printf 'draft %s\n' "$*" >> "$GH_LOG" ;;
    "release edit v0.1.0 "*) printf 'publish %s\n' "$*" >> "$GH_LOG" ;;
    *) echo "Unexpected GitHub call: $*" >&2; exit 1 ;;
esac
EOF
chmod +x "$work/bin/gh"
export PATH="$work/bin:$PATH" GH_LOG="$work/gh.log" PREVIOUS_METADATA="$work/previous.json"
: > "$GH_LOG"
publish() { bash "$root/scripts/publish-release.sh" "$artifact_dir"; }
cp "$artifact_dir/$apk" "$artifact_dir/app-release-signed.apk"
cp "$artifact_dir/update.json" "$work/original.json"
for expression in '.versionCode = 5' '.versionName = "0.1.0-01"' \
    '.schemaVersion = true' '.versionCode = {"n": 2}' '.versionCode = "2"' '. = []'; do
    jq "$expression" "$work/original.json" > "$artifact_dir/update.json"
    reject 'Metadata does not match the verified APK' publish
    [[ ! -s $GH_LOG ]]
done
cp "$work/original.json" "$artifact_dir/update.json"

AUTHORIZED_COMMIT=invalid reject 'explicitly authorized main commit' publish
PUBLICATION_ENABLED=false reject 'Publication is disabled' publish
REMOTE_HEAD=wrong reject 'main no longer points' publish
RELEASES=$'v0.1.0\ttrue' reject 'Release already exists' publish
jq '.versionName = "0.0.9" | .versionCode = 2' "$artifact_dir/update.json" > "$PREVIOUS_METADATA"
RELEASES=$'v0.0.9\tfalse' reject 'versionCode must exceed' publish
jq '.versionCode = 1 | .signingCertificateSha256 = "other"' "$PREVIOUS_METADATA" > "$work/wrong-signer.json"
PREVIOUS_METADATA="$work/wrong-signer.json" RELEASES=$'v0.0.9\tfalse' reject 'signing identity changed' publish
cp "$artifact_dir/$apk" "$work/pristine.apk"
printf 'unexpected' >> "$artifact_dir/$apk"
reject 'Could not inspect the APK' publish
mv "$work/pristine.apk" "$artifact_dir/$apk"
EXPECTED_CERT="$(printf '%064d' 0)" reject 'APK signing identity does not match' publish
EXPECTED_CERT='' reject 'APK signing identity does not match' publish
EXPECTED_CERT=invalid reject 'APK signing identity does not match' publish
[[ ! -s $GH_LOG ]]

jq '.publishedAt = "2025-01-01T00:00:00Z"' "$work/original.json" > "$artifact_dir/update.json"
cp "$artifact_dir/update.json" "$work/before-failure.json"
if POST_EXIT=22 publish; then
    echo 'Published despite failed tag creation' >&2
    exit 1
fi
cmp "$work/before-failure.json" "$artifact_dir/update.json"
[[ $(cut -d ' ' -f 1 "$GH_LOG") == tag ]]
: > "$GH_LOG"

REMOTE_TAG=wrong reject 'tag does not point to the authorized commit' publish
cmp "$work/before-failure.json" "$artifact_dir/update.json"
[[ $(cut -d ' ' -f 1 "$GH_LOG") == $'tag\ndraft' ]]
: > "$GH_LOG"
jq '.versionCode = 1' "$PREVIOUS_METADATA" > "$work/previous-valid.json"
PREVIOUS_METADATA="$work/previous-valid.json" RELEASES=$'v0.0.9\tfalse' publish
[[ $(cut -d ' ' -f 1 "$GH_LOG") == $'tag\ndraft\npublish' ]]
grep -Fq "sha=$GITHUB_SHA" "$GH_LOG"
grep -Fq -- '--draft --verify-tag' "$GH_LOG"
if grep '^draft ' "$GH_LOG" | grep -q -- '--latest'; then exit 1; fi
grep -Fq 'agro-v0.1.0.apk.sha256' "$GH_LOG"
grep -Fq 'update.json' "$GH_LOG"
grep -Fq -- '--draft=false --latest=true' "$GH_LOG"
[[ -z $(find "$TMPDIR" -mindepth 1 -maxdepth 1 -type d -name 'agro-release.*' -print) ]]

: > "$GH_LOG"
sed 's/versionName="0.1.0"/versionName="0.1.0-rc.1"/' AndroidManifest.xml > debug/AndroidManifest.xml
export VERSION_NAME=0.1.0-rc.1
export RELEASE_NOTES='- Novedades de prueba preliminares.'
"$aapt" package -f -M debug/AndroidManifest.xml -I "$platform" -F "$work/prerelease.apk"
"$apksigner" sign --ks "$work/test.p12" --ks-pass pass:test-only --v4-signing-enabled false \
    --out "$artifact_dir/app-release-signed.apk" "$work/prerelease.apk"
meta
publish
grep -Fq -- '--draft --verify-tag --prerelease' "$GH_LOG"
grep -Fq -- '--draft=false --prerelease --latest=false' "$GH_LOG"
echo 'Release management checks passed'
