# Authorization gates

Only Phase 0 is authorized. Each subsequent row needs explicit approval, its
dependencies and the previous exit review. Use synthetic data until a portable,
off-device backup has survived a witnessed clean-device restore, interruption
and reconciliation exercise. Repeat that gate for every newly supported asset
type. If periodic export or recovery is unreliable, do not admit valuable data.

| Phase / objective | Depends on | Deliverable | Main risk | Exit criterion | Required evidence |
|---|---|---|---|---|---|
| 0 · Engineering Foundation | Legacy source review, device range | Four modules, engineering rules, verification and manual delivery definitions | Green scaffolding mistaken for a product | Build and static gates reproducible or explicitly blocked; no app behavior | Wrapper hashes, dependency resolution, JVM build, Lint, debug build, workflow audit; record missing prerequisites |
| 1 · Persistence Foundation | 0; approved schema and portable format | Room on SQLite, transaction boundary, exported schema, recovery primitives | Data loss during upgrade | Failed writes roll back; backup opens independently; explicit restore fallback | Instrumented FK, disk-full, interruption, migration and checksum tests on 34/37 |
| 2 · Application Shell | 1; user walkthrough | Accessible navigation, manual wiring, data management entry, periodic copy status | Hidden recovery or inaccessible actions | Producer can export and recover on a second device; back preserves work | TalkBack, 200% text, rotation, process death, revoked destination, scheduled run and restore drill |
| 3 · Fields and Rainfall | 1–2; recovery gate | Fields, parcels, observations and totals | Wrong field or day | Local capture survives restart; field history preserved | Date boundaries, units, duplicates, archive and restore |
| 4 · Livestock | 3; validated opening stock | Movements, history and availability | Concurrent debit, backdated deficit | Replay reconciles per field/category on every date; transfers conserve heads | Property checks, races, reversal, failure between legs |
| 5 · Finance | 4; posting and rate policy | Income, expenses, accounts, manual rates | Double counting, rounding drift | One economic event posts once, preserves denomination offline | Rounding boundaries, replay, partial failure, reconciliation |
| 6 · Agenda and Notifications | 5; source references | Tasks, due dates, reminders | Stale notices, denied permission | Agenda remains usable without notifications | Reboot, time zone, permission refusal and correction |
| 7 · Agriculture and Machinery | 3, 5, 6 | Seasons, crops, applications, machinery usage and costs | Unit mismatch | Inputs and hours reconcile with cost entries | Conversions, season boundaries, duplicate expense tests |
| 8 · Documents and Reports | 1, 5, 7; attachment recovery gate | Receipt/photo storage, reports, exports | Orphaned files or disclosure | Restored attachments match manifest; summaries reconcile | Large images, missing files, revoked grants, low space and export privacy |
| 9 · Optional Integrations | 5, 8; independent provider decisions | Weather, automatic rates, on-device OCR | Outage or incorrect extraction | Offline core unaffected; human confirms every proposed posting | Stale/absent data, cancellation, malformed result, denied network |
| 10 · Production Hardening | All earlier gates; release key custody | Controlled legacy import, update rehearsal, security, performance and field validation | Irrecoverable upgrade or misleading history | Reconciled import and restore; producer completes core tasks; release checklist signed | Skipped-version upgrades, interruption matrix, profiling, accessibility and real-device UAT |

An exit review records failures and ownership. A documented exception cannot
waive integrity, signing, recovery or explicit authorization for the next phase.
