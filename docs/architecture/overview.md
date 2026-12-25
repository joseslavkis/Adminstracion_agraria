# Architecture overview

AGRO MOBILE is a local-first Android app for agricultural producers, built as a pragmatic layered modular monolith. Phase 0 defines boundaries and records decisions only: no application code, no UI, and no core tests yet.

## Modules (Phase 0)

| Module | Type | Responsibility | May depend on |
|---|---|---|---|
| `:app` | Android application | Composition root, navigation and lifecycle wiring | `:core:domain`, `:core:data`, `:core:designsystem` |
| `:core:domain` | Pure JVM library | Entities, use cases, contracts and business rules | Nothing (Kotlin stdlib) |
| `:core:data` | Android library | Persistence and local data implementation | `:core:domain` |
| `:core:designsystem` | Android library | Design tokens and reusable UI components, standalone | Nothing in core |

Dependencies point inward:

```text
:app ──▶ :core:domain
  │  └──▶ :core:data ──▶ :core:domain
  └─────▶ :core:designsystem   (standalone — no core dependency)
```

## Rules

- Application use cases live in `:core:domain` and stay pure Kotlin: no Android, database or framework types.
- `:app` is the composition root and the only module that sees `:core:data` implementation types; it wires domain contracts to data adapters (manual DI, ADR 0013).
- `:core:data` implements domain contracts and never leaks persistence types outward.
- `:core:designsystem` is standalone: it depends on neither `:core:domain` nor `:core:data` (ADR 0004).
- No authentication, no server, no cloud sync (ADR 0002). Future capabilities follow replaceable local ports (see `service-integration.md`).
- No UI, no application logic, no OCR and no feature code exist in Phase 0.

## Split and merge criteria

- **Split** a new module only when it has a bounded responsibility, an explicit contract, at least one independent consumer, and measurable build, test or ownership benefit (ADR 0006).
- **Merge** a module when it has a single consumer, no independent contract, a trivial surface, or it causes constant cross-module edits without isolation benefit.
- Prefer keeping a module whole over speculative splits.

## Testing position

Core modules contain no behavior in Phase 0, so there are no core tests yet. The first use case added to `:core:domain` arrives with unit tests; persistence migrations and backup/restore get tests when implemented.

## Related

ADRs 0001–0013; `service-integration.md`, `offline-first.md`, `performance.md`; `../design/design-system.md` and `../design/information-architecture.md` for accessibility and task navigation.
