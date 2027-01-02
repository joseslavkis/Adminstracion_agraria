#!/usr/bin/env bash
# Exercises release metadata with real tooling and publication with a local fake.
set -euo pipefail

work=$(mktemp -d "${TMPDIR:-/tmp}/agro-release-test.XXXXXX")
trap 'rm -rf "$work"' EXIT
export TMPDIR="$work/tmp"
mkdir "$TMPDIR"
sdk=${ANDROID_HOME:?}
platform="$sdk/platforms/android-37.1/android.jar"
aapt="$sdk/build-tools/36.0.0/aapt"
root=$PWD
export GITHUB_REPOSITORY=example/agro GITHUB_SHA=0123456789abcdef0123456789abcdef01234567
export GITHUB_REF=refs/heads/main GITHUB_EVENT_NAME=workflow_dispatch
export AUTHORIZED_COMMIT=$GITHUB_SHA PUBLICATION_ENABLED=true
export VERSION_NAME=0.1.0 VERSION_CODE=2
artifact_dir="$work/artifacts"
metadata_dir="$work/metadata"
state_dir="$work/state"
mkdir -p "$artifact_dir" "$work/bin" "$metadata_dir" "$state_dir" "$work/output"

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
accept() {
    if ! "$@" > "$work/accepted" 2>&1; then
        cat "$work/accepted" >&2
        echo "Expected acceptance: $*" >&2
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
cp "$work/artifacts/$apk" "$work/pristine.apk"
cp "$work/pristine.apk" "$artifact_dir/app-release-signed.apk"
cp "$artifact_dir/update.json" "$work/original.json"

cat > "$work/bin/gh" <<'PY'
#!/usr/bin/env python3
import hashlib
import json
import os
import sys
from pathlib import Path

args = sys.argv[1:]
state = Path(os.environ["GH_STATE_DIR"])
metadata_dir = Path(os.environ["METADATA_DIR"])
log = Path(os.environ["GH_LOG"])


def fail(message, code=1):
    print(message, file=sys.stderr)
    sys.exit(code)


def write_log(kind):
    with log.open("a", encoding="utf-8") as stream:
        stream.write(kind + " " + " ".join(args) + "\n")


def sha256(path):
    return hashlib.sha256(Path(path).read_bytes()).hexdigest()


def load_releases():
    path = state / "releases.json"
    return json.loads(path.read_text(encoding="utf-8")) if path.exists() else []


def save_releases(releases):
    (state / "releases.json").write_text(json.dumps(releases), encoding="utf-8")


def main_sha():
    return (state / "main").read_text(encoding="utf-8").strip()


def assets_for(files):
    assets = []
    for name, path in files:
        data = Path(path).read_bytes()
        assets.append({
            "name": name,
            "state": "uploaded",
            "size": len(data),
            "digest": "sha256:" + hashlib.sha256(data).hexdigest(),
        })
    mode = os.environ.get("FAKE_ASSET_MODE", "")
    if mode == "empty":
        return []
    if mode == "open" and assets:
        assets[0]["state"] = "open"
    if mode == "baddigest" and assets:
        assets[0]["digest"] = "sha256:" + "0" * 64
    if mode == "badsize" and assets:
        assets[0]["size"] += 1
    if mode == "extra":
        assets.append({"name": "extra.txt", "state": "uploaded", "size": 1,
                       "digest": "sha256:" + "0" * 64})
    return assets


def jq_value():
    return args[args.index("--jq") + 1] if "--jq" in args else None


def endpoint():
    skip = False
    for arg in args[1:]:
        if skip:
            skip = False
            continue
        if arg == "--method":
            skip = True
            continue
        if arg.startswith("--") or arg.startswith(("ref=", "sha=")):
            continue
        return arg
    return ""


if args[:1] == ["api"]:
    ep = endpoint()
    jq = jq_value() or ""
    if ep.endswith("/git/ref/heads/main"):
        if os.environ.get("FLIP_HEAD_ON_DRAFT") == "true" and (state / "head-moved").exists():
            print(os.environ.get("NEXT_SHA", "wrong"))
        else:
            print(main_sha())
    elif "/releases?per_page=100" in ep:
        if "select(" in jq:
            print(os.environ.get("PUBLISHED_TAGS", ""))
        else:
            for release in load_releases():
                print(json.dumps(release, separators=(",", ":")))
    elif "/git/ref/tags/" in ep:
        tag = ep.split("/git/ref/tags/", 1)[1]
        path = state / f"tag-{tag}"
        if not path.exists():
            fail("HTTP 404: Not Found")
        print(path.read_text(encoding="utf-8").strip())
    elif "/releases/tags/" in ep:
        tag = ep.split("/releases/tags/", 1)[1]
        matches = [r for r in load_releases() if r.get("tag_name") == tag and not r.get("draft")]
        if not matches:
            fail("HTTP 404: Not Found")
        print(json.dumps(matches[0]))
    elif ep.endswith("/releases/latest"):
        print(os.environ.get("LATEST_TAG", "v0.1.0"))
    elif args[1:3] == ["--method", "DELETE"] and "/releases/" in ep:
        write_log("delete-by-id")
        release_id = int(ep.rsplit("/", 1)[1])
        releases = load_releases()
        match = next((r for r in releases if r.get("id") == release_id), None)
        if match is None:
            fail("missing release id", 91)
        if not match.get("draft"):
            fail("refusing to delete a public release", 90)
        releases = [r for r in releases if r.get("id") != release_id]
        save_releases(releases)
    elif args[1:3] == ["--method", "POST"] and ep.endswith("/git/refs"):
        fail("unexpected explicit tag creation", 92)
    else:
        fail("Unexpected GitHub API call: " + " ".join(args), 99)
elif args[:2] == ["release", "download"]:
    tag = args[-1]
    path = metadata_dir / f"{tag}.json"
    if not path.exists():
        fail(f"missing metadata for {tag}")
    sys.stdout.write(path.read_text(encoding="utf-8"))
elif args[:2] == ["release", "create"]:
    write_log("draft")
    tag = args[2]
    if "--draft" not in args or "--verify-tag" in args or "--prerelease" in args:
        fail("unexpected draft flags", 93)
    target = args[args.index("--target") + 1] if "--target" in args else ""
    if target != os.environ.get("GITHUB_SHA"):
        fail("draft target is not the authorized commit", 94)
    metadata = Path(args[-1])
    checksum = Path(args[-2])
    package = Path(args[-3])
    temp_root = os.environ.get("TMPDIR")
    if temp_root and not os.path.normpath(str(metadata)).startswith(os.path.normpath(temp_root) + "/"):
        fail("Staged metadata is outside the isolated temporary directory")
    if metadata.name != "update.json" or not metadata.is_file() or not package.is_file() or not checksum.is_file():
        fail("incomplete release files", 95)
    releases = load_releases()
    next_id = max([r.get("id", 0) for r in releases] + [0]) + 1
    release = {
        "id": next_id,
        "tag_name": tag,
        "draft": True,
        "immutable": False,
        "prerelease": False,
        "target_commitish": target,
        "assets": assets_for([
            (package.name, package), (checksum.name, checksum), ("update.json", metadata),
        ]),
    }
    releases.append(release)
    save_releases(releases)
    if os.environ.get("FLIP_HEAD_ON_DRAFT") == "true":
        (state / "head-moved").write_text(os.environ.get("NEXT_SHA", "wrong"), encoding="utf-8")
    if os.environ.get("TAG_APPEARS_ON_DRAFT") == "true":
        (state / f"tag-{tag}").write_text("conflict", encoding="utf-8")
elif args[:2] == ["release", "edit"]:
    write_log("publish")
    tag = args[2]
    releases = load_releases()
    match = next((r for r in releases if r.get("tag_name") == tag and r.get("draft")), None)
    if match is None:
        fail("missing draft release")
    match["draft"] = False
    match["immutable"] = os.environ.get("PUBLISH_IMMUTABLE", "true") == "true"
    match["prerelease"] = False
    commit = match.get("target_commitish")
    if os.environ.get("TAG_WRONG_ON_PUBLISH") == "true":
        commit = "wrong"
    (state / f"tag-{tag}").write_text(commit, encoding="utf-8")
    save_releases(releases)
elif args[:2] == ["release", "delete"]:
    fail("unexpected tag-based draft deletion", 96)
else:
    fail("Unexpected GitHub call: " + " ".join(args), 99)
PY
chmod +x "$work/bin/gh"
export PATH="$work/bin:$PATH" GH_LOG="$work/gh.log"
export GH_STATE_DIR="$state_dir" METADATA_DIR="$metadata_dir"

publish() { bash "$root/scripts/publish-release.sh" "$artifact_dir"; }
gate() {
    : > "$work/gate-output"
    GITHUB_OUTPUT="$work/gate-output" bash "$root/scripts/publish-release.sh" --gate "$@"
}
gate_value() { sed -n "s/^$1=//p" "$work/gate-output"; }
reset_fake() {
    : > "$GH_LOG"
    printf '%s' "$GITHUB_SHA" > "$state_dir/main"
    rm -f "$state_dir/tag-v0.1.0" "$state_dir/releases.json" "$state_dir/head-moved"
    rm -f "$metadata_dir"/*.json
    : > "$work/gate-output"
}
write_release() {
    local tag=$1 draft=$2 immutable=$3 prerelease=$4 target=$5 metadata_file=$6 apk_file=$7 checksum_file=$8
    python3 - "$state_dir/releases.json" "$tag" "$draft" "$immutable" "$prerelease" "$target" \
        "$metadata_file" "$apk_file" "$checksum_file" <<'PY'
import hashlib, json, sys
from pathlib import Path
path = Path(sys.argv[1])
releases = json.loads(path.read_text()) if path.exists() else []
tag, draft, immutable, prerelease, target = sys.argv[2:7]
metadata, apk, checksum = (Path(value) for value in sys.argv[7:10])
assets = []
if sys.argv[7] != "-":
    for name, file in (("update.json", metadata), (apk.name, apk), (checksum.name, checksum)):
        data = file.read_bytes()
        assets.append({"name": name, "state": "uploaded", "size": len(data),
                       "digest": "sha256:" + hashlib.sha256(data).hexdigest()})
release_id = max([r.get("id", 0) for r in releases] + [0]) + 1
releases.append({
    "id": release_id, "tag_name": tag, "draft": draft == "true",
    "immutable": immutable == "true", "prerelease": prerelease == "true",
    "target_commitish": target, "assets": assets,
})
path.write_text(json.dumps(releases))
PY
}
set_release_assets() {
    python3 - "$state_dir/releases.json" "$1" <<'PY'
import json, sys
from pathlib import Path
path = Path(sys.argv[1])
releases = json.loads(path.read_text())
releases[0]["assets"] = json.loads(sys.argv[2])
path.write_text(json.dumps(releases))
PY
}
tweak_release() {
    python3 - "$state_dir/releases.json" "$1" <<'PY'
import json, sys
from pathlib import Path
path = Path(sys.argv[1])
releases = json.loads(path.read_text())
expr = sys.argv[2]
if expr == "not-immutable":
    releases[0]["immutable"] = False
elif expr == "not-draft":
    releases[0]["draft"] = False
elif expr == "prerelease":
    releases[0]["prerelease"] = True
path.write_text(json.dumps(releases))
PY
}
prepare_local_previous() {
    jq '.versionName = "0.0.9" | .versionCode = 1' "$work/original.json" > "$metadata_dir/v0.0.9.json"
    write_release v0.0.9 false true false "$GITHUB_SHA" - - -
}
prepare_existing_public() {
    jq '.publishedAt = "2025-01-01T00:00:00Z"' "$work/original.json" > "$metadata_dir/v0.1.0.json"
    mkdir -p "$work/remote"
    cp "$artifact_dir/$apk" "$work/remote/$apk"
    cp "$artifact_dir/$apk.sha256" "$work/remote/$apk.sha256"
    write_release v0.1.0 false true false "$GITHUB_SHA" "$metadata_dir/v0.1.0.json" \
        "$work/remote/$apk" "$work/remote/$apk.sha256"
    printf '%s' "$GITHUB_SHA" > "$state_dir/tag-v0.1.0"
}

reset_fake
for expression in '.versionCode = 5' '.versionName = "0.1.0-01"' \
    '.schemaVersion = true' '.versionCode = {"n": 2}' '.versionCode = "2"' '. = []'; do
    jq "$expression" "$work/original.json" > "$artifact_dir/update.json"
    reject 'Metadata does not match the verified APK' publish
    [[ ! -s $GH_LOG ]]
done
cp "$work/original.json" "$artifact_dir/update.json"

AUTHORIZED_COMMIT=invalid reject 'explicitly authorized main commit' publish
GITHUB_REF=refs/heads/feature reject 'authorized main commit' publish
GITHUB_EVENT_NAME=push GITHUB_REF=refs/heads/feature AUTHORIZED_COMMIT='' reject 'authorized main commit' publish
GITHUB_REF=refs/heads/dev reject 'authorized main commit' publish
GITHUB_EVENT_NAME=push GITHUB_REF=refs/heads/dev AUTHORIZED_COMMIT='' reject 'authorized main commit' publish
GITHUB_REF=refs/heads/dev reject 'authorized main commit' gate "$GITHUB_SHA"
GITHUB_EVENT_NAME=push GITHUB_REF=refs/heads/dev reject 'authorized main commit' gate "$GITHUB_SHA"
GITHUB_REF=refs/heads/pull/123/merge reject 'authorized main commit' publish
PUBLICATION_ENABLED=false reject 'Publication is disabled' publish
printf 'wrong' > "$state_dir/main"
reject 'main no longer points' publish
printf '%s' "$GITHUB_SHA" > "$state_dir/main"
[[ ! -s $GH_LOG ]]

prepare_local_previous
jq '.versionName = "0.0.9"' "$work/original.json" > "$metadata_dir/v0.0.9.json"
reject 'versionCode must exceed' publish
jq '.versionName = "0.0.9" | .versionCode = 3' "$work/original.json" > "$metadata_dir/v0.0.9.json"
reject 'versionCode must exceed' publish
jq '.versionName = "0.0.9" | .versionCode = 1 | .signingCertificateSha256 = "other"' \
    "$work/original.json" > "$metadata_dir/v0.0.9.json"
reject 'signing identity changed' publish
jq '.schemaVersion = 2' "$metadata_dir/v0.0.9.json" > "$work/invalid-previous.json"
cp "$work/invalid-previous.json" "$metadata_dir/v0.0.9.json"
reject 'Invalid published metadata for v0.0.9' publish
rm "$metadata_dir/v0.0.9.json"
reject 'Could not verify published metadata for v0.0.9' publish
[[ ! -s $GH_LOG ]]

reset_fake
prepare_existing_public
accept publish
grep -Fq 'already published' "$work/accepted"
[[ ! -s $GH_LOG ]]
LATEST_TAG=v0.0.8 reject 'not marked as latest' publish
set_release_assets '[]'
reject 'inventory' publish
reset_fake
prepare_existing_public
set_release_assets "$(python3 - "$state_dir/releases.json" <<'PY'
import json, sys
releases = json.load(open(sys.argv[1]))
assets = releases[0]["assets"]
assets[0]["digest"] = "sha256:" + "0" * 64
print(json.dumps(assets))
PY
)"
reject 'digest' publish
reset_fake
prepare_existing_public
tweak_release not-immutable
reject 'not immutable' publish
reset_fake
prepare_existing_public
jq '.signingCertificateSha256 = "other"' "$metadata_dir/v0.1.0.json" > "$work/target-other.json"
cp "$work/target-other.json" "$metadata_dir/v0.1.0.json"
reject 'signing identity changed' publish
reset_fake
prepare_existing_public
jq '.versionCode = 3' "$metadata_dir/v0.1.0.json" > "$work/target-code.json"
cp "$work/target-code.json" "$metadata_dir/v0.1.0.json"
reject 'Release already exists: v0.1.0' publish
reset_fake
prepare_existing_public
jq '.schemaVersion = 2' "$metadata_dir/v0.1.0.json" > "$work/target-invalid.json"
cp "$work/target-invalid.json" "$metadata_dir/v0.1.0.json"
reject 'Invalid published metadata for v0.1.0' publish
[[ ! -s $GH_LOG ]]

reset_fake
prepare_local_previous
printf 'existing' > "$state_dir/tag-v0.1.0"
reject 'tag already exists' publish
[[ ! -s $GH_LOG ]]
rm "$state_dir/tag-v0.1.0"

reset_fake
prepare_local_previous
FLIP_HEAD_ON_DRAFT=true NEXT_SHA=ffffffffffffffffffffffffffffffffffffffff \
    reject 'main no longer points' publish
[[ $(cut -d ' ' -f 1 "$GH_LOG") == draft ]]
[[ ! -f $state_dir/tag-v0.1.0 ]]
: > "$GH_LOG"
printf '%s' "$GITHUB_SHA" > "$state_dir/main"
accept publish
[[ $(cut -d ' ' -f 1 "$GH_LOG") == $'delete-by-id\ndraft\npublish' ]]
grep -Eq '^delete-by-id api --method DELETE repos/example/agro/releases/[0-9]+$' "$GH_LOG"
[[ $(cat "$state_dir/tag-v0.1.0") == "$GITHUB_SHA" ]]
grep -Fq -- '--draft --target' "$GH_LOG"
if grep '^draft ' "$GH_LOG" | grep -q -- '--verify-tag\|--prerelease'; then exit 1; fi
grep -Fq -- '--draft=false --latest=true' "$GH_LOG"

reset_fake
prepare_local_previous
TAG_APPEARS_ON_DRAFT=true reject 'tag already exists' publish
[[ $(cut -d ' ' -f 1 "$GH_LOG") == draft ]]
if grep -q '^publish ' "$GH_LOG"; then exit 1; fi

reset_fake
prepare_local_previous
PUBLISH_IMMUTABLE=false reject 'not immutable' publish
[[ $(cut -d ' ' -f 1 "$GH_LOG") == $'draft\npublish' ]]
reset_fake
prepare_local_previous
TAG_WRONG_ON_PUBLISH=true reject 'tag does not point to the authorized commit' publish
reset_fake
prepare_local_previous
LATEST_TAG=v0.0.8 reject 'not marked as latest' publish
reset_fake
prepare_local_previous
FAKE_ASSET_MODE=empty reject 'inventory' publish
reset_fake
prepare_local_previous
FAKE_ASSET_MODE=open reject 'not uploaded' publish
reset_fake
prepare_local_previous
FAKE_ASSET_MODE=baddigest reject 'digest' publish
reset_fake
prepare_local_previous
FAKE_ASSET_MODE=badsize reject 'size' publish

reset_fake
prepare_local_previous
accept publish
[[ $(cut -d ' ' -f 1 "$GH_LOG") == $'draft\npublish' ]]
grep -Fq -- "--target $GITHUB_SHA" "$GH_LOG"
if grep '^draft ' "$GH_LOG" | grep -q -- '--verify-tag\|--latest'; then exit 1; fi
grep -Fq 'agro-v0.1.0.apk.sha256' "$GH_LOG"
grep -Fq 'update.json' "$GH_LOG"
grep -Fq -- '--draft=false --latest=true' "$GH_LOG"
[[ -z $(find "$TMPDIR" -mindepth 1 -maxdepth 1 -type d -name 'agro-release.*' -print) ]]

reset_fake
prepare_local_previous
GITHUB_EVENT_NAME=push AUTHORIZED_COMMIT='' accept publish
[[ $(cut -d ' ' -f 1 "$GH_LOG") == $'draft\npublish' ]]

reset_fake
prepare_local_previous
printf 'existing' > "$state_dir/tag-v0.1.0"
reject 'tag already exists' gate
rm "$state_dir/tag-v0.1.0"
PUBLICATION_ENABLED=false gate
[[ $(gate_value enabled) == false && $(gate_value publish) == false ]]
PUBLICATION_ENABLED=false PUBLISH_REQUESTED=true reject 'Publication is disabled' gate
reset_fake
GITHUB_EVENT_NAME=push AUTHORIZED_COMMIT='' PUBLICATION_ENABLED=false gate "$GITHUB_SHA"
[[ $(gate_value enabled) == false ]]
reset_fake
prepare_local_previous
PUBLISH_REQUESTED=true reject 'main no longer points' gate ffffffffffffffffffffffffffffffffffffffff
reset_fake
prepare_local_previous
gate "$GITHUB_SHA"
[[ $(gate_value enabled) == true && $(gate_value publish) == true ]]
reset_fake
prepare_existing_public
gate "$GITHUB_SHA"
[[ $(gate_value enabled) == false && $(gate_value publish) == false ]]
LATEST_TAG=v0.0.8 reject 'not marked as latest' gate "$GITHUB_SHA"
reset_fake
prepare_existing_public
set_release_assets '[]'
reject 'inventory' gate "$GITHUB_SHA"
reset_fake
prepare_local_previous
rm -f "$state_dir/releases.json"
write_release v0.1.0 true false false "$GITHUB_SHA" "$artifact_dir/update.json" "$artifact_dir/$apk" "$artifact_dir/$apk.sha256"
gate "$GITHUB_SHA"
[[ $(gate_value enabled) == true ]]
reset_fake
prepare_local_previous
GITHUB_EVENT_NAME=workflow_dispatch PUBLISH_REQUESTED=true AUTHORIZED_COMMIT=invalid \
    reject 'explicitly authorized main commit' gate "$GITHUB_SHA"

export VERSION_NAME=0.1.0-rc.1 VERSION_CODE=2
cp "$artifact_dir/app-release-signed.apk" "$work/stable-signed.apk"
sed 's/versionName="0.1.0"/versionName="0.1.0-rc.1"/' AndroidManifest.xml > debug/AndroidManifest.xml
"$aapt" package -f -M debug/AndroidManifest.xml -I "$platform" -F "$work/prerelease.apk"
"$apksigner" sign --ks "$work/test.p12" --ks-pass pass:test-only --v4-signing-enabled false \
    --out "$artifact_dir/app-release-signed.apk" "$work/prerelease.apk"
export RELEASE_NOTES='- Preliminar.'
meta
reject 'Prerelease' publish
reject 'Prerelease' gate "$GITHUB_SHA"

notes_repo="$work/notes-repo"
mkdir "$notes_repo"
cd "$notes_repo"
git init -q
git config user.email test@example.com
git config user.name Test
mkdir -p app/src/main/kotlin/com/joseslavkis/agro/mobile core/domain/src/main/kotlin/fields .github/workflows
echo base > app/src/main/kotlin/com/joseslavkis/agro/mobile/AgroApplication.kt
git add .
git commit -qm 'chore: base inicial'
git tag v0.0.7
echo nav > app/src/main/kotlin/com/joseslavkis/agro/mobile/AgroNavigator.kt
mkdir -p app/src/main/kotlin/com/joseslavkis/agro/mobile/rainfall app/src/main/kotlin/com/joseslavkis/agro/mobile/updates
echo drawer > app/src/main/kotlin/com/joseslavkis/agro/mobile/AgroDrawer.kt
echo rain > app/src/main/kotlin/com/joseslavkis/agro/mobile/rainfall/RainfallFormScreen.kt
echo rain > app/src/main/kotlin/com/joseslavkis/agro/mobile/rainfall/RainfallScreen.kt
echo updates > app/src/main/kotlin/com/joseslavkis/agro/mobile/updates/UpdateMonitor.kt
git add .
git commit -qm 'feat: Agregar alertas de heladas'
git tag v0.0.8
echo internal > .github/workflows/ci.yml
git add .
git commit -qm 'fix(build): Repair internal deployment pipeline'
cp "$work/original.json" "$artifact_dir/update.json"
cp "$work/stable-signed.apk" "$artifact_dir/app-release-signed.apk"
export VERSION_NAME=0.1.0 VERSION_CODE=2 RELEASE_NOTES='' GITHUB_EVENT_NAME=push
export PUBLISHED_TAGS=$'v0.0.7'
meta
notes=$(jq -r .releaseNotes "$artifact_dir/update.json")
grep -Fq -- 'Navegación más simple y confiable' <<< "$notes"
grep -Fq -- 'Nueva navegación mediante menú hamburguesa' <<< "$notes"
grep -Fq -- 'Registro de lluvias y registro simultáneo en varios establecimientos' <<< "$notes"
grep -Fq -- 'Historial y gráficos de precipitaciones' <<< "$notes"
grep -Fq -- 'Actualizaciones dentro de Configuración' <<< "$notes"
if grep -Fq 'Repair internal' <<< "$notes" || grep -Fq 'Sin cambios visibles' <<< "$notes"; then exit 1; fi
VERSION_NAME=0.7.1 GITHUB_EVENT_NAME=push python3 - "$root/scripts/release-metadata.py" <<'PY' >/dev/null
import importlib.util
import os
import sys

spec = importlib.util.spec_from_file_location("release_metadata", sys.argv[1])
module = importlib.util.module_from_spec(spec)
spec.loader.exec_module(module)
notes = module.generated_notes()
assert "Registro de lluvias más estable" in notes
assert "Gráficos con referencias" in notes
assert "Menú lateral con un único icono" in notes
assert "Nueva navegación" not in notes
PY
VERSION_NAME=0.7.2 GITHUB_EVENT_NAME=push python3 - "$root/scripts/release-metadata.py" <<'PY' >/dev/null
import importlib.util
import os
import sys

spec = importlib.util.spec_from_file_location("release_metadata", sys.argv[1])
module = importlib.util.module_from_spec(spec)
spec.loader.exec_module(module)
notes = module.generated_notes()
assert "Navegación del menú lateral sin parpadeos" in notes
assert "Configuración pinta su propio fondo" in notes
assert "Nueva navegación" not in notes
PY
VERSION_NAME=0.8.0 GITHUB_EVENT_NAME=push python3 - "$root/scripts/release-metadata.py" <<'PY' >/dev/null
import importlib.util
import os
import sys

spec = importlib.util.spec_from_file_location("release_metadata", sys.argv[1])
module = importlib.util.module_from_spec(spec)
spec.loader.exec_module(module)
notes = module.generated_notes()
assert "Edición de perímetros abiertos" in notes
assert "Contorno cartográfico sin líneas blancas" in notes
assert "Navegación del menú lateral sin parpadeos" not in notes
PY
VERSION_NAME=0.8.1 GITHUB_EVENT_NAME=push python3 - "$root/scripts/release-metadata.py" <<'PY' >/dev/null
import importlib.util
import os
import sys

spec = importlib.util.spec_from_file_location("release_metadata", sys.argv[1])
module = importlib.util.module_from_spec(spec)
spec.loader.exec_module(module)
notes = module.generated_notes()
assert "Mapa estable al seleccionar" in notes
assert "Desplazamiento automático del mapa" in notes
assert "Edición de perímetros abiertos" not in notes
PY
VERSION_NAME=1.0.0 GITHUB_EVENT_NAME=push python3 -c 'import importlib.util, sys; spec = importlib.util.spec_from_file_location("release_metadata", sys.argv[1]); m = importlib.util.module_from_spec(spec); spec.loader.exec_module(m); notes = m.generated_notes(); expected = ["Nueva sección Ganadería", "siete categorías bovinas", "Traslados atómicos", "compensaciones enlazadas", "Sectores archivados", "Cabezas/ha", "semanales, mensuales y anuales", "Bienvenida mostrada una sola vez"]; assert all(e in notes for e in expected), notes; assert "Sin cambios visibles" not in notes and len(notes) <= m.MAX_RELEASE_NOTES; low = notes.lower(); assert all(f not in low for f in ("compraventa", "caravana", "equivalente vaca", "precio"))' "$root/scripts/release-metadata.py"
VERSION_NAME=1.1.0 GITHUB_EVENT_NAME=push python3 - "$root/scripts/release-metadata.py" <<'PY' >/dev/null
import importlib.util
import sys

spec = importlib.util.spec_from_file_location("release_metadata", sys.argv[1])
module = importlib.util.module_from_spec(spec)
spec.loader.exec_module(module)
notes = module.generated_notes()
low = notes.lower()
expected = (
    "campo completo",
    "superficie restante",
    "recorte asistido",
    "mapa ampliado",
    "avisos contextuales",
    "sin conexión",
)
assert all(term in low for term in expected), notes
assert "Sin cambios visibles" not in notes
assert len(notes) <= module.MAX_RELEASE_NOTES
assert 1 <= len(notes.splitlines()) <= 8
assert all(term not in low for term in ("compraventa", "caravana", "equivalente vaca", "precio"))
expected_paths = {
    "core/domain/src/main/kotlin/com/joseslavkis/agro/mobile/core/domain/livestock/WholeFieldLivestockLocation.kt":
        "Ganadería de campo completo y traslados sin delimitar sectores",
    "app/src/main/kotlin/com/joseslavkis/agro/mobile/livestock/operation/LivestockOperationViewModel.kt":
        "Registro ganadero de campo completo",
    "app/src/main/kotlin/com/joseslavkis/agro/mobile/fields/SectorMapLivestockPanel.kt":
        "Ganadería en el mapa y selección del campo completo",
    "app/src/main/kotlin/com/joseslavkis/agro/mobile/fields/SectorClipping.kt":
        "Sectores automáticos y recorte asistido",
}
for path, expected_note in expected_paths.items():
    phrase = next((label for pattern, label in module.NOTE_MAP if pattern.search(path)), None)
    assert phrase == expected_note, (path, phrase)
PY
echo 'Release management checks passed'
