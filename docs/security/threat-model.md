# Threat model

Decision: the app is offline-local and least-privilege; it protects stock, money, agenda records, and attachments against local compromise and accidental exposure while acknowledging that a rooted/compromised OS is outside a strong guarantee. Phase 0 adds no features or controls beyond repository hygiene.

## Assets, actors, trust boundaries

- Assets: Room database and WAL (stock, finance, agenda), attachments (documents and camera files), backup archives, local and signing keys, secrets, audit/integrity of finance and stock.
- Actors: device thief or borrower, malicious app on the device, malicious/compromised document, compromised dependency or CI job, user error (wrong share/backup), lost or replaced device. Remote/server attackers are limited because the app is offline with no account or backend.
- Trust boundaries: Android app sandbox, OS file-based encryption and Keystore, app store signing. SAF providers are user-selected external storage and outside app control. Rooted devices and malicious OS builds are residual risk, not prevented.

## Required controls

| Area | Threat | Control |
|---|---|---|
| Least privilege | Over-permissioning increases attack surface | Request only permissions required by an implemented feature, at time of use; no broad storage access; non-exported components unless required; no `INTERNET` permission unless a feature needs it; no background updater service. |
| Private storage | Another app, shared storage, or cloud backup reads data | Keep DB, WAL, attachments, and staging only in app-private internal storage; never working data in shared/external storage; use SAF only for explicit backup/export; disable or exclude Android Auto Backup for app data since backups are manual encrypted archives; rely on OS file-based encryption plus Keystore-wrapped local keys where available. |
| Documents and camera files | Leaked photos, gallery access, temp leftovers, malicious files | Camera only on explicit user action; write captures to app-private storage/cache, not shared media; request no broad gallery permission; validate MIME type and size, store SHA-256; delete temp files; treat files as untrusted input; two-phase attachment deletion. |
| Secrets | Key or token leakage | No keys/passwords/tokens in source, resources, fixtures, or logs; CI secrets injected from protected stores; release/upload signing keys in a protected vault, accessible to few and backed up; local keys in Keystore where possible; backup passphrase never stored; mask CI output; no secrets on pull requests or forks. |
| Logs | Financial, personal, or document data in logcat/crash output | Never log amounts, stock, names, agenda text, attachment paths/content, PIN, passphrase, keys, or tokens; log only redacted event IDs; disable or gate debug logging in release; no sensitive crash payloads. |
| Finance and stock | Tampering, corruption, double posting | Integer minor units and constrained schema; append-only ledgers and compensating corrections; single transactions and unique idempotency keys; audit columns; authenticated backups and restore invariant checks; do not treat device time as trusted evidence; document that integrity checks detect accidents, not a determined OS-level attacker. |
| CI and signing keys | Workflow compromise, key theft, debug-signed release, tampered artifact | Least-privilege `GITHUB_TOKEN` permissions; pin actions by SHA; no release secrets on untrusted/PR events; protected manual release job; verify applicationId/signing key before publish; separate debug key; protect Play account and upload key; rotate/revoke on exposure; record lost-key recovery path. |
| Dependency protection | Malicious or compromised library/plugin | Controlled repositories only; no dynamic versions or snapshots; pin versions, Gradle wrapper and dependency verification/SHA-256; review Dependabot/update diffs and transitive risk; minimal dependency set; no untrusted plugins or build scripts; CI builds with verification enabled. |
| Offline local | Device loss, shared device, poisoned import, unsafe backup sharing | No silent network calls; encrypted authenticated portable backups; user/reconciliation review of legacy imports; no real data before recovery proof; future app lock; document residual risk of rooted/lost devices. |
| PIN and biometrics (later) | Unauthorized use of an unlocked or shared device | Deferred; no authentication is implemented now. When added: local PIN stored only as slow salted KDF verifier with throttling/lockout; biometric via `BiometricPrompt` as a convenience gate for a Keystore key, never the sole secret; PIN/biometric never logged or sent; separate backup passphrase; document lockout/recovery and coercion limits. |
