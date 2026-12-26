# Roadmap y dominios previstos

## Estado

| Estado | Alcance |
|---|---|
| Integrado en `main` | Fase 0: estructura modular, build, verificación y workflow manual para generar artefactos de release. |
| En desarrollo, fuera de `main` | Identidad Tinta y shell con `Inicio`; automatización de publicación y detección de actualizaciones. No equivalen a fases completas ni a un canal productivo. |
| Previsto | Campos, persistencia Room, recuperación e instalación de actualizaciones desde la app. No hay esquemas ni operaciones de negocio integradas. |

Cada fase requiere autorización, dependencias satisfechas y revisión de salida. Para datos reales, primero superar la
[compuerta de recuperación](persistence.md#backups-y-recuperación).

## Fases

| Fase | Objetivo y entregable | Depende de | Criterio de salida / evidencia |
|---|---|---|---|
| 0 | Fundaciones: módulos, build, calidad, documentación y verificación | Revisión del sistema anterior y rango de dispositivos | Wrapper, dependencias estrictas, compilación/JVM checks, Lint y APK debug; documentar bloqueos |
| 1 | Persistencia SQLite/Room, transacciones, esquema exportado, recuperación | 0 y política de esquema | Rollback e integridad en emulador/dispositivo, backups legibles y restaurables |
| 2 | Shell de aplicación, navegación accesible, composición manual y gestión de copias | 1 y validación con usuario | TalkBack, escala 200 %, proceso muerto, rotación, permisos y restore drill |
| 3 | Campos y lluvias | 1–2 y compuerta de recuperación | Captura local sobrevive reinicio; fechas, unidades, duplicados y archivo correctos |
| 4 | Ganadería: movimientos, categorías, historial y stock | 3 y stock inicial validado | Replay sin negativos, carreras, transferencias atómicas, reversión y fallo entre pasos |
| 5 | Finanzas: ingresos, egresos, monedas, tasas y cuentas | 4 y política contable | Un evento económico se registra una vez, conserva moneda original y redondeo |
| 6 | Agenda, recordatorios y notificaciones locales | 5 y referencias estables | Tareas útiles sin permiso/notificación; reinicio, zona horaria y corrección |
| 7 | Agricultura y maquinaria | 3, 5, 6 | Insumos, campañas, horas/costos conciliados; conversiones y bordes de campaña |
| 8 | Documentos y reportes | 1, 5, 7 y adjuntos | Adjuntos restaurados, reportes conciliados, exportación privada y bajo espacio |
| 9 | Integraciones opcionales: clima, cotizaciones y OCR local | 5, 8 y proveedor aprobado | Núcleo offline intacto; dato obsoleto/ausente, cancelación, resultado inválido y confirmación humana |
| 10 | Endurecimiento productivo | Todas las anteriores | Importación conciliada, upgrade con versiones salteadas, seguridad, rendimiento, accesibilidad y validación en dispositivo real |

## Dominios funcionales previstos

Ninguno está implementado en `main`. Los límites son orientativos hasta validarlos con el productor y las reglas del sistema anterior.

| Dominio | Responsabilidad y datos | Límites e integraciones |
|---|---|---|
| Campos | Establecimientos, lotes, superficies, coordenadas y uso del suelo | Los contadores de stock no son del dominio; comparten IDs con ganadería/agricultura/lluvias |
| Ganadería | Categorías, nacimientos, compras, ventas, muertes, traslados, reclasificaciones, pesajes y sanidad | Movimientos atómicos y trazables; no administra saldos financieros ni agenda directamente |
| Agricultura | Campañas, cultivos, siembra, cosecha, insumos, aplicaciones, rindes y costos productivos | Consume lotes y maquinaria; costos se integran con finanzas sin ledger paralelo |
| Lluvias | Precipitaciones por campo, acumulados, series e históricos | Dato medido del usuario; no se sustituye por pronóstico |
| Clima | Pronóstico, alertas y datos descargados opcionales | Solo enriquecimiento cacheado con frescura; nunca bloquea tareas locales ni edita lluvia medida |
| Finanzas | Ingresos, egresos, monedas, tasas, cuentas pendientes, costos y rentabilidad | Conserva moneda/tasa/fecha; cálculos sobre asientos aprobados; no modifica stock automáticamente |
| Maquinaria | Equipos, horas, combustible, mantenimiento y reparaciones | Costos se integran en finanzas; no duplica asientos |
| Agenda | Tareas, eventos, recordatorios y vencimientos | Referencias a origen; completar tarea no modifica el evento origen |
| Documentos | Facturas, comprobantes, fotos y adjuntos | Archivos privados con metadatos y hash; OCR futuro solo propone y requiere confirmación |
| Reportes | Estadísticas, balances, exportaciones y reportes productivos | Solo lectura/proyección; exportación elegida por usuario; no es fuente de verdad |
| Ajustes | Preferencias, accesibilidad y administración de datos | No administra persistencia ni secretos de otros dominios |
| Copias y recuperación | Capacidad transversal de snapshot, exportación, restauración y verificación | No es dominio de negocio ni sincronización; ver políticas en persistencia |

## Evidencia del sistema anterior

Referencia de solo lectura: [agro @6753f98](https://github.com/joseslavkis/agro/tree/6753f983d43aa0636bd445e0856b9e9916df603c). Observaciones de código, no de datos reales:

- `FieldService`/`Field` mantienen contadores de stock y superficies; altas y ediciones tienen caminos distintos. La app nueva separa inventario inicial de metadatos y no descarta correcciones silenciosamente.
- `LivestockTransactionService` valida cantidades positivas y stock suficiente, pero también convive con `LivestockHistory` y snapshots. El ledger append-only y el replay por fecha reemplazan esas representaciones; no inventar movimientos faltantes.
- Agenda se escribe en transacciones independientes desde ganadería/gastos y usa referencias escalares a campos; la importación debe resolver referencias con evidencia o dejarlas en revisión.
- El cálculo financiero se repite entre frontend, servicios y tasas ARS/USD con redondeos y tasas provistas por el cliente. La nueva app conserva moneda, tasa y fecha, centraliza redondeo y no confía en totales duplicados.
- `InvoiceScanService` combina reconocimiento y extracción con credenciales del servidor; OCR/IA no forman parte de la base ni de esta fase. No copiar credenciales ni lógica de proveedor.
- El sistema anterior usa JWT, cuentas e invitaciones. La app nueva es de uso individual: no hay login, backend, sincronización ni colaboración.

Ver archivos y líneas citadas en el historial Git de la Fase 0; esta sección resume las consecuencias vigentes.
