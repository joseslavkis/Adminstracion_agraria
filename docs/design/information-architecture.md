# Information architecture and task navigation

Proposed navigation prioritizes routine work, not the legacy menu. Validate it with the producer before building a screen.

## Sitemap (proposed labels from the brief)

| Label | Purpose |
|---|---|
| "Inicio" | Home: quick actions, due items and current summary |
| "Campos" | Fields and farms with their records |
| "Ganadería" | Livestock: animals, births, sales, stock |
| "Agricultura" | Crops and agricultural activities |
| "Finanzas" | Income and expenses |
| "Lluvias y clima" | Rain records and optional weather |
| "Agenda" | Tasks, reminders and due items |
| "Otras" | Secondary functions and settings |

Use four persistent destinations: Inicio, Campos, Ganadería and Otras. Inicio
links directly to Agricultura, Finanzas, Lluvias y clima and Agenda, without
requiring a menu detour. Otras lists Maquinaria, Documentos, Reportes and
Ajustes, with a clearly labeled Copias y recuperación entry. Campos → selected
field → lots and field-scoped history; keep the active field visible throughout.

## Quick actions

From Inicio: “Registrar lluvia”, “Registrar nacimiento”, “Registrar venta”,
“Consultar stock”, “Registrar gasto” and “Consultar vencimientos”. Capture
flows save locally; inquiries are read-only. All return to the original context.

## Navigation rules

- Destinations map 1:1 to user tasks, never to technical entities or modules.
- Quick actions are shortcuts, not separate destinations; the same flow is reachable from its domain destination.
- Back and up return to the previous task context; unsaved input prompts before loss.
- Deep flows are hierarchical (list → detail → edit) with clear titles.
- Human confirmation steps (OCR, import, restore) are visible stages with cancel and confirm, never silent.
- Optional data (weather, rates) never blocks a destination: show cached, stale or absent states instead.

## Accessibility in navigation

- TalkBack announces destination, state and primary action; focus order follows visual order.
- Touch targets: ≥ 48 dp controls, ≥ 56 dp primary actions.
- Works with system font scaling up to 200% and high-contrast sunlight use.
- Icons for the eight destinations are always paired with text labels.

No screens, components or navigation code are created in Phase 0.
