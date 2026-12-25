# What to preserve, not what to port

Read-only source sample at [agro 6753f98](https://github.com/joseslavkis/agro/tree/6753f983d43aa0636bd445e0856b9e9916df603c).
No database, personal records, environment files or dumps were used. These are source
observations, not runtime findings. File names below are relative to the Java
`backend/src/main/java/com/agro` or TypeScript `frontend/src` trees; locate by basename.

| Evidence | Consequence for the rebuild |
|---|---|
| `FieldService.java:59–160` checks ownership and hectares > 0; creation sets counters, updates ignore them. `FieldDetailScreen.tsx:113–129` submits counters on edit. | Separate metadata editing from opening inventory. Do not silently discard submitted corrections. |
| `LivestockTransactionService.java:73–98,374–402` checks positive quantity, source/target by action and sufficient stock. `Field.java:34–48`, `LivestockHistory.java:14–34` store additional stock representations. | A counter, a ledger and snapshots can disagree. Without serialized checks, two debits can also read the same availability. Test this rather than assuming corruption. |
| `LivestockTransactionService.java:169–287,429–434` has a separate edit path and stamps history with today; `FieldService.java:193–207` processes same-day history. | A backdated sale can appear on the wrong day. Validate historical prefixes and use a stable tie-breaker. A missing opening row cannot be inferred from a current balance. |
| `AgendaService.java:32–69` opens independent transactions; `LivestockTransactionService.java:470–568` and `LivestockExpenseService.java:150–182` maintain agenda links and catch failures. | An event could commit without its owner, or become stale. Derive events or change both records in one local transaction. |
| `LivestockExpenseService.java:50–54,197–203`, `AgendaCreateDTO.java:16` accept scalar field references. `FieldService.java:102–112` deletes a field. | Verify references and deletion behavior during import. Service code alone does not prove database constraints are absent. |
| `LivestockTransactionService.java:121–152`, `LivestockExpenseService.java:129–148`, `FinancialService.ts:19–69`, `ExpenseForm.tsx:97–105` handle or pass conversion rates. `FinancialSummary.tsx:14–95` computes balances. | A supplied rate and today's quote are not interchangeable. Keep the original denomination, applied rate, date and rounding policy. Derive reports from one posting, not another total. |
| `LivestockExpense.ts:3–11` requires positive cost; `LivestockExpenseCreateDTO.java:13–14` checks presence. `models/Livestock.ts:3–34` mirrors server choices. | UI checks improve feedback but cannot guard imports or edits. Put invariants behind every write path. |

## Remove the network boundary

Spring controllers, PostgreSQL, React forms, JWT refresh (`UserService.java:79–83,107–111`)
and invitations (`PartnerService.java:28–55`) are not the new runtime architecture.
Self-invitations and reciprocal duplicates were forbidden; this is not a request
to add collaboration. Single-device ownership replaces account filtering, not
the need to separate farms. No remote identity, token cache or synchronization queue.

Move capture, validation, calculations, history queries and agenda coordination
into the process. Keep map tiles (`FieldDetailScreen.tsx:299–303`, Google/Leaflet),
Open-Meteo (`services/WeatherService.ts:23–34`) and dolarapi.com
(`ExchangeRateService.java:14–40`) outside critical paths. Do not transfer provider
credentials. `InvoiceScanService.java:39–57,219–264` combines Tesseract recognition
and Groq extraction; neither is part of the foundation.

See the [bounded contexts](../domains/contexts.md) for the split between evidence and proposals.
