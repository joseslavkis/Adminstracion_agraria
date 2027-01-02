# Agro Mobile

Aplicación Android nativa para la administración agropecuaria de uso individual. Debe funcionar sin conexión y conservar los datos del productor durante años.

La aplicación abre `Inicio` sin autenticación con el tema Tinta y un menú lateral de navegación. `Inicio` y `Mis
campos` consultan los campos guardados localmente y permiten crear campos agrícolas, ganaderos o mixtos, ver su detalle
y editarlos conservando identidad y fecha de creación. Cada campo admite un perímetro opcional dibujado o ajustado
sobre un mapa de referencia, o importado desde KML/GeoJSON mediante el selector de archivos de Android, con medición
geodésica orientativa y sin sobrescribir la superficie declarada salvo elección explícita. `Registro de lluvias`, desde
el menú o desde el detalle de un campo, registra una lectura o la misma lluvia en varios establecimientos en un lote
atómico, permite corregir y eliminar lecturas individuales y ofrece resumen, historial, filtros y gráficos de
precipitaciones por período o acumuladas con comparación entre campos. Ganadería bovina registra existencias y
movimientos por sector o para todo el campo cuando es exclusivamente ganadero, sin exigir delimitar un sector previo.
Ver [arquitectura](docs/architecture.md) y la [compuerta para datos reales](AGENTS.md#persistencia-y-seguridad).

Desde `Configuración` → `Actualizaciones` se consulta la versión instalada y se buscan releases públicas de
`joseslavkis/Adminstracion_agraria` sin tokens. WorkManager programa una comprobación automática persistente única cada
dos horas entre comprobaciones exitosas, además de evaluar aperturas y reintentos acotados para fallos transitorios;
solo solicita datos con Internet validado, respeta los rate limits y no bloquea el inicio ni el uso offline. La
comprobación manual sigue disponible. Android puede diferir la ejecución y no se usan servicios permanentes, alarmas
exactas ni polling. Si hay una actualización, un aviso prioritario no intrusivo aparece debajo del encabezado (con
preferencia sobre el descubrimiento de delimitación) y puede abrir `Actualizaciones` directamente. Al
quedar en segundo plano, una oferta nueva o pendiente puede mostrarse como notificación nativa Android (canal propio,
deduplicada por `versionCode`, permiso `POST_NOTIFICATIONS` contextual) que abre `Actualizaciones`. `Actualizaciones`
también permite activar notificaciones voluntariamente sin esperar una oferta pendiente y abre los ajustes del sistema
si el permiso o el canal fueron desactivados. La descarga y la instalación siempre las confirma el usuario, conservan
SQLite y el resto de los datos privados, y usan HTTPS con verificación de tamaño, SHA-256, `applicationId`, versión,
compatibilidad, firma y un único certificado coincidente con el instalado. Las compilaciones de depuración no consultan
el canal oficial.

## Desarrollo

Instalar [JDK y Android SDK según la configuración](AGENTS.md#concurrencia-y-dependencias) y aceptar las licencias.
Configurar `ANDROID_HOME` o `sdk.dir` en `local.properties` (no versionado). Los controles de entrega locales requieren Ruby con Psych.

Verificar la integridad del Gradle Wrapper contra los [checksums oficiales](https://gradle.org/release-checksums/) antes de la primera ejecución. Comandos esenciales:

```sh
shasum -a 256 gradle/wrapper/gradle-wrapper.jar
export ANDROID_HOME="$HOME/Library/Android/sdk" # ajustar a la instalación local
sh scripts/check-delivery.sh
bash scripts/check-toolchain.sh
bash scripts/test-delivery.sh
bash scripts/test-release-management.sh
python3 scripts/test-release-publication.py
./gradlew --dependency-verification strict resolveDependencies ktlintCheck detekt lint test assembleDebug
./gradlew --dependency-verification strict :core:domain:build
```

## Documentación

- [Arquitectura](docs/architecture.md)
- [Diseño, accesibilidad y navegación](docs/design.md)
- [Decisiones arquitectónicas](docs/adr/)

## Contribución y seguridad

Leer [AGENTS.md](AGENTS.md) antes de cambiar el proyecto. Informar incidentes y vulnerabilidades según [SECURITY.md](SECURITY.md).

## Releases y entrega continua

Para una release MAJOR excepcional puede usarse temporalmente una rama `dev` de integración (reglas completas en
[Git y stacked PRs](AGENTS.md#git-y-stacked-prs)): el CI corre en PRs y pushes hacia `main` y `dev`, mientras que
firma, tags, GitHub Releases y publicación oficial quedan reservados a `main`. Al terminar y verificar la release se
elimina `dev` y se vuelve al flujo habitual sobre `main`.

Cada push a `main` ejecuta el [workflow de release](.github/workflows/release.yml) sobre ese mismo SHA: controles de
entrega, toolchain estricto, calidad, pruebas y build debug; luego compila release sin claves y solo firma fuera de
Gradle en el entorno `release` cuando un preflight previo lo habilita. No reutiliza el resultado de CI de otro commit.
La publicación automática en GitHub Releases solo ocurre cuando `gradle.properties` tiene una versión nueva, la
publicación está habilitada con `ANDROID_RELEASE_PUBLICATION_ENABLED=true` en `release` y `main` sigue apuntando a ese
commit. Las releases inmutables nativas deben estar activas antes de habilitar la publicación; cada release publicada se
verifica como inmutable (`immutable=true`) y un resultado contrario falla. Sin habilitación o con un `main` obsoleto, el
push compila la variante release sin firmar y omite firma y publicación; una recuperación manual con `publish=true` sin
habilitación falla. Si la versión ya existe como release pública inmutable, el preflight verifica inventario, tamaños,
SHA-256, inmutabilidad y `latest`, y no vuelve a firmar ni subir; los conflictos fallan de forma cerrada. `release` está
restringido a `main` y no exige revisores adicionales: el merge aprobado a `main` autoriza la publicación. `main` exige
PR y conversaciones resueltas. El CI ejecuta `verify`, pero GitHub no lo exige para integrar. Verificar las protecciones,
las releases inmutables nativas y el alcance de los secretos en GitHub, no solo en los archivos locales.

Habilitar la publicación requiere que el propietario haya verificado la custodia y recuperación de la clave de firma y
las protecciones anteriores; la [compuerta de recuperación de datos](AGENTS.md#persistencia-y-seguridad) solo limita el
uso con datos productivos y no impide publicar releases para pruebas e instalación real. Los cambios Android de
actualizaciones deben integrarse en `main` antes de publicar desde el pipeline.

`gradle.properties` es la única fuente de versión: `appVersionName` SemVer estable y `appVersionCode` entero positivo
estrictamente creciente entre releases; nunca se generan commits automáticos ni contadores ocultos. Solo se publican
versiones estables: las prerelease se rechazan. Los cambios sin incremento de versión compilan pero no crean una release
duplicada; una versión ya publicada no se reemplaza ni se vuelve a subir, y un `main` avanzado rechaza ejecuciones
obsoletas incluso en recuperación manual. Las publicaciones se serializan en el job `publish`, se revalida el estado
remoto inmediatamente antes de publicar y una publicación interrumpida solo recupera por id un borrador incompleto
propio tras verificar su estado; nunca elimina ni modifica una release pública ni un tag existente, y rechaza tags
preexistentes. El borrador se crea con `--target` apuntando al SHA exacto y GitHub crea el tag atómicamente al
publicar. La recuperación manual es `workflow_dispatch` desde `main` con `publish=true`, `authorized_commit` igual al
SHA exacto, `release_notes` en español y la publicación habilitada.

Cada release publica el tag `vX.Y.Z` con `agro-vX.Y.Z.apk`, su `.sha256`, `update.json` (`schemaVersion: 1`, generado
desde el APK firmado) y notas breves en español con enlace al commit exacto. Las notas automáticas usan un mapeo curado
de áreas modificadas en español desde la última release estable realmente publicada, ignoran tags locales no publicados
y títulos internos o en inglés; la recuperación manual puede indicar notas. La última release estable queda como
`latest`. La primera versión oficial prevista es `0.1.0` (`versionCode 1`, tag `v0.1.0`) e incluye la corrección de
navegación del PR #22. Conservar el `applicationId` `com.joseslavkis.agro.mobile` y la identidad de firma: nunca usar
firma debug en producción; el keystore y su copia cifrada viven fuera del repositorio y las credenciales solo se guardan
como secretos del entorno `release`.

Para la primera instalación, abrir la [última versión estable](https://github.com/joseslavkis/Adminstracion_agraria/releases/latest)
y descargar `agro-vX.Y.Z.apk` cuando esté disponible. Tanto el APK como las actualizaciones se distribuyen desde
este repositorio público sin incluir tokens en la aplicación.
