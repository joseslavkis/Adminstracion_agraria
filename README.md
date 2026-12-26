# Agro Mobile

Aplicación Android nativa para la administración agropecuaria de uso individual. Debe funcionar sin conexión y conservar los datos del productor durante años.

**Estado: Fase 0 — Fundaciones de ingeniería.** El repositorio contiene la configuración de build, controles de calidad, documentación y estructura modular. Todavía no existen pantallas, actividad de inicio, base de datos ni funciones de negocio.

## Plataforma y stack

- SDK mínimo 34 (Android 14); compilación y objetivo 37 (Android 17). El rango debe validarse en dispositivos reales.
- Kotlin, Jetpack Compose, Material 3, SQLite con Room, Coroutines/Flow, WorkManager, Gradle Kotlin DSL y GitHub Actions.
- JDK 21, Gradle 9.9.4, AGP 9.2.1, Kotlin 2.4.20, Android SDK Platform 37 y Build Tools 36.0.0.
- La Fase 0 solo declara Kotlin stdlib como dependencia de ejecución. Las bibliotecas de UI, persistencia y testing se incorporan en fases posteriores.

## Módulos

```text
:app ──▶ :core:domain
  │ └──▶ :core:data ──▶ :core:domain
  └────▶ :core:designsystem
```

`:core:domain` es Kotlin puro; `:core:data` concentra persistencia e implementaciones; `:core:designsystem` es autónomo; `:app` es la composición de dependencias. Ver [arquitectura](docs/architecture.md).

## Desarrollo

Requisitos: JDK 21 y Android SDK con Platform 37, Build Tools 36.0.0 y licencias aceptadas. Configurar `ANDROID_HOME` o `sdk.dir` en `local.properties` (no versionado).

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

`NO-SOURCE` indica ausencia de fuentes para esa tarea; no demuestra pruebas ejecutadas. Un APK de depuración sin actividad de inicio no es una aplicación utilizable. Detalle de verificación, CI, firma y actualizaciones en [desarrollo](docs/development.md).

## Documentación

- [Arquitectura](docs/architecture.md)
- [Persistencia, migraciones y recuperación](docs/persistence.md)
- [Desarrollo, testing, CI/CD y firma](docs/development.md)
- [Diseño, accesibilidad y navegación](docs/design.md)
- [Roadmap y dominios previstos](docs/roadmap.md)
- [Decisiones arquitectónicas](docs/adr/)

## Contribución y seguridad

Leer [AGENTS.md](AGENTS.md) y [CONTRIBUTING.md](CONTRIBUTING.md) antes de cambiar el proyecto. Los incidentes y vulnerabilidades se informan según [SECURITY.md](SECURITY.md).

## Estado y alcance

No hay release productivo ni datos reales admitidos. Antes de habilitar datos del usuario debe demostrarse recuperación completa en otro dispositivo, incluyendo adjuntos. No avanzar a la Fase 1 sin autorización explícita.
