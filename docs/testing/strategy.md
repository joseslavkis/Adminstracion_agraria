# Testing strategy

Decision: verification is behavior-level and deterministic across unit, integration, instrumentation, UI, property-based, and evaluation layers. Resilience failures are first-class test cases, and coverage claims require evidence from tests that can fail for the intended reason. Phase 0 has no application behavior; this strategy is the forward contract.

## Test levels

| Level | Target | Required coverage |
|---|---|---|
| Unit (JVM) | pure domain logic | money minor units/rounding/currency, quantity units, dates/timezones, stock replay rules (negative rejection, backdated insertion, idempotent transfers, reclass, adjustments, corrections), no-double-finance rules, import mapping/reconciliation helpers. |
| Integration | real SQLite/Room and temp storage | transactions and rollback, constraints/FKs/unique keys, two-phase attachment deletion, migrations from every supported version, import staging and duplicate rejection, WAL-consistent snapshot backups, restore validation. |
| Instrumentation | Android device/emulator | Room migration tests with `MigrationTestHelper`, process death/restart, SAF, encryption and restore with cleared Keystore, update/install compatibility tests, disk-pressure behavior. |
| UI | future UI (not in Phase 0) | user flows, task navigation, accessibility, error and recovery messaging; begins only when UI exists. |
| Property-based | generated histories and data | replay equals opening + movements; no negative balance at any prefix, even with backdated entries; transfers never half; idempotent replay never duplicates rows/postings; corrections conserve and reconcile; no float money drift; migration yields equivalent schema/data; import never invents history. Store fixed CI seeds and reproduce/reset failing seeds with shrinking. |
| Evaluation | curated fixture datasets | inconsistent legacy `Field` counters/transactions/snapshots, loose agenda references, ARS/USD, duplicates and reruns, all supported migration fixtures, tampered/truncated/wrong-passphrase archives; review generated reconciliation and acceptance reports, not just pass/fail. |

## Resilience scenarios

| Scenario | Required proof |
|---|---|
| Process death/crash | Kill during write, migration, backup, restore, or attachment deletion; after restart state is committed or rolled back completely with no corruption. |
| Reboot/power loss | WAL recovery and reopened DB pass integrity and invariants; incomplete backup/restore is detected and resolved. |
| Offline | Airplane mode: all core flows and local backup/restore work; no hidden network requirement. |
| Disk pressure | Out-of-space during DB/WAL write, snapshot, archive, or restore staging fails cleanly; live data and prior backups stay intact; no partial success. |
| Migration failure | Missing/corrupt path, interrupted step, disk full, unknown newer schema - safe failure/rollback, never destructive reset. |
| Backup/restore failures | Wrong passphrase, tampered or truncated archive, missing attachment, interrupted restore, failed post-restore validation - reject or roll back, live DB untouched. |
| Concurrent writes | Parallel stock postings, duplicate idempotency keys, backup during writes, attachment delete racing restore - constraints and transactions hold; snapshot consistent. |
| Invalid data | Negative stock, backdate violating prefix, bad currency/amount, duplicate legacy IDs, malformed agenda refs, float-like minor units - rejected/quarantined with no partial import. |

## Evidence discipline

- No fake coverage: tests assert observable behavior through public interfaces and database constraints, not mocks of the thing under test, trivial accessors, or internal call counts. Passing tests that would also pass with the rule removed do not cover it. Do not cite a coverage percentage as proof.
- Use synthetic-only fixtures; never real financial, personal, or agro data, and no secrets. Inject clocks/timezones; avoid live network; isolate temporary directories outside the worktree and clean them up.
- CI runs fast JVM tests first, instrumentation on a pinned API matrix, and resilience/update/restore drills for release candidates. Flaky tests are defects: no blind retries masking failure.
- Each change reports risks covered, exact commands observed, and gaps. RED/GREEN test-first applies to behavior changes; Phase 0 docs are passive, so no RED exists and only structural checks (Gradle, actionlint, readback) apply.
