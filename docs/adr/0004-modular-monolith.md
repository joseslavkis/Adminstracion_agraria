# ADR 0004 — Pragmatic layered modular monolith

- **Status:** Accepted (Phase 0, 2026-12-25)
- **Context:** Phase 0 establishes four Gradle modules only: `:app`, `:core:domain`, `:core:data`, `:core:designsystem`. The product is one Android app owned by one team.
- **Problem:** How should code be structured so boundaries are clear without the cost of distributed systems or premature feature modules?
- **Alternatives:** Single unlayered app module; microservices or multi-repo; many feature modules from day one; a modular monolith with layers.
- **Decision:** A pragmatic layered modular monolith with inward dependencies: `:app` (composition root) may see `:core:domain`, `:core:data` and `:core:designsystem`; `:core:data` may depend on `:core:domain`; `:core:domain` is pure JVM with no Android dependency; `:core:designsystem` is a standalone Android library. Application use cases live in `:core:domain`.
- **Rationale:** Matches “Adoptar una arquitectura de monolito modular”; preserves fast builds and simple deployment while enforcing boundaries; keeps business rules testable on the JVM and UI decoupled.
- **Benefits:** One build and one deploy; easy refactoring; dependency rules prevent spaghetti; a clear composition root; room to split later.
- **Trade-offs:** Module rules need enforcement in build configuration; still a single deployment unit; boundaries can erode without review.
- **Revisit triggers:** Module graph or build times grow beyond benefit; team splits ownership; new module fails split criteria; separate deployables are required.
