# Backup and recovery

Decision: manual and opt-in periodic backups produce authenticated, encrypted off-device archives from a WAL-consistent SQLite snapshot plus every referenced attachment. Recovery is proven before real data is accepted.

## WAL-consistent SQLite snapshots

- Never copy `*.db` alone while the database is active: "No copiar ingenuamente un archivo `.db` mientras la base de datos se encuentra activa." In WAL mode committed transactions live in `-wal`; the `-shm` file is the wal-index. SQLite's WAL documentation states the WAL is part of persistent database state and must stay with the database - separating them can lose committed transactions or corrupt the database. Never delete or hand-edit `-wal`/`-shm`; remove WAL through a clean connection close/checkpoint.
- Prefer `VACUUM INTO` on a tested SQLite version or the SQLite Online Backup API (`sqlite3_backup_init/step/finish` through a vetted Android binding). Incremental backup may restart under concurrent writes; bound retries, do not infer the snapshot time from job start. Pin immutable attachment generations against garbage collection until packaging finishes and enumerate references from the snapshot. Verify `PRAGMA integrity_check`, `foreign_key_check` and expected schema identity/version.
- Use a SQLite build with current WAL correctness fixes (for example the WAL-reset fix in 3.51.3+ or documented backports); pin and record the version used for backup/restore tests.
- Stage the snapshot in app-private temporary storage, fsync, validate, then package. On success or failure, delete plaintext temporary copies; an interrupted backup leaves old archives untouched and its temporary file is discarded on next start.

## Archive contents and protection

- One archive contains: a manifest, the SQLite snapshot, and all referenced attachments (documents, camera files). The manifest records format version, creation time, app version, schema version/identity, snapshot checksum, and each attachment's relative path, size, MIME type, and SHA-256.
- Capture attachments consistently with the snapshot: enumerate committed references, verify each file immutably, and fail the backup if any referenced file is missing, unreadable, or mismatched. Never silently omit an attachment.
- Integrity: SHA-256 checksums for every artifact and the manifest, verified after writing and before restore. Checksums detect corruption; authentication uses AEAD from a vetted library (no custom crypto) over manifest and payload, verified before extraction.
- Portable authenticated encryption: derive the archive key from a user-supplied passphrase with a salted memory-hard KDF; parameters/version live in the authenticated header; never store the passphrase. Do not rely on Android Keystore alone, because Keystore keys can be lost on uninstall, factory reset, or device change. The archive must restore on a clean device using only its passphrase. Wrong passphrase or tampering fails closed with a generic error.
- SAF off-device destination: the user chooses a document tree/location (SD card, USB, or provider) through the Storage Access Framework; the app uses only scoped access, no broad storage permission, and performs no implicit cloud sync. Manual periodic backups are user-triggered (with reminders/status), explicit about destination, and report success or failure.

For automatic periodic export, use unique deferred work with a persisted SAF grant and a user-selected cadence. Generate a random archive key, wrap it for portable recovery with the passphrase and retain a separate device-wrapped copy for unattended use. Include the portable envelope in every archive. If the device key or grant is lost, stop and request reauthorization. Show last verified date, overdue state and retry action. A provider may be local, offline or pending upload: a successful write alone is not proof of a remote copy.

## Retention and checksum verification

- Default retention: keep the last 3 verified off-device archives plus the newest pre-migration/pre-import archive; never delete the newest verified or only remaining archive. Prune only after a new archive verifies; if verification fails, keep everything and report. The user can delete/export archives through SAF; app deletion does not guarantee deletion from a provider's own history.
- Before reporting success: re-read the written archive, verify AEAD authentication, manifest and per-artifact SHA-256, snapshot validity, and completeness; only then mark it verified and eligible for retention.

## Restore staging, validation, rollback

1. Copy the selected archive to app-private staging; verify AEAD tag, checksum, and manifest before extracting. Reject wrong passphrase, truncation, tamper, or format mismatch without touching live data.
2. Extract snapshot and attachments to staging. Check free space first; run `PRAGMA integrity_check`, `foreign_key_check`, schema version/identity check, attachment digest/reference check, and domain invariants (stock replay has no negatives, money is integer minor units with valid currencies, idempotency keys unique).
3. Compatibility: older schema migrates through tested migrations in staging; newer/unknown schema or a missing migration path is rejected (downgrade rule). Never reset live data to force a restore.
4. Block writers, close connections and preserve the previous generation. Keep each database and its attachments in one private generation directory. Sync the validated new generation and atomically replace **one** local active-generation pointer on the same filesystem. Reopen and revalidate before enabling writes. On failure switch back; never assume multiple renames form a transaction.
5. Persist a recovery marker before switching. On startup with a pending marker, revalidate or roll back before serving reads. Simulate power loss at every step. SAF providers need not support atomic rename: use a fresh destination per export and ignore incomplete archives, never overwrite the last valid one.

## Gate: no real data before recovery is proven

- Recovery counts as proven only after recorded drills on a clean install/device with cleared Keystore: create an archive; reject wrong passphrase, tampered, and truncated archives; restore attachments and DB; pass integrity and stock/money invariants; interrupt a restore and verify rollback; restore a pre-migration archive; and migrate old schema in staging.
- Until those drills pass for the shipping build, the app must not accept real user data. Phase 0 creates no real records; future imports or upgrades cannot proceed on unproven recovery.

References: [SQLite Online Backup API](https://www.sqlite.org/backup.html), [SQLite WAL](https://www.sqlite.org/wal.html), [VACUUM INTO](https://www.sqlite.org/lang_vacuum.html#vacuuminto).
