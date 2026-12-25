# ADR 0003 — SQLite with Room as relational store

- **Status:** Accepted (Phase 0, 2026-12-25); dependency not added yet
- **Context:** Local-first app with related records (fields, animals, crops, stock movements, finances, agenda). Data must survive updates and be portable for backups. Phase 0 adds no Room dependency.
- **Problem:** Which local persistence technology provides relational integrity, reliability and a safe migration path on Android?
- **Alternatives:** Raw SQLite (`SQLiteOpenHelper`); Realm; ObjectBox; JSON or file-based storage; one file per record.
- **Decision:** Use SQLite through Android Room when persistence is implemented; model relational data and schema migrations explicitly; do not add the dependency in Phase 0.
- **Rationale:** SQLite is proven, in-platform and file-portable; Room gives compile-time query checks, migration support and structured DAOs; relational integrity fits stock and finance ledgers.
- **Benefits:** Strong consistency and constraints; standard backup/export options (consistent snapshot); less custom persistence code; familiar tooling.
- **Trade-offs:** Schema migrations need discipline (ADR 0007); Room/KSP must track Kotlin/AGP compatibility; copying an active `.db` file is unsafe and forbidden.
- **Revisit triggers:** Room incompatibility with the Kotlin toolchain; need for full-text search, encryption or non-relational data that Room handles poorly; measurable SQLite limits.
