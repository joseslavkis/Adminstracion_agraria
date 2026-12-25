# ADR 0013 — Manual dependency injection at the composition root

- **Status:** Accepted (Phase 0, 2026-12-25)
- **Context:** `:app` is the composition root and wires `:core:domain` contracts to `:core:data` implementations and `:core:designsystem` UI. Phase 0 has no runtime dependency beyond Kotlin stdlib.
- **Problem:** Should dependency injection use a framework (Hilt, Dagger, Koin) or explicit manual composition?
- **Alternatives:** Hilt; Dagger; Koin; manual construction in the app composition root.
- **Decision:** Use manual dependency injection from `:app`: construct dependencies explicitly, keep wiring in the composition root, and pass contracts to use cases and UI. No DI framework or annotation processor is added in Phase 0. Hilt can be adopted later if the object graph outgrows manual wiring.
- **Rationale:** The app graph is small and layered; manual wiring is transparent, has zero build, APK and startup cost, and respects the minimal-dependency rule; interfaces stay framework-agnostic.
- **Benefits:** No annotation processing or generated code; fewer dependencies; easy debugging of wiring; fast builds; no hidden scopes in tests.
- **Trade-offs:** More hand-written wiring as features grow; no automatic lifecycle scoping; tests construct dependencies themselves.
- **Revisit triggers:** Manual wiring becomes error-prone or spans many screens and levels; graph complexity or boilerplate grows; Hilt/KSP cost is justified by a measurable maintenance gain.
