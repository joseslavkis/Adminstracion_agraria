# ADR 0014 — Editor cartográfico con MapLibre y mapa base de referencia

- **Estado:** Aceptado (2026-12-29). Integra la edición visual del perímetro opcional de Campos.
- **Contexto:** El núcleo geodésico y Room v2 ya permiten validar, medir y persistir perímetros WGS84 opcionales. Falta
  una interfaz usable para dibujar, ajustar e importar geometrías sin acoplar el dominio a un SDK ni dar por definitivo
  un proveedor de imágenes; la compuerta de recuperación de datos sigue pendiente y no se habilitan datos productivos.
- **Decisión:** Usar MapLibre Native Android OpenGL 13.8.1 solo en `:app`, con una pantalla dedicada que mantiene un
  único `MapView` mientras está activo y lo destruye al salir. El mapa base es una capa raster HTTPS de OpenStreetMap
  con atribución visible y enlace a su licencia, sin precarga ni descarga masiva, desactivable y reemplazable por otro
  proveedor en un único estilo aislado. La app sigue funcionando sin red para dibujar, importar KML/GeoJSON por SAF y
  medir con GeographicLib; MapLibre no calcula superficies ni define el modelo. Se retiran del manifiesto los permisos
  de ubicación y Wi-Fi que aporta el AAR; se conserva `ACCESS_NETWORK_STATE` para su conectividad y no se agregan
  permisos de ubicación, geocoder ni almacenamiento compartido. GeoARBA, Sentinel-2 e IGN permanecen como evidencia de
  investigación hasta que se apruebe su integración operativa y legal.
- **Motivo:** Continuidad con el prototipo técnico aprobado, licencia BSD-2 del motor, posibilidad de trabajar sin
  conexión y separación estricta entre referencia visual, edición y medición. La importación acotada por SAF permite
  incorporar archivos propios sin backend ni librería GIS nueva.
- **Consecuencias:** El APK universal crece alrededor de 44 MB adicionales (librerías nativas de cuatro ABI) y la
  pantalla suma memoria del motor; se debe validar en hardware físico y evaluar distribución si molesta. Las consultas
  de teselas revelan IP y zona consultada al proveedor del mapa base, nunca los vértices ni el nombre del campo. La
  atribución, disponibilidad y términos del proveedor de referencia deben revisarse antes de escalar cobertura o
  cambiar de fuente; las mediciones son orientativas y no constituyen mensura. Copias, restauración y datos reales
  siguen bloqueados por la compuerta vigente.
