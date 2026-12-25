# Offline-first

The device database is the source of truth. Every core task — fields, livestock, crops, finances, rain and agenda — works with no connectivity, no account and no server. There is no authentication and no server sync (ADR 0002).

## Principles

| Topic | Rule |
|---|---|
| Writes | Saved locally first; never blocked by network. |
| Reads | Read from local store; remote-derived data is only an enhancement. |
| Accounts | None. No login, no cloud identity, no sync. |
| Data movement | Only user-initiated portable backup or export (ADR 0008). |
| History | Never invent missing historical movements or reconstruct nonexistent records. |

## Remote-derived data (weather, rates)

Only optional enrichment data may leave the device. It is cached and never required:

- Every cached value carries a `fetchedAt` UTC timestamp, its source and a schema/version.
- Freshness has a TTL; expired values are marked **stale**, never silently treated as current.
- **Absent** (nothing cached) and **stale** (cache exists) are distinct states with distinct UI copy; the user can always retry manually.
- Requests use a finite read timeout; retry is bounded (small fixed attempt count, no background loops, no unbounded backoff).
- On timeout, failure or offline: show the last cached value marked stale, or the absent state; core workflows continue unchanged.
- Cached remote data never overwrites user-entered local data.

## Consistency and recovery

Single-device writes are transactional in the local store. Cross-device movement happens only through validated portable backups, never through sync. Backups are taken from a consistent snapshot, never by copying an active database file (ADR 0008).

## When network returns

Refreshing remote data is opportunistic and user-visible. It must not trigger uploads, telemetry or automatic sync.
