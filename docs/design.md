# Diseño, accesibilidad y navegación

Tinta está integrada con Compose y Material 3. La aplicación abre `Inicio` directamente, sin autenticación: muestra el
estado vacío o el resumen real de establecimientos y superficie, permite abrir `Mis campos` y crear un `Nuevo campo`.
Desde la lista se accede al detalle y a la edición; el detalle muestra nombre, superficie y clasificación productiva
con acción `Editar`, y la edición reutiliza el formulario conservando identidad y fecha de creación. Los tokens y
componentes viven en el módulo autónomo `:core:designsystem`; la navegación usa Navigation Compose con insets seguros,
cambios de pantalla inmediatos sin animaciones de transición y el botón Atrás del sistema. Cada destino pinta su propio
fondo opaco con `MaterialTheme.colorScheme.background` (incluidas las pantallas basadas en `LazyColumn`), porque
`NavHost` mantiene transitoriamente origen y destino durante el cambio y el fondo del `Scaffold` queda por debajo de
ambos. Los callbacks de pantallas que ya no son el destino activo no modifican la pila y el destino raíz `Inicio` nunca
se elimina.

## Identidad Tinta

- Tema claro de papel y tinta, sin color dinámico. Títulos con serif, controles con sans serif y cifras tabulares
  para comparar cantidades. Usar los tokens del tema, no valores crudos en cada pantalla. `:core:designsystem` usa
  `MaterialExpressiveTheme` con `MotionScheme.standard()` y conserva los tokens, radios y formas Tinta; los botones
  mantienen radio de 6 dp en lugar de la forma pill expresiva.
- Espaciado regular, bordes discretos y sin sombras decorativas. No usar el icono ni el color como única señal de estado.
- La iconografía funcional usa vectores Lucide (licencia ISC, aviso en el módulo) vendorizados en
  `:core:designsystem` y expuestos por `AgroIcons`; no agrega librería ni dependencia de iconos. Los iconos decorativos
  no se anuncian y las acciones con icono conservan etiqueta textual o descripción accesible.
- Las microinteracciones son locales (estado de botón, selección, progreso y mensajes) y respetan la reducción de
  movimiento mediante `rememberAgroReduceMotion`; no hay transiciones globales, animaciones ornamentales ni Lottie/Rive.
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

`Inicio` presenta el resumen real en una tarjeta tipo libro mayor (establecimientos y superficie total) con acciones
principales y secundarias con icono. `Mis campos` usa filas en tarjeta con sello iconográfico y chevron, y mantiene
`Agregar campo` como acción fija inferior. Ante carga local, ambas pantallas muestran el placeholder (skeleton) solo
si la consulta supera un umbral breve de 250 ms, con etiqueta accesible `Cargando…`, para evitar parpadeos entre carga
y contenido; la animación de brillo se desactiva con reducción de movimiento. Los estados vacío y error usan sello
iconográfico, título, texto y acción cuando corresponde, sin depender solo del color.

`Inicio` también permite abrir `Actualizaciones`. Cuando la comprobación automática o manual encuentra una versión
disponible, el shell de `AgroApp` muestra el mismo aviso en cualquier pantalla salvo `Actualizaciones` mediante
`AgroNoticeCard` con icono, fondo tonal discreto y tokens de Tinta, sin modales ni animaciones que interrumpan
formularios. El aviso indica la versión disponible y la instalada, permite abrir `Actualizaciones` con
`AgroTonalButton` y `Posponer` con `AgroTextButton`; las acciones se acomodan en `FlowRow` para conservar el contenido
sin recortes al 200 %. `Posponer` lo oculta por `versionCode` sin eliminar la oferta. `Actualizaciones` ofrece
`Activar notificaciones` de forma voluntaria aunque no haya una oferta pendiente; la solicitud de permiso es única y
contextual, respeta el rechazo y, si el permiso o el canal fue desactivado, la acción abre los ajustes del sistema;
sin permiso se conservan los avisos internos. Al volver a primer plano se cancela cualquier notificación nativa
redundante. Abrir desde la notificación lleva a `Actualizaciones` sin descartar el formulario que quedó en segundo
plano: al volver se conserva el borrador. Mientras el teclado está visible, el aviso del shell se oculta temporalmente
para no restar espacio al formulario activo; al cerrarse reaparece y la oferta sigue disponible en `Actualizaciones`.
Sin conexión o sin releases no aparece como error permanente en el shell. La oferta disponible se conserva al reabrir
la aplicación dentro del cooldown y se descarta si la versión instalada ya la alcanzó o deja de ser válida.
`Actualizaciones` muestra la versión instalada en una tarjeta con icono y la versión disponible con sus novedades en
una tarjeta Tinta; la búsqueda manual sigue disponible después de una comprobación automática reciente, respetando los
límites del proveedor. Estados y feedback son textuales con icono y tono semántico: búsqueda e instalación usan un
indicador inline contextual (sin spinner con reducción de movimiento), la descarga muestra etapa, porcentaje y barra
determinada de 8 dp sin punto final, las fallas conservan la oferta y ofrecen reintento, los permisos se explican como
advertencia accionable y la instalación mantiene la confirmación de Android; la acción de notificaciones reutiliza
`AgroTextButton` dentro de la misma pantalla.

El formulario conserva su comportamiento y contrato de estado: restaura borrador y errores ante recreación, valida
con el dominio, guarda de forma idempotente, bloquea la salida durante el guardado y pide confirmación antes de
descartar cambios. Visualmente usa campos M3 con forma Tinta, opciones de actividad seleccionables de 56 dp con
checkbox y borde/selección, chip dinámico de clasificación cuando hay una actividad elegida, errores con icono y texto
anunciados, estado de guardado en el botón y un diálogo de descarte con icono de advertencia y acción destructiva
diferenciada. El alta y la edición vuelven al destino anterior con el mensaje `Campo «nombre» guardado.` en snackbar;
el detalle presenta el nombre como título, tarjeta de datos y `Editar`. En carga de edición o detalle se mantiene el
placeholder diferido de 250 ms y los estados de campo inexistente o error usan sello iconográfico.

La delimitación se abre desde `Perímetro` en `Nuevo campo`/`Editar campo` y desde el detalle, como destino dedicado
`Delimitar campo`/`Editar perímetro`. La pantalla combina un mapa Tinta con el borde discreto y un panel inferior
desplazable; la acción principal de confirmación queda fija al pie (`Usar este perímetro` para un alta y `Guardar
perímetro` para un campo existente). El resumen anuncia superficie geodésica, perímetro y cantidad de puntos, o un
error textual si el anillo no es válido; el aviso de medición orientativa permanece visible. Los modos `Explorar`,
`Mira`, `Toque` y `Vértice` se eligen con chips de 48 dp; `Mira` usa una cruz central y `Agregar punto en la mira`,
`Toque` agrega tocando el mapa sin doble toque de zoom, y `Vértice` permite seleccionar un vértice o abrir la lista
accesible de vértices para `Mover a la mira`, `Editar coordenadas` o `Eliminar vértice`. `Deshacer` revierte cambios,
`Acercar`/`Alejar` y gestos de paneo/zoom quedan disponibles, e `Ir a coordenadas` valida latitud/longitud WGS84 sin
geocoder. `Importar KML o GeoJSON` usa el selector nativo de Android (SAF), muestra nombre, formato, puntos, superficie
y perímetro, y exige confirmar antes de reemplazar el borrador; los rechazos se explican con un mensaje accionable.
`Mapa base` se puede ocultar conservando la geometría; la atribución `Mapa © OpenStreetMap` abre la licencia. El editor
pide confirmación para descartar cambios o eliminar un perímetro guardado y bloquea la salida durante el guardado.
En formulario y detalle, los datos de perímetro usan `BoundaryFacts` y `FieldBoundarySection`: se muestra la superficie
medida y la declarada sin reemplazarla automáticamente; `Usar superficie medida` es una elección explícita del
productor. El alta guarda el perímetro junto con el campo; en un campo existente, guardar el perímetro no cambia la
superficie declarada ni la identidad, y eliminarlo conserva el campo y su área. El detalle mantiene la tarjeta liviana
sin SDK de mapa. El borrador del editor y del formulario sobrevive la recreación de la pantalla con tamaño acotado, y
las pruebas cubren estados vacío, inválido, importación, edición, borrado y fallos sin perder trabajo.

Mapear destinos a tareas, no a módulos. Reusar flujos del dominio, volver al contexto y usar lista → detalle →
edición. Mostrar el estado de datos opcionales sin bloquear; exigir confirmación cancelable para OCR, importación
y restauración. No persistir interpretaciones automáticas sin confirmación humana.
