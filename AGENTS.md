# AGENTS.md

Agro Mobile es una aplicación agropecuaria nativa para Android 14 en adelante.
El productor debe poder registrar operaciones sin conexión y conservar los datos
durante años. En la Fase 0 solo se admite infraestructura de ingeniería y
documentación. No iniciar otra [fase](docs/roadmap/implementation-plan.md)
sin autorización. El repositorio anterior es una referencia de solo lectura.

## Contrato específico de Agro

- `:app` depende de los tres módulos `:core`. Solo la raíz de composición
  conoce adaptadores concretos. La presentación futura utilizará Compose,
  Material 3, MVVM, StateFlow y flujo unidireccional.
- `:core:domain` contiene reglas, contratos y casos de uso en Kotlin puro,
  sin Android. `:core:data` solo depende internamente de `:core:domain` e
  implementará persistencia con Room y SQLite. `:core:designsystem` no
  depende de otros módulos. No acceder a DAOs desde la presentación.
- Aplicar [offline-first](docs/architecture/offline-first.md): una caída de
  servicios externos no debe bloquear registros locales. No agregar servidores
  internos, autenticación remota obligatoria ni sincronización.
- Respetar las [invariantes](docs/database/modeling.md): stock histórico no
  negativo, traslados atómicos, correcciones trazables, importes exactos y
  operaciones idempotentes sin doble contabilización.
- Ante cambios de esquema, exportar y versionar `core/data/schemas`, conservar
  el historial y probar todas las rutas soportadas. Nunca borrar datos para
  reparar una migración. Exigir una copia verificada antes de cambios sensibles.
- No habilitar datos reales sin demostrar [restauración](docs/operations/backup-and-recovery.md)
  en otro dispositivo, incluidos los adjuntos. No copiar la base abierta.
- Para cerrar un cambio, ejecutar los [controles locales](README.md#verificaciones)
  y comprobar, según corresponda, integridad, operación sin conexión, errores,
  accesibilidad, migraciones, seguridad, rendimiento, documentación y CI.
  Informar decisiones arquitectónicas mediante ADR y registrar toda excepción.

## 1. Principios de ingeniería

- Aplicar KISS, YAGNI, DRY y SOLID.
- Priorizar correctitud, simplicidad, legibilidad y mantenibilidad.
- Implementar exclusivamente lo necesario para resolver la tarea.
- Eliminar código muerto, redundante e innecesario.
- No introducir funcionalidades especulativas.
- No introducir deuda técnica deliberadamente.
- No realizar optimizaciones prematuras.
- No modificar código fuera del alcance de la tarea.
- Considerar que el proyecto es una aplicación local de uso individual.

## 2. Código y organización

- Preferir pocos archivos cohesivos antes que numerosos archivos pequeños.
- Agrupar funciones, clases, interfaces y tipos relacionados.
- No crear un archivo por cada clase o interfaz.
- Escribir la menor cantidad de código necesaria.
- Priorizar código expresivo y fácil de comprender.
- Reutilizar código existente antes de crear nuevas implementaciones.
- Centralizar lógica repetida.
- Evitar wrappers triviales y delegaciones innecesarias.
- Evitar abstracciones que no aporten valor.
- Evitar anidaciones profundas.
- Preferir retornos tempranos.
- Utilizar nombres descriptivos y consistentes.
- Preferir composición sobre herencia.
- Preferir inmutabilidad.
- Utilizar las características idiomáticas de Kotlin.
- No silenciar excepciones.
- No utilizar `!!` como solución a problemas de nulabilidad.
- No dejar código comentado, placeholders ni implementaciones ficticias.
- Escribir comentarios únicamente para explicar decisiones o comportamientos no evidentes.

## 3. Arquitectura y modularización

- Mantener una arquitectura de monolito modular.
- Organizar el código por dominios y responsabilidades.
- Respetar los límites arquitectónicos existentes.
- Mantener alta cohesión y bajo acoplamiento.
- Separar presentación, aplicación, dominio e infraestructura.
- Mantener el dominio independiente de frameworks.
- Prohibir dependencias circulares.
- Prohibir el acceso directo a persistencia desde la interfaz gráfica.
- Centralizar la composición de dependencias.
- Utilizar inyección de dependencias mediante constructores.
- Hacer explícitas las dependencias de cada componente.
- Crear módulos físicos únicamente cuando exista una necesidad concreta de aislamiento.
- No introducir capas arquitectónicas que únicamente deleguen operaciones.
- No duplicar infraestructura entre módulos.
- Consultar los ADRs y documentos técnicos antes de modificar decisiones arquitectónicas.
- Mantener los servicios internos dentro del proceso de la aplicación.

## 4. Patrones de diseño

- Utilizar patrones de diseño cuando resuelvan problemas concretos o puntos de extensión previsibles.
- Priorizar patrones que reduzcan acoplamiento, duplicación y complejidad.
- Utilizar Strategy para familias de comportamientos intercambiables con potencial de extensión.
- Utilizar Factory para encapsular procesos de construcción y selección de implementaciones.
- Utilizar Builder para construcciones complejas de objetos.
- Utilizar Adapter para integrar implementaciones externas con contratos internos.
- Utilizar Decorator para incorporar comportamientos adicionales de manera compositiva.
- Utilizar Facade para simplificar el acceso a subsistemas complejos.
- Utilizar State para comportamientos dependientes de estados y transiciones.
- Utilizar otros patrones cuando exista una justificación técnica.
- No aplicar patrones únicamente para reemplazar una implementación sencilla y legible.
- No crear extensibilidad especulativa.
- Justificar los patrones incorporados mediante el problema que resuelven.

## 5. Concurrencia y recursos

- Utilizar Kotlin Coroutines y Structured Concurrency.
- No utilizar `GlobalScope`.
- No bloquear el hilo principal.
- No crear threads manualmente.
- No mantener workers permanentes.
- No implementar polling constante.
- Gestionar la cancelación de operaciones asíncronas.
- Proteger el estado mutable compartido.
- Delegar tareas programadas al sistema operativo.
- Liberar los recursos adquiridos.
- Evitar procesamiento, almacenamiento y dependencias innecesarias.
- Medir antes de introducir optimizaciones complejas.

## 6. Dependencias

- Preferir APIs nativas y bibliotecas estándar.
- Reutilizar las dependencias existentes.
- Justificar cada dependencia nueva.
- Verificar mantenimiento, compatibilidad, seguridad y licencia.
- Utilizar versiones estables y explícitas.
- Centralizar las versiones mediante Gradle Version Catalog.
- No incorporar frameworks redundantes.
- Eliminar dependencias que dejen de utilizarse.
- No incorporar infraestructura desproporcionada para el alcance del proyecto.

## 7. Testing

- Toda funcionalidad nueva debe incluir pruebas relevantes.
- Toda corrección de un bug debe incluir una prueba de regresión.
- Probar casos normales, casos borde y entradas inválidas.
- Probar escenarios de error y recuperación.
- Utilizar tests unitarios para lógica aislada.
- Utilizar tests de integración para verificar interacciones entre componentes.
- Utilizar tests E2E para los flujos funcionales críticos.
- Agrupar pruebas relacionadas dentro del mismo archivo o suite.
- Utilizar tests parametrizados para escenarios equivalentes.
- No forzar agrupaciones entre responsabilidades independientes.
- No duplicar escenarios de prueba.
- No testear detalles internos de implementación.
- No escribir tests triviales para aumentar coverage.
- Minimizar el uso de mocks.
- Preferir implementaciones reales cuando sean económicas y deterministas.
- Mantener los tests independientes del orden de ejecución.
- No utilizar sleeps arbitrarios.
- No depender de servicios externos reales en tests ordinarios.
- No eliminar ni debilitar pruebas para conseguir resultados exitosos.
- Reproducir los bugs antes de corregirlos.
- Ejecutar las pruebas afectadas antes de entregar un cambio.

## 8. Frontend y diseño

- Reutilizar el sistema de diseño existente.
- Centralizar componentes visuales, colores, tipografías y dimensiones.
- Mantener consistencia visual y de navegación.
- Separar presentación de lógica de negocio.
- Mantener el estado de interfaz explícito.
- Priorizar claridad, accesibilidad y facilidad de uso.
- Evitar elementos decorativos sin utilidad.
- Evitar duplicación de componentes visuales.
- Validar visualmente los cambios de interfaz.
- Diseñar considerando el perfil del usuario objetivo.

## 9. Seguridad y persistencia

- Aplicar el principio de mínimo privilegio.
- No almacenar credenciales ni secretos en Git.
- No exponer información sensible mediante logs.
- Validar entradas externas.
- No utilizar datos reales de producción en tests.
- Preservar la integridad y consistencia de los datos.
- Utilizar transacciones para operaciones atómicas.
- Versionar las modificaciones del esquema de persistencia.
- No modificar migraciones previamente publicadas.
- Prohibir migraciones destructivas automáticas.
- Verificar la compatibilidad de las actualizaciones.
- Respetar las políticas de seguridad, persistencia y recuperación documentadas.

## 10. Git y Pull Requests

- Utilizar Conventional Commits.
- Mantener commits atómicos.
- Cada PR debe tener un único objetivo principal.
- Cada PR puede contener un máximo de 500 líneas modificadas de código productivo, contando adiciones y eliminaciones.
- Los tests, la documentación y los archivos generados automáticamente quedan excluidos de este límite.
- No limitar la cantidad de código de testing.
- Dividir cambios grandes en PRs pequeños, coherentes e integrables.
- No manipular el código ni su formato para evadir el límite.
- No mezclar refactors independientes con funcionalidades.
- No incorporar cambios de formato masivos junto con cambios funcionales.
- Escribir títulos y descripciones de PRs en español.
- Limitar las descripciones a un máximo de cuatro párrafos explicativos.
- Explicar qué cambió, por qué, su impacto y cómo se verificó.
- Informar riesgos e incompatibilidades relevantes.
- No abrir PRs con verificaciones obligatorias fallidas.
- No realizar merges sin autorización.
- No realizar force pushes.

## 11. CI/CD

- Mantener las verificaciones obligatorias en verde.
- Automatizar compilación, formato, análisis estático y testing.
- No desactivar controles para conseguir builds exitosos.
- No utilizar `continue-on-error` en verificaciones críticas.
- Mantener builds reproducibles.
- Utilizar permisos mínimos en los workflows.
- Fijar acciones de terceros mediante commit SHA verificado.
- Mantener trazabilidad entre commits y artefactos.
- No publicar releases sin autorización.

## 12. Documentación

- Escribir documentación técnica y funcional en español.
- Utilizar inglés para identificadores de código.
- Mantener la documentación sincronizada con la implementación.
- Actualizar documentos existentes antes de crear nuevos.
- No duplicar información entre documentos.
- No documentar comportamientos evidentes.
- Registrar decisiones arquitectónicas relevantes mediante ADRs.
- Mantener las reglas de negocio en sus correspondientes documentos de dominio.
- Mantener las especificaciones técnicas fuera de AGENTS.md.

## 13. Skills y herramientas

- Utilizar las skills disponibles que resulten relevantes para la tarea.
- Priorizar skills especializadas en diseño, UX/UI y accesibilidad para cambios visuales.
- Aprovechar herramientas existentes antes de incorporar nuevas.
- Verificar la procedencia de herramientas y skills externas.
- No instalar herramientas innecesarias.

## 14. Procedimiento de trabajo

### Antes de implementar

- Leer las instrucciones y documentación aplicables.
- Inspeccionar el código existente.
- Identificar implementaciones reutilizables.
- Definir el alcance mínimo del cambio.
- Identificar riesgos, dependencias y casos borde.

### Durante la implementación

- Respetar la arquitectura.
- Mantener el cambio acotado.
- Incorporar las pruebas correspondientes.
- Eliminar redundancias introducidas.
- Evitar modificaciones ajenas a la tarea.

### Antes de entregar

- Revisar el diff completo.
- Buscar errores, regresiones y código innecesario.
- Ejecutar las verificaciones correspondientes.
- Comprobar el límite de tamaño del PR.
- Actualizar la documentación afectada.
- Informar bloqueos, limitaciones y resultados reales.
- Nunca inventar resultados de compilaciones, pruebas o verificaciones.
