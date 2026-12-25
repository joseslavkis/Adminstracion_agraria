# Auditoría de Fase 0 · 2026-12-25

**No cerrar todavía.** La [CI de main](https://github.com/joseslavkis/Adminstracion_agraria/actions/runs/51865059813)
falló en `9d4f86e`. Falta comprobar la corrección local en Linux. No se
publicó esta rama ni se ejecutó el flujo manual de firma.

## Evidencia actual

Con caché de Gradle vacía, `./gradlew --dependency-verification strict clean
projects resolveDependencies ktlintCheck detekt lint test assembleDebug
:core:domain:build --continue` terminó con código 0 en 50 s: 130 tareas
ejecutadas, 10 actualizadas, 43 artefactos en `resolveDependencies`. La
verificación pasó de 658 a 664 hashes sin sustituir los anteriores.

Los cuatro módulos produjeron sus artefactos de scaffolding. Sin fuentes
Kotlin/Java de aplicación ni pruebas ejecutadas (`NO-SOURCE`). Lint: cero
errores, cinco avisos en `app` (cuatro de versiones disponibles y uno de
icono), sin hallazgos en las bibliotecas Android. `apksigner verify` confirmó
la firma de depuración del APK de 2 695 803 bytes. `aapt2 dump badging`
confirmó `com.joseslavkis.agro.mobile.debug`, mínimo 34, compilación y destino
37, sin permisos ni actividad de inicio. No implica una aplicación operativa.

- JDK 21, Gradle 9.4.1, AGP 9.2.1 y Kotlin 2.4.20. Verificados los hashes
  oficiales del JAR y ZIP del Wrapper. SDK local 37.0, Build Tools 36.0.0
  y Platform-Tools 37.0.3 (instalado automáticamente por AGP).
- `kspDebugKotlin` y `compileDebugKotlin` procesaron una referencia al SDK
  en un proyecto temporal con KSP 2.3.12 y el procesador Room 2.8.5.
  Sin entidades ni dependencias nuevas en Agro. Se conserva el mínimo
  [Android 14](adr/0012-versions-signing-distribution.md) por el alcance
  solicitado, no por una imposición del compilador. Sin pruebas en dispositivos.
- La caché vacía reprodujo los cuatro hashes ausentes de CI. Se contrastaron
  seis metadatos con Maven Central: Guava parent 33.3.1-jre, JUnit BOM 5.9.2,
  5.10.2 y 5.11.0-M2, Coroutines BOM 1.6.4 y 1.8.0. La generación automática
  por sí sola omitió tres del fallo inicial. Sin actualizar versiones ni
  desactivar controles. Los hashes no prueban ausencia de vulnerabilidades.
- CI y entrega comparten `scripts/check-toolchain.sh`. Antes el control local
  aceptaba desactivar la verificación. Los nuevos casos negativos rechazan
  esa modificación, escritura de hashes, versiones inválidas y ausencia del
  checksum de distribución. Pasaron `actionlint`, ShellCheck y el análisis YAML.
- Cuatro módulos sin ciclos: `app` consume los tres internos y solo `data`
  depende además de `domain`. No se justifican más módulos, capas ni librerías.
  El análisis de nombres y patrones no detectó secretos. `odd/`, credenciales,
  `local.properties` y resultados de compilación están ignorados.
- Se excluyeron los nueve dominios de almacenamiento de las copias de nube y
  de la transferencia entre dispositivos: [Android advierte que `allowBackup=false`
  puede no bloquear ambas](https://developer.android.com/identity/data/autobackup).
  Esto no implementa copias portables ni demuestra restauración.

## Riesgos actuales

| Nivel | Estado y acción |
|---|---|
| P0 | Sin incidente crítico observado. No admitir datos reales sin demostrar recuperación. |
| P1 | CI de `main` fallida. Exigir ejecución limpia de la corrección antes de cerrar; requiere autorización de publicación. |
| P2 | `main` sin protección y entorno `release` ausente. No habilitar firma sin revisores, rama permitida y custodia. Actions tiene permisos de lectura por defecto, pero no exige SHA globalmente. |
| P2 | Alertas de Dependabot desactivadas. Los trabajos de actualización se ejecutaron, pero fallaron las tres CI de PR de versiones. Revisar versiones y hashes juntos. |
| P3 | Validar hardware, evaluar avisos de versiones y añadir el icono en la fase de interfaz. |

## Registro histórico de la entrega inicial

Lo siguiente describe el estado **anterior** a la creación del remoto y a esta
auditoría. Los resultados y riesgos actuales son los indicados arriba.

**Partial verification.** Independent engineering foundation, not an operational
application. The local build graph, JVM scaffolding, formatting, static checks
and workflow syntax were exercised. The Android SDK was unavailable. There is
no APK, working UI, database, actual upgrade test or release.

## Evidence and decisions

The GitHub connector read source from `joseslavkis/agro` only. The default
branch head before and after inspection was
`6753f983d43aa0636bd445e0856b9e9916df603c`. No clone, dump access, original
write, push, PR, remote settings change or publication. The new Git root is
`Administracion_agraria/agro-mobile`, not the enclosing home repository; it has
no remote. `chore/engineering-foundation` is local; `main` protection is a
recommendation, not an active control.

The [legacy analysis](research/legacy-system-analysis.md) identifies conflicting
stock representations, independently committed agenda events and duplicated
exchange logic. These are risks observed in source, not findings about actual
farm records. [Twelve boundaries](domains/contexts.md) distinguish existing
rules from future scope. No server, imported data, remote identity or sync.

```
:app ─┬→ :core:domain (pure Kotlin/JVM)
      ├→ :core:data → :core:domain
      └→ :core:designsystem
```

Gradle also lists the root and implicit `:core` grouping project, not additional
functional modules. No reverse edges. Manual composition, local-first UDF and
future ports keep Android details away from stock and financial rules.

**Build:** OpenJDK 21.0.12.1, Gradle 9.4.1, AGP 9.2.1, Kotlin 2.4.20,
ktlint 1.8.0, Detekt 1.23.8. SDK 34 minimum, 37 compile/target, Build Tools
36.0.0 required. Android 14–17 are intended targets, not tested devices.
The debug runtime graph contains Kotlin stdlib 2.4.20 and its transitive
JetBrains annotations 13.0, besides internal projects. CLI tools are separate.
[Compatibility evidence](research/technology-selection.md) covers planned
Room 2.8.5, KSP2 2.3.12 and Compose compiler 2.4.20/BOM 2026.06.01;
none is installed in the app. No speculative OCR or inference runtime.

**Data protection:** one replayable movement history, atomic transfers,
idempotent financial links, exact minor units. Immutable exported Room schemas,
manual transformations, tests from each supported version, verified preflight
backup and no destructive recovery. Legacy import requires staging and
reconciliation, never fabricated transactions. Encrypted off-device snapshots
must encompass WAL-committed data and attachments, survive key loss on the
original device and validate before a generation switch. See
[migration](database/migration-strategy.md), [import](database/legacy-import-strategy.md)
and [recovery](operations/backup-and-recovery.md). These are designs only.

**Delivery:** CI checks PRs targeting main, main pushes and manual dispatch.
Separate manual main-only signing uses a protected `release` environment,
unsigned build outputs, certificate checks, SHA-256 and run artifacts only.
Read-only repository token, pinned actions, no CI signing secrets. Dependabot
configured, not activated remotely. Keep `com.joseslavkis.agro.mobile` and the
same signing lineage, raise versionCode, test in-place upgrade before distribution.
SemVer and schema versions are independent. See [operations](operations/ci-cd.md)
and [update continuity](operations/release-and-updates.md).

## Commands and actual results

| Probe | Result |
|---|---|
| `git rev-parse --show-toplevel`, `git remote -v`, `git status --short`, `git ls-files`, `git diff --cached --check` | Independent root; no remote. Tracked inventory below; whitespace checked. |
| `java -version`, SDK environment, standard paths and license lookup | JDK 21 present; no usable SDK or existing license found. No licenses accepted. |
| `shasum -a 256 -c -` against official 9.4.1 distribution and generated wrapper JAR checksums | Both matched. Generated wrapper from the verified distribution, not a copied project script. |
| `./gradlew projects resolveDependencies --write-verification-metadata sha256` and follow-up tool resolution | Initial missing build, Kotlin DSL syntax, ambiguous ktlint variant and missing Clikt fixed. Selected shaded CLI. Generated verification metadata including AAPT2 Linux, macOS and Windows classifiers using a temporary resolution task. |
| `./gradlew --offline ktlintFormat` | Corrected 24 reported formatting findings; no rules suppressed. |
| `./gradlew --offline --dependency-verification strict projects resolveDependencies ktlintCheck detekt :core:domain:build --rerun-tasks` | Successful, 43 external artifacts in the resolution task. JVM JAR scaffold only; Kotlin/Java compilation and tests `NO-SOURCE`. Zero test assertions. |
| `./gradlew --offline :app:dependencies --configuration debugRuntimeClasspath` | Graph above, no cycles observed. Four direct re-download comparisons matched metadata for AGP, stdlib and the two CLIs. Not a full independent provenance audit. |
| `./gradlew --offline lint test assembleDebug`, followed by separate `test` and `assembleDebug` probes | Exit 1: `SDK location not found`. No Android compilation, Lint verdict or test results. |
| Ruby YAML parse, `bash -n` on workflow blocks, `actionlint` 1.7.12, `sh scripts/check-delivery.sh` | Local checks passed. Validated SHA pins and read permissions. SemVer probes included invalid leading zero. No hosted run. |
| File inventory, manifest and metadata XML parsing, Markdown link check, sensitive file and token-pattern scans | No broken local links, requested permissions, app sources, recognizable keys, data files or credential files found. Heuristic checks, not a guarantee. |

Independent verification reproduced the JVM gates and caught a signing-policy
contradiction. The new delivery guard failed before correction and passed after
requiring environment-only secrets. Additional native review was declined for
recovery docs and CI. Build review exceeded its context budget; no approval.
Project memory was unavailable; the local task log is ignored and kept outside
the current tracked tree. An earlier local commit includes its initial version.

**Not applicable now:** instrumentation, functional unit/property/UI tests,
benchmarks, schema export, backup drills and data import. [Test plan](testing/strategy.md)
specifies real future assertions, not a coverage quota. Signing, publishing,
emulator runs and remote configuration were intentionally not performed.

## Pending findings

| Severity | Rationale and next action |
|---|---|
| P0 | No observed critical incident or data exposure. Real data remains prohibited until clean-device restore and rollback are proven. |
| P1 | Android build unverified. Provide a licensed SDK with platform 37 and Build Tools 36.0.0. Run `./gradlew --dependency-verification strict lint test assembleDebug` on a clean machine. Resolve any missing platform checksums by reviewing provenance, never disabling verification. |
| P2 | Hosted workflows, runner SDK contents, signed artifacts and protection settings unverified. Before any release, establish protected environments, key custody and review controls, then separately authorize rehearsal. Choose compatible Play signing before changing channels. Build review needs a smaller reviewable scope. |
| P3 | Confirm representative hardware, provisional performance budgets and navigation labels in field testing. Reassess planned libraries and parser support when actual source exists. |

Close the SDK gap first. Do not start Phase 1 without explicit approval.

## Repository inventory

Tracked paths grouped by parent; braces enumerate siblings. No generated build
outputs, IDE files, local settings, fixtures or empty source directories.

```text
agro-mobile/
  .editorconfig .gitattributes .gitignore
  .github/
    ISSUE_TEMPLATE/{bug_report,feature_request}.md
    dependabot.yml pull_request_template.md
    workflows/{ci,release}.yml
  AGENTS.md CHANGELOG.md CONTRIBUTING.md README.md SECURITY.md
  app/build.gradle.kts
  app/src/main/AndroidManifest.xml
  build.gradle.kts settings.gradle.kts gradle.properties gradlew gradlew.bat
  config/quality/detekt.yml
  core/{data,designsystem,domain}/build.gradle.kts
  docs/
    phase-0-report.md
    adr/
      0001-native-kotlin.md
      0002-local-first.md
      0003-sqlite-room.md
      0004-modular-monolith.md
      0005-domain-infrastructure-separation.md
      0006-progressive-modularization.md
      0007-immutable-migrations.md
      0008-portable-backups.md
      0009-internal-contracts.md
      0010-dependency-management.md
      0011-ci-cd.md
      0012-versions-signing-distribution.md
      0013-manual-di-vs-hilt.md
    architecture/{offline-first,overview,performance,service-integration}.md
    database/{legacy-import-strategy,migration-strategy,modeling}.md
    design/{design-system,information-architecture}.md
    domains/contexts.md
    operations/{backup-and-recovery,ci-cd,release-and-updates}.md
    research/{legacy-system-analysis,technology-selection}.md
    roadmap/implementation-plan.md
    security/threat-model.md
    testing/strategy.md
  gradle/
    libs.versions.toml verification-metadata.xml
    wrapper/{gradle-wrapper.jar,gradle-wrapper.properties}
  scripts/check-delivery.sh
```
