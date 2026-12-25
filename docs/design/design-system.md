# Design system (planned)

`:core:designsystem` is a standalone Android library that will own visual tokens and reusable UI components. Phase 0 implements **no UI** (“No implementar interfaces gráficas todavía.”) and adds no UI toolkit dependency; this document sets the requirements future UI must meet.

## Boundaries

- Standalone module: no dependency on `:core:domain` or `:core:data`; components receive plain props and state models.
- Domain or data rules never live here; the module exposes tokens, components and accessibility primitives.
- UI toolkit selection (views versus Compose) is deferred; no dependency is added in Phase 0.

## Planned tokens

| Token family | Rule |
|---|---|
| Color | Semantic tokens (surface, text, primary, warning, success, danger); no raw colors in feature code |
| Typography | One readable family with a defined scale; supports system font scaling up to 200% without clipping |
| Spacing and sizing | 4 dp base; controls respect minimum touch sizes |
| Shape and elevation | Consistent and restrained; elevation is never the only state cue |
| Iconography | Clear and labeled; icons are never the sole indicator |

## Accessibility requirements

| Area | Rule |
|---|---|
| TalkBack | Every control has a meaningful label, state and role; logical focus order; decorative elements hidden |
| Touch targets | ≥ 48 × 48 dp for all controls; ≥ 56 dp height for primary actions |
| Contrast | WCAG 2.1 AA: ≥ 4.5:1 normal text, ≥ 3:1 large text and UI boundaries |
| Sunlight | High-contrast outdoor legibility in direct sun; avoid low-contrast grays; check in daylight |
| Scaling | Text scales with system font size; no fixed-height containers that clip at large sizes |
| Navigation | Predictable back behavior; up or back never silently loses unsaved work |
| Forms and errors | Errors described in text, not color alone; validation announced to TalkBack |

## Next step

The first UI phase defines tokens and components in `:core:designsystem`, verified with TalkBack, contrast and large-font checks on both reference devices.
