# ADR 0014 — Editor cartográfico con MapLibre, satélite híbrido y OpenStreetMap

- **Estado:** Aceptado (2026-12-29). Integra la edición visual del perímetro opcional de Campos.
- **Contexto:** El núcleo geodésico y Room v2 ya permiten validar, medir y persistir perímetros WGS84 opcionales. Falta
  una interfaz usable para dibujar, ajustar e importar geometrías sin acoplar el dominio a un SDK ni dar por definitivo
  un proveedor de imágenes; la compuerta de recuperación de datos sigue pendiente y no se habilitan datos productivos.
- **Decisión:** Usar MapLibre Native Android OpenGL 13.8.1 solo en `:app`, con una pantalla dedicada que mantiene un
  único `MapView` mientras está activo y lo destruye al salir. El estilo aislado ofrece tres capas de fondo: satélite
  híbrido de Google como predeterminada mediante la URL autorizada
  `https://mt1.google.com/vt/lyrs=y&x={x}&y={y}&z={z}`, OpenStreetMap como alternativa y sin mapa de fondo. Al cambiar
  de capa se reemplaza solo el estilo sobre el mismo `MapView`, conservando cámara, zoom, selección, historial y
  borrador; cada estilo contiene únicamente la fuente raster de la capa activa, la precarga está desactivada y la
  fuente de Google se marca `volatile` para no almacenarse en la caché del motor mientras OpenStreetMap conserva su
  caché normal. No hay paquetes offline, descargas masivas, credenciales ni mecanismos para eludir restricciones si el
  endpoint deja de responder. La atribución visible muestra `Imágenes © Google` para la capa satelital y conserva
  `Mapa © OpenStreetMap` con enlace a su licencia para la cartográfica. La app sigue funcionando sin red para dibujar,
  importar KML/GeoJSON por SAF y medir con GeographicLib; MapLibre no calcula superficies ni define el modelo. Se
  retiran del manifiesto los permisos de ubicación y Wi-Fi que aporta el AAR; se conserva `ACCESS_NETWORK_STATE` para su
  conectividad y no se agregan permisos de ubicación, geocoder ni almacenamiento compartido. Con la conectividad sin
  validar se omite la fuente raster de la capa activa, se muestra un aviso sin conexión y el borrador sigue disponible;
  un fallo del proveedor solo se indica cuando MapLibre informa un error de carga de teselas o del mapa. GeoARBA,
  Sentinel-2 e IGN permanecen como evidencia de investigación hasta que se apruebe su integración operativa y legal.
  La edición admite perímetros abiertos sin cerrar previamente: la topología explícita distingue polilínea de anillo y
  centraliza los segmentos válidos para hit testing, inserción, selección y dibujo. Las fuentes GeoJSON separan relleno
  (`Polygon`), contorno (`LineString`) y vértices (`MultiPoint`) para que cada capa reciba una única geometría; la
  validación provisional del arrastre y la estimación de cierre se calculan fuera del hilo principal con descarte por
  versión.
- **Motivo:** Continuidad con el prototipo técnico aprobado, licencia BSD-2 del motor, posibilidad de trabajar sin
  conexión y separación estricta entre referencia visual, edición y medición. La fuente satelital híbrida autorizada
  permite ver el terreno del campo como protagonista y OpenStreetMap conserva una alternativa cartográfica de
  referencia; la capa sin fondo permite trabajar solo con el perímetro. La importación acotada por SAF permite
  incorporar archivos propios sin backend ni librería GIS nueva.
- **Consecuencias:** El APK universal crece alrededor de 44 MB adicionales (librerías nativas de cuatro ABI) y la
  pantalla suma memoria del motor; se debe validar en hardware físico y evaluar distribución si molesta. Las consultas
  de teselas revelan IP y zona consultada al proveedor de la capa activa, nunca los vértices ni el nombre del campo. La
  atribución, disponibilidad y términos de cada proveedor deben revisarse antes de escalar cobertura o cambiar de
  fuente; las mediciones son orientativas y no constituyen mensura. Copias, restauración y datos reales siguen
  bloqueados por la compuerta vigente.
