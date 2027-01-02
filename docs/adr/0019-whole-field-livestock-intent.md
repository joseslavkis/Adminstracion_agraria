# ADR 0019 — Intención explícita de campo completo ganadero

- **Estado:** Aceptado para la simplificación territorial y ganadera de 1.1.0.
- **Contexto:** Un campo exclusivamente ganadero puede usar todo su perímetro como ubicación ganadera sin dibujar un
  sector manual. Si el perímetro cambia después de registrar hacienda, hay que distinguir ese sector explícito de
  cualquier sector que solo coincida en geometría, conservar identidad e historial sin inventar versionado de
  geometrías y evitar que un cambio concurrente ajuste datos con un consentimiento vencido.
- **Decisión:** `field_sectors.wholeField` (`INTEGER NOT NULL DEFAULT 0`, migración `6 → 7`) marca qué sector expresa
  la intención explícita de usar el campo completo; la creación de «Campo completo» lo activa, las altas manuales lo
  dejan en falso y el dominio admite a lo sumo un sector activo `wholeField` por campo, archivado aparte. Ante un
  cambio de perímetro que invalidaría sectores activos, si existe exactamente un sector activo `LIVESTOCK`
  coincidente geométricamente con el perímetro anterior (comparación con la igualdad normalizada de `SectorGeometry`),
  el dominio ofrece un ajuste consentido solo si reemplazar su geometría por el nuevo perímetro deja válido todo el
  conjunto activo contra el campo propuesto. La presentación pide confirmación explícita; al confirmar, una capacidad
  opcional del repositorio actualiza en una única transacción el perímetro (y los valores del formulario cuando
  corresponde) y la geometría del sector, exigiendo como precondición el perímetro anterior y la identidad del sector.
  Un estado vencido se rechaza con `CONFLICT`, un conjunto incompatible con `INCOMPATIBLE_SECTORS` y el reintento de
  una operación ya confirmada devuelve el campo almacenado sin reescribir marcas de tiempo. El ajuste conserva
  identidad, fecha de creación, nombre, clasificación, `wholeField`, historial y existencias; las densidades se siguen
  derivando de las superficies vigentes con las fórmulas existentes. Cancelar conserva el rechazo y no escribe.
- **Consecuencias:** No se agrega versionado histórico de geometrías ni ajuste automático de sectores. Un sector
  manual que coincide con el perímetro nunca se ofrece para ajuste; un sector archivado o reclasificado tampoco.
  El borrado, la división, la edición y el archivo siguen las reglas de [ADR 0017](0017-sector-topology.md) y
  [ADR 0018](0018-livestock-ledger-model.md). Ver [arquitectura](../architecture.md) y [AGENTS](../../AGENTS.md).
