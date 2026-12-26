#!/usr/bin/env bash
set -euo pipefail

fail() { echo "::error::$*" >&2; exit 1; }

[[ ${PUBLICATION_ENABLED:-} == true ]] || fail 'Publication is disabled in the protected release environment'
[[ ${GITHUB_EVENT_NAME:-} == workflow_dispatch && ${GITHUB_REF:-} == refs/heads/main &&
   ${GITHUB_SHA:-} =~ ^[0-9a-f]{40}$ && ${AUTHORIZED_COMMIT:-} == "$GITHUB_SHA" ]] ||
    fail 'Publication requires an explicitly authorized main commit'

export GH_REPO=${GITHUB_REPOSITORY:?}
export GH_PROMPT_DISABLED=1
api="repos/$GH_REPO"
require_main() {
    [[ $(gh api "$api/git/ref/heads/main" --jq .object.sha) == "$GITHUB_SHA" ]] ||
        fail 'Remote main no longer points to the authorized commit'
}
require_main

artifacts=$1
scripts=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
staging=$(mktemp -d "${TMPDIR:-/tmp}/agro-release.XXXXXX")
trap 'rm -rf -- "$staging"' EXIT
python3 "$scripts/release-metadata.py" "$artifacts" "$staging"
metadata="$staging/update.json"
version=$(jq -er '.versionName' "$metadata")
core=${version%%+*}
tag="v${core%%-*}"
apk="agro-$tag.apk"
code=$(jq -er '.versionCode' "$metadata")
identity=$(jq -c '[.applicationId, .signingCertificateSha256]' "$metadata")

releases=$(gh api --paginate "$api/releases?per_page=100" --jq '.[] | [.tag_name, .draft] | @tsv')
while IFS=$'\t' read -r previous draft; do
    [[ -n $previous ]] || continue
    [[ $previous != "$tag" ]] || fail "Release already exists: $tag"
    [[ $draft == false ]] || continue
    previous_metadata=$(gh release download --pattern update.json --output - -- "$previous") ||
        fail "Could not verify published metadata for $previous"
    previous_code=$(jq -er '
      select(.schemaVersion == 1) | .versionCode
      | select(type == "number" and floor == . and . > 0 and . <= 2100000000)
    ' <<< "$previous_metadata") || fail "Invalid published metadata for $previous"
    ((code > previous_code)) || fail "versionCode must exceed every published version ($previous: $previous_code)"
    previous_identity=$(jq -c '[.applicationId, .signingCertificateSha256]' <<< "$previous_metadata")
    [[ $previous_identity == "$identity" ]] || fail "Application or signing identity changed since $previous"
done <<< "$releases"

draft_flags=(--draft --verify-tag)
publish_flags=(--draft=false --latest=true)
if [[ $core == *-* ]]; then
    draft_flags+=(--prerelease)
    publish_flags=(--draft=false --prerelease --latest=false)
fi
require_main
# Creating the ref, rather than updating it, also rejects tags without a release.
gh api --method POST "$api/git/refs" -f "ref=refs/tags/$tag" -f "sha=$GITHUB_SHA" >/dev/null
gh release create "$tag" "${draft_flags[@]}" --title "Agro $version" \
    --notes-file "$artifacts/release-notes.md" "$artifacts/$apk" "$artifacts/$apk.sha256" "$metadata"
[[ $(gh api "$api/git/ref/tags/$tag" --jq .object.sha) == "$GITHUB_SHA" ]] ||
    fail 'Release tag does not point to the authorized commit'
gh release edit "$tag" "${publish_flags[@]}"
