# Desarrollo, verificación y entrega

Guía técnica de la Fase 0: cómo construir, probar y entregar Agro Mobile sin debilitar la integridad. Los comandos locales esenciales están en [README](../README.md#desarrollo). Las decisiones de arquitectura están en [docs/adr](adr/).

## Entorno y compatibilidad

| Componente | Fijado en Fase 0 | Nota |
|---|---|---|
| JDK | 21 | Instalado en el entorno auditado; `compileOptions`/toolchain alineados |
| Gradle Wrapper | 9.9.4 | `gradle/wrapper/gradle-wrapper.properties` fija URL y SHA-256; verificar el JAR contra gradle.org |
| AGP | 9.5.3 | Soporta API 37 y el Gradle fijado |
| Kotlin | 2.4.20 | Plugin Kotlin Android/JVM explícito; solo stdlib en runtime |
| Android SDK | Platform 37.0, Build Tools 36.0.0, Platform-Tools 37.0.3 | Requiere licencias aceptadas; `ANDROID_HOME` o `local.properties` local |
| SDK de la app | `minSdk 34`, `compileSdk/targetSdk 37` | Android 14 mínimo por el dispositivo objetivo; sin validación física aún |

Versiones candidatas para fases posteriores, **no incluidas todavía**: Room 2.8.5 con KSP 2.3.12, Compose Compiler 2.4.20/BOM 2026.06.01, Coroutines/Flow, Navigation Compose, DataStore para preferencias y WorkManager para trabajo diferido. La compatibilidad Room/KSP/Compose debe volver a comprobarse en una caché limpia y con pruebas reales antes de adoptarlas; KSP2 exige Kotlin ≥2.2.10 y Gradle ≥8.13.

No declarar versiones dinámicas, snapshots ni dependencias no necesarias. `minSdk` no se reduce sin un dispositivo anterior identificado y pruebas en ese nivel.

## Dependencias y verificación

- Repositorios permitidos: Google Maven y Maven Central. Toda versión se centraliza en `gradle/libs.versions.toml`.
- El Gradle Wrapper y los metadatos de verificación (`gradle/verification-metadata.xml`) se versionan y revisan. La verificación de hashes es SHA-256; los hits solo prueban integridad de bytes, no ausencia de vulnerabilidades.
- Ante un hash faltante o inesperado: investigar el artefacto y contrastarlo con la publicación oficial, añadir solo lo verificado y repetir con `--dependency-verification strict` y una caché vacía. Nunca usar `--write-verification-metadata` automáticamente en CI ni desactivar la verificación para obtener verde.
- Los actions de workflows se fijan por commit SHA verificado; Dependabot propone actualizaciones y su diff se revisa antes de mergear. Las claves y secretos nunca viven en el repositorio.

## Testing

Estrategia mínima y obligatoria cuando exista comportamiento:

- **Unit JVM:** reglas de dominio puras, cálculo exacto de dinero/unidades, fechas/zonas, replay de stock, idempotencia, doble contabilización e importación.
- **Integración:** Room/SQLite real y archivos temporales: transacciones y rollback, constraints/FKs/unique, borrado en dos fases, migraciones desde toda versión soportada, staging de importación, snapshots WAL y restauración.
- **Instrumentación:** dispositivo/emulador con `MigrationTestHelper`, muerte de proceso, SAF, cifrado, restauración con Keystore limpio y compatibilidad de actualización.
- **UI futura:** flujos, navegación, accesibilidad y mensajes de error solo cuando exista UI.
- **Property-based y fixtures sintéticos:** historiales generados para probar conservación de stock, saldos no negativos en todo prefijo, transferencias atómicas, idempotencia y ausencia de deriva monetaria. Nada de datos personales o reales.

Escenarios de resiliencia obligatorios: muerte de proceso durante escritura/migración/backup/restore, reinicio o corte de energía, modo avión, disco lleno, migración fallida, backup/restore corrupto o interrumpido, escrituras concurrentes y datos inválidos. Cada prueba debe fallar si se quita la regla que dice cubrir; sin mocks innecesarios, sleeps arbitrarios, red real ni porcentaje de coverage como prueba. En Fase 0 no hay fuentes ni tests de negocio: `NO-SOURCE` no es evidencia de tests superados.

## CI/CD

Los workflows están en `.github/workflows/`:

| Workflow | Disparo | Jobs | Permisos | Artefactos |
|---|---|---|---|---|
| `ci.yml` | PR a `main`, push a `main`, manual | `verify` | `contents: read` | `verification-reports`, `debug-apk` |
| `release.yml` | Manual desde `main` | `verify` → `release` (entorno protegido) | `contents: read` | reportes y artefactos firmados de ejecución |

- CI valida wrapper, JDK 21, SDK/platform/build-tools, versión y metadata antes de compilar. Ejecuta `--dependency-verification strict` sobre resolución, ktlint, Detekt, Android Lint, tests y APK debug; conserva reportes aunque falle. Usa caché Gradle básica de solo lectura en PR y cancela ejecuciones PR obsoletas.
- `scripts/check-delivery.sh`, `scripts/check-toolchain.sh`, `scripts/test-delivery.sh` reproducen localmente las reglas de permisos, antecedentes de secretos, versiones y wrapper. Revisar que un workflow no agregue `continue-on-error`, `pull_request_target`, escritura implícita ni overrides de verificación.
- El workflow de release requiere `workflow_dispatch` desde `main`, entorno `release` con revisores obligatorios, branches limitados a `main` y credenciales solo como environment secrets: `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD`, `ANDROID_SIGNING_CERT_SHA256`. La configuración del repositorio no está activada por este YAML y debe comprobarse en GitHub antes de usarla.
- Release compila `:app:assembleRelease` y `:app:bundleRelease` sin claves en Gradle, exige outputs no firmados, firma externamente con `apksigner`/`jarsigner`, valida un único signer contra el fingerprint esperado y rechaza certificados debug. Publica solo artefactos de ejecución con notas, checksums y procedencia; no crea GitHub Release ni sube a Play. Cualquier publicación requiere autorización separada.

## Firma, versionado y actualizaciones

- `applicationId` release: `com.joseslavkis.agro.mobile`; debug usa sufijo `.debug` y clave debug, con datos y firma separados. Nunca usar debug para producción.
- Mantener `applicationId` y la identidad de firma para actualizar sin desinstalar. Un APK manual y Play deben compartir la clave de firma; si se migra a Play, inscribir la clave existente antes de cambiar a firma por Play. Claves de upload, cuenta Play y backups de clave se custodian fuera del repo; una pérdida o compromiso requiere el procedimiento de recuperación/revocación documentado.
- `versionCode` es entero monótono por distribución; `versionName` SemVer; la versión de esquema Room es independiente. No reutilizar ni bajar `versionCode`; una actualización no instala silenciosamente y no existe auto-updater.
- Antes de publicar: probar instalación previa soportada → actualización con misma firma → datos y migraciones preservados; rechazar otra firma, lower versionCode, downgrade de esquema y build debug; interrumpir actualización/migración y verificar rollback; generar notas y SHA-256 de artefactos.

## Seguridad y privacidad

- Mínimo privilegio: sin permisos hasta que una función los necesite; sin `INTERNET` salvo integración explícita; sin almacenamiento compartido amplio; componentes no exportados. El manifiesto actual no declara permisos y excluye backup/transferencia automática de nube y dispositivo (`allowBackup=false`, `dataExtractionRules`).
- Datos y adjuntos solo en almacenamiento privado de la app; captura de cámara iniciada por el usuario, archivos tratados como entrada no confiable, sin permisos de galería amplios ni temporales sin limpiar. Copias manuales cifradas y autenticadas por [persistencia](persistence.md#backups-y-recuperación).
- No registrar importes, stock, nombres, textos de agenda, rutas, contraseñas, claves ni tokens. No incluir datos reales en tests. Keystore gestiona claves locales; no es la única copia de recuperación.
- Amenazas consideradas: pérdida/robo del dispositivo, app maliciosa en sandbox, archivo o dependencia comprometida, error del usuario, filtración de logs/backups y clave de firma. Un sistema operativo rooteado/comprometido queda fuera de una garantía fuerte; la app debe reducir exposición y documentar esa limitación.

## Limitaciones conocidas

- Android SDK y emulador no estaban disponibles inicialmente; las verificaciones Android quedan pendientes hasta tener SDK licenciado y ejecución en hardware objetivo.
- No hay tests funcionales, mediciones de rendimiento ni validación de restauración; no afirmar que el scaffolding sea producto.
- La protección de `main`, el entorno `release` y los secretos son prerequisitos de repositorio que deben configurarse y verificarse en GitHub; la documentación no los activa.
