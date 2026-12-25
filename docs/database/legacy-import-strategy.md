# Legacy import strategy

Decision: legacy data enters only through a controlled, staged, reversible, idempotent import with explicit mapping, reconciliation, and sign-off. Phase 0 builds no importer; this fixes the rules for the future import (including any PostgreSQL staging/target).

## Source reality

- Legacy `Field` counters, transaction histories, and snapshots are not guaranteed to agree. Treat each as separate evidence with provenance (source artifact/table/row, extraction time, checksum); none is automatically authoritative.
- Reconcile counters, transaction sums, and snapshots per entity, unit, and currency. Report every difference; never average, overwrite, or force agreement. An unresolved discrepancy is a blocker or an explicitly approved, documented decision.
- Agenda records contain loose references (free text or missing keys). Resolve links only on positive evidence such as a stable ID or explicit reference; ambiguous matches go to a human review queue. Never auto-merge or invent missing entities; keep raw text plus link status (`resolved`, `unresolved`, `rejected`).
- ARS and USD remain distinct. Preserve original currency and integer minor units per amount; never sum or convert currencies without a source-documented rate and date. If no rate exists, keep separate balances and flag the gap.
- No invented history: "No reconstruir movimientos históricos inexistentes inventando información." Missing movements, openings, or transfers remain missing and visible as gaps. An imported opening balance requires a documented source and date; never create a balancing entry just to match a legacy total.

## Controlled future import (including PostgreSQL)

1. Extract from an approved read-only export or snapshot. Never naively copy an active database file: "No copiar ingenuamente un archivo `.db` mientras la base de datos se encuentra activa." Use SQLite Online Backup API/`VACUUM INTO` or an application export; record manifest, schema, row counts, and SHA-256 per artifact.
2. Load into isolated staging (future PostgreSQL staging/target and/or mobile staging database), never directly into the live Room database. Keep raw source rows and provenance; do not silently coerce or drop rows.
3. Map with versioned mapping definitions from source fields/tables to target entities and relationships, including how loose agenda references are resolved or quarantined. Every source row maps to a target candidate or a scheduled rejection reason.
4. Validate and reconcile before activation: source vs mapped counts, per-currency money totals, stock replay invariants, relationship resolution, duplicates, and missing history. Produce a report; unresolved discrepancies need explicit owner approval, and blockers stop activation.
5. Activate only an approved staged snapshot through transactional or resumable idempotent batches, revalidating invariants at commit. Record manifest ID, run ID, mapping version, approver, counts, and checksums; keep a pre-import snapshot/rollback plan.

## Duplicates, re-runs, no invented history

- Enforce `(source_system, source_id)` uniqueness plus deterministic business keys and per-record idempotency keys. Duplicate source rows and duplicate target matches are rejected, not inserted twice.
- Re-running the same manifest is a no-op when complete or resumes safely from checkpoints; it never duplicates movements, finance postings, attachments, agenda entries, or relationships. Conflicting data under the same key becomes a review conflict, not an overwrite.
- Imported rows are immutable after activation. Later corrections use normal ledger/finance correction entries with provenance; imported raw evidence stays available for audit.
- Test fixtures cover inconsistent Field counters/transactions/snapshots, loose agenda refs, ARS/USD totals, duplicate rows, repeated and interrupted runs, missing openings, and PostgreSQL-to-mobile mapping. No fixture may assume invented history to make totals balance.
