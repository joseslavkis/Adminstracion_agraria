# Diseño, accesibilidad y navegación

La Fase 0 no implementa pantallas ni componentes. `:core:designsystem` será una biblioteca Android autónoma con tokens, componentes reutilizables y primitivas de accesibilidad; no dependerá de `:core:domain` ni `:core:data` y recibirá props/estado simples. El tooling de UI (Compose/Material 3) se incorpora con el primer caso de uso visual.

## Tokens y sistema visual

- Colores semánticos (`surface`, `text`, `primary`, `warning`, `success`, `danger`) y tipografía legible con escala; no usar grises de bajo contraste ni colores crudos en features.
- Espaciado base de 4 dp, formas/elevación restringidas y un solo lenguaje de iconos; el icono nunca es la única señal de estado.
- Soportar escalado de fuente del sistema hasta 200 % sin recortes ni contenedores de altura fija; probar en luz solar directa y con alto contraste.
- La interfaz debe priorizar tareas concretas del productor (mayor) sobre metáforas de ERP.

## Accesibilidad

- TalkBack: etiqueta, estado y rol en cada control; orden de foco lógico; ocultar elementos decorativos; anunciar errores de formulario.
- Objetivos táctiles ≥48×48 dp; acciones primarias ≥56 dp de altura. Contraste WCAG AA: 4,5:1 texto normal y 3:1 texto grande/bordes.
- Errores explicados con texto accionable, no solo color; validación anunciada; no perder trabajo sin confirmación. Atrás y subir respetan la tarea y el contexto previos.

## Navegación propuesta

Validar el mapa con el productor antes de construir la primera pantalla. Cuatro destinos persistentes: `Inicio`, `Campos`, `Ganadería`, `Otras`. Desde `Inicio` se accede en un paso a `Agricultura`, `Finanzas`, `Lluvias y clima` y `Agenda`; `Otras` agrupa `Maquinaria`, `Documentos`, `Reportes` y `Ajustes`, con `Copias y recuperación` visible. `Campos` → campo seleccionado → lotes/historial del campo.

Acciones rápidas en `Inicio`: “Registrar lluvia”, “Registrar nacimiento”, “Registrar venta”, “Consultar stock”, “Registrar gasto” y “Consultar vencimientos”. Son atajos a flujos accesibles también desde su dominio; guardan localmente y vuelven al contexto.

Reglas: destinos mapeados a tareas, no a módulos; flujos profundos jerárquicos (lista → detalle → edición) con títulos claros; confirmación visible y cancelable en OCR, importación y restauración; datos opcionales muestran caché/obsoleto/ausente sin bloquear; nada se persiste desde una interpretación automática sin confirmación humana. Ver [arquitectura](architecture.md) y [roadmap](roadmap.md).
