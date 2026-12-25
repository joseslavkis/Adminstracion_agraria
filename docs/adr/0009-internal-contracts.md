# ADR 0009 — Internal contracts and minimal public surface

- **Status:** Accepted (Phase 0, 2026-12-25)
- **Context:** Modules are built together in one repository and shipped as one app. There is no external consumer or published SDK.
- **Problem:** How should modules expose behavior to each other without leaking implementations or freezing a public API?
- **Alternatives:** Publish everything public; create a shared "common" module for all code; keep explicit internal contracts with minimal visibility.
- **Decision:** Contracts needed across boundaries are defined by the module that owns the abstraction (`:core:domain` contracts for persistence and external capabilities); implementations stay `internal` where possible. Each module exposes the smallest public API other modules need. Contracts are internal to the repository: they may change in the same change across all consumers, with no compatibility promise in Phase 0.
- **Rationale:** Keeps coupling visible and replaceable; avoids speculative API stability; prevents a dumping-ground common module.
- **Benefits:** Clear ownership; safe refactoring across modules; fewer accidental dependencies; easier future extraction.
- **Trade-offs:** Requires visibility discipline; same-repo changes must update all consumers; no independent versioning yet.
- **Revisit triggers:** A module is reused by another product or published externally; contract churn slows delivery; need for an external SDK appears.
