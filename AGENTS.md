# AGENTS.md

Agro Mobile es una aplicación Android nativa, local y de uso individual para la gestión agropecuaria. El productor debe poder registrar operaciones sin conexión y conservar sus datos durante años. El repositorio anterior `joseslavkis/agro` es una referencia funcional de solo lectura: no modificarlo, copiar datos ni reutilizar credenciales.

## Alcance y arquitectura

- Fase 0: solo se admite infraestructura de ingeniería y documentación. No implementar funcionalidades, pantallas, persistencia, OCR, IA ni servidores. No avanzar a la Fase 1 sin autorización.
- Mantener el monolito modular de la Fase 0 y el grafo de [arquitectura](docs/architecture.md): `:app` compone los tres módulos `:core`; `:core:data` depende de `:core:domain`; `:core:domain` es Kotlin puro sin Android, Room ni Compose; `:core:designsystem` es autónomo.
- El dominio posee reglas, casos de uso y contratos. La infraestructura implementa contratos; la presentación futura consume casos de uso y StateFlow, nunca DAOs ni Room. No crear capas que solo deleguen, ciclos ni abstracciones prematuras.
- La inyección de dependencias es manual en la raíz de composición `:app`, con constructores e interfaces explícitas. No incorporar Hilt ni otro framework sin necesidad medida.
- Crear un módulo nuevo solo si tiene responsabilidad acotada, contrato explícito y beneficio mesurable de compilación, testing o propiedad; fusionar si deja de cumplir esos criterios.
- Aplicar KISS, YAGNI, DRY, SOLID, composición sobre herencia e inmutabilidad. Preferir código expresivo, pocas funciones/archivos cohesivos y patrones solo ante un problema concreto.

## Datos, seguridad y operación

- Persistencia local SQLite/Room como fuente de verdad; sin autenticación remota, servidor, sincronización ni dependencia de Internet para tareas centrales. Las integraciones remotas opcionales se cachean y degradan a estados explícitos.
- Respetar las [invariantes de persistencia](docs/persistence.md): stock histórico reconstruible sin negativos, traslados atómicos, operaciones idempotentes, correcciones trazables, importes exactos sin `Float`/`Double`, integridad referencial y transacciones atómicas.
- Las migraciones publicadas son inmutables y append-only. Versionar y exportar el esquema de Room en `core/data/schemas`, probar todas las rutas soportadas y prohibir `fallbackToDestructiveMigration`, borrado o recreación automática de bases. Ante fallo, preservar datos y explicar recuperación.
- Los backups son portables, consistentes con WAL, autenticados y cifrados; nunca copiar una base activa. No habilitar datos reales ni importaciones hasta demostrar restauración completa en otro dispositivo y rollback.
- Mínimo privilegio: no versionar secretos, credenciales, claves, datos reales ni copias de producción. No registrar información sensible. No agregar permisos, componentes exportados ni almacenamiento compartido sin necesidad actual.
- No bloquear el hilo principal, no usar `GlobalScope`, hilos manuales, polling ni workers permanentes. Usar Coroutines, cancelación estructurada, WorkManager y recursos acotados.

## Ingeniería y verificación

- APIs y bibliotecas estándar primero. Cada dependencia nueva debe justificar mantenimiento, compatibilidad, seguridad, licencia y costo en APK/arranque. Versiones estables y explícitas en el Version Catalog; prohibir versiones dinámicas.
- Repositorios permitidos: Google Maven y Maven Central. Mantener el Gradle Wrapper fijado y verificado, y los metadatos SHA-256 de dependencias. Todo hash nuevo se contrasta con su fuente oficial y una caché vacía; nunca regenerar metadatos para ocultar un fallo. CI no modifica archivos de verificación.
- Toda funcionalidad o corrección debe traer pruebas deterministas de comportamiento, borde, error y regresión. No escribir tests triviales, mocks innecesarios ni métricas de coverage artificial. `NO-SOURCE` no cuenta como prueba superada.
- Ejecutar las verificaciones del [README](README.md#desarrollo) y documentar exactamente las que no se pudieron ejecutar.
- No desactivar ni debilitar controles para conseguirlo. Excepciones de análisis estático localizadas, justificadas y documentadas.
- CI/CD mínimo y reproducible: permisos `GITHUB_TOKEN` de lectura, acciones fijadas por SHA verificado, sin `continue-on-error`, sin secretos en PR y con verificación estricta de dependencias. Firmar releases solo en el entorno protegido y con autorización; nunca usar una firma debug como productiva.
- Respetar los límites de tamaño y revisión de [CONTRIBUTING.md](CONTRIBUTING.md). No realizar pushes, merges, releases ni cambios remotos sin autorización explícita.

## Procedimiento

Antes de cambiar: leer este contrato, la documentación afectada y el código existente; acotar alcance, riesgos e invariantes. Durante el cambio: mantener límites arquitectónicos, reutilizar implementaciones, agregar pruebas y evitar cambios ajenos. Antes de entregar: revisar el diff completo, ejecutar verificaciones aplicables y reportar resultados reales, bloqueos, riesgos y decisiones. Si una decisión es arquitectónicamente relevante, actualizar o crear un ADR según la política siguiente.

## Documentación mínima

- Escribir documentación técnica y funcional en español; identificadores y comandos en inglés.
- Mantener la menor cantidad de documentación suficiente. Preferir pocos documentos cohesivos y actualizar uno existente antes de crear otro.
- Cada decisión tiene una única fuente de verdad. No duplicar entre README, AGENTS, CONTRIBUTING, ADRs y documentación técnica.
- No documentar comportamientos evidentes, funcionalidades inexistentes, planes temporales de ejecución ni decisiones menores.
- Reservar ADRs para decisiones arquitectónicas relevantes y difíciles de revertir; agrupar decisiones estrechamente relacionadas y conservar trazabilidad al reemplazar ADRs.
- Eliminar documentación redundante, obsoleta o especulativa. Los informes y bitácoras de ejecución permanecen fuera del repositorio versionado.
- Toda creación de documento debe justificar un costo de lectura y mantenimiento menor que el conocimiento que preserva. Validar enlaces y referencias antes de entregar.
