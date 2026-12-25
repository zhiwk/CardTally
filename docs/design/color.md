# 浅深色、语义色与交互状态

## 2. Color

The runtime offers Light, Dark, Follow system, and Picture background in Settings → Appearance, with Light as the default.
Follow system resolves the palette from Android night mode; Picture background uses a separately saved Light, Dark or Follow system palette with the selected image as its canvas; its default remains Dark.
Both palettes use the same semantic resource names; the historical `_light` suffix remains for compatibility.
The neutral ramp is cool and nearly achromatic.
Pale cyan is the interaction and informational accent; pale red is destructive and expense-related.
Other status colors are pale containers with dark readable foregrounds, never brand colors.

### Light neutral palette and Android mappings

| Role | Design token | Value | Android resource mapping | Usage |
| --- | --- | --- | --- | --- |
| Canvas | `color.canvas` | `#F7F7F8` | `@color/background_light` | Window and page background |
| Surface | `color.surface` | `#FFFFFF` | `@color/surface_light`, `@color/surface_container_lowest` | Cards, sheets, dialogs |
| Surface subtle | `color.surface.subtle` | `#F2F3F4` | `@color/surface_container_low` | Segments, grouped row backgrounds, skeleton base |
| Surface muted | `color.surface.muted` | `#E9EAEC` | `@color/surface_container` | Disabled controls, stronger grouping |
| Surface pressed | `color.surface.pressed` | `#E1E3E6` | `@color/surface_container_high` | Pressed neutral control |
| Ink | `color.ink` | `#17181A` | `@color/onBackground_light`, `@color/onSurface_light` | Primary text, filled primary actions |
| Ink secondary | `color.ink.secondary` | `#565B61` | `@color/onSurfaceVariant_light` | Supporting text and metadata |
| Ink tertiary | `color.ink.tertiary` | `#747A81` | `@color/editorial_text_muted` | Captions; minimum contrast is still checked at use size |
| Ink disabled | `color.ink.disabled` | `#9AA0A6` | `@color/disabled_light`, `@color/placeholder_light` | Disabled labels and placeholders |
| Border | `color.border` | `#D5D8DC` | `@color/outline_light`, `@color/editorial_outline` | 1dp card and control outline |
| Border strong | `color.border.strong` | `#AEB3B9` | `@color/inputStroke_light` | Focus-neutral fallback and dividers needing emphasis |
| Border subtle | `color.border.subtle` | `#E5E7E9` | `@color/outlineVariant_light`, `@color/menuDivider_light` | Internal row separators |
| Scrim | `color.scrim` | `#5217181A` | `@color/dialogOverlay_light`, `@color/overlay_light` | Modal backdrop; no blur required |

### Interaction and semantic palette

| Role | Design token | Container / foreground | Android resource mapping | Rule |
| --- | --- | --- | --- | --- |
| Primary action | `color.action.primary` | `#17181A` / `#FFFFFF` | `@color/buttonPrimary_light`, `@color/onPrimary_light` | Save, confirm, active high-priority action |
| Cyan selected | `color.accent.cyan` | `#DDF3F4` / `#164E52` | `@color/primaryContainer_light`, `@color/onPrimaryContainer_light` | Selection, focus halo, informational emphasis |
| Cyan strong | `color.accent.cyan.strong` | `#1E6267` | `@color/primary_light`, `@color/inputStrokeFocused_light` | Text/icon/focus edge on light surfaces |
| Expense/destructive | `color.semantic.expense` | `#F9E4E3` / `#7A2926` | `@color/expense_background`, `@color/expense_primary` | Expense sign/icon and destructive treatment |
| Income/success | `color.semantic.income` | `#E2F1E8` / `#285C3D` | `@color/income_background`, `@color/income_primary`, `@color/success_container`, `@color/success_primary` | Income and confirmed success |
| Warning | `color.semantic.warning` | `#F6EDD7` / `#6A511C` | `@color/warning_container`, `@color/warning_primary` | Caution requiring review |
| Error | `color.semantic.error` | `#F9E4E3` / `#7A2926` | `@color/error_container`, `@color/error_primary`, `@color/error_light` | Validation, request failure, destructive action |
| Information | `color.semantic.info` | `#DDF3F4` / `#164E52` | `@color/info_container`, `@color/info_primary` | Privacy and neutral system information |
| Focus halo | `color.focus` | `#B8E4E6` | `@color/focus_ring_light` (new) | 2dp exterior focus ring plus 1dp surface gap |

### Dark palette

| Role | Android resource | Night value |
| --- | --- | --- |
| Canvas | `background_light` | `#121416` |
| Cards | `surface_light` | `#1D2024` |
| Primary text | `onSurface_light` | `#F1F3F5` |
| Supporting text | `onSurfaceVariant_light` | `#BEC3CA` |
| Primary action / foreground | `buttonPrimary_light` / `onPrimary_light` | `#E8EDF2` / `#17181A` |
| Selection / foreground | `primaryContainer_light` / `onPrimaryContainer_light` | `#183E43` / `#A8EEF5` |
| Expense / income | `expense_primary` / `income_primary` | `#FF8C83` / `#76D99A` |

Keep existing spacing, corner radii, typography, and account/category behavior across appearances. Bank and application brand artwork keeps its original colors and proportions. Use semantic resources for ordinary icons and surfaces; literal white/black is reserved for artwork, masks, and photo viewers.

### Color state rules

- Default cards use `color.surface` + `color.border`; selected cards add a 2dp `color.accent.cyan.strong` edge or selected marker and a `color.accent.cyan` surface, never tint alone.
- Pressed neutral surfaces use `color.surface.pressed`; pressed filled actions use `#303236`, mapped to new `@color/buttonPrimaryPressed_light`.
- Disabled controls use `color.surface.muted`, `color.border.subtle`, and `color.ink.disabled`; disabled status is exposed semantically.
- Error fields use a 1dp error edge, error icon, and inline error text. Focus and error can coexist: error remains the edge; focus adds the exterior halo.
- Body text contrast target is at least 4.5:1; large text and meaningful icons at least 3:1; disabled controls remain perceivable but are not treated as actionable.
- Extend this table before adding any color. Raw page-local color values are prohibited.
