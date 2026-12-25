# ADR 0007 — Immutable append-only migrations

- **Status:** Accepted (Phase 0, 2026-12-25); no schema exists yet
- **Context:** The local database is the user's only copy of important records, and installed devices will upgrade across many versions.
- **Problem:** How should relational schema changes be managed so upgrades never silently lose or rewrite user data?
- **Alternatives:** Recreate the database on upgrade; edit old migrations as schema evolves; auto-migrations without review; immutable append-only migrations.
- **Decision:** Schema changes are append-only, versioned migrations; released migrations are never edited or removed. Destructive or data-losing changes require an explicit decision, backup guidance and validation; migrations never fabricate historical movements or records. Schema snapshots and migration tests are required when persistence is implemented.
- **Rationale:** Immutability guarantees an installed database follows the same path as development; explicit destructive steps protect field data.
- **Benefits:** Predictable upgrades; testable upgrade paths; audit trail; simpler debugging of old devices.
- **Trade-offs:** Migration files accumulate; mistakes cannot be fixed by editing history, only by a new migration; destructive changes need more ceremony.
- **Revisit triggers:** Migration test tooling changes; data-loss policy changes; database technology replaced (ADR 0003).
