# Diseño, accesibilidad y navegación

Tinta está integrada con Compose y Material 3. La aplicación abre `Inicio` directamente, sin autenticación: muestra el
estado vacío o el resumen real de establecimientos y superficie, permite abrir `Mis campos` y crear un `Nuevo campo`.
Desde la lista se accede al detalle y a la edición; el detalle muestra nombre, superficie y clasificación productiva
con acción `Editar`, y la edición reutiliza el formulario conservando identidad y fecha de creación. Los tokens y
componentes viven en el módulo autónomo `:core:designsystem`; la navegación usa Navigation Compose con insets seguros,
cambios de pantalla inmediatos sin animaciones de transición y el botón Atrás del sistema. Los callbacks de pantallas
que ya no son el destino activo no modifican la pila y el destino raíz `Inicio` nunca se elimina.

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

Validar con el productor antes de agregar destinos. Destinos integrados: `Inicio`, `Mis campos`, `Nuevo campo`,
detalle, edición y `Actualizaciones`.
El mapa futuro contempla además `Ganadería` y `Otras`; `Inicio` expone tareas frecuentes y `Otras` agrupará tareas
menos frecuentes, con `Copias y recuperación` visible. El formulario admite coma o punto decimal, teclado numérico,
errores junto al dato afectado, protección contra guardados duplicados y confirmación antes de descartar cambios.
Durante el guardado, Atrás y Volver no permiten salir; si falla, el borrador vuelve a estar disponible. La edición
reutiliza el formulario y conserva la identidad; el borrador y el identificador de la operación de alta se restauran
ante recreación de la pantalla.

`Inicio` también permite abrir `Actualizaciones`. Esta pantalla muestra la versión instalada y avisa si falta
configurar la distribución. Con distribución configurada, la búsqueda y la descarga son manuales; se muestran
las novedades, el progreso, la cancelación y los errores. Android solicita la confirmación de instalación.

Mapear destinos a tareas, no a módulos. Reusar flujos del dominio, volver al contexto y usar lista → detalle →
edición. Mostrar el estado de datos opcionales sin bloquear; exigir confirmación cancelable para OCR, importación
y restauración. No persistir interpretaciones automáticas sin confirmación humana.
