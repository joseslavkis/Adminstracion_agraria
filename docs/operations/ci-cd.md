# CI/CD

Ver el [contrato de entrega](../../AGENTS.md#git-pull-requests-y-ci).

El control local `scripts/check-delivery.sh` exige la marca `only as environment secrets` en este archivo para comprobar que las credenciales de firma solo se guardan en environment secrets del entorno protegido `release`, nunca en secretos de repositorio.
