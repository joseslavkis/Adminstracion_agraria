# ADR 0015 — Comprobación persistente de actualizaciones con WorkManager

- **Estado:** Aceptado (2026-12-29). Integra la planificación persistente de actualizaciones.
- **Contexto:** La comprobación al abrir no alcanza cuando el proceso no está activo, el dispositivo se reinicia o el
  usuario vuelve a tener Internet. Hace falta ejecución diferida confiable sin backend, servicios permanentes ni
  polling, conservando la política, la persistencia y los avisos existentes.
- **Decisión:** Incorporar AndroidX WorkManager 2.12.0 solo en `:app` con un `CoroutineWorker`; trabajo periódico único
  cada dos horas con `KEEP`, comprobación única al abrir y trabajo único por instante de reintento, todos con
  `NetworkType.CONNECTED` y validación adicional de Internet en el worker. `UpdateCheckPolicy` sigue siendo la única
  fuente del cooldown y del backoff persistido; el worker no usa el backoff de WorkManager para errores de GitHub.
  `UpdateRuntime` separa el grafo de actualizaciones de Room y de la Activity; `UpdateMonitor` y `UpdateAlerts` se
  reutilizan y procesan la oferta de forma síncrona antes de terminar el trabajo. Se retiran del manifiesto fusionado
  el servicio/permiso de primer plano y el receptor de diagnóstico aportados por el AAR.
- **Motivo:** WorkManager administra persistencia, restricciones de red y reprogramación de Android sin un segundo
  sistema de actualizaciones; la ejecución sigue sin depender de una pantalla ni de MapLibre y el modo avión no bloquea
  el trabajo local.
- **Consecuencias:** El APK incorpora WorkManager y sus transitivas (incluido su propio SQLite/Room interno y permisos
  internos de red, wake lock y reinicio); Android puede diferir ejecuciones y las reprograma bajo sus reglas de reinicio
  y optimización. La comprobación periódica no garantiza puntualidad ni ejecución si el usuario fuerza la detención;
  la descarga e instalación siguen siendo manuales. Ver [arquitectura](../architecture.md) y [AGENTS](../../AGENTS.md).
