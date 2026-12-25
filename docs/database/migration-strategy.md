# Database migration strategy

Decision: schema history is immutable, transforms are explicit and manual, every supported path is tested, and unsupported states fail safely without destructive fallback.

## Immutable Room schemas

- All exported Room schemas live in `core/data/schemas` (module `:core:data`). Enable schema export in every build that defines the database.
- Each released schema version is committed as generated JSON with its identity hash. Exported files are append-only artifacts: never edit or regenerate an existing version; any correction becomes a new schema version plus migration.
- Schema review checks the diff, migration path, tests, and the app-version mapping. Add a CI drift check with the first schema; Phase 0 has none.

## Manual transforms

Before opening Room on an existing installation, inspect the schema version
without triggering migration. For sensitive changes (e.g. stock reconstruction
or monetary conversion), require a [verified snapshot](../operations/backup-and-recovery.md)
of the old generation including attachments. Stop if storage or validation fails.
On upgrade failure, retain the original and diagnostic code, offer a retry after
the cause is fixed or validated staged recovery, never an automatic downgrade.

- Write explicit, deterministic `Migration` objects (handwritten SQL/transforms) for each released version step; do not rely on inferred auto-migrations for released schemas.
- Migrations contain no file, SAF, network, or user interaction. They run inside the database transaction, so failure rolls back completely; never leave a partially migrated schema or skip a version silently.
- Split complex normalization into ordered named steps. Data cleanup that would require inventing rows is prohibited; use the controlled legacy import path or fail safe.
- A migration updates records and schema version atomically. Resumable batching is allowed only if each batch is transactional and re-running from a recorded checkpoint is idempotent.

## Supported versions and tests

- Keep a documented supported source-version window per release. For every supported version, test creates that schema with `MigrationTestHelper` (or platform equivalent), applies migrations step by step to current, lets Room validate the final schema, and asserts transformed data and invariants; a fresh install must match the migrated schema.
- Cover every adjacent step and every supported source-to-current path, including empty data, ARS/USD amounts, backdated stock movements, attachments, and boundary/rounding values. Pure mapping helpers also get JVM unit tests.
- Tests run on emulator/device where Android SQLite behavior matters (see [testing strategy](../testing/strategy.md)).

## Safe failure, no destructive fallback, downgrade

- A missing path, unsupported source version, schema identity mismatch, corruption, disk-full condition, or interrupted migration fails closed with an actionable error and preserves the database and WAL; never auto-delete or recreate it.
- Prohibited everywhere: `fallbackToDestructiveMigration`, dropping or recreating tables to force an upgrade, `deleteDatabase`, silent wipe, and automatic reset on error. Recovery uses a verified backup or explicit export/import path.
- Older or unknown versions outside the supported window require the explicit export/import route or support; they are not silently skipped.
- Downgrade is safe failure: an app that finds a database schema newer than it understands must refuse to write, leave data intact, and explain recovery. A restored backup whose schema is newer than the app is rejected; installing an older APK never resets newer data.

## Separate version identifiers

| Identifier | Purpose | Rule |
|---|---|---|
| Room schema version | database layout | Monotonic integer owned by Room; bump only with a migration and exported schema; independent of app release numbers. |
| Android `versionCode` | store/install ordering | Monotonic integer per distribution; never reused or decreased; independent of schema version. |
| SemVer `versionName` | product communication | Human-facing release identity; never drives migration logic. |

- Release notes record the mapping between app version, `versionCode`, and supported/shipped schema versions. A release may change app version without a schema change, or ship a schema version without a user-visible feature change.
