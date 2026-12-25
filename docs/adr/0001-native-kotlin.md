# ADR 0001 — Native Kotlin for Android

- **Status:** Accepted (Phase 0, 2026-12-25)
- **Context:** New isolated Android repository for AGRO MOBILE; the original repository stays untouched. Toolchain baseline: Kotlin 2.4.20, Gradle 9.4.1, AGP 9.2.1, JDK 21, min SDK 34, target/compile SDK 37. Phase 0 adds only Kotlin stdlib as a runtime dependency.
- **Problem:** Which implementation platform and language should the mobile app use for a long-lived, offline-first field app maintained by a small team?
- **Alternatives:** Flutter; React Native; Kotlin Multiplatform; native Android with Java.
- **Decision:** Native Android written in Kotlin, with a pure-JVM `:core:domain` module and Android libraries for data and design system.
- **Rationale:** Single Android target today; first-class platform APIs for storage, accessibility, background limits and future local OCR; Kotlin's JVM domain keeps business rules framework-free and unit-testable; avoids a cross-platform runtime and its plugin complexity.
- **Benefits:** Direct access to Android performance and accessibility tooling; smaller APK than bundled cross-platform runtimes; one language across modules; simple toolchain.
- **Trade-offs:** No iOS or desktop reuse; tied to the Android toolchain (AGP/Kotlin) upgrade cadence; native UI and platform behavior must be maintained.
- **Revisit triggers:** Requirement for iOS or desktop; team skills shift; cross-platform sharing becomes a dominant cost; a Kotlin toolchain upgrade blocks progress.
