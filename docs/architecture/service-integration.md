# Service integration

No integration is implemented in Phase 0: no interfaces, ports, engines, SDKs or dependencies exist yet beyond Kotlin stdlib. This document fixes the pattern future integrations must follow.

## Default posture

- Local-first: any capability needed to record work runs on-device without an account or server.
- External or replaceable capabilities sit behind ports owned by `:core:domain`; adapters live in `:core:data` or `:app`.
- Every asynchronous job is cancellable, reports progress, never blocks the UI thread or a write, and survives configuration changes at the app layer.
- Local engines (OCR, image processing, report/export generation) run asynchronously on device; no data leaves the device unless the user explicitly shares or exports it.
- No authentication, no account sync, no vendor lock-in.

## OCR archetype (future)

OCR is a local, asynchronous, cancellable engine behind a replaceable port. It separates three stages:

1. **Recognition** — extract raw text or regions on-device; output is untrusted raw data.
2. **Interpretation** — map raw output into candidate structured fields; deterministic and replaceable.
3. **Human confirmation** — the user reviews, corrects and confirms before anything is persisted as a record.

No recognition result becomes a record without stage 3. The port is replaceable without changing domain use cases; engine selection is deferred and nothing is defined in Phase 0.

## Analogous future capabilities

| Capability | Shape | Key rule |
|---|---|---|
| Report | Local async generation behind a replaceable port, cancellable | Output is a generated artifact and never mutates source records |
| Export | Local async, cancellable | User-initiated, validated; file goes to a user-chosen destination |
| Image | Local async processing and caching | Compression and storage budgets; no silent deletion |
| Rate | Replaceable source (manual or optional remote) | Cached with timestamp; stale/absent states; timeout and bounded retry |
| Weather | Optional remote adapter behind a port | Same cache/freshness rules; never blocks core tasks |
| Backup | Local portable artifact, async, cancellable | Consistent snapshot, schema version, checksum, validated restore |
| Notification | Local scheduling behind a port, cancellable | Reminders derived from local due dates; no push server |
| Import | File input, async, cancellable | Validate, preview and require human confirmation before writing; never invent missing history |

## Failure handling

Every port call has a timeout, bounded retry where retry is safe, and an explicit failed, cancelled, stale or absent outcome. Failures never leave partial records silently; confirmation gates apply wherever interpretation or import creates records.
