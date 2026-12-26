# Agro Mobile

Aplicación Android nativa para la administración agropecuaria de uso individual. Debe funcionar sin conexión y conservar los datos del productor durante años.

**En `main`: Fase 0 — Fundaciones de ingeniería.** Hay build modular y controles de entrega, no pantallas ni
funciones de negocio. Ver [estado y alcance](AGENTS.md#estado-y-alcance) y la
[compuerta para datos reales](AGENTS.md#seguridad-y-persistencia).

## Desarrollo

Instalar [JDK y Android SDK según la configuración](AGENTS.md#concurrencia-y-dependencias) y aceptar las licencias.
Configurar `ANDROID_HOME` o `sdk.dir` en `local.properties` (no versionado).

Verificar la integridad del Gradle Wrapper contra los [checksums oficiales](https://gradle.org/release-checksums/) antes de la primera ejecución. Comandos esenciales:

```sh
shasum -a 256 gradle/wrapper/gradle-wrapper.jar
export ANDROID_HOME="$HOME/Library/Android/sdk" # ajustar a la instalación local
sh scripts/check-delivery.sh
bash scripts/check-toolchain.sh
bash scripts/test-delivery.sh
./gradlew --dependency-verification strict resolveDependencies ktlintCheck detekt lint test assembleDebug
./gradlew --dependency-verification strict :core:domain:build
```

## Documentación

- [Arquitectura](docs/architecture.md)
- [Diseño, accesibilidad y navegación](docs/design.md)
- [Decisiones arquitectónicas](docs/adr/)

## Contribución y seguridad

Leer [AGENTS.md](AGENTS.md) antes de cambiar el proyecto. Informar incidentes y vulnerabilidades según [SECURITY.md](SECURITY.md).
