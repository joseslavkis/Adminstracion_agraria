# Seguridad

Agro Mobile distribuye versiones firmadas mediante GitHub Releases públicas; una release publicada para pruebas no acredita la compuerta de recuperación de datos, y no se admite uso con datos productivos hasta superarla.

## Reporte de vulnerabilidades

Informar de forma privada al mantenedor del proyecto la versión afectada, el impacto y los pasos de reproducción. No publicar credenciales, datos personales ni detalles de explotación en issues públicos.

## Incidentes

Ante una posible exposición de credenciales o claves de firma: suspender la distribución afectada, revocar las credenciales comprometidas, preservar evidencia mínima y verificar la integridad del sistema antes de reanudar. No reutilizar claves expuestas. Una release publicada o un tag inmutable no se modifica ni se reemplaza; si hay compromiso de distribución, evaluar una nueva identidad de firma y comunicar el incidente.

## Controles y documentación

Ver [seguridad y persistencia](AGENTS.md#seguridad-y-persistencia) y [controles de entrega](AGENTS.md#git-pull-requests-y-ci). El propietario verifica en GitHub las protecciones de `main` (PR y conversaciones resueltas; `verify` no es obligatorio en GitHub), el entorno `release` restringido a `main` sin revisores adicionales y las releases inmutables nativas. `ANDROID_RELEASE_PUBLICATION_ENABLED=true` se habilita tras verificar la custodia y recuperación de la clave de firma; la compuerta de recuperación de datos solo limita el uso con datos productivos, no la publicación de releases para pruebas. Los secretos de firma viven solo en el entorno `release`; los workflows de PR no reciben secretos y el APK no incluye tokens.

## Actualizaciones

La app declara solo `INTERNET` y `REQUEST_INSTALL_PACKAGES` para comprobar, descargar y solicitar la instalación de actualizaciones verificadas. Consulta anónimamente las releases públicas de `joseslavkis/Adminstracion_agraria` sin tokens; la comprobación automática al abrir se limita a una vez cada 24 horas, es asíncrona y no bloquea el inicio ni el uso offline, y la búsqueda manual permanece disponible. La descarga usa HTTPS, caché privada y verifica tamaño y SHA-256; antes de instalar se relee el archivo, se inspecciona con `PackageManager` y se exige package, versión creciente, compatibilidad, ausencia de debug, firma verificada y un único certificado coincidente con el instalado y el publicado. La instalación usa `PackageInstaller.Session` con confirmación obligatoria del usuario y permiso de fuentes desconocidas; no desinstala la app ni borra datos. Las compilaciones de depuración no consultan el canal oficial.
