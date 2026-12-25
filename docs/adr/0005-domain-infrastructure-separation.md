# ADR 0005 — Separate domain from infrastructure

- **Status:** Accepted (Phase 0, 2026-12-25)
- **Context:** Business rules (stock ledger, animal events, finances, task rules) must outlive Android versions, databases and vendor SDKs.
- **Problem:** Where do business rules live so that frameworks, persistence and remote integrations remain replaceable?
- **Alternatives:** Logic in activities/view models with direct database access; repository pattern only; a full hexagonal architecture with extra modules; domain separated from infrastructure inside the modular monolith.
- **Decision:** Domain (`:core:domain`) contains entities, use cases and contracts; it depends on nothing but Kotlin stdlib. Infrastructure adapters — persistence in `:core:data`, UI in `:core:designsystem`, orchestration and external adapters in `:app` — depend on the domain, never the reverse. Use cases are pure functions over domain state; `:app` is the composition root.
- **Rationale:** Inward dependency protects rules from framework churn; a pure JVM domain is fast to test; future OCR, weather, backups and exports plug in behind domain contracts.
- **Benefits:** Business rules testable without Android; replaceable persistence and engines; clear ownership of concerns; fewer platform bugs in core logic.
- **Trade-offs:** Mapping between domain and persistence models adds code; discipline is required not to leak Android/Room types into domain.
- **Revisit triggers:** Mapping overhead exceeds value; domain needs platform primitives that cannot be abstracted cleanly; module graph changes substantially.
