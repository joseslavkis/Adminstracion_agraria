"""Read and describe the signed universal APK produced by the release job."""

import hashlib
import json
import os
import re
import shutil
import subprocess
import sys
from datetime import datetime, timezone
from pathlib import Path

MAX_RELEASE_NOTES = 4000


def field(pattern, text):
    match = re.search(pattern, text, re.MULTILINE)
    if not match:
        raise ValueError(f"Missing release information: {pattern}")
    return match[1]


def asset_name():
    version = os.environ["VERSION_NAME"]
    core = field(r"^([0-9]+\.[0-9]+\.[0-9]+)(?:[-+]|$)", version)
    return f"agro-v{core}.apk"


def describe(apk, expected_cert):
    build_tools = Path(os.environ["ANDROID_HOME"]) / "build-tools/36.0.0"
    try:
        badging = subprocess.check_output([str(build_tools / "aapt"), "dump", "badging", str(apk)], text=True)
    except subprocess.CalledProcessError as error:
        raise ValueError("Could not inspect the APK") from error
    package = field(r"^package: (.+)$", badging)
    app_id = field(r"(?:^| )name='([^']+)'", package)
    if app_id != "com.joseslavkis.agro.mobile" or "application-debuggable" in badging:
        raise ValueError("Refusing a non-production APK")
    version = field(r" versionName='([^']+)'", package)
    code = int(field(r" versionCode='([0-9]+)'", package))
    if version != os.environ["VERSION_NAME"] or code != int(os.environ["VERSION_CODE"]):
        raise ValueError("APK version does not match Gradle")
    if not 0 < code <= 2_100_000_000:
        raise ValueError("APK versionCode is outside the supported range")
    min_sdk = int(field(r"^sdkVersion:'([0-9]+)'$", badging))
    filename = asset_name()
    tag = filename.removeprefix("agro-").removesuffix(".apk")
    cert = re.sub(r"[\s:]", "", expected_cert).upper()
    verified = subprocess.check_output(
        [str(build_tools / "apksigner"), "verify", "--print-certs", str(apk)], text=True,
    )
    signers = re.findall(r"^Signer #[0-9]+ certificate SHA-256 digest: ([a-fA-F0-9]{64})$", verified, re.MULTILINE)
    if (
        not re.fullmatch(r"[A-F0-9]{64}", cert)
        or [signer.upper() for signer in signers] != [cert]
        or re.search(r"^Signer #[0-9]+ certificate DN: .*Android Debug", verified, re.MULTILINE | re.IGNORECASE)
    ):
        raise ValueError("APK signing identity does not match the expected release signer")

    notes = os.environ.get("RELEASE_NOTES", "").strip()
    if not notes:
        raise ValueError("Release notes are empty")
    if len(notes) > MAX_RELEASE_NOTES or any(ord(character) < 32 and character not in "\n\t" for character in notes):
        raise ValueError("Release notes are invalid")
    repo = os.environ["GITHUB_REPOSITORY"]
    commit = os.environ["GITHUB_SHA"]
    if not re.fullmatch(r"[0-9a-f]{40}", commit):
        raise ValueError("Expected an exact source commit")
    with apk.open("rb") as stream:
        digest = hashlib.file_digest(stream, "sha256").hexdigest()
    return {
        "schemaVersion": 1,
        "versionName": version,
        "versionCode": code,
        "publishedAt": datetime.now(timezone.utc).isoformat(timespec="seconds").replace("+00:00", "Z"),
        "applicationId": app_id,
        "minSdk": min_sdk,
        "downloadUrl": f"https://github.com/{repo}/releases/download/{tag}/{filename}",
        "sizeBytes": apk.stat().st_size,
        "sha256": digest,
        "releaseNotes": notes,
        "signingCertificateSha256": cert,
        "sourceCommit": commit,
    }


def checksum(filename, metadata):
    return f"{metadata['sha256']}  {filename}\n"


def release_notes(metadata):
    repo = os.environ["GITHUB_REPOSITORY"]
    return f"{metadata['releaseNotes']}\n\nCódigo fuente: https://github.com/{repo}/commit/{metadata['sourceCommit']}\n"


def encode(directory, metadata):
    (directory / "update.json").write_text(
        json.dumps(metadata, ensure_ascii=False, indent=2) + "\n", encoding="utf-8",
    )


def prepare(directory):
    apk = directory / "app-release-signed.apk"
    filename = asset_name()
    metadata = describe(apk, (directory / "signing-cert.sha256").read_text())
    shutil.copyfile(apk, directory / filename)
    (directory / f"{filename}.sha256").write_text(checksum(filename, metadata), encoding="utf-8")
    (directory / "release-notes.md").write_text(release_notes(metadata), encoding="utf-8")
    encode(directory, metadata)


def stage(directory, staging):
    filename = asset_name()
    metadata = describe(directory / filename, os.environ.get("EXPECTED_CERT", ""))
    declared = json.loads((directory / "update.json").read_text(encoding="utf-8"))
    if not isinstance(declared, dict):
        raise ValueError("Metadata does not match the verified APK and authorized release")
    declared["publishedAt"] = metadata["publishedAt"]
    if json.dumps(declared, sort_keys=True) != json.dumps(metadata, sort_keys=True):
        raise ValueError("Metadata does not match the verified APK and authorized release")
    if (
        (directory / f"{filename}.sha256").read_text(encoding="utf-8") != checksum(filename, metadata)
        or (directory / "release-notes.md").read_text(encoding="utf-8") != release_notes(metadata)
    ):
        raise ValueError("Release files do not match the verified APK and release notes")
    encode(staging, metadata)


if __name__ == "__main__":
    try:
        if len(sys.argv) == 3:
            stage(Path(sys.argv[1]), Path(sys.argv[2]))
        else:
            prepare(Path(sys.argv[1]))
    except (OSError, ValueError, subprocess.CalledProcessError) as error:
        sys.exit(str(error))
