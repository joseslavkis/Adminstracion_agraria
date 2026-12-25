# ADR 0002 — Local-first data ownership

- **Status:** Accepted (Phase 0, 2026-12-25)
- **Context:** Producers work in the field with unreliable or absent connectivity. The app organises fields, livestock, crops, finances, rain and agenda data. No account system or backend exists.
- **Problem:** Where is the source of truth, and how do core tasks behave without connectivity?
- **Alternatives:** Server-first with a mandatory API; cloud sync with accounts; local-only with no optional remote data at all.
- **Decision:** Local-first. The on-device database is the source of truth; core workflows always work offline; there is no authentication, no server and no cloud sync. Optional remote-derived data (weather, rates) is cached with timestamp, TTL, timeout and bounded retry, showing stale or absent states explicitly.
- **Rationale:** Field reliability and data ownership; no backend cost or privacy exposure; mechanisms match the real constraint of intermittent signal.
- **Benefits:** Full functionality offline; instant local writes; user-owned data; no login friction; simple failure model.
- **Trade-offs:** Cross-device transfer only through portable backups and exports; no live multi-device sync; optional data may be stale.
- **Revisit triggers:** Requirement for multi-device sync or shared accounts; a server side becomes a real product requirement; remote data becomes mandatory for core tasks.
