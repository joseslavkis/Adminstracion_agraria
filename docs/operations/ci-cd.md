# CI/CD

Ver el [contrato de entrega](../../AGENTS.md#git-pull-requests-y-ci).

El control local `scripts/check-delivery.sh` exige la marca `only as environment secrets` en este archivo para comprobar que las credenciales de firma solo se guardan en environment secrets del entorno protegido `release`, nunca en secretos de repositorio.

## Publicación manual

`.github/workflows/release.yml` solo publica con `workflow_dispatch` desde `main`, `publish=true`, `authorized_commit` igual al SHA completo autorizado y `ANDROID_RELEASE_PUBLICATION_ENABLED=true` configurado como variable del entorno `release`. Sin `publish` o sin esa variable, la ejecución solo firma y guarda artefactos de ejecución. Antes de habilitar la publicación, el propietario debe verificar la protección de `main` y tags `v*`, configurar revisores obligatorios en `release` y habilitar releases inmutables si el plan lo permite.

Las notas breves en español se ingresan en `release_notes` al lanzar el workflow. Los metadatos `update.json` (`schemaVersion: 1`) se generan desde el APK firmado y publican `agro-vX.Y.Z.apk`, su `.sha256`, `update.json` y las notas con enlace al commit; una preliminar reserva su tag y no queda como última estable. El workflow no pisa tags ni releases existentes.

El repositorio fuente es privado y no sirve como canal anónimo para la app. Un repositorio público separado para artefactos firmados requiere autorización y credenciales propias antes de configurar el cliente; no incluir tokens de GitHub en el APK.
