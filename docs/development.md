# Desarrollo, verificación y entrega

Para empezar, usar los [comandos locales](../README.md#desarrollo).

## Entorno y compatibilidad

| Qué instalar o comprobar | Fuente de las versiones vigentes |
|---|---|
| JDK, AGP, Kotlin y niveles de API Android | [Catálogo de Gradle](../gradle/libs.versions.toml) |
| Distribución y SHA-256 de Gradle | [Configuración del Wrapper](../gradle/wrapper/gradle-wrapper.properties) |
| Paquetes del SDK y Build Tools para CI | [Workflow de verificación](../.github/workflows/ci.yml), paso de instalación del SDK |

Aceptar las licencias de los paquetes requeridos. No reducir `minSdk` sin identificar un dispositivo anterior que lo
requiera y probar ese nivel. El nivel declarado no sustituye la validación en hardware.

En `main` están la biblioteca estándar de Kotlin, los módulos del proyecto y las herramientas de calidad. Compose,
Room, KSP, Coroutines/Flow, DataStore y WorkManager no están integrados. Revalidar compatibilidad con una caché limpia
y pruebas al adoptar una dependencia; no declarar versiones dinámicas, snapshots ni dependencias sin uso.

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

Escenarios de resiliencia obligatorios: muerte de proceso durante escritura, migración, copia o restauración; reinicio o
corte de energía; modo avión; disco lleno; migración fallida; copia o restauración corrupta o interrumpida; escrituras
concurrentes y datos inválidos. Cada prueba debe fallar si se quita la regla que cubre. En `main` no hay tests
funcionales; `NO-SOURCE` significa que la tarea no ejecutó pruebas. El test de contraste de Tinta pertenece a la rama del shell.

## CI/CD

Los workflows están en `.github/workflows/`:

| Workflow | Disparo | Jobs | Permisos | Artefactos |
|---|---|---|---|---|
| `ci.yml` | PR a `main`, push a `main`, manual | `verify` | `contents: read` | `verification-reports`, `debug-apk` |
| `release.yml` | Manual desde `main` | `verify` → `release` (entorno protegido) | `contents: read` | reportes y artefactos firmados de ejecución |

- CI verifica el entorno antes de compilar y usa resolución estricta de dependencias, análisis, tests y APK debug.
  Conserva reportes aunque falle, lee la caché Gradle en PR y cancela las ejecuciones obsoletas.
- Los [controles locales](../README.md#desarrollo) verifican permisos, restricciones de secretos, toolchain y wrapper.
- Antes de firmar, verificar en GitHub que el entorno `release` exija revisores y se limite a `main`. Las credenciales
  e identidad esperada se configuran solo como secretos de ese entorno, nunca como secretos de repositorio. Consultar
  las entradas del [workflow de release](../.github/workflows/release.yml); el YAML no configura esas protecciones.
- El workflow genera APK y AAB sin claves en Gradle; firma con `apksigner`/`jarsigner`, valida un único firmante contra
  la huella esperada y rechaza firmas de depuración. Solo genera artefactos de ejecución con notas, checksums y
  procedencia: no crea GitHub Releases ni sube a Play. La publicación automatizada está en desarrollo, fuera de `main`.

## Firma, versionado y actualizaciones

- El [build de `:app`](../app/build.gradle.kts) define `applicationId` y el sufijo de debug, que separa datos e
  identidad. Nunca distribuir un build debug como actualización productiva.
- Mantener `applicationId` y la identidad de firma para actualizar sin desinstalar. Un APK manual y Play deben compartir la clave de firma; si se migra a Play, inscribir la clave existente antes de cambiar a firma por Play. Claves de upload, cuenta Play y backups de clave se custodian fuera del repo; una pérdida o compromiso requiere el procedimiento de recuperación/revocación documentado.
- Incrementar `versionCode` sin reutilizarlo; usar SemVer para `versionName`. Ambos se configuran en
  [Gradle](../gradle.properties); la versión del esquema Room es independiente.
- Antes de publicar: probar actualizaciones desde las versiones soportadas, preservando datos y migraciones. Rechazar
  otra firma, builds debug, un `versionCode` no superior o un retroceso de esquema. Interrumpir instalación o migración
  y comprobar recuperación y rollback; no asumir rollback automático. Generar notas y SHA-256.
- No hay actualizador integrado. La instalación futura debe conservar datos, verificar la identidad del APK y pedir
  confirmación al usuario. No incorporar credenciales de GitHub al APK para acceder a artefactos privados.

## Seguridad y privacidad

- Mínimo privilegio: sin permisos hasta que una función los necesite; sin `INTERNET` salvo integración explícita; sin almacenamiento compartido amplio; componentes no exportados. El manifiesto actual no declara permisos y excluye backup/transferencia automática de nube y dispositivo (`allowBackup=false`, `dataExtractionRules`).
- Datos y adjuntos solo en almacenamiento privado de la app; captura de cámara iniciada por el usuario, archivos tratados como entrada no confiable, sin permisos de galería amplios ni temporales sin limpiar. Copias manuales cifradas y autenticadas por [persistencia](persistence.md#backups-y-recuperación).
- No registrar importes, stock, nombres, textos de agenda, rutas, contraseñas, claves ni tokens. No incluir datos reales en tests. Keystore gestiona claves locales; no es la única copia de recuperación.
- Amenazas consideradas: pérdida/robo del dispositivo, app maliciosa en sandbox, archivo o dependencia comprometida, error del usuario, filtración de logs/backups y clave de firma. Un sistema operativo rooteado/comprometido queda fuera de una garantía fuerte; la app debe reducir exposición y documentar esa limitación.

El CI no valida rendimiento, hardware ni restauración. Para uso productivo, verificar la
[compuerta de recuperación](persistence.md#backups-y-recuperación) con datos sintéticos.
