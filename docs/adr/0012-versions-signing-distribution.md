# ADR 0012 — SDK baseline, signing and distribution

- **Status:** Accepted (Phase 0, 2026-12-25); no signing performed
- **Context:** Target devices range from modest Android 14 hardware to Android 17. The project starts with no published release or release identity.
- **Problem:** Which SDK levels and release/signing approach should govern builds?
- **Alternatives:** Lower min SDK (for example 26/28) for reach; min SDK 34; target SDK 34; target/compile SDK 37 with min 34; debug-signed releases; a production keystore with manual signed delivery.
- **Decision:** JDK 21, min SDK 34 (Android 14), target/compile SDK 37; Gradle 9.4.1, AGP 9.2.1, Kotlin 2.4.20. No signing is performed in Phase 0 and no real release is generated or published. Future releases use a dedicated production keystore kept out of the repository; a production build is never silently signed with a debug key. Delivery is manual signed artifacts until a distribution channel is decided.
- **Rationale:** Min 34 matches the modest Android 14 baseline; compile/target 37 keeps current platform behavior; explicit signing prevents a debug-signed artifact masquerading as production.
- **Benefits:** Clear device floor and toolchain; no accidental publication; signing identity protected; predictable upgrade path.
- **Trade-offs:** Excludes devices below Android 14; SDK 37 may require newer tooling; manual delivery and keystore custody are operational work.
- **Revisit triggers:** Need to support older Android; Play Store or another channel requires automation; signing key rotation or enterprise policy; a target SDK deadline arrives.

**Revisión:** conservar API 34 por el alcance solicitado (Android 14 a 17),
no por una limitación técnica del scaffolding. Room 2.8 parte de API 23;
eso no demuestra compatibilidad de toda la aplicación. Sin un dispositivo
anterior identificado no se amplía la matriz de soporte. Si se incorpora
uno, evaluar bajar solo `minSdk` y validar en ese nivel las APIs y los
flujos críticos sin reducir `compileSdk` ni `targetSdk`. La firma automática
del APK de depuración no equivale a una firma de producción.
