# Diseño, accesibilidad y navegación

Tinta está integrada con Compose y Material 3. La aplicación abre `Inicio` directamente, sin autenticación: muestra el
estado vacío o el resumen real de establecimientos y superficie, permite abrir `Mis campos` y crear un `Nuevo campo`.
Detalle y edición siguen pendientes. Los tokens y componentes viven en el módulo autónomo `:core:designsystem`; la
navegación usa Navigation Compose con insets seguros y el botón Atrás del sistema.

## Identidad Tinta

- Tema claro de papel y tinta, sin color dinámico. Títulos con serif, controles con sans serif y cifras tabulares
  para comparar cantidades. Usar los tokens del tema, no valores crudos en cada pantalla.
- Espaciado regular, bordes discretos y sin sombras decorativas. No usar el icono ni el color como única señal de estado.
- Priorizar tareas concretas del productor. Validar contraste a plena luz y texto al 200 % sin recortes ni alturas fijas.

## Accesibilidad

- TalkBack: etiqueta, estado y rol en cada control; orden de foco lógico; ocultar elementos decorativos; anunciar errores de formulario.
- Objetivos táctiles ≥48×48 dp; acciones primarias ≥56 dp de altura. Contraste WCAG AA: 4,5:1 texto normal y 3:1 texto grande/bordes.
- Errores explicados con texto accionable, no solo color; validación anunciada; no perder trabajo sin confirmación. Atrás y subir respetan la tarea y el contexto previos.

## Navegación propuesta

Validar con el productor antes de agregar destinos. Destinos integrados: `Inicio`, `Mis campos` y `Nuevo campo`.
El mapa futuro contempla además detalle, edición,
`Ganadería` y `Otras`; `Inicio` expone tareas frecuentes y `Otras` agrupará tareas menos frecuentes, con
`Copias y recuperación` visible. El formulario admite coma o punto decimal, teclado numérico, errores junto al dato
afectado, protección contra guardados duplicados y confirmación antes de descartar cambios. Durante el guardado,
Atrás y Volver no permiten salir; si falla, el borrador vuelve a estar disponible.

Mapear destinos a tareas, no a módulos. Reusar flujos del dominio, volver al contexto y usar lista → detalle →
edición. Mostrar el estado de datos opcionales sin bloquear; exigir confirmación cancelable para OCR, importación
y restauración. No persistir interpretaciones automáticas sin confirmación humana.
