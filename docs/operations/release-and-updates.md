# Release and updates

Decision: one release identity, explicit user-mediated updates, strict signing and schema compatibility, and no silent updater. Phase 0 produces no real release.

## Application identity

| Build | applicationId | Signing |
|---|---|---|
| Release | `com.joseslavkis.agro.mobile` | release key; Play App Signing for Play distribution |
| Debug | `com.joseslavkis.agro.mobile.debug` | debug key only |

- Debug uses `applicationIdSuffix ".debug"`, giving a separate package, sandbox, and data directory; debug never updates release and release never updates debug. A release build must fail if signed with the debug key or another unexpected key.
- Do not change the release `applicationId` after first publication; a different ID is a different app and cannot update existing installs.
- Version identifiers are independent: `versionCode` is a monotonic integer per distribution (never reused or decreased); `versionName` is SemVer for product meaning; Room schema version belongs to database migrations. Record the mapping among release tag, `versionCode`, `versionName`, and schema versions; migration logic never reads `versionName` or `versionCode`.

## Signed delivery and update compatibility

- Distribute through Google Play or an explicitly user-installed signed APK. Updates require the same `applicationId` and a compatible signing identity (same key or Play-managed key rotation). With Play App Signing, protect the upload key and document reset/recovery; without it, a lost signing key ends update continuity and recovery is manual backup restore into a clean install, never automatic data deletion.
- Never silently substitute a production signing key with debug or another key. Key compromise triggers documented revocation/rotation; exposed keys are not reused.
- Updates preserve data. Candidate builds declare their supported database schema range: older schema runs tested migrations; newer unknown schema fails safely without write or reset; no destructive fallback. Migration failure keeps data intact and shows recovery guidance (verified backup/export/support).
- No silent updater: no in-app download/install, no background self-update, no automatic channel or package switch. Google Play or the user initiates installation; the app may show release notes and compatibility warnings only.
- Rollback: never auto-downgrade the schema. A distribution rollback is a new build with a higher `versionCode` containing corrected code/migrations; halt a bad rollout at the store. Reusing or lowering `versionCode` is rejected.

## Update test matrix

Before moving a manually signed APK to Play, enroll the **existing app signing
key** through the supported Play App Signing import process, not a new unrelated
key. Keep a separate upload key and change the bundle-signing workflow to use
it before enrollment goes live. An upload-signed APK is not an update to the
installed production APK. Compare delivered certificate fingerprints and test
an actual Play track upgrade over the last manual install without uninstalling.
If identity cannot be preserved, stop the transition and plan explicit recovery.
Keep two encrypted offline key backups under separate custody and rehearse
recovery by comparing the restored public fingerprint, never by publishing.

Before any release, test on emulator/device with synthetic data:

- install previous supported signed release, update to candidate signed with the same key, verify data preserved, migrations succeed, and invariants hold;
- reject wrong-key updates, debug/release cross-installs, and lower `versionCode`;
- open a newer-schema database with an older app and verify safe failure with data intact;
- interrupt an update/migration and verify rollback to the pre-update state;
- verify release signs with the expected key/applicationId and has no `.debug` suffix.
