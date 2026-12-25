# ADR 0006 — Progressive modularization

- **Status:** Accepted (Phase 0, 2026-12-25)
- **Context:** Phase 0 starts with exactly four modules. Future features (OCR, backups, reports, weather) will grow the codebase; splitting everything now would create empty overhead.
- **Problem:** When should new modules be created, or existing ones merged?
- **Alternatives:** Pre-split all expected features now; never split beyond the initial four; split by layer only; split by feature now.
- **Decision:** Start with the four Phase 0 modules and split only when criteria are met, merging when a split stops paying:
  - **Split** when an area has a bounded responsibility, an explicit contract, independent consumers or changes, and measurable build, test or ownership benefit.
  - **Merge** when a module has one consumer, no independent contract, a trivial size, or causes constant cross-module edits with no isolation benefit.
  - No core tests exist in Phase 0 because no behavior exists; tests arrive with the first use case in each module.
- **Rationale:** Modularity is a cost; applying it on evidence avoids speculative abstraction while preserving the option to split.
- **Benefits:** Small build surface; fewer empty modules; reversible decisions; boundaries driven by real needs.
- **Trade-offs:** Splits happen later and require refactoring; criteria require judgment; risk of under-splitting if review is lax.
- **Revisit triggers:** A second consumer of a core module appears; change coupling stays high; build times degrade; roadmap introduces a clearly bounded subsystem.
