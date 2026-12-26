# AGENTS.md

Agro Mobile es una aplicación Android nativa, local-first y de uso individual; el productor registra operaciones sin
conexión y conserva sus datos durante años. `joseslavkis/agro` es una referencia funcional de solo lectura: no
modificarlo, copiar datos ni reutilizar credenciales.

Consultar el [roadmap](docs/roadmap.md) para el estado integrado y las fases; no avanzar de fase sin autorización
explícita.

## Código y principios de ingeniería

- Preferir pocos archivos cohesivos y agrupar clases, funciones y tipos relacionados.
- Minimizar el código; implementar solo lo necesario, sin funcionalidades especulativas ni deuda técnica deliberada.
- Priorizar correctitud, legibilidad, reutilización y mantenibilidad.
- Reutilizar implementaciones existentes, centralizar lógica repetida y eliminar código muerto o duplicado.
- Evitar wrappers triviales, capas que solo deleguen y abstracciones innecesarias.
- Utilizar Kotlin idiomático, composición sobre herencia e inmutabilidad.
- No silenciar excepciones ni usar `!!` para resolver nulabilidad.
- No dejar código comentado, placeholders ni implementaciones ficticias; comentar solo decisiones no evidentes.
- No modificar código fuera del alcance ni optimizar sin medir.

## Arquitectura y patrones de diseño

- Mantener un monolito modular, local-first y de uso individual: servicios internos en el mismo proceso, sin backend,
  autenticación remota, sincronización ni infraestructura distribuida; integraciones remotas opcionales, cacheadas y con
  degradación explícita.
- Respetar los límites de [arquitectura](docs/architecture.md): `:app` compone los módulos; `:core:data` depende de
  `:core:domain`; `:core:domain` es Kotlin puro sin Android, Room ni Compose; `:core:designsystem` es autónomo; sin
  ciclos.
- El dominio posee reglas, casos de uso y contratos; la infraestructura los implementa; la presentación consume casos de
  uso y StateFlow, nunca DAOs ni Room.
- Inyectar dependencias por constructores e interfaces explícitas en `:app`; no incorporar Hilt ni otro framework sin
  necesidad medida.
- Crear módulos solo con responsabilidad acotada, contrato explícito y beneficio medible; si no, fusionarlos.
- Promover Strategy, Factory, Builder, Adapter, Decorator, Facade y State cuando resuelvan un problema concreto o exista
  extensión razonablemente previsible.
- No aplicar patrones mecánicamente ni extensibilidad especulativa; sin mínimos de clases, métodos o implementaciones.

## Concurrencia y dependencias

- Usar Coroutines y Flow con cancelación estructurada; no bloquear el hilo principal ni usar `GlobalScope`, hilos
  manuales, polling o workers permanentes.
- Proteger el estado mutable compartido, liberar recursos y delegar trabajo diferido a WorkManager.
- Preferir APIs estándar y reutilizar dependencias; justificar cada nueva por mantenimiento, compatibilidad, seguridad,
  licencia y costo.
- Usar versiones estables y explícitas en el catálogo de Gradle; prohibir versiones dinámicas.
- Repositorios permitidos: Google Maven y Maven Central. Mantener Gradle Wrapper y metadatos SHA-256; contrastar cada
  hash nuevo con fuente oficial y caché vacía; nunca regenerar metadatos para ocultar fallos; CI no modifica
  verificaciones.
- Eliminar dependencias sin uso; evitar frameworks redundantes e infraestructura desproporcionada.

## Testing

- Cubrir casos normales, borde, entradas inválidas y escenarios de error. Incorporar pruebas unitarias, de integración y
  E2E según la responsabilidad evaluada; ver [desarrollo](docs/development.md#testing).
- Reproducir cada bug con una prueba de regresión antes de corregirlo.
- Agrupar pruebas relacionadas y parametrizar escenarios equivalentes.
- Evitar pruebas redundantes, triviales o acopladas a la implementación; minimizar mocks y preferir implementaciones
  reales; sin coverage artificial.
- Mantener pruebas deterministas: sin sleeps arbitrarios, red real ni dependencia del orden de ejecución.
- No eliminar ni debilitar pruebas para aprobar CI. `NO-SOURCE` no cuenta como prueba superada.
- Ejecutar las verificaciones del [README](README.md#desarrollo) y documentar exactamente las que no se pudieron
  ejecutar.

## Frontend y accesibilidad

- Reutilizar el sistema de diseño (`:core:designsystem`) y centralizar componentes, colores, tipografías y dimensiones;
  evitar duplicación visual.
- Priorizar claridad, accesibilidad y consistencia visual según [diseño](docs/design.md).
- Separar presentación de lógica de negocio y mantener el estado de interfaz explícito.
- Validar visualmente los cambios de interfaz.
- Evitar elementos decorativos sin utilidad y diseñar para el perfil del productor.

## Seguridad y persistencia

- Preservar los datos del usuario; operaciones críticas transaccionales e idempotentes; respetar las invariantes de
  [persistencia](docs/persistence.md).
- Las migraciones publicadas son inmutables y append-only: versionar y exportar esquemas en `core/data/schemas`, probar
  todas las rutas soportadas y prohibir `fallbackToDestructiveMigration`, borrado o recreación automática de bases. Ante
  fallo, preservar datos y explicar la recuperación.
- Backups portables, consistentes con WAL, autenticados y cifrados; nunca copiar una base activa. No habilitar datos
  reales ni importaciones hasta demostrar restauración completa y rollback en otro dispositivo.
- Aplicar mínimo privilegio: no versionar secretos, credenciales, claves ni datos reales; no registrar información
  sensible; no agregar permisos, componentes exportados ni almacenamiento compartido sin necesidad. Tratar entradas y
  archivos externos como no confiables.
- Seguir [SECURITY.md](SECURITY.md) y la seguridad de [desarrollo](docs/development.md#seguridad-y-privacidad).
- No desactivar ni debilitar controles ni verificaciones; las excepciones de análisis estático deben ser localizadas,
  justificadas y documentadas.

## Git, Pull Requests y CI

- Usar Conventional Commits en inglés, atómicos y de un propósito; flujo de ramas en [CONTRIBUTING.md](CONTRIBUTING.md).
- Cada PR tiene un único objetivo principal, es pequeño, cohesivo e integrable; no mezclar refactors independientes con
  funcionalidades ni con formato masivo.
- Máximo de 500 líneas productivas modificadas por PR (adiciones y eliminaciones); tests, documentación y generados
  quedan excluidos y los tests no tienen límite. No manipular código ni formato para evadir el límite.
- Títulos y descripciones de PR en español; descripción de hasta cuatro párrafos explicativos: contexto, cambios,
  impacto y validación.
- No abrir PRs con checks obligatorios fallidos; no hacer pushes, merges, force pushes, releases ni cambios remotos sin
  autorización explícita.
- Mantener CI/CD mínimo y reproducible: permisos de lectura, acciones fijadas por SHA verificado, sin
  `continue-on-error`, `pull_request_target` ni secretos en PR, y verificación estricta de dependencias.
- Firmar releases solo en el entorno protegido y con autorización; nunca usar una firma debug como productiva.

## Documentación, skills y validación

- Escribir documentación técnica y funcional en español; identificadores y comandos en inglés.
- Actualizar la documentación afectada en el mismo cambio que modifique arquitectura, funcionalidades, contratos,
  dependencias, configuración o comportamiento documentado. La tarea no termina si queda documentación desactualizada.
- Antes de crear Markdown, buscar dónde encaja la información. Crear un archivo solo por una necesidad permanente,
  diferenciada y justificada. Mantener documentos pequeños y cohesivos: reemplazar o quitar lo obsoleto después de
  verificar sus referencias; no acumular historial ni duplicar entre documentos o con el código. Enlazar la fuente de verdad.
- No crear Markdown documental para planes de implementación, informes, auditorías, resultados de pruebas, resúmenes de
  PRs, bitácoras, handoffs ni coordinación. Comunicarlo en la conversación; si hay que conservarlo, usar Engram o el
  espacio local ignorado `odd/`. No documentar comportamientos evidentes ni planes temporales. Distinguir lo integrado
  en `main` de lo que está en desarrollo o previsto.
- Mantener CodeGraph, Engram, `odd/` y los demás recursos compartidos en la raíz del checkout canónico de `agro-mobile`
  (el principal en `git worktree list`), incluso al trabajar en worktrees independientes. No crear copias por agente.
- Registrar en ADRs las decisiones arquitectónicas significativas y difíciles de revertir; reservarlos para ellas,
  agrupar las relacionadas y conservar trazabilidad al reemplazarlas.
- Usar skills relevantes, especialmente diseño, UX/UI y accesibilidad en cambios visuales; reutilizar herramientas y
  verificar la procedencia de skills o herramientas externas; no instalar herramientas innecesarias.
- Antes de implementar: leer este contrato, los ADRs, la documentación afectada y el código; reutilizar
  implementaciones; definir alcance, riesgos e invariantes.
- Durante la implementación: respetar la arquitectura, mantener el cambio acotado, incorporar pruebas y evitar cambios
  ajenos.
- Antes de entregar: revisar el diff completo, validar enlaces y referencias, ejecutar las verificaciones aplicables,
  comprobar el límite del PR y reportar resultados reales, bloqueos, riesgos y decisiones. Antes de entregar un PR,
  confirmar que la documentación afectada refleje el estado resultante.
- No inventar resultados de pruebas, compilaciones o verificaciones.
