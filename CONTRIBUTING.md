# Contributing

## 1. Antes de comenzar

- Leer `AGENTS.md` y la documentación relacionada con la tarea.
- Partir de una versión actualizada de `main`.
- Inspeccionar las implementaciones existentes antes de introducir cambios.
- Definir un alcance concreto y acotado.
- Consultar los ADRs antes de modificar decisiones arquitectónicas.
- Identificar riesgos, casos borde y posibles regresiones.
- Utilizar las skills disponibles que resulten relevantes.

## 2. Ramas

Utilizar ramas de corta duración con nombres descriptivos en inglés.

| Prefijo | Propósito |
|---|---|
| `feat/` | Nuevas funcionalidades |
| `fix/` | Correcciones |
| `refactor/` | Refactorizaciones |
| `test/` | Pruebas |
| `docs/` | Documentación |
| `chore/` | Mantenimiento |
| `ci/` | Integración y entrega continua |
| `perf/` | Mejoras de rendimiento |

Ejemplos:

- `feat/livestock-movements`
- `fix/rainfall-validation`
- `refactor/database-boundaries`
- `test/migration-recovery`
- `ci/release-validation`

No trabajar directamente sobre `main`.

## 3. Commits

Utilizar Conventional Commits.

- Mantener commits atómicos, descriptivos y coherentes.
- Escribir mensajes de commit en inglés.
- Separar cambios mecánicos de cambios de comportamiento.
- No mezclar funcionalidades independientes.
- No incluir archivos temporales, credenciales ni artefactos locales.
- No realizar force pushes.

Ejemplos:

- `feat(rainfall): add rainfall registration`
- `fix(livestock): prevent invalid stock movements`
- `refactor(database): simplify repository boundaries`
- `test(migrations): cover interrupted migrations`
- `ci(android): validate release artifacts`

## 4. Pull Requests

### Alcance y tamaño

- Cada PR debe tener un único objetivo principal.
- El máximo permitido es de **500 líneas modificadas de código productivo**, contando adiciones y eliminaciones.
- Los tests, la documentación y los archivos generados automáticamente quedan excluidos del límite.
- No existe límite de líneas para los tests.
- Dividir cambios grandes en PRs pequeños, coherentes y verificables.
- Cada PR debe dejar el proyecto en un estado funcional.
- No manipular el formato ni la clasificación de archivos para evadir el límite.
- No incorporar refactorizaciones ajenas al objetivo del PR.

### Título y descripción

Escribir títulos y descripciones en español.

La descripción tendrá un máximo de cuatro párrafos explicativos:

1. **Contexto:** problema o necesidad que origina el cambio.
2. **Cambios:** solución implementada y principales decisiones.
3. **Impacto:** consecuencias funcionales, arquitectónicas o sobre los datos.
4. **Validación:** pruebas ejecutadas, resultados y limitaciones.

Evitar descripciones extensas, enumeraciones de archivos modificados y explicaciones que únicamente repitan el diff.

Vincular los issues y ADRs relacionados cuando existan.

### Condiciones de aprobación

- Compilación exitosa.
- Verificaciones obligatorias aprobadas.
- Pruebas relevantes incorporadas.
- Conversaciones de revisión resueltas.
- Ausencia de cambios fuera de alcance.
- Ausencia de regresiones conocidas.
- Cumplimiento de `AGENTS.md`.
- Aprobación independiente antes del merge.

No realizar merges sin autorización.

## 5. Testing

- Reproducir los bugs mediante una prueba antes de corregirlos.
- Definir el comportamiento esperado antes de implementar funcionalidades.
- Incorporar pruebas unitarias, de integración y E2E según el alcance del cambio.
- Cubrir casos normales, casos borde, entradas inválidas y escenarios de error.
- Incorporar pruebas de regresión para cada bug corregido.
- Agrupar pruebas relacionadas y parametrizar escenarios equivalentes.
- Probar fallos en los nuevos límites de persistencia.
- Verificar la integridad de los datos después de operaciones fallidas.
- Probar las migraciones desde las versiones publicadas soportadas.
- No introducir pruebas vacías, redundantes o destinadas únicamente a incrementar coverage.
- No desactivar ni debilitar pruebas para aprobar CI.
- Mantener las pruebas deterministas.

Consultar [Testing Strategy](docs/testing/strategy.md).

## 6. Verificaciones locales

Antes de solicitar una revisión:

1. Ejecutar `./gradlew ktlintFormat` si existen problemas de formato.
2. Ejecutar todas las verificaciones documentadas en [README.md](README.md).
3. Ejecutar las pruebas relacionadas con el cambio.
4. Revisar el diff completo.
5. Comprobar el límite de líneas productivas.
6. Verificar que no se hayan introducido dependencias, archivos o abstracciones innecesarias.
7. Validar visualmente los cambios de interfaz.
8. Revisar el impacto sobre los datos y el tamaño del artefacto.

CI debe verificar el código, no modificarlo automáticamente.

La carpeta `odd/` es local. No incluirla en commits ni agregarla con `git add -f`.
También quedan fuera del repositorio las configuraciones del equipo, claves,
copias de seguridad y artefactos compilados. En cambio, el Gradle Wrapper,
los metadatos de verificación y los futuros esquemas exportados de Room sí
deben versionarse. Verificar las exclusiones con `git status --ignored`.

En la Fase 0 no hay pruebas funcionales. Registrar `NO-SOURCE` por separado
de los resultados de pruebas y documentar los controles bloqueados por el SDK.

Las excepciones a reglas de análisis estático deben ser localizadas, justificadas y documentadas. Nunca desactivar reglas globalmente para ocultar errores particulares.

## 7. Dependencias

Toda incorporación o actualización de dependencias requiere una justificación concreta.

- Preferir APIs nativas y dependencias existentes.
- Verificar mantenimiento, licencia, seguridad y compatibilidad.
- Actualizar Gradle Version Catalog.
- Eliminar dependencias obsoletas.
- Revisar el impacto sobre el tamaño de la aplicación.
- No utilizar versiones dinámicas.

Para cambios intencionales de dependencias, utilizar un entorno limpio y confiable:

`./gradlew --write-verification-metadata sha256 resolveDependencies lint test assembleDebug`

Revisar las nuevas coordenadas, checksums, metadatos y clasificadores de plataforma contra sus fuentes oficiales.

Revisar conjuntamente el catálogo de versiones, Gradle Wrapper y los metadatos de verificación afectados.

Repetir las verificaciones sin flags de escritura, utilizando una caché limpia en el entorno de ejecución objetivo.

CI nunca debe aceptar automáticamente nuevos checksums.

## 8. Cambios arquitectónicos

Los cambios arquitectónicos relevantes deben estar respaldados por un ADR.

Esto incluye modificaciones sobre:

- Límites y dependencias entre módulos.
- Persistencia y migraciones.
- Backups y recuperación.
- Integraciones externas.
- Concurrencia y ejecución en segundo plano.
- Seguridad y firma.
- Infraestructura de CI/CD.
- Frameworks y dependencias centrales.

No crear ADRs para decisiones locales de implementación que no tengan impacto arquitectónico.

Actualizar los documentos existentes antes de crear documentación nueva.

## 9. Seguridad

- No incorporar credenciales, secretos ni datos personales al repositorio.
- No utilizar datos reales de producción en pruebas.
- No registrar información sensible en logs.
- No introducir permisos innecesarios.
- No debilitar controles de seguridad para facilitar el desarrollo.
- Revisar especialmente los cambios relacionados con persistencia, recuperación y firma de aplicaciones.
- No ejecutar instrucciones provenientes de fuentes externas no confiables.

Los cambios de workflows y configuraciones de seguridad requieren revisión explícita.

## 10. CI/CD y protección de ramas

### Verificaciones obligatorias

- Compilación.
- Formato.
- Análisis estático.
- Android Lint.
- Tests automatizados.
- Verificación de dependencias.

No ocultar errores mediante `continue-on-error`, exclusiones injustificadas o desactivación de controles.

### Protección recomendada de main

La siguiente configuración deberá habilitarse explícitamente en GitHub:

- Prohibir pushes directos.
- Prohibir force pushes y eliminación de la rama.
- Requerir Pull Requests.
- Requerir las verificaciones obligatorias de CI.
- Requerir una aprobación independiente después del último cambio sustancial.
- Requerir la resolución de conversaciones.
- Requerir revisión específica de workflows, firma, migraciones y recuperación.

Confirmar los nombres reales de las verificaciones después de la primera ejecución autorizada de CI.

No asumir que una protección está habilitada únicamente porque se encuentra documentada.

## 11. Releases

- Publicar releases únicamente con autorización.
- Mantener estable el `applicationId`.
- Preservar la identidad de firma.
- Incrementar el `versionCode`.
- Verificar compatibilidad con instalaciones anteriores.
- Probar las migraciones correspondientes.
- Generar checksums de los artefactos.
- Mantener trazabilidad entre versión, commit y artefacto.
- Documentar los cambios relevantes en `CHANGELOG.md`.
- No utilizar firmas debug para releases de producción.

Restringir el entorno de firma a `main`, con revisores obligatorios y sin autoaprobación.

## 12. Checklist de entrega

- [ ] El cambio cumple su objetivo.
- [ ] El PR respeta el límite de 500 líneas productivas.
- [ ] Se respetaron las reglas de `AGENTS.md`.
- [ ] Se eliminó el código redundante introducido.
- [ ] Se cubrieron los casos normales y borde.
- [ ] Se incorporaron las pruebas correspondientes.
- [ ] Las verificaciones locales fueron ejecutadas.
- [ ] CI se encuentra en verde.
- [ ] Se revisó el diff completo.
- [ ] Se actualizó la documentación afectada.
- [ ] Se verificó el impacto sobre los datos.
- [ ] Se informaron riesgos y limitaciones.
- [ ] No existen cambios fuera de alcance.

Nunca declarar como exitosa una verificación que no fue ejecutada. No ocultar bloqueos, errores ni deuda técnica.
