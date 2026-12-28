#!/usr/bin/env python3
"""Exercise hosted release asset validation through its public CLI."""

import hashlib
import json
import subprocess
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
VALIDATOR = ROOT / "scripts/release-publication.py"
TAG = "v0.1.0"
APK = f"agro-{TAG}.apk"
COMMIT = "1234567890abcdef1234567890abcdef12345678"


def digest(data):
    return hashlib.sha256(data).hexdigest()


def write(path, data):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(data)


def fixture(root, published_at="2026-12-28T12:00:00Z", apk=b"apk-bytes", metadata_overrides=None):
    root = Path(root)
    assets = root / "assets"
    metadata = {
        "schemaVersion": 1,
        "versionName": "0.1.0",
        "versionCode": 1,
        "publishedAt": published_at,
        "applicationId": "com.joseslavkis.agro.mobile",
        "minSdk": 34,
        "downloadUrl": f"https://github.com/example/agro/releases/download/{TAG}/{APK}",
        "sizeBytes": len(apk),
        "sha256": digest(apk),
        "releaseNotes": "- Notas",
        "signingCertificateSha256": "A" * 64,
        "sourceCommit": COMMIT,
    }
    if metadata_overrides:
        metadata.update(metadata_overrides)
    metadata_bytes = (json.dumps(metadata, ensure_ascii=False, indent=2) + "\n").encode()
    checksum_bytes = f"{metadata['sha256']}  {APK}\n".encode()
    write(assets / APK, apk)
    write(assets / f"{APK}.sha256", checksum_bytes)
    write(assets / "update.json", metadata_bytes)
    write(root / "update.json", metadata_bytes)
    asset_list = []
    for name, data in ((APK, apk), (f"{APK}.sha256", checksum_bytes), ("update.json", metadata_bytes)):
        asset_list.append({
            "name": name,
            "state": "uploaded",
            "size": len(data),
            "digest": f"sha256:{digest(data)}",
        })
    return root, metadata, asset_list


def release(asset_list, draft=False, immutable=True, prerelease=False, target=COMMIT):
    return {
        "id": 17,
        "tag_name": TAG,
        "draft": draft,
        "immutable": immutable,
        "prerelease": prerelease,
        "target_commitish": target,
        "assets": asset_list,
    }


def run(root, release_json, state, assets="assets", metadata="update.json", hosted="-", commit=COMMIT):
    root = Path(root)
    release_file = root / "release.json"
    release_file.write_text(json.dumps(release_json), encoding="utf-8")
    args = [
        sys.executable, str(VALIDATOR), "verify", str(release_file), TAG, state, commit,
        str(root / metadata), str(root / assets) if assets != "-" else "-",
        str(root / hosted) if hosted != "-" else "-",
    ]
    return subprocess.run(args, text=True, capture_output=True)


def expect(run_result, rc, message):
    if run_result.returncode != rc or (message and message not in run_result.stderr):
        raise AssertionError(
            f"Expected rc={rc} containing {message!r}; got rc={run_result.returncode}, "
            f"stdout={run_result.stdout!r}, stderr={run_result.stderr!r}"
        )


def main():
    with tempfile.TemporaryDirectory() as base:
        base = Path(base)
        cases = {
            "draft": fixture(base / "draft"), "published": fixture(base / "published"),
            "empty": fixture(base / "empty"), "state": fixture(base / "state"),
            "size": fixture(base / "size"), "digest": fixture(base / "digest"),
            "checksum": fixture(base / "checksum"), "metadata": fixture(base / "metadata"),
            "extra": fixture(base / "extra"), "prerelease": fixture(base / "prerelease"),
            "mutable": fixture(base / "mutable"), "wrongdraft": fixture(base / "wrongdraft"),
            "hosted": fixture(base / "hosted"), "existing": fixture(base / "existing"),
            "hostedmeta": fixture(base / "hostedmeta"), "badschema": fixture(base / "badschema"),
        }
        root, _, assets = cases["draft"]
        expect(run(root, release(assets, draft=True, immutable=False), "draft"), 0, "")

        wrong_target = release(assets, draft=True, immutable=False, target="9" * 40)
        expect(run(root, wrong_target, "draft"), 1, "target")

        root, _, assets = cases["published"]
        expect(run(root, release(assets), "published"), 0, "")
        expect(run(root, release(assets, immutable=False), "published"), 1, "not immutable")
        expect(run(root, release(assets, prerelease=True), "published"), 1, "Prerelease")
        expect(run(root, release(assets, draft=True, immutable=False), "published"), 1, "not published")

        root, _, assets = cases["empty"]
        expect(run(root, release([], draft=True, immutable=False), "draft"), 1, "inventory")

        root, _, assets = cases["state"]
        assets[0]["state"] = "open"
        expect(run(root, release(assets, draft=True, immutable=False), "draft"), 1, "not uploaded")

        root, _, assets = cases["size"]
        assets[0]["size"] += 1
        expect(run(root, release(assets, draft=True, immutable=False), "draft"), 1, "size")

        root, _, assets = cases["digest"]
        assets[0]["digest"] = "sha256:" + "0" * 64
        expect(run(root, release(assets, draft=True, immutable=False), "draft"), 1, "digest")

        root, _, assets = cases["checksum"]
        assets[1]["digest"] = "sha256:" + "0" * 64
        expect(run(root, release(assets, draft=True, immutable=False), "draft"), 1, "digest")

        root, _, assets = cases["metadata"]
        assets[2]["digest"] = "sha256:" + "0" * 64
        expect(run(root, release(assets, draft=True, immutable=False), "draft"), 1, "digest")

        root, _, assets = cases["extra"]
        assets.append({"name": "extra.txt", "state": "uploaded", "size": 1, "digest": "sha256:" + "0" * 64})
        expect(run(root, release(assets, draft=True, immutable=False), "draft"), 1, "inventory")

        root, _, assets = cases["prerelease"]
        assets[0]["digest"] = assets[0]["digest"]  # keep local data valid
        expect(run(root, release(assets, prerelease=True), "published"), 1, "Prerelease")

        root, _, assets = cases["mutable"]
        expect(run(root, release(assets, immutable=False), "published"), 1, "not immutable")
        expect(run(root, release(assets, immutable=False), "existing"), 1, "not immutable")

        root, _, assets = cases["wrongdraft"]
        expect(run(root, release(assets, draft=False), "draft"), 1, "draft")

        root, metadata, assets = cases["hosted"]
        expect(run(root, release(assets), "published", assets="-"), 0, "")
        assets[0]["digest"] = "sha256:" + "0" * 64
        expect(run(root, release(assets), "published", assets="-"), 1, "digest")

        root, local_metadata, local_assets = cases["existing"]
        hosted_root, hosted_metadata, hosted_assets = fixture(
            root / "hosted-copy", published_at="2026-12-29T12:00:00Z"
        )
        hosted_bytes = (json.dumps(hosted_metadata, ensure_ascii=False, indent=2) + "\n").encode()
        write(root / "existing-update.json", hosted_bytes)
        expect(run(root, release(hosted_assets), "existing", hosted="existing-update.json"), 0, "")
        hosted_assets[0]["digest"] = "sha256:" + "0" * 64
        write(root / "existing-update.json", hosted_bytes)
        expect(run(root, release(hosted_assets), "existing", hosted="existing-update.json"), 1, "digest")

        root, local_metadata, assets = cases["hostedmeta"]
        hosted_root, hosted_metadata, hosted_assets = fixture(
            root / "hosted-meta", metadata_overrides={"versionCode": 2}
        )
        hosted_bytes = (json.dumps(hosted_metadata, ensure_ascii=False, indent=2) + "\n").encode()
        write(root / "hosted-meta.json", hosted_bytes)
        expect(run(root, release(hosted_assets), "existing", hosted="hosted-meta.json"), 1, "metadata")

        root, _, assets = cases["badschema"]
        metadata_file = root / "update.json"
        metadata = json.loads(metadata_file.read_text(encoding="utf-8"))
        metadata["schemaVersion"] = 2
        write(metadata_file, (json.dumps(metadata, ensure_ascii=False, indent=2) + "\n").encode())
        expect(run(root, release(assets, draft=True, immutable=False), "draft"), 1, "metadata")

    print("Release publication validation checks passed")


if __name__ == "__main__":
    main()
