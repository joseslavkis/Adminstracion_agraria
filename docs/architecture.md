# Arquitectura

Agro Mobile es una aplicación Android nativa, local-first y de uso individual. La Fase 0 fija límites y decisiones: no contiene código de aplicación, UI, base de datos ni pruebas funcionales. La fuente de verdad es el dispositivo; no hay backend, autenticación ni sincronización (ADR 0001).

## Módulos y dependencias

```text
:app ──▶ :core:domain
  │ └──▶ :core:data ──▶ :core:domain
  └────▶ :core:designsystem
```

| Módulo | Responsabilidad | Puede depender de |
|---|---|---|
| `:app` | Aplicación, composición de dependencias, navegación futura y adaptadores de entrada | `:core:domain`, `:core:data`, `:core:designsystem` |
| `:core:domain` | Entidades, reglas, casos de uso y contratos en Kotlin JVM puro, sin Android | Nada (Kotlin stdlib) |
| `:core:data` | Implementaciones de persistencia e integraciones, mappers y DAOs Room futuros | `:core:domain` |
| `:core:designsystem` | Tokens y componentes visuales reutilizables, independientes del dominio | Nada del núcleo |

Reglas:

- Las dependencias apuntan hacia el dominio. `:core:domain` nunca importa Android, Room, Compose ni infraestructura; `:core:data` nunca filtra tipos de persistencia; `:core:designsystem` no conoce dominio, datos ni reglas de negocio.
- `:app` es la única raíz de composición que conoce implementaciones concretas y las conecta con contratos del dominio mediante inyección manual por constructores. La presentación futura recibe casos de uso/contratos y StateFlow, nunca DAOs.
- No hay ciclos, servidores internos, autenticación remota ni capas que solo deleguen. La aplicación corre en un único proceso Android.
- Dividir un módulo solo cuando exista responsabilidad acotada, contrato explícito, consumidores o cambios independientes y beneficio mesurable de build, testing o propiedad. Fusionar si tiene un solo consumidor, contrato trivial o edición cruzada constante. No anticipar módulos por funcionalidades futuras.

Decisiones relacionadas: [ADR 0004](adr/0004-modular-monolith.md) y [ADR 0010](adr/0010-dependency-management.md).

## Offline-first

- La base SQLite local es la fuente de verdad. Registrar, leer, corregir y consultar datos centrales funciona sin conexión, sin cuenta y sin servidor.
- Nunca inventar historial ni movimientos faltantes. Los traslados entre dispositivos son manuales mediante backups/exportaciones validados (ADR 0003); no existe sincronización automática.
- Datos remotos opcionales (clima, cotizaciones) son enriquecimiento: se cachean con timestamp UTC, fuente y versión; tienen TTL, timeout de lectura, reintentos acotados y estados explícitos `vigente`, `obsoleto` y `ausente`. Un fallo de red no bloquea tareas locales ni sobrescribe datos del usuario.
- La interfaz futura debe mostrar la antigüedad del dato remoto y permitir reintento manual; no hacer polling ni trabajo de red en segundo plano no solicitado.

## Integraciones y servicios futuros

No hay integraciones implementadas en Fase 0. Las capacidades externas o reemplazables se incorporan cuando existe un caso de uso real, mediante contratos propiedad del dominio e implementaciones en datos/app:

- Ejecución local y asíncrona cuando la capacidad lo permita (OCR, procesamiento de imágenes, reportes, exportación), con cancelación y errores explícitos.
- OCR futuro separa reconocimiento de texto, interpretación semántica y confirmación humana; ninguna interpretación o resultado de OCR se persiste como registro financiero sin revisión del usuario. No se instalan motores, modelos ni dependencias en Fase 0.
- Importación, exportación, backup, notificaciones y fuentes de cotizaciones/clima siguen el mismo patrón: contrato interno, resultado observable, timeout/fallo definido, sin llamadas HTTP internas ni servidor auxiliar.

## Rendimiento y recursos

No existen mediciones todavía. Las metas iniciales son presupuestos a validar con builds release-like, datos sintéticos y Macrobenchmark en un dispositivo Android 14 modesto y un Android 17 físico; se reportan junto con método, dispositivo y fecha:

- Arranque en frío ≤ 2,5 s en Android 14 modesto y ≤ 2,0 s en Android 17; respuesta a contenido local ≤ 300 ms.
- Memoria estable y acotada; objetivo orientativo de RSS ≤ 150 MB en el dispositivo modesto y APK release ≤ 20 MB cuando exista producto completo. No usar listas, bitmaps o cachés ilimitadas.
- Sin consultas de base en el hilo principal; consultas típicas de pantalla ≤ 16 ms, paginación por clave y sin N+1.
- Sin polling ni workers permanentes; trabajo diferido solo cuando sea imprescindible. Un fallo de datos no debe dejar estados parciales.
- Revisar los presupuestos tras la primera medición real; hasta entonces son objetivos, no resultados.

## Límites actuales

- La compatibilidad con dispositivos solo está definida por `minSdk 34`, `compileSdk/targetSdk 37`; no hay validación en hardware.
- Fase 0 no incorpora Room, KSP, Compose, WorkManager, OCR ni networking; ver compatibilidad y versiones candidatas en [desarrollo](development.md).
- No existe autenticación local (PIN/biometría) ni formato de backup implementado; su diseño está en [persistencia](persistence.md).
