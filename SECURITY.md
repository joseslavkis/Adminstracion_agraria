# Seguridad

Agro Mobile todavía no ofrece releases productivas soportadas.

## Reporte de vulnerabilidades

Informar de forma privada al mantenedor del proyecto la versión afectada, el impacto y los pasos de reproducción. No publicar credenciales, datos personales ni detalles de explotación en issues públicos.

## Incidentes

Ante una posible exposición de credenciales o claves de firma: suspender la distribución afectada, revocar las credenciales comprometidas, preservar evidencia mínima y verificar la integridad del sistema antes de reanudar. No reutilizar claves expuestas.

## Controles y documentación

Ver [seguridad y persistencia](AGENTS.md#seguridad-y-persistencia) y [controles de entrega](AGENTS.md#git-pull-requests-y-ci).

## Actualizaciones

La app declara solo `INTERNET` y `REQUEST_INSTALL_PACKAGES` para comprobar, descargar y solicitar la instalación de actualizaciones verificadas. La consulta automática o manual del canal público no requiere credenciales ni inicia descargas. La descarga usa HTTPS, caché privada y verifica tamaño y SHA-256; antes de instalar se relee el archivo, se inspecciona con `PackageManager` y se exige package, versión creciente, compatibilidad, ausencia de debug, firma verificada y un único certificado coincidente con el instalado y el publicado. La instalación usa `PackageInstaller.Session` con confirmación obligatoria del usuario y permiso de fuentes desconocidas; no desinstala la app ni borra datos.
