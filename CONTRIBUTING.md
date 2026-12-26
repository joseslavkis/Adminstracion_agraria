# Contributing

## Antes de comenzar

Leer `AGENTS.md`, la documentación afectada y los ADRs. Partir de `main` actualizado, definir un alcance acotado y consultar una rama de corta duración.

| Rama | Uso |
|---|---|
| `feat/`, `fix/`, `refactor/`, `test/` | Funcionalidad, corrección, refactorización o pruebas |
| `docs/`, `chore/`, `ci/`, `perf/` | Documentación, mantenimiento, CI o rendimiento |

Ejemplos: `feat/livestock-movements`, `fix/rainfall-validation`, `refactor/database-boundaries`, `ci/release-validation`. No trabajar directamente sobre `main` ni realizar force pushes.

## Commits y Pull Requests

- Usar Conventional Commits en inglés, atómicos y con un solo propósito: `fix(livestock): prevent invalid stock movements`.
- Cada PR tiene un objetivo principal y un máximo de **500 líneas productivas modificadas** (adiciones + eliminaciones); tests, documentación y generados quedan excluidos. Divide cambios mayores. No manipular formato o clasificación para evadir el límite.
- Título y descripción en español. La descripción tiene como máximo cuatro párrafos: contexto, cambios, impacto y validación. Vincular issues y ADRs cuando corresponda.
- Un PR no se mergea sin compilación, checks obligatorios, pruebas relevantes, conversaciones resueltas y aprobación independiente. No merger sin autorización.

## Flujo de trabajo

1. Actualizar `main` local y crear una rama descriptiva.
2. Inspeccionar implementaciones existentes; reutilizar antes de crear.
3. Implementar el alcance mínimo con pruebas de regresión, borde y error. Consultar [testing](docs/development.md#testing).
4. Si se corrige un bug, reproducirlo con una prueba antes de corregirlo; no debilitar ni eliminar pruebas.
5. Ejecutar las verificaciones de [README](README.md#desarrollo) y las específicas del cambio. Documentar las que no pudieron ejecutarse.
6. Revisar el diff completo, tamaño productivo, deuda técnica y ausencia de cambios ajenos.

## Dependencias y cambios arquitectónicos

- Toda dependencia nueva requiere justificación de mantenimiento, compatibilidad, seguridad, licencia y costo. Actualizar `gradle/libs.versions.toml` y eliminar las obsoletas; no usar versiones dinámicas.
- Para cambios intencionales de dependencias, resolver en caché limpia y revisar los hashes nuevos contra fuentes oficiales. Actualizar metadatos solo tras esa revisión, luego repetir la verificación en modo `--dependency-verification strict` sin flags de escritura. CI nunca genera ni acepta checksums automáticamente.
- Registrar decisiones arquitectónicas relevantes en `docs/adr/` (límites, persistencia, backup, integraciones, seguridad/firma, CI/CD o dependencias centrales). Actualizar primero los documentos existentes.
- La carpeta `odd/` y artefactos locales están ignorados: no versionar bitácoras, builds, SDK, claves, copias ni secretos. El Wrapper, los metadatos de verificación y los futuros esquemas Room sí se versionan.

## Seguridad y CI/CD

- No incluir credenciales, datos personales ni datos reales de producción en código, pruebas, logs o issues.
- Los cambios de workflows y seguridad requieren revisión explícita. No usar `continue-on-error`, `pull_request_target`, permisos de escritura innecesarios ni acciones sin SHA fijado.
- Antes de asumir protección de `main` en GitHub, verificarla: bloquear pushes directos, force pushes y borrado; exigir PR, checks de CI, aprobación independiente y conversaciones resueltas. Los nombres reales de checks se confirman después de la primera ejecución.
- Releases solo con autorización explícita. Mantener `applicationId` e identidad de firma, incrementar `versionCode`, probar compatibilidad de actualización y migraciones, generar checksums y documentar cambios en `CHANGELOG.md`. La firma productiva vive en el entorno protegido, nunca en el repositorio ni en un build debug.

## Antes de entregar

- [ ] Objetivo, alcance y límites arquitectónicos respetados.
- [ ] Pruebas relevantes agregadas y ejecutadas; resultados reportados con exactitud.
- [ ] Diff revisado, sin duplicación ni cambios fuera de alcance.
- [ ] Documentación y referencias actualizadas.
- [ ] Impacto en datos y seguridad evaluado; incertidumbres y bloqueos informados.
