# Ownership map — proposed, not implemented

Each row owns its writes. Collaborators exchange IDs, immutable values or query
results through application orchestration, never each other's tables. A consumer
does not become a dependency of its source. Evidence refers to the
[source sample](../research/legacy-system-analysis.md); “not verified” is not proof of absence.

| Context: owned information and actions | Permitted inputs → potential consumers | Verified legacy behavior vs future scope | Explicit exclusions |
|---|---|---|---|
| Fields: establishments, parcels, coordinates, hectares, land use | Local input → Livestock, Agriculture, Rainfall | Positive hectares, optional location and use flags verified. Separate establishments and parcels proposed. | No animal counters or weather downloads |
| Livestock: categories, opening counts, buys, births, deaths, sales, moves, historical stock | Field IDs → Finance, Agenda, Reports | Birth/purchase credit destination; death/sale debit source; move requires both; positive head count and sufficient stock. Reclassification, weigh-ins and health records proposed. | No independent cash balance or calendar writes |
| Agriculture: seasons, crops, sowing, inputs, fertilizers, applications, harvest, yields and production costs | Parcels, machinery usage → Finance, Reports | Field use flag verified; crop lifecycle rules not verified. | No maintenance scheduling or duplicate accounting |
| Rainfall: observations in mm, totals and series | Field IDs → Reports, Agriculture | Own field and positive rainfall (`RainfallRecordService.java:32–60`, `RainfallRecordCreateDTO.java:9–14`). Review explicit zero vs missing observation before adoption. | No forecast substitution |
| Weather: downloaded forecasts, alerts, freshness | Coordinates, optional provider → task planning | Open-Meteo forecast verified. Alerts and persistent stale/offline states proposed. | No edits to measured rainfall |
| Finance: original currency, applied rates, income, expenses, pending accounts and profitability | Source IDs and amounts, optional quotes → Reports, Agenda | USD default, ARS conversion. Sales as income; purchases, expenses and death loss net of salvage as costs in UI. Confirm accounting treatment before reuse. Payables proposed. | No stock edits or revaluation of closed entries from live rates |
| Machinery: equipment, hours, fuel, maintenance, repairs | Local input → Agriculture, Finance, Agenda | Not verified; proposed. | No parallel expense ledger |
| Agenda: manual tasks, activity dates, reminders, deadlines, derived events | Source references → notification adapter | Manual and livestock-linked events verified. Reminders proposed. | Completing a task cannot amend a sale |
| Documents: invoices, receipts, photos, attachment references | User-selected files and capture → Finance, Reports | Invoice image/PDF scanning verified; durable attachment library proposed. | No automatic financial posting |
| Reports: read models, statistics, balances, exports | Domain queries → user-selected output | Client financial summaries verified. Broader production exports proposed. | No authoritative totals or source mutations |
| Settings: accessibility, preferences, data management entry points | User choices → presentation, recovery commands | Not verified; proposed. | No storage engine ownership or credentials |
| Backup and Recovery: cross-cutting consistent snapshots, manifests, export/import and restore | Coordinated storage and attachments → explicit Settings actions | No verified in-app restore contract. Proposed capability, not a business module. | No synchronization, historical invention or silent replacement |

**Example boundary:** a livestock sale supplies a stable source ID to one
application operation. Stock legs and any posting must succeed together.
Agenda and Reports read the result. None may call back into the sale to “fix”
the original. An external quote failure cannot prevent local capture.
