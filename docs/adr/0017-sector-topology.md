# ADR 0017 — Topología de sectores y medición geodésica

- **Estado:** Aceptado para la validación geométrica de sectores.
- **Decisión:** Usar `jts-core` 1.20.0 en `:core:domain` para validar polígonos con huecos, componentes disjuntos,
  contención e intersección de interiores. Los tipos públicos solo exponen coordenadas WGS84. Las pruebas de validez
  y relación son adimensionales: usan los segmentos rectos de longitud/latitud del
  [ADR 0014](0014-field-boundary-editor.md), sin proyección métrica, redondeo ni grilla de ajuste. No se usan para
  calcular distancias, superficies o tolerancias de captura. Se agregan nodos existentes con incidencia decimal exacta
  solo a las copias de comparación, para que dos aristas oblicuas compartidas coincidan sin mover sus coordenadas.
  Cuando la intersección cae entre dos números representables, también se admite la coordenada cuya celda de
  representación contiene exactamente la intersección sobre el eje dominante. No se aplica una tolerancia espacial
  ni se cambian coordenadas almacenadas; el resultado del recorte se vuelve a validar contra el perímetro y sus vecinos.
  Se usa `RelateOp`: la alternativa `RelateNG` de esta versión falla bajo ART. Se admite el alias `+180°` de
  `−180°`, pero no se amplía el soporte a cruces del antimeridiano.
- **Medición:** GeographicLib evalúa cada anillo por separado. Se suman las áreas de los contornos y se restan las de
  los huecos sin redondear cada componente. Una partición debe conservar la topología; al medir, insertar nodos en
  una arista recta del mapa puede cambiar su representación geodésica. No se modifica el perímetro persistido ni se
  corrigen hectáreas para esconder esa diferencia.
- **Exclusión:** La vista previa geométrica aplica diferencia flotante a un recorte contenido. Verifica que el
  remanente y el recorte no se superpongan y reconstruyan la superficie original. No inventa vértices ni admite que
  esta operación elimine toda la geometría del sector: ese caso requiere una eliminación explícita.
- **División:** La guía abierta debe conectar con el límite en ambos extremos. En superficies cóncavas solo la
  parte interior de la guía participa; la operación puede generar más de dos piezas. La vista previa rechaza
  conexiones ambiguas, nodos no confirmados y resultados que no reconstruyen la superficie original.
- **Límite compartido:** Solo se previsualiza la edición coordinada de una frontera simple entre dos sectores
  contiguos, identificada por ambos extremos exactos. El reemplazo permanece dentro de su unión sin tocar su
  contorno exterior; las piezas se asignan por cobertura original, no por orden. Los casos no demostrables se
  rechazan y las demás entidades no se modifican.
- **Distribución:** La región sin clasificar se calcula restando la unión de los sectores; no es un sector editable
  ni está sujeta a su límite de vértices. Un remanente sin medición no se muestra como cero. Los porcentajes usan
  la superficie cartográfica, no la declarada, y el redondeo solo se aplica al presentar.
- **Motivo y costo:** [JTS](https://github.com/locationtech/jts/releases/tag/1.20.0) ofrece predicados robustos,
  polígonos con huecos y multipolígonos sin dependencias de ejecución adicionales. Se prefiere a extender el algoritmo
  simple del perímetro o sumar un SDK GIS. El APK debug aumentó 1,06 MB (1,28 %) en un empaquetado limpio. Se usa la
  licencia EDL 1.0 incluida en el APK y verificación estricta por SHA-256 según [ADR 0010](0010-dependency-management.md).
- **Consecuencias:** No se usan las clases auxiliares AWT/GML ni se acopla la UI al motor. Las operaciones de edición
  no deben alterar datos al resolver incertidumbre numérica. La validación en escritorio y la compilación del APK no
  sustituyen las pruebas de ejecución, tiempos de arrastre y conservación de datos en Android.
