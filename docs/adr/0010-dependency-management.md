# ADR 0010 — Keep dependencies minimal and centralized

- **Status:** Accepted (Phase 0, 2026-12-25)
- **Context:** Phase 0 must not pull in all future dependencies (“No incorporar todas las dependencias futuras durante esta fase.”). Toolchain is fixed: Gradle 9.4.1, AGP 9.2.1, Kotlin 2.4.20, JDK 21, compile/target SDK 37, min SDK 34.
- **Problem:** How should versions, repositories and dependency growth be controlled in a new Android build?
- **Alternatives:** Versions declared in each build file; dynamic versions; BOM-only management; a Gradle version catalog with verification and minimal runtime dependencies.
- **Decision:** Use a Gradle version catalog (`gradle/libs.versions.toml`) as the single source of versions and pin the Gradle wrapper at 9.4.1. Only Kotlin stdlib is a runtime dependency in Phase 0; no Room, Hilt, OCR, network or UI dependencies yet. Repositories are restricted (Google, Maven Central); artifact verification (SHA-256 checksums) is required; updates arrive via reviewed pull requests (Dependabot) and quality tooling (Detekt, ktlint, Lint) is configured in build tasks.
- **Rationale:** Central versions prevent drift; minimal dependencies keep APK size, startup, build time and attack surface small; verification protects builds.
- **Benefits:** Reproducible builds; explicit review of every new dependency; smaller artifact; fewer upgrade conflicts.
- **Trade-offs:** Catalog and verification metadata need maintenance; every new library requires an explicit decision; fewer conveniences out of the box.
- **Revisit triggers:** A needed capability arrives; toolchain or SDK versions change; verification or catalog overhead blocks delivery; dependency security policy changes.

**Auditoría de Fase 0:** la biblioteca estándar incluye `org.jetbrains:annotations`
de forma transitiva. Los metadatos de verificación deben cubrir también los POM
padre y los BOM transitivos solicitados en una caché vacía. No aceptar variantes
de hash alternativas sin procedencia comprobada. El catálogo no sustituye
esta comprobación ni una auditoría de vulnerabilidades.
