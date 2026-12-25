# Technology selection · 2026-12-25

Use one native, local-first installation. This decision removes the application
server from capture and recovery; it does not eliminate the cost of device loss.
The [Android recommendations](https://developer.android.com/topic/architecture/recommendations)
favor observable state, UDF and repositories. We keep orchestration separate
where an invariant spans writes, not a forwarding use case for every read.
[Offline-first guidance](https://developer.android.com/topic/architecture/data-layer/offline-first)
supports local reads; here **writes also finish locally**, without later synchronization.

## Build baseline

| Pin | Why these versions fit together |
|---|---|
| minSdk 34 | The producer uses Android 17 and asked for Android 14 onward. [14 is API 34](https://developer.android.com/tools/releases/platforms). Supporting older OS versions would expand testing without an identified device. Test 34 and 37, plus intermediate update paths. |
| compileSdk and targetSdk 37 | [Android 17 setup](https://developer.android.com/about/versions/17/setup-sdk). Compiling against a new API does not make it available on 34. Guard newer calls; test target behavior changes before raising the target. |
| AGP 9.2.1, Gradle 9.4.1, Build Tools 36.0.0 | [AGP 9.2 compatibility](https://developer.android.com/build/releases/agp-9-2-0-release-notes): supports API 37, specifies this Gradle and default Build Tools. Choose the patch line over previews. |
| JDK 21, Kotlin 2.4.20 | JDK 21 is installed, above AGP's 17 floor and supported by [Gradle](https://docs.gradle.org/9.4.1/userguide/compatibility.html). [KGP matrix](https://kotlinlang.org/docs/gradle-configure-project.html) lists Gradle 7.6.3–9.7.0 and AGP 8.5.2–9.3.1 for Kotlin 2.4.20. [Built-in Kotlin](https://developer.android.com/build/migrate-to-built-in-kotlin) on Android, explicit JVM plugin on domain; no second Android Kotlin plugin. |
| ktlint CLI 1.8.0, Detekt CLI 1.23.8 | Separate JVM classpaths keep tool compiler dependencies out of the app and out of AGP. Check scripts now and Kotlin sources as added. Detekt 1.x analysis is syntax-based here, not proof of Kotlin 2.4 semantic coverage. Recheck parser compatibility before adopting new syntax. Android Lint comes with AGP. |

## Adopted direction, not classpath entries

- Phase 1 candidate: [Room 2.8.5](https://developer.android.com/jetpack/androidx/releases/room)
  on platform SQLite. Room 2.8 requires API 23+, Room 2.7+ requires Kotlin 2.0+
  and recommends KSP2. [KSP 2.3.12](https://github.com/google/ksp/releases/tag/2.3.12)
  is independently versioned; [KSP2 requirements](https://github.com/google/ksp#compatibility-and-minimum-requirements)
  include KGP ≥2.2.10 and Gradle ≥8.13. Neither threshold forces older tooling.
  Verify processor generation, export and migration on real supported APIs before adoption.
- Phase 2 candidate: [Compose compiler plugin](https://developer.android.com/develop/ui/compose/setup-compose-dependencies-and-compiler)
  **2.4.20**, matching Kotlin, not the [Compose BOM](https://developer.android.com/develop/ui/compose/bom/bom-mapping)
  (candidate 2026.06.01). Resolve Material 3 via BOM; prove minSdk, resource linking
  and rendering on both endpoints then. These are compatibility checks against
  published constraints, **not** a compiled Room/KSP/Compose integration test.
- Coroutines and Flow for suspending work and streams, StateFlow in MVVM with
  lifecycle-aware UDF, Navigation Compose for the back stack. DataStore only
  for preferences; WorkManager only for deferrable durable work. Start with
  constructor injection; [Hilt decision](../adr/0013-manual-di-vs-hilt.md).
  JUnit, AndroidX Test and Compose tests arrive with real assertions.
- No OCR, inference, HTTP server, database server, remote login, analytics,
  benchmarking runtime, DI framework or transport dependency. The Android and
  JVM plugins supply Kotlin's standard library; no app library declared by hand.

## Resolution policy

Only Google Maven and Maven Central. Check [Gradle verification](https://docs.gradle.org/9.4.1/userguide/dependency_verification.html)
metadata and [wrapper hashes](https://gradle.org/release-checksums/) in review.
An initial hash records the bytes received, not proof of publisher identity.
Reject surprise artifacts and investigate mismatches against independent publisher
checksums/signatures. Never regenerate to make a failing build green.

Checksums constrain bytes, not graph selection. Prefer fixed coordinates and
strict verification now. Revisit [dependency locking](https://docs.gradle.org/9.4.1/userguide/dependency_locking.html)
once the first runtime graph has meaningful transitives; lock tested variants
together and review lock changes. No claim of byte-identical APKs across machines.
Keep small module scripts until convention drift warrants a shared plugin.
