# CI/CD operations

The repository uses two GitHub Actions workflows: `ci.yml` validates pull requests, pushes to `main`, and manual runs; `release.yml` is a manual-only, protected signed-artifact build that never publishes a release. Phase 0 does not dispatch the release workflow and never creates a real release.

## Quick path

1. Ejecutar los [controles locales](#local-reproduction) con `ANDROID_HOME` definido.
2. Open a pull request against `main` and wait for the `verify` check.
3. Before any manual release, complete the [prerequisites](#prerequisites-and-permissions), then dispatch `Release (manual signed artifacts)` from `main` and approve the protected `release` environment when prompted.
4. Download signed outputs from the workflow run artifacts. They are verification artifacts, not a distribution channel.

## Workflows

| Workflow | Trigger | Jobs | Permissions | Run artifacts |
| --- | --- | --- | --- | --- |
| `.github/workflows/ci.yml` | `pull_request` to `main`, `push` to `main`, `workflow_dispatch` | `verify` | `contents: read` | `verification-reports`, `debug-apk` |
| `.github/workflows/release.yml` | `workflow_dispatch` from `main` only | `verify`, then `release` | `contents: read` | `release-verification-reports`, `release-artifacts` |

Both workflows run on `ubuntu-24.04` with JDK 21 (Temurin), Gradle wrapper 9.4.1, Android SDK platform 37, and build-tools 36.0.0. No emulator is installed or started.

### CI (`ci.yml`)

- Checks out with `persist-credentials: false`.
- Validates the Gradle wrapper checksum with `gradle/actions/wrapper-validation` before any Gradle command, and keeps `validate-wrappers: true` on `setup-gradle`.
- Verifies JDK 21, wrapper 9.4.1 (`gradle/wrapper/gradle-wrapper.properties`), SDK platform 37 (`platforms/android-37` or `platforms/android-37.0`), build-tools 36.0.0, and version metadata in `gradle.properties`:
  - `appVersionName` must appear once and match strict SemVer (baseline `0.1.0`).
  - `appVersionCode` must appear once and be a positive integer (baseline `1`).
- Ejecuta Gradle con verificación estricta. `scripts/check-toolchain.sh` comparte los controles de JDK, URL y SHA-256 de Gradle, SDK y versiones con el flujo manual. Actualizar el hash de distribución solo tras contrastarlo con la publicación oficial.
- Uploads `verification-reports` from root and module `build/reports/**` plus `**/build/test-results/**` even when checks fail, plus `debug-apk` when the build succeeds.
- Uses the open-source basic Gradle cache; PR caches are read-only. Superseded pull-request runs cancel via concurrency, while `main` runs are not cancelled. Gradle cache saving is skipped on cancelled or read-only runs.

### Manual release (`release.yml`)

- `verify` rejects non-`main` refs and non-`workflow_dispatch` events, runs the same CI quality gate command, and uploads reports as `release-verification-reports`.
- `release` requires the protected `release` environment and main-branch guard. It runs:
  1. Toolchain, wrapper, SDK, and version metadata checks (same rules as CI) before any build or signing.
  2. `./gradlew --dependency-verification strict :app:assembleRelease :app:bundleRelease` sin claves en Gradle.
  3. Unsigned-output check that fails if Gradle emitted a signed APK or AAB.
  4. External signing: `apksigner` for the APK and `jarsigner` for the AAB, using a keystore decoded from secrets into a private temporary directory.
  5. Signature verification: `apksigner verify`, `jarsigner -verify -certs`, and certificate checks against `ANDROID_SIGNING_CERT_SHA256`. Debug certificate subjects are rejected.
  6. Release notes with app version, commit SHA and ref provenance, wrapper URL, certificate fingerprint, artifact SHA-256 checksums (`SHA256SUMS.txt`), and an explicit no-publication statement.
  7. Upload of `release-artifacts` containing `app-release-signed.apk`, `app-release-signed.aab`, `release-notes.md`, `SHA256SUMS.txt`, and `signing-cert.sha256`.
- The keystore and temporary verification files are removed by a shell `trap` on exit, including failures. Secrets are only passed to the signing step.
- No GitHub Release, Play upload, registry publication, or other distribution action exists in the workflow.

## Prerequisites and permissions

Complete these repository settings before relying on the workflows:

| Prerequisite | Required configuration |
| --- | --- |
| GitHub Actions | Enabled for the repository; allow GitHub-authored actions. |
| Workflow token | Default permissions read-only; both workflows declare `contents: read`. No write scopes, no `pull_request_target`, no `continue-on-error`, and no secrets on pull requests. |
| Branch protection on `main` | Require the CI `verify` status check and block direct unreviewed changes to workflows. |
| Environment `release` | Create `release` with required reviewers, no self-approval and deployment branches limited to `main`. Store signing credentials only as environment secrets in `release`, never at repository or organization scope. Check this manually before dispatch; `sh scripts/check-delivery.sh` can only check local policy and workflow structure. |
| Runner image | `ubuntu-24.04` with Android SDK platform 37 (`android-37` or `android-37.0`), build-tools 36.0.0, and Android SDK environment variables available. The workflow checks these and fails clearly if missing; it does not run `sdkmanager` or accept licenses. |
| Version metadata | `gradle.properties` defines `appVersionName` (strict SemVer) and `appVersionCode` (positive integer). |

### Release environment secrets

| Secret | Purpose | Format |
| --- | --- | --- |
| `ANDROID_KEYSTORE_BASE64` | Release upload keystore | Base64 of a PKCS12 or JKS keystore. Never commit it. |
| `ANDROID_KEYSTORE_PASSWORD` | Keystore password | Secret string passed via environment-backed tool options. |
| `ANDROID_KEY_ALIAS` | Signing key alias | Alias inside the keystore. |
| `ANDROID_KEY_PASSWORD` | Signing key password | Secret string passed via environment-backed tool options. |
| `ANDROID_SIGNING_CERT_SHA256` | Expected signer certificate fingerprint | 64 hex digits; colons, spaces, and case are normalized. Must be the production/upload certificate, never a debug certificate. |

Never substitute a debug keystore or debug signature for production signing. The workflow fails if Gradle emits a pre-signed release artifact, if the alias certificate does not match `ANDROID_SIGNING_CERT_SHA256`, or if either signed artifact carries a different or debug certificate.

## Action pinning and updates

All third-party actions are pinned to verified commit SHAs. Versions were checked against public GitHub refs with `curl -q` and no credentials:

| Action | Tag | Pinned commit SHA | Used in |
| --- | --- | --- | --- |
| `actions/checkout` | `v7.0.1` | `3d3c42e5aac5ba805825da76410c181273ba90b1` | both workflows |
| `actions/setup-java` | `v6.3.0` | `d1374f8ac74474200d16ef8ecee22c7ae7a51880` | both workflows |
| `actions/upload-artifact` | `v7.0.2` | `cf430e030ddbb5b0abf93d22962f4752f3646cd9` | both workflows |
| `gradle/actions/wrapper-validation` | `v6.5.0` | `e8fca55a592a1b6a1217db26eec54c8faaf5aceb` | both workflows |
| `gradle/actions/setup-gradle` | `v6.5.0` | `e8fca55a592a1b6a1217db26eec54c8faaf5aceb` | both workflows |

`gradle/actions` `v6.5.0` is an annotated tag whose peeled commit is the SHA above. `.github/dependabot.yml` enables weekly Dependabot updates for `github-actions` and `gradle` dependencies; review pinned SHA changes and the action release notes before merging. Update the table and workflow comments with any pin change.

## Local reproduction

```bash
sh scripts/check-delivery.sh
bash scripts/check-toolchain.sh
bash scripts/test-delivery.sh
./gradlew --dependency-verification strict resolveDependencies ktlintCheck detekt lint test assembleDebug
```

## Repository templates

- `.github/ISSUE_TEMPLATE/` provides bug report and feature request templates that ask for device, offline, data-integrity, and privacy context without requesting secrets.
- `.github/pull_request_template.md` asks for description, motivation, architecture, persistence, migration, backwards compatibility, tests, security, and accessibility, plus the local verification checklist.

## Troubleshooting

| Symptom | Likely cause and fix |
| --- | --- |
| Wrapper validation fails | Wrapper JAR does not match known Gradle checksums. Regenerate the wrapper with the official Gradle 9.4.1 distribution. |
| Toolchain check fails | Runner image lacks JDK 21, wrapper 9.4.1, platform 37, or build-tools 36.0.0. Fix the image or toolchain; the workflow does not install SDK packages or accept licenses. |
| Version check fails | `gradle.properties` is missing a key, has duplicates, or `appVersionName` is not strict SemVer / `appVersionCode` is not a positive integer. |
| Unsigned-output check fails | `:app` release build produced a signed APK/AAB. Remove signing configuration from Gradle; signing belongs to the workflow's external step. |
| Certificate check fails | `ANDROID_SIGNING_CERT_SHA256`, alias, or keystore does not match the expected production certificate, or a debug key was supplied. |
| Release job is skipped or waiting | Dispatch must select `main`; the `release` environment requires reviewer approval and must allow `main`. |
| Reports artifact missing | Checks failed before producing reports; inspect the job log and fix the failing task. |
