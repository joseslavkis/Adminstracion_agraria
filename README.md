# Agro Mobile

Aplicación Android nativa para la gestión agropecuaria, diseñada para simplificar la administración diaria de establecimientos rurales.

Agro busca centralizar la información productiva, económica y operativa en una aplicación liviana, intuitiva y capaz de funcionar sin conexión a Internet.

**Fase 0:** el proyecto contiene la configuración y la documentación de ingeniería.
Todavía no hay pantallas, actividad de inicio, base de datos ni funciones de negocio.
El mínimo es Android 14 (API 34) y el objetivo es Android 17 (API 37).
La compatibilidad en dispositivos está pendiente de validación.

## Características previstas

- Administración de campos y lotes.
- Gestión de ganadería y agricultura.
- Registro de precipitaciones e información meteorológica.
- Control de ingresos, gastos y movimientos financieros.
- Agenda, recordatorios y notificaciones locales.
- Gestión de maquinaria y mantenimiento.
- Documentación, estadísticas y reportes.
- Backups y recuperación de información.

## Stack tecnológico

La configuración actual incluye Gradle, Kotlin y controles de calidad. Las bibliotecas
de interfaz, persistencia y tareas se incorporarán cuando exista un caso de uso.
Consultar las [versiones y decisiones](docs/research/technology-selection.md).

| Tecnología | Propósito |
|---|---|
| Kotlin | Lenguaje principal |
| Jetpack Compose | Interfaz gráfica nativa |
| Material 3 | Sistema de diseño |
| SQLite + Room | Persistencia local |
| Coroutines + Flow | Concurrencia y reactividad |
| WorkManager | Trabajo diferido; evaluar AlarmManager solo si se requiere una alarma precisa |
| Gradle Kotlin DSL | Build y gestión de dependencias |
| GitHub Actions | CI/CD |
| Detekt + ktlint | Calidad de código |

## Arquitectura

Agro adopta una arquitectura de monolito modular con enfoque offline-first, separación de responsabilidades e inversión de dependencias.

El sistema funciona dentro de una única aplicación Android, sin servidores obligatorios ni infraestructura distribuida.

La arquitectura prioriza simplicidad, extensibilidad, integridad de datos y bajo consumo de recursos.

## Estructura

- `app/` — Aplicación y composición de dependencias.
- `core/domain/` — Dominio y contratos.
- `core/data/` — Persistencia e infraestructura.
- `core/designsystem/` — Sistema de diseño.
- `docs/` — Documentación técnica y decisiones arquitectónicas.
- `.github/` — Workflows y automatización.

## Desarrollo

### Requisitos

- JDK 21.
- Android SDK Platform 37.
- Android Build Tools 36.0.0.
- Android Studio (recomendado).

Configurar `ANDROID_HOME` o `sdk.dir` en `local.properties` con la ubicación
del SDK y las licencias correspondientes. La primera resolución de dependencias
requiere conexión; esto no implica que la aplicación deba depender de Internet.

### Verificaciones

Verificar la integridad del Gradle Wrapper contra los [checksums oficiales](https://gradle.org/release-checksums/) antes de ejecutarlo por primera vez.

```sh
shasum -a 256 gradle/wrapper/gradle-wrapper.jar
export ANDROID_HOME="$HOME/Library/Android/sdk" # Ajustar según la instalación local.
sh scripts/check-delivery.sh
bash scripts/check-toolchain.sh
bash scripts/test-delivery.sh
./gradlew projects resolveDependencies
./gradlew ktlintCheck detekt :core:domain:build
./gradlew --dependency-verification strict lint test assembleDebug
```

Los scripts comprueban `ANDROID_HOME`; Gradle también admite `local.properties`.
`NO-SOURCE` indica que no hay fuentes para esa tarea; no demuestra que se
hayan ejecutado pruebas. Un APK sin actividad de inicio no ofrece una interfaz.

## Documentación

- [Informe de Fase 0 y verificaciones pendientes](docs/phase-0-report.md)
- [Análisis del sistema anterior](docs/research/legacy-system-analysis.md)
- [Migraciones](docs/database/migration-strategy.md) y [recuperación](docs/operations/backup-and-recovery.md)
- [CI/CD](docs/operations/ci-cd.md) y [actualizaciones](docs/operations/release-and-updates.md)

- [Arquitectura](docs/architecture/overview.md)
- [Decisiones arquitectónicas — ADRs](docs/adr/)
- [Dominios funcionales](docs/domains/contexts.md)
- [Estrategia de testing](docs/testing/strategy.md)
- [Roadmap](docs/roadmap/implementation-plan.md)
- [Documentación técnica](docs/)

## Contribuciones

Consultar [CONTRIBUTING.md](CONTRIBUTING.md) y [AGENTS.md](AGENTS.md) antes de introducir cambios.

## Estado del proyecto

**En desarrollo — Engineering Foundation.**

Actualmente se están estableciendo los fundamentos arquitectónicos y técnicos. Las funcionalidades descritas forman parte del alcance previsto y todavía no están disponibles para uso productivo.
