# Data modeling conventions

Decision: future persistence is a relational, normalized SQLite database accessed through Room. Phase 0 fixes conventions and invariants only; it adds no schema or application code.

## Core relational rules

- Model entities in at least third normal form; use lookup tables for reference data. A denormalized counter or total is allowed only as a rebuildable projection, never as the source of truth.
- Use stable, app-generated primary keys. Store a legacy key separately as a unique `(source_system, external_id)` pair; never reuse source IDs as the only identity.
- Enable foreign keys on every connection and declare explicit `ON DELETE` behavior. Posted ledger, finance, attachment, and audit rows are protected with `RESTRICT`; `CASCADE` is limited to owned draft children and must never reach posted records.
- Enforce `NOT NULL`, `UNIQUE`, `CHECK`, and foreign-key constraints in the schema as well as in domain validation. Room mapping is not a substitute for database constraints.
- Treat schema changes as versioned migrations (see [migration strategy](migration-strategy.md)); never edit a released schema in place.
- Store enums as constrained text lookup values and booleans as `0`/`1` with `CHECK`; avoid SQLite type-affinity surprises and never use `REAL` for money or quantity.
- Index child keys and frequent filters based on measured plans. For example,
  evaluate a compound field, category, effective time and stable ID index for
  stock replay. Page long histories by the last ordered key, not shifting offsets.
  Map persistence rows to domain values when shapes or constraints differ.
  Never replace relational records with JSON blobs.

## Money, rounding, currency, quantities

- Store money as 64-bit integer minor units plus an ISO 4217 `currency_code`. The currency code determines the minor-unit exponent; never assume two decimal places or add amounts across currencies.
- Keep calculations exact (integers or a documented decimal/rational type). Round once at the defined business boundary using `HALF_EVEN` unless a domain rule explicitly names another mode; sum already-rounded line amounts, allocate any remainder deterministically, and record the allocation. Never drop a rounding remainder.
- ARS and USD are separate amounts and balances. A cross-currency conversion requires a stored rate, source, and effective date; an implicit or remembered rate is invalid.
- Store quantities as fixed-scale integers with an explicit unit and scale; record unit conversions explicitly. Do not mix units without a conversion record.
- Heads are whole numbers. Validate range before scaling or summing. A repeated
  operation ID with a different payload is a conflict, not a successful retry.
  This ledger is specific to stock, not generalized event sourcing.

## Dates and time

- Store instants (`recorded_at`, `created_at`, sync times) as UTC epoch milliseconds. Store business dates as ISO-8601 `YYYY-MM-DD`, with an IANA timezone identifier where local meaning matters; never persist localized strings or parse with the device locale.
- Keep `effective_at`/`effective_date` (when the business event applies) separate from `recorded_at` (when it was captured). Backdated entries preserve both.
- Ordering and replay use effective order plus a stable tiebreaker (sequence/ID), not insertion order.

## Transactions, concurrency, deletion integrity

- Every multi-row write and every invariant-changing operation runs inside one database transaction (Room `@Transaction` or explicit boundary); commit or roll back as a unit. Do not perform file, SAF, or network I/O inside a database transaction.
- Serialize conflicting writes through transactions and unique idempotency keys; a duplicate retry returns the existing result instead of writing again.
- Posted stock, finance, and audit rows are immutable: no update or delete. Void or correct them with new linked compensating rows.
- Reject deletion of anything referenced by ledger, finance, attachment metadata, or audit (`RESTRICT`). Use archive/void status only where business rules allow; archived records remain readable for history.
- Attachments are files in app-private storage; the database stores a relative reference, size, MIME type, and SHA-256. Deletion is two-phase: commit a tombstone in the database transaction, delete the file, then clear the tombstone. Startup recovers interrupted deletes and removes orphan files only when no committed reference exists. Never delete a file before its referencing row is committed as deleted.

## Stock ledger

- The only source of truth is an append-only movement ledger. Opening stock is an explicit opening entry with date, quantity, unit, location/lot, and provenance; there is no mutable on-hand counter. Any current-balance table is a projection rebuildable from the ledger.
- A movement records type, effective date/time, recorded time, location/lot/category, signed quantity delta in fixed-scale units, optional unit cost/currency, source, idempotency key, and references to related movements.
- Movement types: opening, receipt, issue, transfer-out/transfer-in, reclass, adjustment, and correction/reversal. Replay in effective order; an as-of query sums opening plus movements up to that date.
- No negative stock is allowed at any prefix of the replay, including after backdated insertions. Within the write transaction, revalidate from the earliest affected point; checking only the current balance is insufficient.
- Transfers post a linked out/in pair in one transaction under a shared `transfer_id` and unique idempotency key. Replaying the key returns the posted pair; an interrupted or duplicate transfer can never produce a half-pair or a second pair.
- Reclass moves quantity between attributes (location, lot, category, quality) with zero net quantity, using a balanced pair when both sides are represented, and preserves cost basis when the movement is valued.
- Adjustments are explicit corrections with reason and evidence. Corrections never edit or delete a posted movement; they post a reversal or linking entry that references the original.
- No double finance: each stock movement may create at most one active finance posting per rule/account, enforced by a unique key on source type, source ID, and rule. Replaying or rebuilding projections never creates postings; corrections post compensating finance entries instead of duplicates. Stock and finance ledgers reference each other by immutable IDs, never by recalculated totals.
