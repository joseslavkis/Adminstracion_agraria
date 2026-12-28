#!/usr/bin/env bash
set -euo pipefail

fail() { echo "::error::$*" >&2; exit 1; }
scripts=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
export GH_REPO=${GITHUB_REPOSITORY:?}
export GH_PROMPT_DISABLED=1
api="repos/$GH_REPO"
validator="$scripts/release-publication.py"

write_outputs() {
    if [[ -n ${GITHUB_OUTPUT:-} ]]; then
        printf 'enabled=%s\npublish=%s\n' "$1" "$2" >> "$GITHUB_OUTPUT"
    fi
}

gate=false
if [[ ${1:-} == --gate ]]; then
    gate=true
    shift
fi

if [[ ${PUBLICATION_ENABLED:-} != true ]]; then
    if [[ ${GITHUB_EVENT_NAME:-} == workflow_dispatch && ${PUBLISH_REQUESTED:-} == true ]]; then
        fail 'Publication is disabled in the protected release environment'
    fi
    [[ $gate == true ]] || fail 'Publication is disabled in the protected release environment'
    write_outputs false false
    echo 'Publication is disabled in the protected release environment; skipping signing'
    exit 0
fi

[[ ${GITHUB_REF:-} == refs/heads/main && ${GITHUB_SHA:-} =~ ^[0-9a-f]{40}$ ]] ||
    fail 'Publication requires an authorized main commit'
case ${GITHUB_EVENT_NAME:-} in
    push) ;;
    workflow_dispatch)
        if [[ $gate == false || ${PUBLISH_REQUESTED:-} == true ]]; then
            [[ ${AUTHORIZED_COMMIT:-} == "$GITHUB_SHA" ]] ||
                fail 'Publication requires an explicitly authorized main commit'
        fi
        ;;
    *) fail 'Publication requires an authorized main commit' ;;
esac

if [[ $gate == true ]]; then
    observed_main=${1:-}
    if [[ -z $observed_main ]]; then
        observed_main=$(gh api "$api/git/ref/heads/main" --jq .object.sha) || fail 'Could not verify remote main'
    fi
    [[ $observed_main =~ ^[0-9a-f]{40}$ ]] || fail 'Could not verify remote main'
    if [[ $observed_main != "$GITHUB_SHA" ]]; then
        if [[ ${PUBLISH_REQUESTED:-} != true ]]; then
            write_outputs false false
            echo 'Remote main advanced; skipping publication'
            exit 0
        fi
        fail 'Remote main no longer points to the authorized commit'
    fi
else
    [[ $(gh api "$api/git/ref/heads/main" --jq .object.sha) == "$GITHUB_SHA" ]] ||
        fail 'Remote main no longer points to the authorized commit'
fi

require_main() {
    [[ $(gh api "$api/git/ref/heads/main" --jq .object.sha) == "$GITHUB_SHA" ]] ||
        fail 'Remote main no longer points to the authorized commit'
}

staging=$(mktemp -d "${TMPDIR:-/tmp}/agro-release.XXXXXX")
trap 'rm -rf -- "$staging"' EXIT
release_file="$staging/release.json"

if [[ $gate == true ]]; then
    artifacts=""
    version=${VERSION_NAME:?}
    code=${VERSION_CODE:?}
    [[ $code =~ ^[1-9][0-9]*$ ]] || fail 'Unsupported release version'
    metadata=""
    cert=$(printf '%s' "${EXPECTED_CERT:-}" | tr -d '[:space:]:' | tr '[:lower:]' '[:upper:]')
    identity=""
    if [[ $cert =~ ^[0-9A-F]{64}$ ]]; then
        identity="[\"com.joseslavkis.agro.mobile\",\"$cert\"]"
    fi
else
    artifacts=$1
    python3 "$scripts/release-metadata.py" "$artifacts" "$staging"
    metadata="$staging/update.json"
    version=$(jq -er '.versionName' "$metadata")
    code=$(jq -er '.versionCode' "$metadata")
    identity=$(jq -c '[.applicationId, .signingCertificateSha256]' "$metadata")
fi

if [[ ${version%%+*} == *-* ]]; then
    fail 'Prerelease versions are not published'
fi
[[ $version =~ ^([0-9]+\.[0-9]+\.[0-9]+)(\+[0-9A-Za-z.-]+)?$ ]] || fail 'Unsupported release version'
tag="v${BASH_REMATCH[1]}"
apk="agro-$tag.apk"

metadata_code() {
    jq -er '
      select(.schemaVersion == 1) | .versionCode
      | select(type == "number" and floor == . and . > 0 and . <= 2100000000)
    ' <<< "$1" 2>/dev/null || fail "Invalid published metadata for $2"
}

check_identity() {
    if [[ -n $identity ]]; then
        [[ $1 == "$identity" ]] || fail "Application or signing identity changed since $2"
    else
        [[ $1 == '["com.joseslavkis.agro.mobile",'* ]] || fail "Application or signing identity changed since $2"
    fi
}

fetch_releases() {
    gh api --paginate "$api/releases?per_page=100" --jq '.[] | @json' || fail 'Could not list releases'
}

find_target() {
    local releases=$1 expected_draft=$2 matched="" count=0 release_json
    while IFS= read -r release_json; do
        [[ -n $release_json ]] || continue
        if [[ $(jq -r '.tag_name // empty' <<< "$release_json") == "$tag" &&
              $(jq -r '.draft' <<< "$release_json") == "$expected_draft" ]]; then
            matched=$release_json
            count=$((count + 1))
        fi
    done <<< "$releases"
    [[ $count == 1 ]] || return 1
    printf '%s' "$matched"
}

verify_release_json() {
    local release_json=$1 state=$2 commit=$3 metadata_path=$4 assets_path=$5 hosted_path=${6:--}
    printf '%s' "$release_json" > "$release_file"
    python3 "$validator" verify "$release_file" "$tag" "$state" "$commit" \
        "$metadata_path" "$assets_path" "$hosted_path" || fail "Release validation failed for $tag"
}

releases=$(fetch_releases)
target_public=""
target_draft=""
while IFS= read -r release_json; do
    [[ -n $release_json ]] || continue
    rel_tag=$(jq -er '.tag_name' <<< "$release_json") || fail 'Invalid release response'
    rel_draft=$(jq -r '.draft' <<< "$release_json") || fail 'Invalid release response'
    [[ $rel_draft == true || $rel_draft == false ]] || fail 'Invalid release response'
    if [[ $rel_tag == "$tag" ]]; then
        if [[ $rel_draft == true ]]; then
            [[ -z $target_public && -z $target_draft ]] || fail "Release already exists: $tag"
            rel_id=$(jq -er '.id' <<< "$release_json") || fail "Could not identify draft release: $tag"
            [[ $rel_id =~ ^[1-9][0-9]*$ ]] || fail "Could not identify draft release: $tag"
            [[ $(jq -r '.prerelease // false' <<< "$release_json") == false ]] ||
                fail "Conflicting draft release: $tag"
            unexpected=$(jq -r --arg apk "$apk" \
                '.assets[]?.name | select(. != $apk and . != ($apk + ".sha256") and . != "update.json")' \
                <<< "$release_json") || fail "Invalid draft release assets: $tag"
            [[ -z $unexpected ]] || fail "Conflicting draft release assets: $tag"
            target_draft=$release_json
        else
            [[ -z $target_public && -z $target_draft ]] || fail "Release already exists: $tag"
            target_public=$release_json
        fi
        continue
    fi
    [[ $rel_draft == false ]] || continue
    previous_metadata=$(gh release download --pattern update.json --output - -- "$rel_tag") ||
        fail "Could not verify published metadata for $rel_tag"
    previous_code=$(metadata_code "$previous_metadata" "$rel_tag")
    ((code > previous_code)) || fail "versionCode must exceed every published version ($rel_tag: $previous_code)"
    previous_identity=$(jq -c '[.applicationId, .signingCertificateSha256]' <<< "$previous_metadata")
    check_identity "$previous_identity" "$rel_tag"
done <<< "$releases"

if [[ -n $target_public ]]; then
    hosted_file="$staging/hosted-update.json"
    gh release download --pattern update.json --output - -- "$tag" > "$hosted_file" ||
        fail "Could not verify published metadata for $tag"
    hosted_metadata=$(cat "$hosted_file")
    hosted_code=$(metadata_code "$hosted_metadata" "$tag")
    hosted_version=$(jq -er '.versionName' <<< "$hosted_metadata" 2>/dev/null) ||
        fail "Invalid published metadata for $tag"
    hosted_identity=$(jq -c '[.applicationId, .signingCertificateSha256]' <<< "$hosted_metadata")
    check_identity "$hosted_identity" "$tag"
    [[ $hosted_version == "$version" && $hosted_code == "$code" ]] || fail "Release already exists: $tag"
    if [[ $gate == true ]]; then
        verify_release_json "$target_public" existing - "$hosted_file" - -
    else
        verify_release_json "$target_public" existing - "$metadata" "$artifacts" "$hosted_file"
    fi
    source_commit=$(jq -er '.sourceCommit' <<< "$hosted_metadata" 2>/dev/null) ||
        fail "Invalid published metadata for $tag"
    [[ $source_commit =~ ^[0-9a-f]{40}$ ]] || fail "Invalid published metadata for $tag"
    tag_sha=$(gh api "$api/git/ref/tags/$tag" --jq .object.sha 2>/dev/null) ||
        fail "Release tag is missing: $tag"
    [[ $tag_sha == "$source_commit" ]] || fail 'Release tag does not point to the authorized commit'
    latest=$(gh api "$api/releases/latest" --jq .tag_name) || fail 'Could not verify latest release'
    [[ $latest == "$tag" ]] || fail "Published release $tag is not marked as latest"
    if [[ $gate == true ]]; then
        write_outputs false false
        echo "Release $tag already published; skipping signing and publication"
    else
        echo "Release $tag already published for $version ($code); skipping publication"
    fi
    exit 0
fi

if tag_sha=$(gh api "$api/git/ref/tags/$tag" --jq .object.sha 2>/dev/null); then
    fail "Release tag already exists: $tag"
fi

if [[ $gate == true ]]; then
    write_outputs true true
    echo "Publication preflight passed for $tag"
    exit 0
fi

require_main
if [[ -n $target_draft ]]; then
    draft_id=$(jq -er '.id' <<< "$target_draft")
    current_draft=$(find_target "$(fetch_releases)" true) || fail "Draft release is missing: $tag"
    [[ $(jq -r '.id' <<< "$current_draft") == "$draft_id" &&
       $(jq -r '.draft' <<< "$current_draft") == true &&
       $(jq -r '.tag_name' <<< "$current_draft") == "$tag" ]] ||
        fail "Conflicting draft release: $tag"
    gh api --method DELETE "$api/releases/$draft_id" >/dev/null ||
        fail "Could not remove incomplete draft release: $tag"
fi

gh release create "$tag" --draft --target "$GITHUB_SHA" --title "Agro $version" \
    --notes-file "$artifacts/release-notes.md" "$artifacts/$apk" "$artifacts/$apk.sha256" "$metadata"
draft_json=$(find_target "$(fetch_releases)" true) || fail "Draft release is missing: $tag"
verify_release_json "$draft_json" draft "$GITHUB_SHA" "$metadata" "$artifacts"

require_main
if tag_sha=$(gh api "$api/git/ref/tags/$tag" --jq .object.sha 2>/dev/null); then
    fail "Release tag already exists: $tag"
fi
refreshed=$(fetch_releases)
public_json=""
while IFS= read -r release_json; do
    [[ -n $release_json ]] || continue
    if [[ $(jq -r '.tag_name // empty' <<< "$release_json") == "$tag" &&
          $(jq -r '.draft' <<< "$release_json") == false ]]; then
        public_json=$release_json
    fi
done <<< "$refreshed"
[[ -z $public_json ]] || fail "Release already exists: $tag"
draft_json=$(find_target "$refreshed" true) || fail "Draft release is missing: $tag"
verify_release_json "$draft_json" draft "$GITHUB_SHA" "$metadata" "$artifacts"

gh release edit "$tag" --draft=false --latest=true
published_json=$(gh api "$api/releases/tags/$tag" --jq .) || fail "Could not verify published release $tag"
verify_release_json "$published_json" published "$GITHUB_SHA" "$metadata" "$artifacts"
tag_sha=$(gh api "$api/git/ref/tags/$tag" --jq .object.sha 2>/dev/null) ||
    fail 'Release tag was not created by publication'
[[ $tag_sha == "$GITHUB_SHA" ]] || fail 'Release tag does not point to the authorized commit'
latest=$(gh api "$api/releases/latest" --jq .tag_name) || fail 'Could not verify latest release'
[[ $latest == "$tag" ]] || fail "Published release $tag is not marked as latest"
echo "Published immutable release $tag for $version ($code)"
