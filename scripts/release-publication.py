"""Validate hosted GitHub Release state and assets against local release files."""

import hashlib
import json
import re
import sys
from pathlib import Path

TAG = re.compile(r"^v[0-9]+\.[0-9]+\.[0-9]+$")
SHA256 = re.compile(r"^[0-9a-f]{64}$")
DIGEST = re.compile(r"^sha256:([0-9a-f]{64})$")


def fail(message):
    raise ValueError(message)


def read_json(path):
    try:
        value = json.loads(Path(path).read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError) as error:
        raise ValueError(f"Could not read JSON from {path}") from error
    if not isinstance(value, dict):
        fail(f"Expected a JSON object in {path}")
    return value


def read_bytes(path):
    try:
        return Path(path).read_bytes()
    except OSError as error:
        raise ValueError(f"Could not read {path}") from error


def digest(data):
    return hashlib.sha256(data).hexdigest()


def validate_metadata(metadata, tag):
    if metadata.get("schemaVersion") != 1:
        fail("Invalid update metadata schema")
    checksum = metadata.get("sha256")
    size = metadata.get("sizeBytes")
    if not isinstance(checksum, str) or not SHA256.fullmatch(checksum):
        fail("Invalid update metadata sha256")
    if type(size) is not int or size <= 0:
        fail("Invalid update metadata sizeBytes")
    expected_apk = f"agro-{tag}.apk"
    download = metadata.get("downloadUrl")
    if not isinstance(download, str) or not download.endswith(f"/{tag}/{expected_apk}"):
        fail("Invalid update metadata downloadUrl")
    return expected_apk


def validate_release_state(release, tag, state, commit):
    if release.get("tag_name") != tag:
        fail(f"Release tag does not match {tag}")
    draft = release.get("draft")
    immutable = release.get("immutable")
    prerelease = release.get("prerelease")
    if prerelease is True:
        fail("Prerelease releases are not published")
    if state == "draft":
        if draft is not True:
            fail("Expected a draft release")
        if immutable is True:
            fail("Draft release must not be immutable")
        if release.get("target_commitish") != commit:
            fail("Draft target does not match the authorized commit")
    elif state in ("published", "existing"):
        if draft is not False:
            fail("Release is not published")
        if immutable is not True:
            fail("Published release is not immutable")
    else:
        fail(f"Unknown release state: {state}")


def validate_assets(release, tag, metadata, metadata_path, local_assets, hosted_metadata):
    apk_name = validate_metadata(metadata, tag)
    checksum_name = f"{apk_name}.sha256"
    expected_names = {apk_name, checksum_name, "update.json"}
    assets = release.get("assets")
    if not isinstance(assets, list):
        fail("Release asset inventory does not match")
    by_name = {}
    for asset in assets:
        if not isinstance(asset, dict) or not isinstance(asset.get("name"), str):
            fail("Release asset inventory does not match")
        name = asset["name"]
        if name in by_name:
            fail("Release asset inventory does not match")
        by_name[name] = asset
    if set(by_name) != expected_names:
        fail("Release asset inventory does not match")
    parsed = {}
    for name, asset in by_name.items():
        if asset.get("state") != "uploaded":
            fail(f"Release asset {name} is not uploaded")
        size = asset.get("size")
        digest_value = asset.get("digest")
        match = DIGEST.fullmatch(digest_value) if isinstance(digest_value, str) else None
        if type(size) is not int or size <= 0:
            fail(f"Invalid size for release asset {name}")
        if not match:
            fail(f"Invalid SHA-256 digest for release asset {name}")
        parsed[name] = (size, match[1])

    def expect(name, data, label):
        size, asset_digest = parsed[name]
        if size != len(data):
            fail(f"Release asset {name} size does not match {label}")
        if asset_digest != digest(data):
            fail(f"Release asset {name} digest does not match {label}")

    apk_size = metadata["sizeBytes"]
    apk_digest = metadata["sha256"]
    if parsed[apk_name][0] != apk_size:
        fail(f"Release asset {apk_name} size does not match metadata")
    if parsed[apk_name][1] != apk_digest:
        fail(f"Release asset {apk_name} digest does not match metadata")

    checksum_bytes = f"{apk_digest}  {apk_name}\n".encode()
    if local_assets != "-":
        apk_bytes = read_bytes(Path(local_assets) / apk_name)
        if len(apk_bytes) != apk_size or digest(apk_bytes) != apk_digest:
            fail("Local APK does not match metadata")
        expect(apk_name, apk_bytes, "local APK")
        checksum_local = read_bytes(Path(local_assets) / checksum_name)
        if checksum_local != checksum_bytes:
            fail("Local checksum file does not match metadata")
        expect(checksum_name, checksum_local, "local checksum")
    else:
        expect(checksum_name, checksum_bytes, "metadata")

    local_metadata_bytes = read_bytes(metadata_path)
    if hosted_metadata != "-":
        hosted = read_json(hosted_metadata)
        local = dict(metadata)
        hosted_copy = dict(hosted)
        local.pop("publishedAt", None)
        hosted_copy.pop("publishedAt", None)
        if local != hosted_copy:
            fail("Hosted metadata does not match local metadata")
        expect("update.json", read_bytes(hosted_metadata), "hosted metadata")
    else:
        expect("update.json", local_metadata_bytes, "local metadata")


def main():
    if len(sys.argv) != 9 or sys.argv[1] != "verify":
        fail("Usage: release-publication.py verify <release> <tag> <state> <commit> <metadata> <assets|-> <hosted|->")
    release_path, tag, state, commit, metadata_path, local_assets, hosted_metadata = sys.argv[2:]
    if not TAG.fullmatch(tag):
        fail("Invalid release tag")
    release = read_json(release_path)
    metadata = read_json(metadata_path)
    validate_release_state(release, tag, state, commit)
    validate_assets(release, tag, metadata, metadata_path, local_assets, hosted_metadata)


if __name__ == "__main__":
    try:
        main()
    except ValueError as error:
        sys.stderr.write(f"{error}\n")
        sys.exit(1)
