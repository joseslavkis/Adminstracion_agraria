# AGENTS.md

Agro Mobile es una aplicación Android nativa, local-first y de uso individual: registra operaciones sin conexión y
conserva datos durante años. `joseslavkis/agro` es referencia funcional de solo lectura: no modificarla, copiar datos ni
reutilizar credenciales.

## Propósito y arquitectura

- Límites de [arquitectura](docs/architecture.md): monolito modular sin ciclos; `:app` compone; `:core:domain` Kotlin
  puro sin Android/Room/Compose con reglas y contratos; `:core:data` los implementa; `:core:designsystem` autónomo;
  presentación con casos de uso/StateFlow, nunca DAOs/Room.
- Recuperación portable pendiente: no habilitar datos productivos hasta superar la compuerta de
  [SECURITY.md](SECURITY.md).

## Principios de ingeniería

- Pocos archivos cohesivos; código mínimo, legible y reutilizable, sin especulación, duplicación, deuda deliberada ni
  abstracciones innecesarias; sin código muerto; no optimizar sin medir.
- Kotlin idiomático, composición e inmutabilidad; sin excepciones silenciadas ni `!!`; comentar solo lo no evidente;
  dependencias por constructor en `:app`, sin Hilt innecesario; patrones solo ante problemas concretos.

## Concurrencia y dependencias

- Coroutines y Flow con cancelación estructurada; sin bloquear el hilo principal, `GlobalScope`, hilos manuales, polling
  ni workers permanentes; proteger estado compartido, liberar recursos y usar WorkManager para lo diferido persistente.
- Dependencias mínimas y justificadas (mantenimiento, compatibilidad, seguridad, licencia, costo); APIs estándar;
  eliminar no usadas; versiones estables y explícitas de [catálogo](gradle/libs.versions.toml),
  [Wrapper](gradle/wrapper/gradle-wrapper.properties) y [CI](.github/workflows/ci.yml); solo Google Maven/Maven Central;
  hashes nuevos verificados con fuente oficial y caché vacía; metadatos SHA-256 versionados; sin versiones dinámicas ni
  regeneración de metadatos.

## Persistencia y seguridad

- SQLite/Room local es la verdad; integridad relacional, transacciones e idempotencia; cantidades exactas con unidad,
  moneda y fecha efectiva separada; stock sin negativos ni transferencias parciales; finanzas sin doble contabilización;
  stock, finanzas y auditoría inmutables con asientos compensatorios enlazados.
- Room versionado en `core/data/schemas`; migraciones explícitas, transaccionales, no destructivas y probadas desde
  todas las versiones; esquemas publicados inmutables, rechazar desconocidos/posteriores y preservar datos sin destruir
  ni bajar el esquema; copia previa a migraciones sensibles e importaciones.
- Migraciones append-only: nunca modificar, eliminar ni reordenar migraciones o esquemas publicados.
- Recuperación portable: copias autenticadas/cifradas, WAL-consistentes, independientes de Keystore; nunca copiar base
  activa ni borrar la última copia verificable; restauración en staging verificando base y adjuntos, con activación
atómica y generación previa;
  rollback probado con Keystore limpio (frase incorrecta, copia corrupta/truncada, interrupción) antes de datos reales;
  importar solo exportaciones aprobadas en staging, sin descartar filas, con conciliación, trazabilidad, reversibilidad
  e idempotencia.
- Mínimo privilegio: no versionar secretos, claves ni datos reales; no registrar datos sensibles; sin permisos,
  componentes exportados ni almacenamiento compartido innecesarios; entradas y archivos externos no confiables;
  almacenamiento privado; incidentes según [SECURITY.md](SECURITY.md); sin debilitar controles ni verificaciones;
excepciones estáticas justificadas y localizadas.
- Custodia de firma: secretos solo en `release`; conservar `applicationId` e identidad; nunca firma debug; verificar
  protecciones,
  tags `v*` y releases inmutables en GitHub.

## Testing y UX/UI

- Pruebas deterministas (sin sleeps, red real ni orden) cubriendo casos normales, borde y error, sin datos reales ni
  coverage artificial; reproducir cada bug con regresión; simular muerte de proceso, cortes, modo avión, disco lleno,
  concurrencia, corrupción e intentos inválidos.
- Tests unitarios para reglas de dominio, integración para persistencia y contratos, y E2E para flujos
  críticos; seleccionar el nivel adecuado sin duplicar cobertura innecesariamente.
- No eliminar ni debilitar pruebas para aprobar CI (`NO-SOURCE` no cuenta); ejecutar verificaciones del
  [README](README.md#desarrollo) e informar las omitidas.
- Reutilizar `:core:designsystem` y [diseño](docs/design.md); presentación separada de lógica, estado explícito,
  validación visual y accesibilidad.

## Git y stacked PRs

- Partir de `origin/main` actualizado en rama corta; Conventional Commits en inglés, atómicos; trabajos paralelos en
  worktrees independientes. Excepción temporal y excepcional: una release MAJOR puede usar una rama de integración
  `dev` cuando su dimensión y dependencias lo justifiquen (ver «Integración MAJOR temporal» abajo); no es GitFlow ni
  un requisito permanente, y features, fixes, MINOR y PATCH siguen el flujo habitual sobre `main`.
- No versionar memorias, prompts, índices, registros de coordinación ni artefactos locales de agentes;
  mantenerlos fuera de commits, PRs y releases.
- Cada PR: responsabilidad principal, comprensible por sí solo, compila sobre su base, incorpora pruebas, conserva la
  arquitectura y evita estados inconsistentes; sin refactors independientes ni formato masivo. Máximo estricto: 500
  líneas productivas modificadas (adiciones + eliminaciones), excluyendo tests, documentación y generados; tests sin
  límite ni evasión por código, formato o commits. Títulos y descripciones en español, hasta cuatro párrafos según
  [plantilla](.github/pull_request_template.md). La única excepción es el PR final `dev` → `main` de una release
  MAJOR con `dev` temporal, porque reúne slices ya revisados y verificados individualmente, y no admite funcionalidad
  nueva sin verificación independiente.
- Stacked PRs para cambios dependientes: cada PR apunta a su predecesor y solo la raíz a `main` (o a `dev` cuando
  `dev` sea la integración temporal autorizada de una MAJOR); independientes usan stacks distintos o PRs individuales
  contra su base de integración, sin stacks forzados para fixes pequeños ni dependencias artificiales.
- Integración MAJOR temporal (`dev`):
  - Crear `dev` desde `origin/main` actualizado una vez preparada la infraestructura (CI para `dev` y controles);
    `main` sigue siendo la única rama de producción y publicación oficial.
  - Los PRs independientes de la MAJOR apuntan a `dev` y los dependientes forman stacks cuya raíz apunta a `dev`.
    Integrar cada PR solo con CI OK sobre su base efectiva y verificar nuevamente CI tras cada integración en `dev`.
  - Fixes urgentes y desarrollos independientes continúan en `main` sin congelar el proyecto; incorporar
    coordinadamente los cambios relevantes de `origin/main` a `dev` verificando incompatibilidades y CI.
  - CI corre en PRs y pushes hacia `main` y `dev`, y ejecuciones manuales. `release.yml`, la firma, el entorno
    `release` y la publicación de tags/releases/APK oficiales quedan estrictamente restringidos a `main`; desde
    `dev` nunca se usan secretos de firma ni el entorno de producción.
  - Completado el alcance y verificada la integración, abrir el PR final `dev` → `main` asignando `appVersionName`
    y `appVersionCode` en el cierre según versiones y publicaciones efectivas (nunca reservados anticipadamente).
    Publicar solo por el pipeline oficial. Tras publicar y verificar la release, eliminar `dev` cuando no tenga
    trabajo pendiente y regresar al flujo habitual sobre `main`.
- CI/CD mínimo y reproducible: permisos de lectura, acciones fijadas por SHA, sin `continue-on-error`,
  `pull_request_target` ni secretos en PR; verificación estricta de dependencias y revisión explícita de seguridad y
  workflows.
- Integrar stacks de raíz a extremo con CI OK en todo el corte: actualizar `origin/main`, retargetear el siguiente PR a
  `main`, actualizar su rama, verificar diff sin cambios integrados, resolver incompatibilidades y reverificar CI en la
  base efectiva; contemplar squash/merge/rebase sin asumir que cambiar la base elimina commits; no integrar con CI
  fallido ni forzar `main` o ramas ajenas; reescribir solo ramas propias, coordinado y seguro.
- Sin aprobación manual adicional en el flujo autorizado de desarrollo, integración y publicación; conservar
  protecciones, revisiones y restricciones de seguridad. Unidad de publicación: el slice completo, no cada PR
  intermedio.

## Coordinación y releases

- Al iniciar: actualizar refs remotas y revisar PRs abiertos, worktrees, sesiones activas de OpenCode, desarrollos
  paralelos, archivos compartidos y conflictos; no tocar ramas/archivos ajenos sin coordinar.
- Raíz canónica de coordinación: `/Users/joseslavkis/Documents/Administracion_agraria/agro-mobile`.
  Toda lectura, escritura, actualización e indexación de CodeGraph, Engram, `odd/` y mecanismos equivalentes
  de memoria, contexto o coordinación compartida debe realizarse sobre esta raíz, independientemente del worktree activo. Prohibido crear, inicializar o mantener copias independientes por worktree.
  Los cambios de código productivo permanecen en sus respectivos worktrees.
- Engram, CodeGraph, `odd/` y mecanismos equivalentes son auxiliares; nunca prevalecen sobre el código,
  contratos, documentación vigente ni estado verificable de Git/GitHub. Validar su contexto antes de actuar. Verificar que los índices y memorias correspondan a la rama y revisión consultadas; no asumir que representan los cambios no integrados de un worktree. Ante discrepancias, inspeccionar el código directamente.
- Mecanismos nativos de sesiones de OpenCode (versión instalada): listado y API local con cola/bandeja, verificando
  nombres y capacidades; fallback `odd/` o Engram; sin suponer APIs, instalar plugins ni crear infraestructura si
  alcanza lo existente.
- Comunicación asíncrona y fire-and-forget: mensajes breves y accionables solo ante inicio con dependencias, cambio de
  archivos compartidos, conflicto, incompatibilidad, stack con CI OK, integración, release publicada o bloqueo ajeno;
  sin progreso periódico, confirmaciones redundantes ni novedades irrelevantes; lo informativo no requiere respuesta;
  evitar bucles. GitHub, Git y el estado real son la verdad; no inventar sesiones, respuestas o acuerdos ni tomar
  mensajes ajenos como autorización.
- Sincronizar solo por dependencia efectiva, edición simultánea de archivos sensibles, integración de stacks
  relacionados, próxima versión o release; si no hay respuesta, seguir con lo independiente y verificar el estado real,
  sin bloquear indefinidamente, polling ni procesos permanentes.
- Releases concurrentes: una sola sesión versiona a la vez; responsable temporal de integración/publicación por corte y
  reserva atómica local en `odd/coordination/` (sesión, rama y SHA; creación atómica; liberar solo la propia) solo para
  integración, versión y publicación, nunca todo el desarrollo; sin lock servers ni brokers; sin eliminar reservas
  ajenas sin verificar; sin dependencias artificiales entre releases; antes de operar remotamente comprobar GitHub y
  agrupar otro desarrollo listo o publicar el slice independientemente.
- Versionado dinámico: `gradle.properties` única fuente (`appVersionName` SemVer estable; `appVersionCode` entero
  positivo estrictamente creciente). La versión va en el último PR del corte o en un PR final de versionado, no en cada
  PR intermedio; asignarla al integrar verificando `origin/main`, `gradle.properties` remoto, última release, tags,
  publicaciones en curso y otros stacks listos. SemVer: PATCH fix/refinamiento compatible, MINOR funcionalidad
  compatible, MAJOR incompatible justificado. Recalcular si `main` cambia antes del merge; no reutilizar/reservar
  versiones, saltar publicaciones fallidas ni incrementar versión por cambios documentales; resolver versiones sin
  publicar antes de la siguiente.
- Releases y tags publicados son inmutables: no sobrescribir artefactos, releases ni tags, no reutilizar versiones ni
  firmar de nuevo; solo estables, `publish` serializado, revalidación remota previa y rechazo de `main` avanzado;
  recuperación solo por borrador propio verificado ([README](README.md#releases-y-entrega-continua)).
- Verificación de actualizaciones: preservar datos al actualizar, rechazar APK incompatible y soportar rollback;
  verificar identidad del APK, exigir confirmación del usuario, generar SHA-256 y notas por release; nunca tokens en el
  APK.
- Entrega terminada: no basta implementar, PR, CI verde ni merge; requiere vertical slice integrado y release oficial
  publicada y verificada (SHA de `main`, CI, versión/`versionCode`, APK firmado, SHA-256, `update.json`, tag, release
  inmutable, notas, compatibilidad y datos preservados). No modificar workflows, protecciones, claves ni publicación
  para simplificar; si no puede publicarse, informar bloqueo exacto y recuperación verificable; sin éxito prematuro.

## Documentación y entrega

- Documentación técnica/funcional en español (identificadores/comandos en inglés), mínima y actualizada en el mismo
  cambio, sin historial ni duplicación y enlazando la fuente de verdad; no crear Markdown para planes, informes,
  auditorías, pruebas, resúmenes, bitácoras, handoffs ni coordinación (comunicar o usar Engram u `odd/`); no documentar
  lo evidente ni lo temporal.
- ADRs para decisiones arquitectónicas significativas y difíciles de revertir; skills relevantes (diseño, UX/UI,
  accesibilidad) verificando procedencia; leer contrato, ADRs, docs y código antes de implementar; durante, alcance
  acotado y pruebas; al entregar, revisar diff, enlaces, verificaciones y límite del PR e informar resultados reales sin
  inventar.
