# Arquitectura

Monolito modular Android, local-first y de uso individual ([ADR 0001](adr/0001-native-kotlin.md)).
`main` declara la estructura y dependencias; ver [propósito y arquitectura](../AGENTS.md#propósito-y-arquitectura).

## Módulos y dependencias

```text
:app ──▶ :core:domain
  │ └──▶ :core:data ──▶ :core:domain
  └────▶ :core:designsystem
```

| Módulo | Responsabilidad | Puede depender de |
|---|---|---|
| `:app` | Aplicación, composición de dependencias, navegación Compose y adaptadores de entrada | `:core:domain`, `:core:data`, `:core:designsystem` |
| `:core:domain` | Entidades, reglas, casos de uso y contratos en Kotlin JVM puro | Biblioteca estándar de Kotlin, Coroutines para contratos `Flow` y GeographicLib Java para geodesia |
| `:core:data` | Implementaciones de persistencia e integraciones, con mappers, Room y DAOs | `:core:domain` |
| `:core:designsystem` | Tokens y componentes visuales reutilizables con Compose y Material 3, independientes del dominio | Nada del núcleo |

Reglas:

- Las dependencias apuntan hacia el dominio. `:core:domain` nunca importa Android, Room, Compose ni infraestructura; `:core:data` nunca filtra tipos de persistencia; `:core:designsystem` no conoce dominio, datos ni reglas de negocio.
- `:app` es la única raíz de composición que conoce implementaciones concretas y las conecta con contratos del dominio mediante inyección manual por constructores. La presentación recibe contratos y StateFlow mediante ViewModels, nunca DAOs.
- No hay ciclos, servidores internos, autenticación remota ni capas que solo deleguen. La aplicación corre en un único proceso Android.
- Dividir un módulo solo cuando exista responsabilidad acotada, contrato explícito, consumidores o cambios independientes y beneficio mesurable de build, testing o propiedad. Fusionar si tiene un solo consumidor, contrato trivial o edición cruzada constante. No anticipar módulos por funcionalidades futuras.

Decisiones relacionadas: [ADR 0004](adr/0004-modular-monolith.md) y [ADR 0010](adr/0010-dependency-management.md).

## Persistencia de campos

El dominio representa delimitaciones como un contorno exterior simple en WGS84, sin tipos de un SDK cartográfico.
Valida la topología del anillo y mide superficie y perímetro sobre el elipsoide con GeographicLib Java. La superficie
medida se redondea una sola vez a metros cuadrados enteros para respetar `Hectares`; no es una mensura catastral.
Se admiten hasta 2.048 vértices por anillo, sin cruces del antimeridiano ni vértices en los polos.

Room usa una única base SQLite (`agro.db`) y exporta el esquema v7 en `core/data/schemas`, con migraciones explícitas
no destructivas. `1 → 2` agrega `boundaryGeoJson` nullable; `2 → 3` agrega las tablas de lluvia sin modificar Campos;
`3 → 4` agrega `field_sectors` sin modificar Campos ni Lluvia; `4 → 5` agrega el libro mayor ganadero; `5 → 6` agrega
`field_sectors.archived` con valor por defecto 0; `6 → 7` agrega `field_sectors.wholeField` con valor por defecto 0.
La superficie se guarda como entero exacto de metros
cuadrados (escala de 4 decimales en hectáreas) y los timestamps como segundos y nanosegundos. El perímetro opcional se
persiste cohesivo con el campo como un único GeoJSON `Polygon` WGS84 en orden longitud/latitud, cerrado en el
intercambio y validado nuevamente al leer; la superficie medida no se almacena. Crear con perímetro escribe ambos en
una transacción; editar el área manual preserva el perímetro; reemplazar o quitar el perímetro no modifica el área
declarada. Los reintentos son idempotentes y los rechazos no dejan escrituras parciales. `AgroApplication` es la raíz manual de composición y dueña de la única
instancia de base y repositorio; la presentación recibe el contrato de dominio y ViewModels/StateFlow. El alta valida
con los tipos del dominio, conserva el identificador de la operación para reintentos sin duplicados y no confirma el
guardado hasta que el repositorio responde `Saved`. La edición conserva identidad y fecha de creación; el formulario
restaura el borrador y la operación de alta desde estado guardado al recrearse y no pisa cambios sin guardar ante
emisiones del repositorio. El formulario y el detalle exponen el perímetro opcional: el alta y la edición de un
campo existente admiten un borrador de perímetro que vuelve al formulario desde el editor sin persistirse;
confirmar el formulario guarda valores y perímetro de forma atómica y descartarlo descarta también el borrador
cartográfico. El detalle abre el editor dedicado, que guarda o elimina el perímetro de forma independiente sin
modificar la superficie declarada. La UI de formulario y detalle muestra
la superficie medida y el perímetro, compara con la declarada y solo la reemplaza mediante la acción explícita
`Usar superficie medida`. Ver [ADR 0014](adr/0014-field-boundary-editor.md).

## Sectores

`field_sectors` guarda identidad estable, campo con clave foránea `ON DELETE RESTRICT`, clasificación, nombre opcional,
geometría WGS84 `MultiPolygon` validada al leer y las marcas `archived` y `wholeField`. `wholeField` expresa la
intención explícita de usar el establecimiento completo como ubicación ganadera; no se deduce de una coincidencia
geométrica y no puede haber más de un sector activo de campo completo por campo. `SectorRepository` valida el conjunto
completo contra el campo dentro de una única transacción, conserva dueño, identidad, marca de campo completo y fecha
de creación en reintentos y no modifica `modifiedAt` en operaciones sin cambios. Las ediciones del campo que
invalidarían sectores guardados se rechazan con `INCOMPATIBLE_SECTORS`; el perímetro exterior y los datos existentes
permanecen intactos. Cuando un cambio de perímetro desde el editor de perímetro o desde el formulario del campo
encontraría incompatibilidad y existe exactamente un sector ganadero `wholeField` cuya geometría coincide con el
perímetro anterior, se ofrece una confirmación contextual para ajustarlo al nuevo perímetro. Solo con consentimiento
explícito se actualizan el perímetro (y los valores del formulario, si corresponde) y la geometría del sector en una
única transacción, conservando identidad, nombre, clasificación, marca, existencias e historial; cancelar o cualquier
otro conflicto mantiene el rechazo `INCOMPATIBLE_SECTORS` sin escribir. La capacidad de repositorio exige como
precondición el perímetro anterior y la identidad del sector, por lo que un cambio concurrente se rechaza y un
reintento idéntico es idempotente. `archived` retira un sector de la operación sin borrar su fila: conserva identidad,
nombre, clasificación, geometría, marca de campo completo e historial, queda fuera de los sectores activos, destinos
de traslado, superficies activas y `Cabezas/ha`, y ningún movimiento nuevo puede tocarlo. Eliminar, archivar o
reclasificar un sector con animales vivos se rechaza; un sector con historial y sin cabezas se archiva en lugar de
eliminarse. Ver [ADR 0017](adr/0017-sector-topology.md) y [ADR 0019](adr/0019-whole-field-livestock-intent.md).

## Precipitaciones

El dominio de lluvias usa una fecha civil (`LocalDate`) independiente de los instantes de creación y modificación.
Cada lectura identifica un solo establecimiento y expresa la cantidad como un entero de décimas de milímetro:
`0,1 mm` permite registrar mediciones decimales sin redondeo, y `0 mm` es una lectura, no un dato ausente. Se aceptan
coma o punto decimal sin separadores de miles; se rechazan los negativos y los valores no representables.

Los intervalos de consulta incluyen ambos extremos. Se agregan primero las mediciones del mismo día por campo y
luego por día, semana desde el lunes, mes o año calendario, sin sumar campos entre sí. Los acumulados usan
enteros de precisión arbitraria para no desbordar aunque varias lecturas válidas superen juntas el rango de una
lectura individual. Los períodos sin lecturas no emiten un valor; los días lluviosos cuentan solo días con un total
positivo.

Los períodos predefinidos terminan en el día civil del dispositivo. Los últimos 12 meses incluyen el mes actual
hasta hoy y los 11 meses calendario anteriores. La granularidad sugerida depende de la longitud del intervalo;
cambiar entre agrupaciones no cambia qué fechas se consultan.

Room guarda las mediciones individuales con clave foránea al campo, fecha como día de época e índices por fecha
y por campo/fecha. Las consultas son reactivas y acotadas al intervalo; no se guardan agregados. Una carga común
inserta todas sus mediciones en una sola transacción junto con su identificador de reintento y una huella de los
datos confirmados. No se guarda una agrupación ni una copia de las lecturas: un reintento idéntico tampoco recrea
una medición eliminada, y reutilizar el identificador con otros datos se rechaza. Las ediciones y eliminaciones son
individuales.

`RainfallViewModel` combina la lista de campos y una única consulta acotada al intervalo y a los campos elegidos;
calcula resúmenes y los modelos de gráfico en el dominio fuera del hilo principal, con cancelación cooperativa y
cambios de granularidad que reutilizan las lecturas ya cargadas. Publica juntos la escala, las estadísticas y el
gráfico resultantes, conserva la vista anterior solo mientras ese cálculo acotado se prepara y preserva filtros,
pestaña y granularidad en `SavedStateHandle`. La lista de resumen usa estado explícito y elementos con claves
estables para mantener la lectura durante los recálculos. `RainfallFormViewModel` conserva borrador, selección y
operación de alta en estado guardado; la confirmación de otra medición en la misma fecha ocurre antes de crear el
lote. `Registrar lluvia` transfiere el alcance elegido (todos, un campo, un subconjunto o ninguno) sin ampliarlo si
cambia el catálogo de campos. El destino histórico `lluvias/nuevo?fieldId={fieldId}` conserva su identidad y restaura
borradores guardados; los conjuntos explícitos usan un destino de selección con validación estricta. `RainfallScreen`,
`RainfallFormScreen` y los controles nativos consumen el contrato de dominio, sin consultar DAOs ni Room. Los
gráficos y la comparación usan Canvas nativo sobre modelos ya agrupados (`RainfallChartModel`), con hasta cuatro
series temporales, leyenda textual y resumen de acumulados por campo; no se suman campos distintos. Se evaluaron
Vico y Koala Plot: usan M3/Compose pero agregan dependencias, paletas y APIs de marcadores sin resolver la
comparación multi-serie y la accesibilidad de esta pantalla; Canvas reutiliza Tinta y no incorpora peso. Ver
[ADR 0016](adr/0016-rainfall-local-model-and-charts.md).

## Navegación y avisos generales

`AgroDrawer` envuelve el grafo con `ModalNavigationDrawer` de Material 3 sin transiciones de pantalla. Un único
control fijo sobre la hoja conserva el centro y la zona táctil; el shell gestiona los insets. Los trazos exteriores rotan
simétricamente a medida que sus puntos medios se acercan al centro; el central se contrae y desvanece. Los trazos
siguen el desplazamiento efectivo y respetan la reducción de movimiento. Mientras la hoja está abierta o cerrándose,
el contenido cubierto se oculta a accesibilidad, no conserva foco activable ni recibe teclas ajenas a Atrás y foco,
sin ocultar la hoja ni el botón fijo. Los destinos principales se reemplazan sin acumularlos y conservan `Inicio` como raíz; los
editores mantienen su propio botón Atrás y el borrador. `AgroNavigator` descarta callbacks de un destino que ya no está
activo; las rutas de formulario, edición y detalle de lluvias reutilizan los mismos destinos y controlan el retorno.

Una política de presentación (`globalNotice`) selecciona un solo aviso: la actualización válida más reciente clave
`update:<versionCode>` prevalece sobre el descubrimiento de delimitación con identidad estable. Se oculta en
`Actualizaciones`, con el teclado visible y en editores cartográficos inmersivos, y se renderiza debajo del
encabezado reutilizando `UpdateNoticeBanner` y `BoundaryDiscoveryNotice`. `UpdateMonitor` vuelve a validar la oferta
persistida antes de retenerla ante una respuesta estable inferior por `versionCode`; una respuesta inválida o
incompatible sigue el tratamiento de seguridad existente. La pantalla de actualizaciones y el aviso consumen la misma
oferta aplicada. `SettingsScreen` expone únicamente `Actualizaciones`; las notificaciones abren ese destino sin perder
los borradores apilados.

## Delimitación cartográfica

El editor vive en `:app` (`fields/FieldBoundary*`) y usa MapLibre Native Android OpenGL 13.8.1; el dominio, Room y
`:core:designsystem` no conocen tipos del SDK. La pantalla mantiene un único `MapView` mientras está activa y lo
destruye al salir; la lista de campos no crea vistas de mapa. El estilo aislado ofrece satélite híbrido de Google como
capa predeterminada, OpenStreetMap como alternativa y sin mapa de fondo, cada uno con su atribución visible; la capa
sin fondo no crea fuentes raster y la de Google no usa caché persistente del motor (`volatile`) mientras que
OpenStreetMap conserva la caché normal por defecto. No hay precarga, descarga masiva ni credenciales, y un fallo del
proveedor no se elude. Si la red no está validada, el editor continúa dibujando, importando y midiendo sobre el fondo
local, sin bloquear la tarea ni prometer cobertura. El `ACCESS_NETWORK_STATE` que aporta el SDK se conserva para su
estado de conectividad, mientras que los permisos de ubicación y Wi-Fi del AAR se retiran del manifiesto porque la app
no los usa.

El estado del editor se separa en capas cohesivas: topología explícita abierta/cerrada y enumeración de segmentos
(`BoundaryTopology`), lógica proyectada de selección y edición (`BoundaryHitTest`), máquina de gestos con captura de
puntero (`BoundaryDragGesture`), modelo puro de geometrías de render (`BoundaryRenderGeometry`), ViewModel del borrador,
mapa/renderizado MapLibre y presentación Compose. Una polilínea abierta de N vértices expone N-1 segmentos y nunca
dibuja, selecciona ni ofrece manejador de cierre; al cerrar se añaden el segmento de cierre y el relleno. El estilo
separa fuentes exclusivas para relleno `Polygon`, contorno `LineString` y vértices `MultiPoint`, y cada capa consume
solo la geometría que le corresponde. Los manejadores intermedios son derivados de la geometría y de la proyección de
pantalla, nunca se persisten ni cuentan como vértices. El ViewModel guarda los vértices, la selección, la cámara, el
estado de dibujo, la herramienta de mira y el historial acotado en `SavedStateHandle`; los vértices en edición
provisional viven sólo en memoria durante el arrastre. La validación topológica con `FieldBoundary.create`, la validez
de segmentos abiertos con `FieldBoundary.isValidOpenPath` y la estimación geodésica con `FieldBoundary.estimateArea`
corren fuera del hilo principal y los resultados obsoletos se descartan por revisión o versión, de modo que sólo se
confirma una geometría validada y el contorno provisional refleja validez o invalidez durante el arrastre. La
cámara solo recalcula los manejadores dependientes de proyección; el resto de las capas se actualiza por geometría,
selección o arrastre. `Ir a coordenadas` y la edición de vértices usan latitud/longitud
WGS84 validadas; no hay geocoder ni permisos de ubicación. La lista de vértices ofrece una vía accesible para
seleccionar, mover a la mira, editar coordenadas o eliminar sin depender de arrastre. La importación KML/GeoJSON usa
`OpenDocument` (SAF), lee como máximo 1 MiB, valida UTF-8, CRS WGS84, un único polígono exterior cerrado sin huecos,
hasta 2.048 vértices y topología simple con el mismo núcleo geodésico, y muestra vista previa y confirmación antes de
reemplazar el borrador; los archivos externos se tratan como no confiables. La medición siempre se deriva en el dominio
con `FieldBoundary`; MapLibre solo dibuja y edita. La interfaz muestra de forma persistente `Medición geodésica
orientativa. No constituye mensura.` El formulario confirma valores y perímetro en una única transacción de Room
mediante la capacidad opcional `FieldEditWithBoundary` del repositorio, sin migrar el esquema.

## Contrato offline-first

- La base SQLite local es la fuente de verdad de Campos y Precipitaciones; el registro y la consulta de datos centrales deben funcionar sin conexión, cuenta ni servidor.
- No inventar historial ni movimientos faltantes. Los traslados serán manuales, sin sincronización automática; ver [persistencia y seguridad](../AGENTS.md#persistencia-y-seguridad).
- Datos remotos opcionales (clima, cotizaciones) son enriquecimiento: se cachean con timestamp UTC, fuente y versión; tienen TTL, timeout de lectura, reintentos acotados y estados explícitos `vigente`, `obsoleto` y `ausente`. Un fallo de red no bloquea tareas locales ni sobrescribe datos del usuario.
- La interfaz futura debe mostrar la antigüedad del dato remoto y permitir reintento manual; no hacer polling ni trabajo de red en segundo plano no solicitado.

## Notificaciones y estado en primer plano

Las notificaciones nativas usan una capa reutilizable en `:app` (`NotificationPublisher`, `AppNotification` y
`NotificationChannelSpec`) sobre `NotificationManager`: cada función registra su propio canal, construye un contenido
tipado con icono, texto, acción y `PendingIntent` explícito, y publica o cancela con un identificador estable. La capa
comprueba `POST_NOTIFICATIONS`, el estado general de notificaciones y el canal antes de publicar. `ForegroundTracker`
sigue el ciclo de vida de las actividades del único proceso y `NotificationPermissionManager` persiste en preferencias
privadas de la app una única solicitud de permiso para no insistir. Las actualizaciones consumen esta capa común y
conservan su propia deduplicación por `versionCode`; la decisión, el contenido y la persistencia del aviso siguen
siendo responsabilidad de actualizaciones, no de la plataforma genérica.

## Actualizaciones e integraciones

La comprobación de actualizaciones usa contratos internos: el dominio selecciona y verifica artefactos
(`UpdateService`, `UpdateCheckPolicy`); `:core:data` inspecciona APKs locales y consulta las releases públicas de
`joseslavkis/Adminstracion_agraria` por HTTPS con caché condicional y límites de consulta, sin tokens. La descarga
HTTPS escribe un archivo temporal privado, valida tamaño y SHA-256 por streaming, respeta cancelación y límites y
elimina parciales. La instalación usa `PackageInstaller` con confirmación obligatoria y permiso de fuentes
desconocidas; no hay backend ni servidor auxiliar.

`AgroApplication` conserva un `UpdateRuntime` perezoso que reúne dependencias de actualizaciones, un `UpdateMonitor`
compartido, `UpdateAlerts`, la conectividad y el planificador; `AgroContainer` delega en él y construye Room y los
campos solo al mostrarlos. `UpdateWorker` (WorkManager 2.12.0, `CoroutineWorker`) usa ese runtime sin Activity, Room,
MapLibre ni pantallas, incluso cuando Android inicia el proceso únicamente para trabajar. WorkManager programa un
trabajo periódico único de dos horas (aplazamiento inicial de dos horas), una comprobación única al abrir con `KEEP` y
un trabajo único por instante de reintento; reabrir no recrea el trabajo periódico ni reinicia su planificación. Android
puede diferir la ejecución y conserva la planificación bajo sus restricciones de reinicio y batería.

Todos los trabajos exigen `NetworkType.CONNECTED`; además, antes de consultar, el worker valida bajo demanda con
`ConnectivityManager`/`NetworkCapabilities` las capacidades `INTERNET` y `VALIDATED` (sin polling). Sin conexión no se
pide nada a GitHub, no se consume el cooldown y el trabajo pendiente espera la conectividad. La comprobación automática
usa solo el canal estable y la política `UpdateCheckPolicy` de dos horas entre éxitos; la comprobación manual sigue
disponible y respeta los rate limits. El intento no se persiste antes de consultar: la deduplicación de solicitudes en
vuelo es en memoria y un proceso interrumpido no consume el cooldown. El monitor persiste en preferencias privadas la
hora de la última comprobación automática exitosa, el `retryAt` de los rate limits, la espera acotada y creciente de
fallos transitorios (sin consumir el plazo de dos horas) y la última oferta disponible validada con la política de
`UpdateService` (sin modificar el esquema Room). El worker restaura y reconcilia esa oferta antes de cualquier
comprobación y retira las invalidadas; un trabajo omitido por cooldown o concurrencia no registra un éxito nuevo. Los
fallos transitorios y los rate limits no usan el backoff propio de WorkManager: dejan la espera en la política
persistida y programan un único trabajo diferido para ese instante, con un tope operativo de seis horas por tramo; los
errores de persistencia se reintentan sin pedir otra consulta. La búsqueda manual no modifica `lastAutomaticCheckAt`,
`automaticRetryAt` ni `automaticFailureCount`; ambas comparten la serialización del monitor y se coalescen si ya hay una
consulta en vuelo. Una oferta nueva se reconcilia después de persistirla y antes de retornar; si falla la escritura, no
se muestran ofertas nuevas y se retira cualquier oferta invalidada, reintentando guardar el resultado antes de volver a
consultar. Una escritura recuperada y la caché inicial se reconcilian con `UpdateAlerts` antes de iniciar una consulta
cancelable.

`UpdateAlerts` usa `ForegroundTracker` para reconciliar ofertas al cambiar de visibilidad y vuelve a evaluar el permiso
al regresar a la app. Publica en el canal `updates` con una `PendingIntent` explícita hacia `Actualizaciones`. Cancela
avisos obsoletos, pospuestos o al volver a primer plano. Si la escritura de la versión notificada falla, reintenta
guardarla en la siguiente reconciliación. Tras una interrupción, si Android aún muestra el aviso de esa versión,
registra la entrega sin volver a publicar. Android y las preferencias no comparten una transacción: si el aviso ya
desapareció y la escritura se perdió durante la interrupción, una oferta todavía vigente podría anunciarse de nuevo.
WorkManager solo programa y ejecuta el trabajo diferido: no hay servicios permanentes, workers en primer plano, alarmas
exactas, wake locks administrados manualmente ni polling; el manifiesto fusionado retira el servicio y permiso de primer
plano y el receptor de diagnóstico del AAR, conservando los permisos internos necesarios para red y reinicio. El
`UpdateRuntime` toma el repositorio publicado de `joseslavkis/Adminstracion_agraria` desde el recurso `update_repository`;
las compilaciones debug deshabilitan el canal oficial por ser depurables, mientras que cualquier variante release no
depurable puede configurar un canal controlado con ese recurso sin casos especiales por `applicationId`. `UpdatesViewModel` coordina la descarga y la instalación y conserva la oferta visible aunque una
comprobación manual falle de forma transitoria. `AgroApp` aplica la política global de avisos (`globalNotice`): la
oferta de actualización prevalece sobre descubrimiento, se oculta en `Actualizaciones`, con teclado visible y en
editores cartográficos inmersivos, sin modales ni duplicar el aviso; permite abrir `Actualizaciones` y posponerlo por
`versionCode` sin borrar la oferta; `Actualizaciones` permite activar notificaciones de forma voluntaria
aunque no haya una oferta pendiente, solicita `POST_NOTIFICATIONS` una única vez sin insistir y, si el permiso fue
rechazado o revocado o el canal está desactivado, abre los ajustes del sistema; si no se conceden se conservan los
avisos internos. La disponibilidad se recalcula al volver a primer plano. Nunca aparece un error permanente en el shell
por falta de conexión o de releases. La comprobación oportunista no garantiza continuar tras la muerte del proceso: al
reabrir se aplica de nuevo la política. La `PendingIntent` es inmutable y `MainActivity` `singleTop` consume la acción
de apertura una sola vez, incluso ante recreación con estado guardado, navegando a `Actualizaciones` sin descartar el
formulario que quedó detrás. No hay polling ni workers permanentes fuera de las ejecuciones programadas por WorkManager.

Incorporar capacidades externas o reemplazables con un caso de uso real, contratos del dominio e implementaciones en datos/app:

- Ejecución local y asíncrona cuando la capacidad lo permita (OCR, procesamiento de imágenes, reportes, exportación), con cancelación y errores explícitos.
- OCR debe separar reconocimiento, interpretación y confirmación humana; no persistir resultados de OCR como registros financieros sin revisión del usuario.
- Importación, exportación, backup, notificaciones y fuentes de cotizaciones/clima siguen el mismo patrón: contrato interno, resultado observable, timeout/fallo definido, sin llamadas HTTP internas ni servidor auxiliar.

## Rendimiento y recursos

Medición 2026-12-30 sobre 40 establecimientos / 46.898 lecturas sintéticas: en host JVM/Robolectric, consulta Room de 30 días (mediana) 3 ms, historial completo 149 ms, agregación mensual 27 ms y modelo de gráfico 2 ms; en AVD Android 37 con render por software, arranque en frío 0,79 s, PSS 89 MB en historial y 3,39 % de frames janky en dos desplazamientos (118 frames, percentil 90 17 ms). No reemplaza Macrobenchmark ni un dispositivo físico. Las metas iniciales son presupuestos a validar con builds release-like, datos sintéticos y Macrobenchmark en un dispositivo Android 14 modesto y un Android 17 físico; se reportan junto con método, dispositivo y fecha:

- Arranque en frío ≤ 2,5 s en Android 14 modesto y ≤ 2,0 s en Android 17; respuesta a contenido local ≤ 300 ms.
- Memoria estable y acotada; objetivo orientativo de RSS ≤ 150 MB en el dispositivo modesto y APK release ≤ 20 MB cuando exista producto completo. No usar listas, bitmaps o cachés ilimitadas.
- Sin consultas de base en el hilo principal; consultas típicas de pantalla ≤ 16 ms, paginación por clave y sin N+1.
- Sin polling ni workers permanentes; el trabajo diferido persistente se delega a WorkManager solo cuando corresponde. Un fallo de datos no debe dejar estados parciales.
- Revisar los presupuestos tras la primera medición real; hasta entonces son objetivos, no resultados.

## Ganadería bovina

Las existencias bovinas son un dato derivado del historial inmutable de operaciones y asientos por sector y
categoría, sin contadores persistidos. Las categorías tienen identidad string estable y las operaciones distinguen
carga inicial, incorporación, traslado, reclasificación, mortandad y ajuste compensatorio enlazado. La carga inicial
solo aplica en sectores sin historial previo; un traslado recibido antes deja conocimiento parcial que se incorpora o
concilia por recuento, sin duplicar animales. La validación de secuencia rechaza saldos negativos históricos o
actuales y fechas futuras; la densidad `Cabezas/ha` es reactiva y usa solo superficies geodésicas vigentes de sectores
ganaderos. En un campo exclusivamente ganadero, con perímetro confirmado y sin sectores activos, la carga inicial o el
traslado crean «Campo completo» marcado con `wholeField` y sus asientos en una sola transacción, con el mismo recibo
de operación. Una confirmación desactualizada no crea el sector. Ver [ADR 0018](adr/0018-livestock-ledger-model.md).
