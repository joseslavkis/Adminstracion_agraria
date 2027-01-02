# Diseño, accesibilidad y navegación

Tinta está integrada con Compose y Material 3. La aplicación abre `Inicio` directamente, sin autenticación: muestra el
estado vacío o el resumen real de establecimientos y superficie, permite abrir `Mis campos` y crear un `Nuevo campo`.
Desde la lista se accede al detalle y a la edición; el detalle muestra nombre, superficie y clasificación productiva
con acción `Editar`, y la edición reutiliza el formulario conservando identidad y fecha de creación. Los tokens y
componentes viven en el módulo autónomo `:core:designsystem`; la navegación usa Navigation Compose con insets seguros,
cambios de pantalla inmediatos sin animaciones de transición y el botón Atrás del sistema. Cada destino se compone
dentro de un contenedor opaco de tamaño completo (`AgroDestinationPage`) con `MaterialTheme.colorScheme.background`
(incluidas `Configuración` y las pantallas basadas en `LazyColumn`), porque `NavHost` mantiene transitoriamente origen y
destino durante el cambio y el fondo del `Scaffold` queda por debajo de ambos. El contenedor también acota el aviso
general a la ruta de su destino, de modo que una transición no traslada avisos ni banners entre pantallas. Los destinos
principales incluyen en su propia composición el encabezado y el control fijo del menú, así cada frame intermedio
muestra un único destino coherente (encabezado, aviso y contenido) mientras `NavHost` conserva la composición saliente.
Al volver a `Inicio` desde el menú se reemplaza la entrada raíz, de modo que el destino entrante queda encima y no se
revela contenido anterior; los callbacks de pantallas que ya no son el destino activo no modifican la pila y el destino
raíz `Inicio` nunca se elimina.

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

- En el mapa, el perímetro es blanco, la selección ámbar y el borrador de sector cian con un borde oscuro,
  vértices visibles y relleno translúcido.
- TalkBack: etiqueta, estado y rol en cada control; orden de foco lógico; ocultar elementos decorativos; anunciar errores de formulario.
- Objetivos táctiles ≥48×48 dp; acciones primarias ≥56 dp de altura. Contraste WCAG AA: 4,5:1 texto normal y 3:1 texto grande/bordes.
- Errores explicados con texto accionable, no solo color; validación anunciada; no perder trabajo sin confirmación. Atrás y subir respetan la tarea y el contexto previos.

## Navegación

El menú lateral de Material 3 reúne los destinos principales. Un único botón de 48 dp conserva su posición
mientras se transforma de hamburguesa a cruz según el desplazamiento real del menú, incluso al revertir un gesto; forma
parte de la página principal y, mientras el menú está abierto o animándose, una única instancia superpuesta con el
mismo centro y tamaño se dibuja sobre la hoja y el scrim hasta que el menú vuelve a cerrarse.
Con reducción de movimiento, el cambio es inmediato. Mientras el menú está abierto, el contenido cubierto
queda fuera del foco de accesibilidad y no acepta acciones de accesibilidad ni teclas; el botón fijo, la hoja y el área de cierre siguen disponibles.
Atrás cierra primero el menú. Los formularios y editores conservan su propio contexto y no abren el menú lateral. Elegir un destino no apila destinos y el historial conserva `Inicio` en la raíz.
El formulario de campos admite coma o punto decimal, teclado numérico,
errores junto al dato afectado, protección contra guardados duplicados y confirmación antes de descartar cambios.
Durante el guardado, Atrás y Volver no permiten salir; si falla, el borrador vuelve a estar disponible. La edición
reutiliza el formulario y conserva la identidad; el borrador y el identificador de la operación de alta se restauran
ante recreación de la pantalla.

En `Editar sector`, `Editar en el mapa` abre el editor con los contornos guardados y permite cambiar geometría,
clasificación y nombre en un mismo guardado. En geometrías con varios contornos se puede recorrer y ajustar cada
uno. Volver permite descartar el borrador sin modificar el sector; si el sector cambió en otra edición, se debe
reabrir desde el detalle.

`Ampliar mapa` está en la esquina superior derecha del mapa y funciona sin activar los gestos.
`Ampliar mapa` y `Volver al detalle del campo` conservan encuadre, zoom y selección. Los editores de perímetro y
sector amplían el mismo mapa sin reiniciar el borrador ni las herramientas. En esa vista siguen disponibles
nombre y clasificación, y Atrás sale de pantalla completa antes de salir del editor.

`Archivar sector` requiere confirmación y libera la superficie sin borrar el sector. `Sectores archivados` se abre
desde el detalle del campo o desde Ganadería. En la misma lista, `Eliminar definitivamente` pide una segunda
decisión explícita y solo se completa cuando no hay historial que conservar.

`Inicio` presenta el resumen real en una tarjeta tipo libro mayor (establecimientos y superficie total) con acciones
principales y secundarias con icono. `Mis campos` usa filas en tarjeta con sello iconográfico y chevron, y mantiene
`Agregar campo` como acción fija inferior. Ante carga local, ambas pantallas muestran el placeholder (skeleton) solo
si la consulta supera un umbral breve de 250 ms, con etiqueta accesible `Cargando…`, para evitar parpadeos entre carga
y contenido; la animación de brillo se desactiva con reducción de movimiento. Los estados vacío y error usan sello
iconográfico, título, texto y acción cuando corresponde, sin depender solo del color.

`Actualizaciones` se abre desde `Configuración`, un aviso o una notificación. La región general se muestra después
del encabezado y antes del contenido. Muestra un solo aviso: la oferta de actualización válida más reciente tiene
prioridad sobre descubrimiento. No muestra avisos en `Actualizaciones`, con el teclado visible ni en editores
cartográficos inmersivos. Usa `AgroNoticeCard` sin modales ni animaciones que interrumpan formularios.
El aviso indica la versión disponible y la instalada, permite abrir `Actualizaciones` con
`AgroTonalButton` y `Posponer` con `AgroTextButton`; las acciones se acomodan en `FlowRow` para conservar el contenido
sin recortes al 200 %. `Posponer` lo oculta por `versionCode` sin eliminar la oferta. `Actualizaciones` ofrece
`Activar notificaciones` de forma voluntaria aunque no haya una oferta pendiente; la solicitud de permiso es única y
contextual, respeta el rechazo y, si el permiso o el canal fue desactivado, la acción abre los ajustes del sistema;
sin permiso se conservan los avisos internos. Al volver a primer plano se cancela cualquier notificación nativa
redundante. Abrir desde la notificación lleva a `Actualizaciones` sin descartar el formulario que quedó en segundo
plano: al volver se conserva el borrador. Mientras el teclado está visible, el aviso del shell se oculta temporalmente
para no restar espacio al formulario activo; al cerrarse reaparece y la oferta sigue disponible en `Actualizaciones`.
Sin conexión o sin releases no aparece como error permanente en el shell. La oferta disponible se conserva al reabrir
la aplicación dentro del cooldown, se restaura para avisos y notificaciones aunque no haya red y se descarta si la
versión instalada ya la alcanzó o deja de ser válida. El aviso automático persistente sigue activo en segundo plano
según las restricciones de WorkManager; al volver a primer plano se evita una notificación nativa redundante.
`Actualizaciones` muestra la versión instalada en una tarjeta con icono y la versión disponible con sus novedades en
una tarjeta Tinta; la búsqueda manual sigue disponible después de una comprobación automática reciente, respetando los
límites del proveedor. Estados y feedback son textuales con icono y tono semántico: búsqueda e instalación usan un
indicador inline contextual (sin spinner con reducción de movimiento), la descarga muestra etapa, porcentaje y barra
determinada de 8 dp sin punto final, con porcentaje truncado y progreso monotónico según los bytes recibidos; al
completar los bytes pasa a verificación y, si se desconoce el tamaño total, la barra es indeterminada. La instalación
distingue verificación y preparación antes de la sesión de Android, las fallas conservan la oferta y ofrecen reintento,
los permisos se explican como advertencia accionable y la instalación mantiene la confirmación de Android; la acción de
notificaciones reutiliza `AgroTextButton` dentro de la misma pantalla.

El formulario conserva su comportamiento y contrato de estado: restaura borrador y errores ante recreación, valida
con el dominio, guarda de forma idempotente, bloquea la salida durante el guardado y pide confirmación antes de
descartar cambios. Visualmente usa campos M3 con forma Tinta, opciones de actividad seleccionables de 56 dp con
checkbox y borde/selección, chip dinámico de clasificación cuando hay una actividad elegida, errores con icono y texto
anunciados, estado de guardado en el botón y un diálogo de descarte con icono de advertencia y acción destructiva
diferenciada. El alta y la edición vuelven al destino anterior con el mensaje `Campo «nombre» guardado.` en snackbar;
el detalle presenta el nombre como título, tarjeta de datos y `Editar`. En carga de edición o detalle se mantiene el
placeholder diferido de 250 ms y los estados de campo inexistente o error usan sello iconográfico.

La delimitación se abre desde `Perímetro` en `Nuevo campo`/`Editar campo` y desde el detalle, como destino dedicado
`Delimitar campo`/`Editar perímetro`. El mapa ocupa la mayor parte de la pantalla; el encabezado es compacto, la
medición permanece visible sobre el mapa y la acción principal queda fija al pie. Mientras el perímetro está abierto se
muestran `Agregar punto` (tonal, con icono de suma) y `Cerrar perímetro` (primario) en una fila, o apilados si el
tamaño de texto accesible no permite una fila legible; al cerrar se reemplazan por `Usar este perímetro` en un alta o
`Guardar perímetro` en un campo existente. La superficie geodésica, el perímetro y los puntos se actualizan durante el
gesto como medición provisional; mientras está abierto se comunica `Superficie estimada al cerrar` y no se representa
como perímetro definitivo. Una geometría pendiente o inválida no se puede cerrar ni confirmar. El aviso de medición
orientativa permanece visible.

La interacción directa reemplaza los cuatro modos y es equivalente antes y después del cierre. Durante el dibujo, la
mira central permanece visible sin capturar gestos y `Agregar punto` añade un vértice al final de la polilínea en la
coordenada proyectada del centro real del mapa, conservando la cámara. Un toque sobre el terreno vacío solo limpia la
selección; no agrega vértices. Tocar un vértice lo selecciona, arrastrarlo lo mueve conservando el desplazamiento del
dedo y tocar un lado lo selecciona mostrando su punto medio virtual. Arrastrar ese manejador lo promueve a un vértice
real y muestra los manejadores de los segmentos resultantes, sin agregar puntos al solo tocar un lado. La topología
abierta expone N-1 segmentos: el segmento de cierre no se dibuja, selecciona ni recibe manejador hasta cerrar; al
cerrar se incorporan el relleno y el cierre. Los vértices y manejadores se dibujan con contorno oscuro y núcleo claro
para contrastar sobre imágenes oscuras y terrenos claros; durante el arrastre el contorno se muestra blanco si la
geometría provisional es válida y rojo si es inválida, descontando resultados obsoletos por versión. El arrastre
conserva la identidad del punto hasta soltar o cancelar, inicia la sesión solo después de superar el umbral del sistema
y se cancela al aparecer un segundo dedo o por el sistema. El hit testing combina distancias en pantalla a vértices,
manejadores y lados, prioriza vértices y manejadores, suprime manejadores demasiado cercanos, informa selecciones
ambiguas y distingue toque de arrastre por el umbral del sistema. Mientras se arrastra un vértice o manejador,
acercar el punto a los bordes del mapa lo desplaza de forma continua y proporcional, con una zona de activación de
48 dp y velocidad acotada, conservando el zoom y el punto bajo el dedo aun si el dedo queda quieto; el desplazamiento
se detiene al soltar, cancelar o interrumpir el gesto. Un arrastre completo es una sola operación de deshacer.

Los controles flotantes sobre el mapa son `Capas`, `Centrar`, `Deshacer` y `Más`. El menú `Más` reúne las herramientas
secundarias y de accesibilidad: `Mira de precisión` (alternable solo con el perímetro cerrado), `Ir a coordenadas`, la
lista de vértices, `Importar KML o GeoJSON`, y `Limpiar perímetro` o `Eliminar perímetro`. Con un vértice seleccionado,
el menú `Más` encabeza su contenido con `Editar coordenadas`, `Mover a la mira` cuando la mira está visible y `Eliminar
vértice`, como alternativa accesible al arrastre. La pista contextual prioriza el arrastre, el vértice o el lado
seleccionado sobre las instrucciones de agregar puntos. La barra inferior reserva la altura de la pista y de las
acciones posibles para la configuración actual de pantalla, de modo que seleccionar, arrastrar o cerrar no cambie las
dimensiones del mapa; los avisos, el error de guardado y la carga de importación se muestran sobre el mapa, junto a la
atribución y sin alterar su tamaño. El selector `Mapa de fondo` ofrece satélite
híbrido de Google como capa predeterminada, OpenStreetMap y sin mapa de fondo; cambiar de capa conserva cámara, zoom,
selección, historial y borrador. La atribución `Imágenes © Google` o `Mapa © OpenStreetMap` permanece visible (la
última enlaza a su licencia). Sin conexión se omite la capa raster, se muestra un aviso discreto que distingue la falta
de red del fallo del proveedor y el borrador sigue editable. La cámara inicial restaura la última vista de delimitación
y se ajusta a la geometría existente; las coordenadas siguen disponibles sin geocoder ni permisos de ubicación, y no
hay seguimiento de ubicación. `Importar KML o GeoJSON` usa el selector nativo de Android (SAF), muestra nombre,
formato, puntos, superficie y perímetro, y exige confirmar antes de reemplazar el borrador; los rechazos se explican
con un mensaje accionable. El editor pide confirmación para descartar cambios o eliminar un perímetro guardado y
bloquea la salida durante el guardado. El borrador y el historial acotado sobreviven a la recreación de la pantalla; la
copia restaurada del historial se limita por cantidad total de vértices. En formulario y detalle, los datos de perímetro
usan `BoundaryFacts` y `FieldBoundarySection`: se muestra la superficie medida y la declarada sin reemplazarla
automáticamente; `Usar superficie medida` es una elección explícita del productor. El alta y la edición de formulario
devuelven el perímetro como borrador cartográfico y lo guardan junto con los valores en una única transacción; el
detalle guarda o elimina el perímetro de forma independiente sin cambiar la superficie declarada ni la identidad. El
detalle mantiene la tarjeta liviana sin SDK de mapa; las pruebas cubren edición directa, invalidación, importación,
recreación, guardado, descarte y fallos sin perder trabajo.

## Registro de lluvias

El módulo se abre desde el menú y desde una fila discreta `Registro de lluvias` en el detalle del campo, donde
preselecciona ese establecimiento sin duplicar pantallas. La cabecera conserva el título, y debajo se ordenan
selector de establecimientos, período, acción principal `Registrar lluvia` y las pestañas `Resumen` e `Historial`.
La acción conserva todo el ancho disponible y el espaciado de Tinta la separa de las pestañas de contenido con
indicador y estado de selección accesible.
Los filtros permanecen visibles en ambas pestañas y comparten estado guardado; no se apilan tarjetas. El selector de
campos es una hoja inferior con checkboxes de 48 dp y acción fija `Aplicar`, con atajo para seleccionar o deseleccionar
todos. Muestra de forma compacta `Todos los campos`, un nombre o `N establecimientos`.

`Registrar lluvia` traslada la selección vigente al formulario: todos, un establecimiento, un subconjunto o ninguno.
Si un campo deja de estar disponible, no se reemplaza por otro. Un borrador restaurado mantiene su selección guardada.
En el formulario, `Llovió lo mismo en todos los campos` completa o vacía la selección; el resumen previo
`Registrar 24,5 mm del 29/12/2026 en 3 establecimientos.` deja explícita la operación antes de guardar. El selector
de fecha usa Material 3 en español, presente o en modo de entrada al 200 % de texto, bloquea días futuros y la fecha
inicial es el día civil del dispositivo. El campo de precipitación acepta coma o punto, teclado numérico con unidad
`mm` fija, errores junto al campo y una acción `Guardar registro` fija sobre el teclado. Ante mediciones existentes
para la fecha y los campos elegidos se abre una confirmación con las lecturas afectadas y las salidas `Agregar otra
medición` o `Corregir un registro`. Si la persistencia falla, permanece el borrador; durante el guardado la acción se
deshabilita y Atrás no descarta.

La pestaña `Resumen` alinea los acumulados para comparar todos los establecimientos (nunca una suma espacial), los indicadores
`Último registro`, `N días con lluvia` y `Mayor precipitación diaria` cuando hay un solo campo, selector de
granularidad día/semana/mes/año y un único gráfico con alternancia `Por período`/`Acumulada`. El gráfico usa barras
desde cero o una línea escalonada no decreciente; los puntos sin medición no se completan con ceros y los segmentos
no consecutivos son discontinuos. La escala agrega referencias en milímetros adaptadas al rango y muestra una fecha
intermedia solo cuando hay espacio suficiente. Cada serie usa color Tinta, marcador o trama y leyenda numerada con nombre; el
acumulado y el detalle del período se anuncian en texto, desplazable con botones de período anterior/siguiente. Con
más de cuatro campos el gráfico pide reducir la selección mientras los acumulados siguen visibles para todos. El
historial agrupa por fecha y establecimiento y muestra el total diario cuando hay varias lecturas. Cada medición
muestra cantidad, observaciones si existen y acciones explícitas; eliminar exige confirmar el registro elegido. El pie indica que los gráficos
provienen de registradas manualmente y que la falta de medición no significa ausencia de lluvia.

Cambiar la granularidad reutiliza las mediciones del mismo filtro, conserva la posición de lectura y publica juntos
la escala, las estadísticas y el gráfico resultantes. El modo del gráfico se conserva y, si se había elegido una
fecha, se muestra el período que la contiene en la nueva escala.

La acción `Ampliar gráfico` de la sección del gráfico lo muestra a pantalla completa sobre un fondo opaco, con título,
`Contraer gráfico`, los mismos controles de granularidad y modo y el gráfico; Atrás contrae primero y nunca sale de la
pantalla. Al ampliar, contraer o volver se conservan la granularidad, el modo `Por período`/`Acumulada`, el filtro de
período y el período seleccionado. La vista no se abre automáticamente, no bloquea la orientación y su contenido se
desplaza en vertical para mantener el texto legible al 200 %, aprovechando el ancho disponible en horizontal.

La delimitación sin perímetro continúa anunciándose como `Descubrimiento` con `Ver mis campos` y `Más tarde` en la
misma región general de avisos, con preferencia para la actualización disponible más reciente.

Mapear destinos a tareas, no a módulos. Reusar flujos del dominio, volver al contexto y usar lista → detalle →
edición. Mostrar el estado de datos opcionales sin bloquear; exigir confirmación cancelable para OCR, importación
y restauración. No persistir interpretaciones automáticas sin confirmación humana.

## Sectores

Cuando un campo tiene perímetro, su detalle muestra automáticamente un mapa de solo lectura con el contorno exterior y los
sectores definidos. El mapa arranca sin capturar gestos para no bloquear el desplazamiento del detalle: una capa visible
`Explorar mapa` activa desplazamiento, zoom y selección, y `Listo` los desactiva conservando la cámara. El control para
recentrar mantiene objetivos táctiles de al menos 48 dp. Con conexión usa la capa Satélite híbrido por defecto; sin
conexión conserva perímetro y sectores sobre fondo neutro, con aviso y sin imágenes. Rellenos translúcidos distinguen
Agrícola (ocre), Ganadero (verde) y No productivo (gris azulado), siempre acompañados por texto en la consulta; la
superficie sin clasificar usa un neutro tenue. Tocar un sector lo resalta; tocar el exterior vuelve al resumen del campo
y un toque ambiguo sobre un límite compartido se informa sin elegir al azar. Ninguna interacción de lectura modifica
geometrías ni datos. Ver [ADR 0017](adr/0017-sector-topology.md).

Debajo del mapa, el detalle muestra la distribución de superficies con una barra segmentada y filas seleccionables por
categoría compatible y por superficie sin clasificar, más una lista textual de sectores con nombre opcional,
clasificación, superficie y porcentaje. La selección se mantiene sincronizada entre mapa, filas y lista; seleccionar
una categoría resalta todos sus sectores sin confundirla con un sector individual. Las superficies se presentan
redondeadas al metro cuadrado y los porcentajes a un decimal, usando la superficie cartográfica como denominador; no se
fuerza que los valores redondeados sumen exactamente 100. La superficie sin clasificar sin medición se muestra como
«Sin medición», nunca como cero. Ver [ADR 0017](adr/0017-sector-topology.md).

La acción `Ampliar mapa` del detalle abre un visor de solo lectura a pantalla completa con el mismo encuadre lógico:
permite desplazarse y ampliar, centrar el campo, alternar la capa cartográfica, mostrar u ocultar sectores y consultar
la selección actual en un panel inferior que reutiliza el resumen contextual. No muestra manejadores, vértices ni
guardado; la edición del perímetro es una acción explícita separada y, sin conexión, conserva el fondo neutro con un
aviso. Los avisos generales y la advertencia de medición orientativa siguen las mismas reglas que el detalle.
El panel contextual reutiliza `SectorSelectionPanel` para mostrar, al seleccionar un sector ganadero, su nombre y
superficie junto con `Existencias actuales`, `Cabezas/ha` y las acciones `Registrar ganado` o `Registrar movimiento`,
`Ver historial` y `Ver resumen ganadero`. `Ver campo completo` selecciona el campo entero aunque su perímetro esté
cubierto por sectores. Si el campo es exclusivamente ganadero y no tiene sectores activos, ofrece registrar el campo
completo; si existe un único sector ganadero, usa directamente ese contexto; con varios, lista solo los sectores
ganaderos elegibles para elegir uno. En campos mixtos no muestra acciones para superficies no ganaderas.
Al ir a Ganadería y volver se conservan cámara, zoom, selección, capa, estado de pantalla completa y visibilidad de
sectores; las existencias y geometrías se actualizan por los flujos reactivos sin recentrar el mapa.

`Agregar sector` abre el editor con el perímetro y los sectores existentes como contexto de solo lectura. Si existe
una superficie calculable, el panel permite usar `Todo el campo` (sin sectores activos) o `Superficie restante`, o
bien `Dibujar sector`. La opción automática carga un borrador editable con todos sus anillos, sin guardar cambios.
Si no hay superficie disponible para cargar, se abre directamente el dibujo. La
mira central agrega vértices a la polilínea abierta; tocar un vértice o lado permite arrastrarlo y `Eliminar vértice`
aparece solo con un vértice seleccionado. La validación en segundo plano colorea el contorno de rojo mientras la
geometría es inválida o está pendiente y de blanco cuando es válida, acompañada de un mensaje textual con el problema
(autointersección, fuera del perímetro o superposición). Al cerrar, el panel inferior muestra únicamente las categorías
compatibles con el campo, un nombre opcional y la superficie estimada; `Guardar sector` permanece deshabilitado hasta
que la geometría y la clasificación son válidas. El borrador se restaura ante recreación y salir con cambios pide
confirmación; Atrás y Volver no descartan ni guardan implícitamente.

Con un sector seleccionado en el detalle, el panel contextual ofrece `Editar sector` y `Eliminar sector`. La edición
permite cambiar solo entre categorías compatibles con el campo y modificar el nombre opcional; conserva identidad,
geometría y fecha de creación. La eliminación pide confirmación y libera la superficie como sin clasificar, sin
reasignarla automáticamente a vecinos. Los errores de escritura se informan sin cerrar el diálogo de edición ni
modificar los datos guardados.

Si un borrador de sector queda completamente dentro de un único sector existente y deja un remanente válido,
el editor ofrece una reasignación explícita: muestra el sector afectado, su superficie antes y después, y la del
sector nuevo. Al confirmar, el sector existente conserva identidad y nombre pero pierde la superficie cedida, y el
sector nuevo se crea en la misma transacción (`replace`). Un solapamiento parcial, total o con varios sectores se
rechaza al guardar. Si el trazado excede el perímetro o invade sectores existentes, `Ajustar a los límites` conserva
únicamente la parte disponible como borrador editable. No toca el perímetro ni los sectores vecinos y no equivale a
reasignar superficie. La vista previa puede ajustarse o deshacerse antes de guardar; si no queda una geometría válida,
se conserva el trazado para que el usuario pueda corregirlo.

En el detalle, un sector seleccionado ofrece `Dividir sector` y una superficie sin clasificar seleccionada ofrece
`Dividir superficie`. El divisor traza una línea abierta con la mira sobre el mapa; los extremos se ajustan al borde de
la superficie con una tolerancia táctil dependiente del zoom (24 dp), y el dominio solo nodea la copia efímera para
aceptar el extremo ya ajustado sin mover las coordenadas guardadas. Mientras la línea es inválida o le falta conectar
un extremo, el contorno se muestra en rojo con un mensaje; cuando la división es válida se muestra en blanco, la
cantidad de partes y sus superficies. Las superficies resultantes se previsualizan como lista accesible y cada parte
requiere una clasificación compatible (por defecto la del sector original al dividir un sector; sin valor inicial en
superficie sin clasificar). Al confirmar se persiste con `SectorRepository.replace` atómico: al dividir un sector su
identificador original se retira y todas las partes reciben identificadores nuevos; dividir una superficie sin
clasificar agrega sectores nuevos sin alterar los existentes. La línea puede ajustarse arrastrando vértices y
manejadores antes de confirmar, y también queda restaurable como borrador.

Un sector seleccionado también ofrece `Editar frontera compartida`. La frontera se deriva topológicamente de la
intersección de los bordes de dos sectores contiguos; si el sector tiene varios linderantes, se elige cuál ajustar.
En el editor, los extremos de la frontera quedan fijos y la línea se modifica arrastrando vértices interiores o
insertando manejadores en los segmentos; la validación en vivo con `previewSharedBoundaryEdit` exige que la nueva
frontera permanezca dentro de la unión de ambos sectores, conserve los extremos y no toque el perímetro exterior.
La vista previa muestra las superficies antes y después de ambos sectores, y al guardar se persiste con
`SectorRepository.replace` atómico preservando identificadores, nombres, clasificaciones y fechas de creación; un
cambio inválido mantiene la geometría anterior y muestra el error sin cerrar el editor. `Restablecer frontera`
vuelve al trazado original del borrador.

Los cambios de actividad o de perímetro sobre un campo con sectores se validan contra los sectores guardados. Si el
guardado se rechaza por incompatibilidad (`INCOMPATIBLE_SECTORS`), el formulario del campo o el editor de perímetro
muestra un diálogo con los sectores afectados (clasificación incompatible o geometría fuera del nuevo límite, o todos
los sectores al eliminar el perímetro). El cambio no se persiste: no se recortan ni eliminan sectores automáticamente
y se pide reorganizarlos, reclasificarlos o eliminarlos explícitamente antes de reintentar. Si existe un único sector
ganadero activo creado explícitamente como campo completo y su geometría coincide con el perímetro anterior, y
ajustarlo deja válido todo el conjunto activo, se ofrece «¿Ajustar también el sector al nuevo perímetro?». Confirmar
actualiza el perímetro y la geometría del sector en una única transacción conservando identidad, historial y
existencias; cancelar mantiene el rechazo sin escribir. Un sector manual que solo coincide en geometría, un sector
archivado o un conflicto con otros sectores no reciben esta oferta y siguen el rechazo existente.

El aviso global de descubrimiento de sectores reutiliza la región de avisos de Inicio y la preferencia de
descubrimiento existente: se muestra solo en la release instalada que introduce la función (código fijado en el
versionado final, sin reservarlo antes), expira al instalar una release posterior y queda subordinado al aviso de
actualización disponible. Solo es elegible si hay algún campo con perímetro y sin sectores; `Ver mis campos` navega a
campos y `Descartar` guarda la preferencia de forma durable.

En el detalle de un campo sin perímetro se muestra una única invitación contextual no modal a delimitar el campo que
abre el editor de perímetro, sin mostrar a la vez un aviso de sectores. Con perímetro válido y sin sectores se ofrece
el aviso contextual de sectores adaptado a la clasificación (agrícola, ganadero o mixto) con `Delimitar sectores`,
`Más tarde` y `No volver a mostrar`. `Más tarde` oculta el aviso durante la visita actual (el estado vive en el
ViewModel del detalle, por lo que sobrevive recomposición, cambios de datos, zoom y retorno de acciones secundarias) y
reaparece al salir y volver a ingresar; `No volver a mostrar` persiste el descarte por campo en las preferencias de
descubrimiento a través de reinicios y releases, sin afectar otros campos. Guardar uno o más sectores vuelve el aviso
inelegible automáticamente aunque la delimitación sea parcial; si luego se eliminan todos los sectores vuelve a ser
elegible salvo que exista un descarte permanente previo. El aviso pertenece al contenido del campo, no al slot global,
y la acción permanente `Agregar sector` sigue disponible tras descartarlo.

En campos exclusivamente ganaderos con perímetro válido y sin sectores activos, el aviso contextual de sectores no se
muestra; en su lugar se presenta el aviso contextual de registro ganadero. Su acción principal `Registrar ganado` abre
el flujo de campo completo del campo en lugar de `Delimitar sectores`, y el cuerpo indica que puede usarse todo el campo
como superficie ganadera sin delimitar sectores. Los campos mixtos y agrícolas conservan el aviso de sectores y sus
rutas; un campo ganadero sin perímetro mantiene la invitación a delimitar el campo, y con sectores activos retoma las
reglas existentes. El aviso ganadero conserva `Más tarde` durante la visita y `No mostrar más` persistente por campo en
las preferencias `feature_discovery` con las claves existentes (`sector_notice_dismissed_fields` y
`livestock_notice_dismissed_fields`), sin alterar ni volver a mostrar la bienvenida bovina `livestock_bovine_v1`.

Se evaluó un aviso de novedades global para 1.1.0 reutilizando los mecanismos de descubrimiento: no aporta sobre los
avisos contextuales actuales y las notas de la release en `Actualizaciones`, sumaría otro aviso a `Inicio` y exigiría
ampliar la infraestructura de avisos globales. Por eso 1.1.0 no agrega un aviso de novedades ni una pantalla de
bienvenida nueva; el aviso global de sectores sigue ligado a `SECTOR_FEATURE_RELEASE_VERSION_CODE = 14` y no reaparece
en una release posterior como 1.1.0 (`versionCode 17`).

Los editores de sectores reencuadran el perímetro del campo después de que el estilo del mapa termina de cargar,
evitando abrir con un zoom fijo donde el perímetro quede fuera de pantalla. En la edición de frontera compartida,
con un segmento seleccionado se ofrece `Agregar vértice` para insertar un punto medio incluso cuando el segmento es
corto y el manejador por espaciado no aparece; el vértice insertado se puede arrastrar para mover la frontera.

La release `0.9.0` (`versionCode 14`) fija `SECTOR_FEATURE_RELEASE_VERSION_CODE = 14` para habilitar el aviso global de
descubrimiento en esa release instalada; una release estable posterior lo oculta automáticamente.
