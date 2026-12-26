# Agro Mobile

Aplicación Android nativa para la administración agropecuaria de uso individual. Debe funcionar sin conexión y conservar los datos del productor durante años.

**En `main`: Fase 0 — Fundaciones de ingeniería.** Hay build modular y controles de entrega, no pantallas ni
funciones de negocio. Ver [roadmap](docs/roadmap.md) para el avance de Tinta y releases. No usar datos reales
hasta validar la [recuperación](docs/persistence.md#backups-y-recuperación).

## Desarrollo

Preparar el [entorno](docs/development.md#entorno-y-compatibilidad), con JDK, Android SDK y licencias aceptadas.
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
- [Persistencia, migraciones y recuperación](docs/persistence.md)
- [Desarrollo, testing, CI/CD y firma](docs/development.md)
- [Diseño, accesibilidad y navegación](docs/design.md)
- [Roadmap y dominios previstos](docs/roadmap.md)
- [Decisiones arquitectónicas](docs/adr/)

## Contribución y seguridad

Leer [AGENTS.md](AGENTS.md) y [CONTRIBUTING.md](CONTRIBUTING.md) antes de cambiar el proyecto. Los incidentes y
vulnerabilidades se informan según [SECURITY.md](SECURITY.md); los cambios de versión se registran en [CHANGELOG.md](CHANGELOG.md).
