## Description

<!-- What changed, in one or two sentences? Link related issues. -->

## Motivation

<!-- Why is this change needed now? Which user, operational, or engineering problem does it solve? -->

## Architecture

<!-- Affected modules (:app, :core:domain, :core:data, :core:designsystem), boundaries, and dependency direction. State out-of-scope work if relevant. -->

## Persistence

<!-- Database/schema, file storage, shared preferences, or stock ledger impact. Write "None" when no persisted state changes. -->

## Migration

<!-- Schema or data migration steps, export/import impact, and rollback or recovery path. Write "None" when not applicable. -->

## Backwards compatibility

<!-- Compatibility with existing local data, supported Android versions (SDK 34-37), and existing APIs/contracts. Note intentional breaking changes. -->

## Tests

<!-- What was added or run? Include the exact verification commands and results. -->

- [ ] `./gradlew resolveDependencies ktlintCheck detekt lint test assembleDebug`
- [ ] New behavior has automated coverage, or the reason it is not testable is stated

## Security

<!-- Permissions, secrets, input validation, data exposure, and workflow supply-chain impact. Confirm no keystore, credentials, or personal/production data were committed. -->

## Accessibility

<!-- Content descriptions, touch targets, contrast, font scaling, keyboard/focus behavior, or state "Not applicable" with a reason. -->

## Review focus

- [ ] I reviewed the diff for unrelated changes and preserved existing user data.
- [ ] Documentation and operational notes were updated where behavior or workflow changed.
- [ ] CI workflow changes use pinned actions, read-only permissions, and no secrets on pull requests.
