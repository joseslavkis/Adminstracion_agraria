# Agro Mobile

Aplicación Android nativa para la administración agropecuaria de uso individual. Debe funcionar sin conexión y conservar los datos del productor durante años.

La aplicación abre `Inicio` sin autenticación con el tema Tinta. `Inicio` y `Mis campos` consultan los campos guardados
localmente y permiten crear campos agrícolas, ganaderos o mixtos, ver su detalle y editarlos conservando identidad y
fecha de creación. Ver [estado y alcance](AGENTS.md#estado-y-alcance) y la
[compuerta para datos reales](AGENTS.md#seguridad-y-persistencia).

Desde `Inicio` → `Actualizaciones` se puede consultar la versión instalada. La app oficial busca novedades al abrirse
como máximo una vez cada 24 horas. También permite buscarlas manualmente. La descarga y la instalación requieren
confirmación. Las compilaciones de depuración no consultan el canal oficial.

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
./gradlew --dependency-verification strict resolveDependencies ktlintCheck detekt lint test assembleDebug
./gradlew --dependency-verification strict :core:domain:build
```

## Documentación

- [Arquitectura](docs/architecture.md)
- [Diseño, accesibilidad y navegación](docs/design.md)
- [Decisiones arquitectónicas](docs/adr/)

## Contribución y seguridad

Leer [AGENTS.md](AGENTS.md) antes de cambiar el proyecto. Informar incidentes y vulnerabilidades según [SECURITY.md](SECURITY.md).

## Publicación manual

El [workflow de release](.github/workflows/release.yml) se ejecuta con `workflow_dispatch` desde `main` para firmar y
guardar los artefactos de ejecución. La publicación requiere `publish=true`, el SHA completo autorizado en
`authorized_commit`, notas breves en español en `release_notes` y `ANDROID_RELEASE_PUBLICATION_ENABLED=true` en el
entorno `release`. Sin habilitación, no se publica. Antes de habilitarla, el propietario debe verificar las
[protecciones en GitHub](AGENTS.md#git-pull-requests-y-ci) y habilitar releases inmutables si el plan lo permite.

La release incluye `agro-vX.Y.Z.apk`, su `.sha256`, `update.json` (`schemaVersion: 1`, generado desde el APK firmado) y
las notas con enlace al commit. No se reemplazan tags ni releases existentes ni se publican versiones prerelease. La
publicación crea un borrador con `--target` al SHA exacto, GitHub crea el tag al publicar, verifica el inventario,
tamaño y SHA-256 de los assets y solo recupera borradores incompletos propios por id sin modificar releases ni tags
públicos.

Para la primera instalación, abrir la [última versión estable](https://github.com/joseslavkis/Adminstracion_agraria/releases/latest)
y descargar `agro-vX.Y.Z.apk` cuando esté disponible. Tanto el APK como las actualizaciones se distribuyen desde
este repositorio público sin incluir tokens en la aplicación.
