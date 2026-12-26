# ADR 0001 — Android nativo con Kotlin y operación local-first

- **Estado:** Aceptado (Fase 0, 2026-12-25). Absorbe ADR 0002.
- **Contexto:** Aplicación local para un productor agropecuario con conectividad intermitente. No hay backend propio; el dispositivo es la única fuente de datos.
- **Decisión:** Implementar una única app Android nativa en Kotlin, con `:core:domain` en JVM puro y bibliotecas Android para datos/diseño. La base local es la fuente de verdad; tareas centrales funcionan sin conexión, sin autenticación, servidor ni sincronización. Datos remotos opcionales se cachean con timestamp, TTL, timeout, reintentos acotados y estados explícitos obsoleto/ausente.
- **Motivo:** Acceso directo a APIs Android de almacenamiento, accesibilidad, trabajo en segundo plano y futura OCR local; reglas de negocio fuera de frameworks y bajo consumo para hardware modesto.
- **Consecuencias:** Sin reutilización iOS/escritorio; transferencia entre dispositivos solo manual vía backup/exportación; datos opcionales pueden estar obsoletos; revisar si aparecen requisitos de sincronización, cuentas o multiplataforma.
