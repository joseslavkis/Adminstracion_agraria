# ADR 0008 — Portable backups for recovery and device moves

- **Status:** Accepted (Phase 0, 2026-12-25)
- **Context:** There is no server sync. Users still need recovery after device loss and a way to move data to a new device.
- **Problem:** How can users safely back up and restore all local data without server infrastructure?
- **Alternatives:** Naive copy of the `.db` file; cloud-backed backup service; no backup; user-initiated portable backup artifact from a consistent snapshot.
- **Decision:** Provide user-initiated portable backup files created from a consistent local snapshot (never copying an active database file), carrying schema version and integrity checksum. Restore validates the file, runs compatible migrations, previews contents and requires human confirmation; no server or account is involved. Implementation is future work; no format is defined in Phase 0.
- **Rationale:** Keeps data ownership and offline recovery while avoiding the unsafe copy of an active database.
- **Benefits:** Recovery after loss or device change; no infrastructure cost or privacy risk; the user holds the copy; validation protects against corrupted imports.
- **Trade-offs:** Manual transfers; the user is responsible for storing the file and its sensitivity; restore does not automatically merge with existing data.
- **Revisit triggers:** Sync or cloud storage is adopted; backup format must change; encryption requirements appear.
