# ADR 0018 — Ledger inmutable de existencias bovinas por sector

- **Estado:** Aceptado para la gestión ganadera bovina de 1.0.0.
- **Contexto:** El productor registra existencias por potrero y categoría, con traslados entre sectores o campos,
  reclasificaciones, mortandad y correcciones de recuento, sin conexión y durante años. Hacen falta integridad
  transaccional, cero conocido distinto de no registrado, compensaciones enlazadas y cálculo reactivo de Cabezas/ha
  sin convertir la app en un ERP ni en un motor genérico de event sourcing.
- **Decisión:** La fuente de verdad es un libro mayor inmutable en Room de cabeceras de operación y asientos con
  signo por `(sector, categoría)`. Las existencias y sus series históricas se derivan de esos asientos; no se persisten
  saldos ni densidades. Las categorías usan identificadores string estables (`vacas`, `vaquillonas`, `novillos`,
  `novillitos`, `terneros`, `terneras`, `toros`), nunca texto visible ni ordinal. La carga inicial registra las siete
  categorías explícitamente (incluido `0` como asiento inicial de valor cero) y solo cuando el sector no tiene
  movimientos previos. Si un traslado llega antes, el sector queda con conocimiento parcial (`hasBaseline=false`):
  no se asume vacío ni admite otra carga inicial que duplique; las incorporaciones suman y el recuento físico ajusta
  por diferencia. Los traslados internos/externos y las reclasificaciones emiten asientos positivos y negativos en una
  única operación atómica con suma neta cero. Las correcciones no editan historial: agregan asientos `ADJUSTMENT`,
  opcionalmente vinculados por `correctsOperationId`. Un replay ordenado por `(effectiveOn, sequenceOrder)` rechaza
  operaciones retroactivas que dejen algún saldo intermedio o actual en negativo, y se rechazan fechas efectivas
  futuras. La densidad Cabezas/ha divide las cabezas derivadas por la suma de superficies geodésicas vigentes de
  sectores activos de clasificación `LIVESTOCK`, sin usar hectáreas declaradas ni promediar densidades.
- **Consecuencias:** No hay compraventas, nacimientos, costos ni identificación individual. La modificación de
  geometría que conserva identidad y clasificación conserva animales y actualiza la superficie del denominador por
  Flow. `field_sectors.archived` retira un sector de la operación conservando identidad, nombre, clasificación,
  geometría e historial: queda fuera de los sectores activos, destinos de traslado, superficies activas y Cabezas/ha,
  y ningún movimiento nuevo puede tocarlo; los historiales consolidados conservan sus asientos. Eliminar, archivar o
  reclasificar un sector con animales vivos se rechaza; con historial y sin cabezas, retirarlo lo archiva en lugar de
  borrarlo. Las reglas viven en la transacción de persistencia, junto con el recibo de idempotencia por identificador
  de operación. Ver [arquitectura](../architecture.md) y [AGENTS](../../AGENTS.md).
