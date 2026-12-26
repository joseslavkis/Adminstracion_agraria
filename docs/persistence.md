# Persistencia, migraciones y recuperación

SQLite local con Room es la decisión de arquitectura ([ADR 0003](adr/0003-sqlite-room.md)), no una implementación.
En `main`, `:core:data` no tiene entidades, DAOs, esquemas exportados ni migraciones. Tampoco hay importación, copias
ni restauración. Las secciones siguientes definen sus requisitos; la compuerta de datos reales sigue cerrada.

## Modelo relacional e integridad

- Modelar entidades normalizadas (mínimo tercera forma); los contadores agregados solo son proyecciones reconstruibles, nunca fuentes de verdad. No sustituir registros relacionales por JSON.
- Claves primarias estables generadas por la aplicación. Identificadores legados se conservan aparte con unicidad `(source_system, external_id)`.
- Activar foreign keys en cada conexión y declarar `ON DELETE`: `RESTRICT` para ledgers, finanzas, adjuntos y auditoría; `CASCADE` solo en hijos propietarios de borradores, nunca sobre registros contabilizados.
- `NOT NULL`, `UNIQUE`, `CHECK` y foreign keys viven en el esquema además de la validación de dominio. Enums como texto restringido; booleanos `0/1` con `CHECK`; nunca `REAL` para importes ni cantidades.
- Índices justificados por consultas medidas: claves foráneas, filtros frecuentes y replay de stock por campo/categoría/fecha/ID. Paginar historiales por clave ordenada, no offsets. Mapear filas a dominio cuando cambie la forma.

## Dinero, cantidades y tiempo

- Importes como enteros de 64 bits en unidades mínimas (minor units) + código ISO 4217; el código define el exponente. No asumir dos decimales ni sumar monedas distintas.
- Cálculos exactos; redondear una sola vez en el límite de negocio con `HALF_EVEN` salvo regla explícita. Sumar importes ya redondeados, asignar remanentes de forma determinista y registrarlos.
- ARS y USD son saldos separados. Una conversión requiere tasa almacenada, fuente y fecha efectiva; nunca usar una tasa implícita o recordada.
- Cantidades como enteros de escala fija con unidad y escala explícitas; registrar conversiones. Cabezas de ganado son enteros; validar rango antes de escalar o sumar.
- Instantes en época UTC (ms); fechas de negocio ISO `YYYY-MM-DD` con zona IANA cuando importe. Separar `effective_at`/`effective_date` de `recorded_at`; ordenar replay por fecha efectiva y desempate estable (secuencia/ID). No persistir strings localizados.

## Transacciones, borrado y stock

- Toda operación multi-fila o que cambie invariantes corre en una transacción; no hacer I/O de archivos, SAF o red dentro de ella. Usar claves de idempotencia únicas: un reintento devuelve el resultado existente; mismo ID con payload distinto es conflicto.
- Filas de stock, finanzas y auditoría son inmutables: se corrigen con reversiones o asientos compensatorios enlazados, nunca editando o borrando el original.
- Adjuntos: referencia relativa, tamaño, MIME y SHA-256 en base; archivo en almacenamiento privado. Borrado en dos fases: tombstone transaccional, borrar archivo, limpiar tombstone; al arrancar recuperar borrados interrumpidos u huérfanos sin referencias confirmadas.
- **Ledger de stock:** única fuente de verdad append-only. Opening stock es un movimiento de apertura con fecha, cantidad, unidad, ubicación/lote y procedencia; no hay contador mutable como verdad. Tipos: apertura, ingreso, egreso, transferencia fuera/dentro, reclasificación, ajuste y corrección/reversión.
- Replay por orden efectivo: saldo a una fecha = apertura + movimientos hasta esa fecha. **Ningún prefijo puede quedar negativo**, incluso al insertar movimientos retroactivos; al escribir, revalidar desde el primer punto afectado. Una transferencia crea par enlazado en una transacción con `transfer_id` e idempotencia única; nunca media transferencia ni doble par. Reclasificación conserva cantidad total y base de costo cuando corresponda.
- **Sin doble finanzas:** cada movimiento de stock genera como máximo un posting financiero activo por regla/cuenta, garantizado con clave única `(source_type, source_id, rule/account)`. Replays, proyecciones y correcciones no duplican postings; usan asientos compensatorios.

## Migraciones

- Esquemas exportados por Room en `core/data/schemas`; cada versión publicada es inmutable y append-only. Una corrección se hace con nueva versión + migración, nunca editando el JSON histórico.
- Migraciones manuales explícitas y deterministas, sin I/O ni interacción. Se ejecutan en transacción y fallan completas si un paso falla. Antes de abrir una base existente, verificar su versión de esquema sin migrar.
- Para cambios sensibles (reconstrucción de stock, conversión monetaria), exigir copia verificada previa de la generación anterior y adjuntos. Si falla la actualización: preservar datos y códigos de diagnóstico, ofrecer reintento o restauración validada; nunca downgrade automático.
- Probar desde cada versión soportada con `MigrationTestHelper` (o equivalente), comparar esquema final y datos transformados; una instalación limpia debe coincidir con la migración. Probar casos vacíos, redondeo, monedas, fechas retroactivas e interrupción.
- Prohibido en producción: `fallbackToDestructiveMigration`, `deleteDatabase`, borrar/recrear tablas o reiniciar automáticamente ante error. Versiones más nuevas de lo que entiende la app se rechazan en escritura y se explican.
- versionCode, versionName SemVer y versión de esquema Room son identificadores independientes; documentar su correspondencia en cada release. La lógica de migración nunca lee versionName.

## Importación desde el sistema anterior

Si se autoriza la importación, el proceso debe ser controlado, transaccional, reversible e idempotente:

1. Extraer solo de una exportación aprobada, nunca de datos personales ni de una base activa copiada ingenuamente. Registrar manifiesto, esquema, conteos y SHA-256.
2. Cargar en staging aislado con filas crudas y procedencia; no escribir directo en la base viva ni descartar filas silenciosamente.
3. Aplicar mapeo versionado de campos/relaciones, incluyendo referencias sueltas de agenda (`resolved`, `unresolved`, `rejected`). Cada fila termina mapeada o rechazada con motivo.
4. Validar antes de activar: conteos, saldos por moneda, replay de stock sin negativos, duplicados, relaciones e invariantes. Diferencias entre contadores, transacciones y snapshots del sistema anterior se reportan; no se promedian, ocultan ni inventan movimientos. Aprobar explícitamente excepciones.
5. Activar por lotes idempotentes con checkpoint y snapshot previo; registrar manifiesto, ejecución, versión de mapeo, aprobador y resultado. Reintentar un manifiesto completo es no-op; duplicados se rechazan, no se insertan dos veces.
6. Preservar evidencia cruda para auditoría; correcciones posteriores usan entradas compensatorias enlazadas. ARS y USD no se convierten sin tasa documentada.

## Backups y recuperación

- **Consistencia WAL:** nunca copiar un `.db` activo solo; `-wal` contiene transacciones confirmadas y `-shm` es el índice. No borrar ni editar esos archivos; cerrar/checkpoint limpio o crear snapshot con `VACUUM INTO`/SQLite Online Backup API en versión probada. Verificar `PRAGMA integrity_check`, `foreign_key_check`, esquema y adjuntos antes de empaquetar.
- **Contenido:** un archivo portable con manifiesto versionado, snapshot SQLite y todos los adjuntos referenciados con ruta relativa, tamaño, MIME y SHA-256. Si falta o no coincide un adjunto, fallar el backup; nunca omitirlo silenciosamente. Verificar checksums después de escribir y antes de restaurar.
- **Cifrado y destino:** cifrado autenticado AEAD con biblioteca reconocida; clave derivada de frase de recuperación del usuario con KDF salado y costoso, sin guardar la frase. No depender solo de Android Keystore porque las claves se pierden al desinstalar, resetear o cambiar de dispositivo. Destino elegido por el usuario vía SAF (almacenamiento externo/proveedor), sin permiso amplio ni sincronización implícita.
- **Copias periódicas opcionales:** trabajo diferido único con permiso SAF persistido y cadencia elegida; clave aleatoria envuelta para recuperación portátil y copia local para uso desatendido. Mostrar última fecha verificada, estado vencido/reintento y fallo; un proveedor offline o local no garantiza copia remota.
- **Retención:** conservar por defecto los 3 últimos backups verificados y el más reciente anterior a migración/importación; nunca borrar el último verificable. Podar solo tras verificar el nuevo; un fallo conserva todo. El usuario puede exportar/borrar por SAF.
- **Restauración:** copiar a staging privado, autenticar/descifrar y verificar manifiesto antes de extraer; verificar espacio, integridad, claves foráneas, versión de esquema, checksums de adjuntos e invariantes de dominio. Una versión más nueva o desconocida se rechaza y nunca se resetea la base viva.
- **Rollback:** bloquear escritores, conservar generación anterior, construir nueva generación en directorio privado y cambiar un único puntero de generación de forma atómica; ante duda, marcar recuperación pendiente y revalidar o volver atrás al iniciar. SAF no garantiza rename atómico: usar destino nuevo por exportación y descartar archivos incompletos.
- **Compuerta de datos reales:** no admitir datos reales hasta realizar y registrar un simulacro en dispositivo limpio con Keystore vacío: crear backup, rechazar frase incorrecta/archivo corrupto/truncado, restaurar adjuntos y base, verificar invariantes, interrumpir restauración y comprobar rollback, y migrar una copia previa. Hasta entonces la app no debe aceptar datos valiosos.
