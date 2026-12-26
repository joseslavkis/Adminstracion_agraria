# Seguridad

La seguridad, privacidad e integridad de los datos son requisitos centrales de Agro Mobile. El proyecto está en Fase 0 y no tiene releases productivas soportadas.

## Reporte de vulnerabilidades

Informar de forma privada al mantenedor del proyecto la versión afectada, el impacto y los pasos de reproducción. No publicar credenciales, datos personales ni detalles de explotación en issues públicos.

## Incidentes

Ante una posible exposición de credenciales o claves de firma: suspender la distribución afectada, revocar las credenciales comprometidas, preservar evidencia mínima y verificar la integridad del sistema antes de reanudar. No reutilizar claves expuestas.

## Controles y documentación

Las reglas obligatorias de mínimo privilegio, almacenamiento privado, logs, dependencias y firma están en [AGENTS.md](AGENTS.md) y [docs/development.md](docs/development.md#seguridad-y-privacidad). Las políticas de migración, backups y recuperación están en [docs/persistence.md](docs/persistence.md).
