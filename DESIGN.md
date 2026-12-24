# CardTally Design System

> Status: canonical implementation contract for the neutral card UX and light/dark appearance
> Authority: `docs/requirements/decisions/2026-08-12-light-ux-redesign.md`, with appearance superseded by `docs/requirements/decisions/2026-10-03-dark-appearance.md`
> Picture appearance extension: `docs/requirements/decisions/2026-10-05-wallpaper-appearance.md`
> Scope: Android Views, XML, Material Components, and Stitch generation
> Supersedes for current design work: historical Stitch exports, warm purple editorial styling, and the former three-theme visual direction

## 1. Atmosphere & Identity

The launcher display name is **卡片记账** in both supported locales; Debug retains the **(Dev)** suffix to distinguish the two installations. The default icon remains the white-background black-and-white round-faced kitten holding a ledger (`docs/design/assets/app-icon/cardtally-app-icon-v6-round-cat.png`), with no lettering; its packaged artwork is unchanged. The optional dark variant uses a fixed #2B2F36 exterior background while preserving the kitten's white face, paws and ledger details, not an inverted image. Both adaptive icons use a 13% inset on every foreground edge for launcher masks; legacy launchers use the corresponding square artwork. Internal CardTally identifiers and application IDs remain stable.

Appearance has an independent App icon card after the two background cards, with white/dark previews and two mutually exclusive 56dp-minimum radio rows: White kitten (default) and Dark kitten. Choices save immediately in theme_prefs/launcher_icon_mode (0–1), independently of page appearance, and participate in existing backups. Icons never follow app or system light/dark themes. On first preference read, legacy follow values (2–3), including restored backups, freeze to the locally enabled launcher alias and are saved as a fixed choice; LauncherDark is dark only when explicitly enabled, otherwise use white. Missing or unknown values default to white. Apply the saved choice on exit from MainActivity (except configuration recreation), using launcher aliases and DONT_KILL_APP; no resident service, timer or new permission is added. Android 13+ batches alias changes; older versions enable the destination before disabling the other. Never disable MainActivity itself. Aliases are applicationId-scoped for dev/release/verification isolation. The screen explains delayed launcher refresh, possible shortcut re-addition on switching/upgrading, and that system-settings icons can remain unchanged. Do not promise universal instantaneous switching or reuse the colored bitmap as a monochrome themed icon.

### Current visual baseline (2026-09-06)

The owner's latest Ledger / Record-entry references supersede the older outlined-card and shadow defaults below. For light pages use `background_light` (`#EEEEEE`) as the canvas and opaque `surface_light` (`#FFFFFF`) for neutral working cards. Dark pages resolve the same resource names through `values-night`. Standard group radius is 12dp; the established prominent record-entry form may retain 20dp. Neutral cards and bottom action bars have no stroke and no elevation; the owner-requested floating navigation dock uses the explicit radius and shadow exception under Navigation shell. `bg_card_surface` is the shared drawable for plain rounded cards; do not use alpha fills or background tints to simulate white.

Use system sans-serif, compact bold 22sp page/sheet titles, 16dp mobile gutters, and consistent grouped rows. Preserve input boundaries, internal separators, pressed/focus feedback, selected markers, and semantic income/expense/transfer colors. These are functional cues, not decorative card edges. Floating actions and modal scrims remain distinct from neutral cards. Existing navigation and data behavior are unchanged by this visual pass.

The user-selected Picture background appearance places the supplied image behind page canvases, centered and cropped to the available screen. The Activity wallpaper uses a stable window viewport excluding system bars, independent of IME resizing: opening, closing or changing the software keyboard must not rescale or recenter the image. Page content retains adjustResize and normal input scrolling. Window size/configuration changes recompute the crop; this rule applies to the shared background, not gallery previews. Appearance is organized into two 12dp neutral cards, Solid background and Picture background, separated by 16dp. Each card offers Light, Dark and Follow system as 48dp minimum radio rows. Only one of the six rows is selected across both cards; choosing any picture row activates that background. Picture background defaults to Dark for existing users and Follow system resolves Android night mode. Light uses a `#C0FFFFFF` scrim and white `#FFFFFF` neutral cards; Dark uses a `#C0121416` scrim and `#1D2024` cards. Following the owner's transparency request, neutral page cards resolve `?attr/cardSurfaceColor` with user-selected opacity. The default is 80% (`#CCFFFFFF` / `#CC1D2024`); Settings → Appearance provides a 0–100% slider in 5% steps, applying and saving on release while retaining the appearance page scroll position through recreation. Text, amounts and icons retain full opacity. Card children remain transparent where the parent already supplies a fill, avoiding stacked surfaces. Ledger date groups paint the neutral fill once in the outer card; their record rows use transparent backgrounds, while standalone records paint their own fill and selected rows retain the opaque highlight. Inputs, modal surfaces, navigation, selection highlights and archived swipe rows retain their opaque backgrounds. Category management keeps translucent cards, but its edit/delete actions remain invisible when closed and are clipped to the uncovered area as the card moves; covered actions must never show through the card. Drag and settle animation share this clipping, and recycled rows reset to the closed state. No blur is introduced. Other appearances resolve the card token to the original opaque `surface_light`. Page canvases resolve `?attr/pageBackgroundColor`: the usual `background_light` token in other modes, transparent in Picture background. Window, modal, input and navigation backgrounds retain the opaque colors of the selected palette. Picture palette changes carry the currently displayed slider value, using one shared opacity across Light, Dark and Follow system. Plain surfaces remain opaque; switching back to pictures keeps the latest value. Import temporarily disables all six choices.

Appearance provides a local picture library below the rounded 180dp centerCrop preview. Three packaged defaults labelled Default picture 1, 2 and 3, existing custom and newly imported pictures appear in a horizontal RecyclerView with a fixed 16dp inset on both sides of its viewport, 104dp square rounded thumbnails, readable labels and a 2dp primary outline plus Selected text for the active image. Thumbnail decoding runs off the UI thread with bounded sampling and a small cache; recycled views cancel stale loads, and leaving the page closes workers. Recreation restores the gallery scroll offset after its asynchronous data load instead of scrolling back to the selected picture. Add picture and Restore default picture share a row below the library, each at least 48dp tall, and can grow vertically for large text. Each successful import adds a separately stored app-private image and activates Picture background; cancelling or failing preserves earlier images and selection. Choosing a thumbnail switches the background; restoring default keeps all imported pictures available. Only imported pictures, including the legacy custom picture, have a 16dp top-end × icon centered on a 24dp opaque neutral circle, inset 4dp from the top and end edges, within a 48dp touch target; all four packaged defaults never show this action and are also protected by the storage layer. Defaults are always listed directly from package resources, keeping their existing IDs and fixed order. Former suggestion copies and seed markers are ignored, so previously deleted packaged suggestions return as defaults without changing the active selection. Each delete button has an accessible name identifying the picture. Deletion responds independently from picture selection; deleting the active custom image selects Default picture 1. Restore default picture also selects Default picture 1. Deletion preserves the active background mode, palette and opacity, using the existing view state restoration after refresh. These actions preserve the current palette and opacity. Import or selection shows a stable busy label and temporarily disables appearance controls while processing off the UI thread. No broad photo-library permission is requested.

The four default wallpapers are numbered in this order: the armored kitten with a pink bow (new Default 1), the chibi cat-eared figure (former Default 3, now 2), the cat-eared office figure with glasses (former Default 2, now 3), and the black pantsuit figure (former Default 1, now 4). The 941×1672 PNG originals are packaged unchanged as `drawable-nodpi/appearance_wallpaper.png` and `raw/appearance_wallpaper_option_one.png` / `appearance_wallpaper_option_two.png` / `appearance_wallpaper_option_three.png`. Per the owner, no selection migration or old-version compatibility mapping is added; saved default slots resolve to their new contents. Cropping happens only when displayed.

CardTally is simple, neutral, structured, calm, and card-led. It should feel like a clear personal ledger arranged on a bright desk: white working surfaces, black financial figures, quiet gray structure, and pale color only when meaning requires it. The signature is the **outlined financial card**: a white or whisper-gray surface with a fine cool-gray edge, a very light downward shadow, medium outer corners, and disciplined information grouping. Cards mark a meaningful summary, entity, or control group; rows inside a group remain rows rather than becoming nested cards. This is not the former “静奢理财日记” identity, not a dashboard template, and not a decorative lifestyle surface.

### Product principles

1. **Meaning before decoration.** A border, card, tint, icon, or animation must explain hierarchy, state, or action.
2. **Numbers are stable.** Financial values align, scan, and update without width jitter through tabular figures and consistent sign placement.
3. **Calm does not mean sparse everywhere.** Overview surfaces breathe; workflow surfaces compress responsibly while retaining 48dp actions and readable text.
4. **One system, two densities.** The same tokens and primitives serve overview and dense workflow profiles; density never creates a second visual language.
5. **Local-first trust is visible.** Copy stays direct and factual. AI offers optional conversation and native, user-confirmed record proposals under `2026-10-04-ai-record-tools.md`; never visualize it as magic, unconfirmed automation, or a financial authority.

### Anti-patterns

- No purple or blue AI gradients, decorative gradients, broad glass, neon, glow, or high-saturation color.
- No warm-purple editorial identity, serif display treatment, ornamental quotes, or paper-journal metaphors.
- No card around every row, label, chart legend, filter, or message fragment.
- No equal-card dashboard grid used by default; hierarchy determines card size and placement.
- No emojis. Use one coherent Android vector icon family with rounded 2dp strokes.
- No color-only meaning. Pair semantic color with a sign, icon, label, shape, or state text.
- No fake loading for synchronous SQLite content.

### Record entry header and compact amount panel

New and edit record entry share a single top row without a separate title. Keep the 48dp Back action on the transparent canvas, outside the rounded type-selector card. Expense, Income and Transfer occupy the remaining width in that row, with 48dp targets and the existing bold selected label and 28dp underline. Category and transfer content is constrained below the shared header, not a nested tab view.

Keep the visible type-card-to-category gap at 12dp, matching the category-to-note-card gap. The header has 8dp top padding, no bottom padding and a 56dp minimum height, so its padding does not add another gap below the type card. Transfer mode uses the same spacing.

The combined note/amount/date/asset/attachment card keeps its existing 16dp side gutters, aligned with the category card. Reduce height through 8dp top/bottom padding and no extra gap above the metadata row; retain 48dp interactive targets and content-driven growth. Notes use 14sp, amounts 26sp and the currency prefix 17sp. Disable baseline alignment in the amount row and vertically center the currency prefix with the amount, without extra font padding on either. Preserve long-amount autosizing, attachment expansion, theme surfaces and all existing selection/save behavior.

### Quick category creation from record entry

Quick entry appends a plus-icon Add category cell after all real leaf categories. Standard entry has an equivalent trailing add action. The action never becomes a selected category, drag source/target or persisted sort ID; it remains available in an empty category list and is absent for transfers. Existing picker hosts without this opt-in callback keep their original lists.

Open one compact opaque bottom sheet, not a management page. Its form contains a name, icon and top-level parent control, followed by Add and use. Selecting a parent replaces the content inside the same sheet with same-type parent choices and an inline New top-level category draft. Keep child-name and icon drafts while switching content and recreating the view. Existing top-level categories directly referenced by records, valid undo entries or recurring templates cannot become parents through this flow. A new parent is only a draft until final submission; save parent and child atomically or neither. Reuse same-name categories according to existing database matching, never overwrite their appearance or select a non-leaf result. Cancel preserves the original record/category selection and writes no categories; success selects the saved leaf and restores the record keypad without clearing amount, notes, assets, date or attachments. Keep the shared category editor and management flows unchanged.

Parent choices are three-column icon-above-name cells with a selected surface and check mark, not padded text-only buttons. Below them, always show a new-parent icon picker and name input directly, without a New category button. Focusing/typing a new name or choosing its icon activates the new-parent draft and clears existing-parent selection; choosing an existing parent clears the new-name input. Keep committed and pending parent icons separately through form switches and recreation, then save the chosen new-parent icon in the same transaction as the leaf. The selected-parent summary also displays its actual icon.

For either icon control in this modal, clear text focus and hide the system IME first. Open the icon browser only after IME insets are hidden, its animation has ended and window bounds are stable; do not rely on a fixed sleep. Locally constrain the browser to 75% of the restored visible window with a flexible scrolling content area, opaque rounded surface and navigation inset. Closing it keeps the form draft and does not automatically reopen the keyboard. Cancel pending openings when changing content, dismissing or stopping the host; do not change other shared icon-browser callers.

### Ledger creation and editing

Keep the two-card form and fixed bottom action. The identity card has a persistent 14sp Ledger name label linked to an underlined 16sp text field with an example hint, plus a separate 48dp-minimum icon picker with an explicit Change icon caption. The asset card uses user-facing Share existing assets / Use independent assets wording, with the default shared option first, whole-row targets and trailing radio indicators. Its shared-group child is indented without a vertical accent or repeated dividers and is hidden in independent mode. Supporting text is 14sp; clarify that shared assets have shared balances but ledger records remain separate. Summarize up to two member names, using a ledger count for larger groups; the picker and accessibility description retain complete membership.

The existing-group choice survives switching to independent assets and back, including recreation. Creation requires a nonblank trimmed name and a valid group when sharing; disabled save actions are visibly dimmed. Prevent duplicate submission, leave the draft editable after failure, and explicitly confirm discarding changed drafts on toolbar or system back. New-ledger forms disclose the existing automatic switch after creation; editing hides both asset relationship controls and this note. Pickers and discard dialogs are dismissed with the view lifecycle. Do not change asset ownership, copy balances or add a second save-confirmation step.

### Ledger / asset management actions

In the per-ledger action sheet, an unavailable Delete ledger action is disabled and rendered at 40% opacity using its existing semantic red, retaining a muted red cast rather than changing to neutral gray. Do not add a separate deletion-protection explanation below it. Unavailable merge actions are also visibly dimmed, including their arrow; their eligibility explanation remains. These local action-sheet treatments do not change shared category-sheet styling or deletion rules.

The asset-pool management page uses a text Batch manage / Cancel entry, checkboxes for multi-selection, a selected-count header and a fixed neutral bottom action bar. Ordinary row taps open a ledger-named action sheet, never switch the current ledger; a trailing arrow signals this interaction. Offer Merge into another ledger and Delete ledger, with disabled actions and visible reasons for the main ledger or an empty eligible-target list. Direct merge selects a same-pool target and then confirms the explicit source → retained ledger direction. Keep ledger switching confined to the separate ledger selector. Keep the existing same-pool batch selection scope; dim unavailable pools after the first selection. Ledger names use 16sp, descriptions and pool summaries 14sp, and the current ledger has a quiet status badge. Pool summaries may occupy a separate line to preserve complete amounts. Delete is disabled for the main ledger; batch merge requires at least two same-pool ledgers, with no two-ledger maximum. Select one retained target from the selection and merge all remaining sources in a single atomic transaction; when the main ledger is selected, it is the only retained-target option. Confirmation lists every source and the combined record count. Explain these restrictions in the selection header. Deleting a non-current ledger must not switch the current ledger.

Keep-target selection, merge confirmation and deletion confirmation use the existing opaque 24dp-top-corner bottom-sheet surface with scrollable content, fixed actions and a 75% visible-window cap. Merge confirmation explicitly shows source → retained ledger, record count, unchanged assets/balances and no one-tap undo. Delete lists ledger names and record counts, explains whole-pool asset removal versus shared-pool retention, and states the existing non-reversal of balances. No database behavior is changed by these surfaces. Confirm/cancel actions sit side by side, stacking for narrow windows or enlarged text. Dismissing a sheet never writes data.

## 2. Color

The runtime offers Light, Dark, Follow system, and Picture background in Settings → Appearance, with Light as the default. Follow system resolves the palette from Android night mode; Picture background uses a separately saved Light, Dark or Follow system palette with the selected image as its canvas; its default remains Dark. Both palettes use the same semantic resource names; the historical `_light` suffix remains for compatibility. The neutral ramp is cool and nearly achromatic. Pale cyan is the interaction and informational accent; pale red is destructive and expense-related. Other status colors are pale containers with dark readable foregrounds, never brand colors.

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

### Dark palette (2026-10-03)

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

## 3. Typography

### Font stack

- **Android primary:** `sans-serif` using the platform Roboto/Noto Sans fallback chain. This is available on supported Android versions and robust across Simplified Chinese and English.
- **Android medium:** `sans-serif-medium` for emphasis without synthetic bold.
- **Financial numerals:** the same system sans with OpenType tabular figures (`fontFeatureSettings="tnum"`) where supported. Do not switch financial values to a narrow monospace face; alignment comes from tabular figures.
- **Stitch approximation:** Noto Sans for headline, body, and labels.
- Maximum one type family. No serif and no downloaded font dependency.

### Type scale and Android mappings

| Role | Size / line height | Weight | Tracking | Android resource mapping | Usage |
| --- | --- | --- | --- | --- | --- |
| Amount hero | 40sp / 48sp | 600 | `-0.01em` Latin, 0 CJK | `@style/TextAppearance.CardTally.AmountHero` (new) | Record entry and major balance only |
| Display metric | 32sp / 40sp | 600 | `-0.01em` Latin, 0 CJK | `@style/TextAppearance.CardTally.AmountLarge` | Total assets and major summaries |
| Page title | 24sp / 32sp | 600 | 0 | `@style/TextAppearance.CardTally.PageTitle` | Screen title |
| Section title | 20sp / 28sp | 600 | 0 | `@style/TextAppearance.CardTally.Title` | Major section heading |
| Card title | 17sp / 24sp | 600 | 0 | `@style/TextAppearance.CardTally.CardTitle` | Meaningful card heading |
| Body | 16sp / 24sp | 400 | 0 | `@style/TextAppearance.CardTally.Body1` | Default content and fields |
| Body medium | 15sp / 22sp | 500 | 0 | `@style/TextAppearance.CardTally.ListTitle` | Row title and button label |
| Supporting | 14sp / 20sp | 400 | 0 | `@style/TextAppearance.CardTally.Body2` | Secondary details and helper text |
| Caption | 12sp / 16sp | 500 | `0.01em` Latin, 0 CJK | `@style/TextAppearance.CardTally.Caption` | Metadata and concise labels |

### Numeric treatment

- Amounts use tabular figures, locale-aware grouping for committed display, a consistent currency prefix, and a reserved sign column where lists align amounts.
- Input follows the canonical ASCII decimal grammar in the preference/state contract; formatting never changes the edit buffer.
- Positive and negative meaning uses `+`/`−`, spoken income/expense labels, and semantic icons in addition to color.
- Large financial values may wrap only at semantic boundaries; do not ellipsize an amount. Reduce from Display metric to Section title before allowing horizontal overflow.

### Bilingual and enlarged-text rules

- Chinese text uses natural phrase boundaries. Do not orphan a one-character particle, split short subject/predicate clauses, or compress CJK with negative tracking.
- English labels wrap to two lines where needed. Buttons grow vertically instead of truncating the action.
- At 1.3x and 2.0x font scale, cards and rows grow in height; primary content does not clip, overlap, or horizontally scroll.
- All-caps is limited to short Latin-only metadata when localization explicitly supplies it. Do not transform Chinese or mixed labels.
- Body text never drops below 14sp. Caption at 12sp is reserved for nonessential metadata and still meets contrast requirements.

## 4. Spacing & Layout

### Base unit and Android mappings

All intentional spacing derives from **4dp**. Existing `2dp` spacing is not part of the new system.

| Token | Value | Android resource mapping | Usage |
| --- | --- | --- | --- |
| `space.1` | 4dp | `@dimen/spacing_xs` | Icon optical gap, skeleton inset |
| `space.2` | 8dp | `@dimen/spacing_s` | Tight row content and control gap |
| `space.3` | 12dp | `@dimen/spacing_m` | Compact padding and related metadata |
| `space.4` | 16dp | `@dimen/spacing_l` | Standard mobile gutter and card padding |
| `space.5` | 20dp | `@dimen/spacing_5` (new) | Overview card padding |
| `space.6` | 24dp | `@dimen/spacing_xl` | Major group separation and regular-width gutter |
| `space.8` | 32dp | `@dimen/spacing_xxl` | Overview section rhythm |
| `space.10` | 40dp | `@dimen/spacing_10` (new) | Large section transition |
| `space.12` | 48dp | `@dimen/spacing_xxxl` | Sparse focal separation only |

### Shape, size, and icon tokens

| Token | Value | Android resource mapping | Rule |
| --- | --- | --- | --- |
| `radius.card` | 12dp | `@dimen/card_corner_radius_medium` | Standard outer card |
| `radius.card.prominent` | 16dp | `@dimen/card_corner_radius_large` | Summary, sheet, dialog, navigation shell |
| `radius.control` | 10dp | `@dimen/control_corner_radius` (new) | Buttons, segmented controls, fields |
| `radius.control.compact` | 8dp | `@dimen/input_corner_radius_medium` | Inner controls and dense filters |
| `radius.bubble` | 12dp with one 4dp sender corner | `@dimen/chat_bubble_radius` (new) | Chat bubbles |
| `size.target.min` | 48dp | `@dimen/touch_target_min` | Every actionable target |
| `size.row.overview` | min 64dp | `@dimen/row_height_overview` (new) | Settings and overview entity rows |
| `size.row.dense` | min 52dp | `@dimen/row_height_dense` (new) | Ledger, picker, tree, sessions; target remains 48dp |
| `size.icon.inline` | 20dp | `@dimen/icon_size_inline` (new) | Rows and fields |
| `size.icon.standard` | 24dp | `@dimen/icon_size_medium` | Navigation and actions |
| `size.fab` | 56dp | `@dimen/fab_size_normal` | Primary floating action |

### Density profiles

#### Overview profile

- Applies to Ledger summary, Assets summary, and Me.
- Mobile gutter 16dp; regular-width gutter 24dp. Section gap 24–32dp. Card padding 20dp. Related rows inside a group use 64dp minimum height.
- One dominant summary may use the 16dp prominent radius. Secondary summary cards use 12dp. No more than two adjacent summary cards on regular-width layouts.
- Favor one clear focal sentence or amount, then concise supporting content. Keep action count visible and low.

#### Dense workflow profile

- Applies to Ledger rows, category trees and pickers, fixed keypad, Agent sessions, and long record lists.
- Gutter 12–16dp. Group gap 12–16dp. Dense row minimum 52dp with a 48dp interactive area. Row internal padding 12dp horizontal and 8dp vertical.
- Group multiple rows under one 12dp outlined container with subtle separators. Do not give each row its own card or shadow.
- Lists with 200+ records use RecyclerView virtualization, sticky or clearly repeated date headers, tabular trailing amounts, and stable row geometry. No staggered entrance for bulk data.

### Responsive and stress layout

- **Compact Android width:** one column, 16dp gutter, no horizontal scroll for primary content.
- **Regular/tablet width:** content max width 720dp for forms and lists; showcase boards may use two columns. Preserve one reading order.
- **Depth-50 categories:** show at most four visual indent steps at 12dp each. Beyond level four, hold the text column fixed and show a compact `L50` depth label plus a vertical ancestry rail and breadcrumb/path disclosure on demand. Parent/leaf affordances remain visible; parent nodes never masquerade as selectable leaves.
- **Long labels:** the title owns remaining width and may wrap to two lines. Trailing amount or action moves to a second aligned row before text is ellipsized.
- **Enlarged text:** columns collapse, segmented controls may wrap into a vertical radio-like group, dialog buttons stack, and keypad keys retain 48dp targets.
- Insets are consumed once by the activity shell. Fixed keypad, composer, Snackbar, FAB, and navigation shell never overlap system bars or each other.

## 5. Components

Every primitive uses design tokens above and Material Components or Android Views. “Applicable states” means the state is shown only when the component can genuinely enter it; synchronous SQLite lists do not receive fake loading.

### Navigation shell (3 / 4 / 5 destinations)
- **Structure:** use one rounded floating capsule whose outer contour is exactly as tall as the separate AI circle (minimum `60dp` at standard font scale), with at least `16dp` side spacing, `8dp` bottom spacing above the system navigation area, `8dp` transparent shadow room above, a `1dp` neutral outline and a light `3dp` elevation. No trailing start/pause button. The page container extends to the bottom of the available window behind the floating dock; only scrolling tails and anchored controls reserve enough space to remain reachable, and surrounding space shows the page canvas/wallpaper without a separate reserved strip.
- **Variants and width:** five entries: Ledger, Statistics, Assets, AI Assistant and Me. Assets and the AI entry remain conditionally hidden by settings. A floating capsule converges to its visible destinations using an ideal width of `80dp × visible destinations + 8dp`, capped by the width left after the `16dp` shell side padding and any separate AI entry; the whole row (circle plus capsule) is centered. With five visible destinations it uses the full available inner width and splits it evenly. Every visible slot keeps at least a 48dp touch target at normal phone widths, and narrow windows/wrapping labels borrow space from the ideal width before clipping. AI Assistant is an immersive independent page rather than a primary destination: opening it from either AI entry hides the entire `nav_shell` immediately, preserves the real source page on the Fragment back stack, and Back returns to that source with its correct navigation highlight.
- **Optional separate AI entry:** Settings → Bottom navigation style has independent Menu position and AI entry style groups. New installations without a saved style prefer In menu; installations upgraded from the legacy app with no saved style keep the old Separate circle default, and explicit saved choices are never overwritten. Separate circle removes the visible AI slot and places the navigation-specific robot line icon and localized label in an opaque circle on the chosen side, with an `8dp` gap to the destinations. The circle shares the `60dp` minimum height of the dock (growing as a true circle with large text) and one accessible checkable target. The AI page hides the whole shell, so neither the AI menu slot nor the circle shows a selected state while AI is open; closing the session drawer never restores the shell on the AI page. Both controls belong to nav_shell and hide together on secondary pages and the immersive AI page. With AI disabled the circle is gone, the remaining dock regains its available width and the chosen style is retained. Assets remain independently optional. Docked mode draws one full-width opaque card in `nav_shell` with `2dp` vertical shell padding around the shared row height (`64dp` at standard scale), a transparent inner dock, and a de-emphasized separate circle with `8dp` outer/inner spacing, without its own outline or shadow. The separate circle and dock share the exact same measured height in floating, docked and preview layouts. Floating scrolling tails and FABs clear the measured height of the whole shell; the AI page hides the shell and uses its own system-bar and IME safe insets rather than reserving navigation space. The ai_entry_style string lives in bottom_navigation_prefs and participates in existing backups; the one-time compatibility resolution never enables the separate Show AI entry master switch. Choices save immediately and rebind from preferences after view restoration.
- **AI entry side:** show an AI entry position radio group only while Separate circle is chosen. Left is the default for missing/unknown ai_entry_position values; Right is optional. Persist the independent left/right string in bottom_navigation_prefs and include it in existing backup/type validation. Move only the existing circle view before/after the destination capsule, keeping all other menu items in their original order, the same selected state and native click/accessibility semantics. Mirror the `8dp` inner gap and docked `8dp` outer/`2dp` vertical inset; floating centers the complete group inside the `16dp` side insets. Both floating and docked support either side. Hide the position group for In menu without clearing the saved side; disabling the AI master switch also retains it. Returning to the circle style or recreating the settings page rebinds the saved side, and missing preferences do not auto-enable AI.
- **Menu ordering:** the same secondary settings page has one neutral card with a short vertical list of currently visible in-menu destinations. Use 56dp-minimum rows, 24dp icons, 16sp labels and 48dp trailing grip targets; let the outer settings page scroll, not a nested list. Drag only from the grip and apply the live order to the preview while dragging, saving when released/settled; offer accessible Move up/Move down actions and a 48dp Restore default order text button. In-menu AI participates normally; independent AI stays outside sorting and retains its separately chosen side. Store the complete five-entry order as stable comma-separated keys in bottom_navigation_prefs/item_order, sharing the order across floating/docked appearances and existing backups. Reordering a visible subsequence preserves hidden/independent entries in their saved slots; never enable an entry through sorting. Missing/invalid keys use the default order, unknown/duplicate keys are ignored and missing valid entries are appended. Reset changes only order. MainActivity rebuilds menu entries with their original IDs/icons/localized labels and restores the checked ID directly without invoking navigation callbacks. NavigationBarMenu marks every item exclusive-checkable, so programmatic selection checks only the intended target once (never assigns `false` to other items, which would select them) and never fires navigation callbacks. Preserve current page, cold-start destination, restored selection, elastic geometry/accessibility traversal and insets. Rebind after settings recreation and clean up ItemTouchHelper with the view lifecycle.
- **Sorting touch ownership:** on a valid grip ACTION_DOWN, call ItemTouchHelper.startDrag and let the helper disallow interception only on RecyclerView's outer parent. Do not call requestDisallowInterceptTouchEvent from the grip/row: that also disables the RecyclerView interception needed to receive MOVE events. Keep the existing grip target, gesture-end persistence and cancel cleanup. Regression coverage must inject real window-level DOWN/MOVE/UP and DOWN/CANCEL sequences through the nested scroll hierarchy, including repeated immediate/held starts; accessibility moves alone do not test touch dragging.
- **Density and shared height:** the floating/docked row height and the separate AI circle share one content-driven outer height with a `60dp` minimum (standard font scale). Material's `BottomNavigationView` adds this view's padding in `makeMinHeightSpec`, so the custom fallback minimum subtracts padding and the shared renderer assigns the same explicit height to dock and circle, accounting for label padding and selected medium text width. Row height equals the greater of `60dp`, dock content (icon + 2dp gap + measured label + dock vertical padding) and the AI circle's intrinsic square side; large text grows both together without clipping. Keep `4dp` dock outer padding, navigation-specific icons above always-visible `12sp` labels with a 2dp icon-container-to-label-group gap, and center the visual icon/label stack while excluding label-group padding from centering. The selected capsule keeps an even `4dp` inset from the dock contour (width `min(72dp, itemWidth - 8dp)`, height `viewHeight - paddingTop - paddingBottom`). Each native item remains at least 48dp tall.
- **Icons, color and shape:** navigation uses its own 24dp-viewBox rounded 2dp-stroke line icon family (book, bar chart, wallet, robot, person) so other pages' existing icons are untouched; the robot silhouette is slightly enlarged to match the visual weight of the other four, and vectors carry no built-in tint and inherit only the navigation state selector. Dock resolves the current themed `cardSurfaceColor` RGB and forces alpha to 255 (opaque); `navigation_dock_surface` (`surface_light`) is the fallback, including wallpaper modes. Floating keeps a 1dp `navigation_dock_outline` perimeter from the navigation-only token (`#D5D8DC` light / `#4A525C` dark) and soft 3dp shadow; docked is a single full-width card with 12dp top corners, square bottom, no outline or elevation, and a transparent inner dock. One travelling `navigation_dock_selected` capsule (`#E9EBEE` light / `#353C45` dark) covers the selected icon and label; the separate AI circle uses the same selected fill and the same single-selection semantics. Selected icon/text use `onSurface_light`, inactive ones use `onSurfaceVariant_light`; labels are 12sp, normal inactive and `sans-serif-medium` selected. Theme resources provide both light and dark palettes; card-opacity settings do not affect navigation, and the darker navigation outline token is scoped to the bottom bar only.
- **Accessibility:** preserve native collection, destination names, checked/selected states, keyboard activation and elastic press feedback, following visual traversal order. Native item backgrounds/ripples are transparent to avoid a second grey pressed circle over the single selected capsule.
- **Motion:** `ElasticBottomNavigationView` draws a spring-driven selected capsule behind the entire destination. Travel stretches width up to 25% and compresses height, then settles with a damped rebound. Press gently enlarges the icon/capsule (about 6%); release springs back. The separate circle uses a light 1.04 scale press feedback rather than a ripple. Rapid taps retain velocity. System animation duration scale applies, with zero disabling elastic and press motion. Layout changes snap into place; hiding/detaching clears callbacks and transforms. This adapts FlClash NavigationDock motion within Android Views, without adding drag-to-select or background blur.

### Top-level page standard and Ledger reference
- **Top-level page standard:** every primary destination is composed of two parts only: page content and the shared bottom navigation bar. Each destination Fragment owns its own page header and content structure; `MainActivity` owns only the page container and navigation shell. The immersive AI Assistant page is outside this primary set and hides the shared shell while open.
- **Ledger reference status:** the Ledger page is the reference implementation for the top-level page shell, spacing tokens, header placement, scrolling behavior, summary surface, grouped records, and floating action placement. It is a standard-page example, not a template that requires Statistics, Assets, Agent, or Me to copy its content hierarchy.
- **Header behavior:** the Ledger account title, search, and calendar stay fixed above the month pager. Each month’s summary and grouped records scroll vertically together and move horizontally as one ViewPager2 page. Rightward swipes select the previous month; leftward swipes select the next month. Floating actions retain their fixed positions but the ledger shows/hides them according to the scrolling rules below. Other primary pages may use a different header arrangement when their information architecture requires it, while preserving the same header tokens and touch-target rules.

Statistics uses a two-page ViewPager2 for expense and income charts plus rankings. Period controls and the combined summary remain shared. The tab indicator follows continuous page progress, including drag cancellation; tab clicks use the same smooth paging path.

### Headers
- **Structure:** primary title, optional supporting line, leading Back/Menu action, and no more than two trailing actions.
- **Variants:** top-level, secondary/back, dense section header, date-group header.
- **States:** action default, pressed, focused, disabled; title itself is not interactive.
- **Accessibility:** heading semantics; icon buttons have localized action labels, never duplicate the visible title.

### Buttons
- **Structure:** text label with optional leading icon; progress replaces the icon without replacing the accessible label.
- **Variants:** primary black filled, secondary outlined, tertiary text, destructive pale-red outlined.
- **States:** default, pressed, focused, selected/toggle where applicable, disabled, loading, error completion where an async action owns the result.
- **Accessibility:** role Button; state and resulting action announced; 48dp minimum; loading announces “in progress” once and blocks duplicate activation.
- **Motion:** press scales to 0.98 for 100ms; loading/result content crossfades. Reduced motion uses color/state swap only.

### Statistics donut

The summary-to-chart card gap is 8dp, owned solely by the statistics ViewPager2 top margin in fragment_statistics.xml. Its first chart card in item_statistics_type_page.xml has no extra top margin; do not stack another 8dp inside the page. This applies to both income/expense pages and both chart types; internal card padding and the chart-to-ranking 8dp gap remain unchanged.

The custom-period sheet treats Reset as an unrestricted draft (All records), which is confirmable; a single selected endpoint remains incomplete and disables confirmation. Reset, month browsing and date selection use the same validity check. Only Confirm commits: normalize an empty range to the existing ALL preset, select the top-level Custom tab for that preset, and show an unrestricted draft when reopening even if the page holds record bounds internally. Closing the sheet preserves the previously applied range and chart choice.

Chart type is a user choice independent of period selection: changing Week/Month/Year, shifting ranges or switching expense/income must not reset Line/Pie. Custom/All continue to render Pie only, but this is a temporary display fallback, not a new user choice. Return to a supported period restores the chosen type. Save/restore the user's choice in the existing LedgerScreenState chartMode field, including while Custom/All is displayed; do not introduce a global preference.

Keep the ring centered and circular. Every nonzero leaf-category total has its own sector, ordered by absolute amount; never merge residual categories into an automatic Other sector or tie sector count to palette length. A real category named Other remains independent. Search deterministic starting angles for short, non-crossing callouts; never reorder sectors during rotation or enlarge small shares. Follow the ECharts `labelLine` alignment pattern: text is adjacent to the guide-line endpoint, not anchored to the card edge. Guides have at most one elbow, start at the outer edge and their first segment is limited to 0.95 times the outer radius. Outside labels use 14sp full leaf names plus percentages; duplicate leaf names retain their paths. Measure and wrap names with StaticLayout rather than ellipsizing. Label heights participate in collision detection. Full slice names and percentages remain available to accessibility. For three or more sectors, either a leading share of at least 85% or a top-two combined share of at least 90% limits callouts to the two largest items; otherwise consider at most the four largest callouts and drop smaller labels when necessary. This limits labels only: all sectors remain drawn. When two labels are shown, prefer opposite sides and compact placement around the horizontal center. Do not add a complete-composition button, list or sheet; the existing ranking is unchanged.

Chart-only pastel blue, mint, apricot, lavender, rose, aqua, butter and sage use `values/chart_colors.xml` with a night palette. Beyond eight sectors, extend hue from these theme colors while preserving saturation/lightness; the palette never limits sector count. Leaders blend toward theme ink for contrast; text and amounts retain neutral ink. Income/expense amount colors elsewhere are unchanged. Center text uses localized Period expenses/income and the full amount, 16sp down to 14sp. If long amounts or enlarged text cannot fit, place the full text below the ring instead of truncating or reducing below 14sp. The compact donut viewport is 200dp, growing with font scale, with a 63dp maximum path radius; title is 16sp and the existing mode switch has a 48dp target and action-specific accessible name. No chart library is introduced; ECharts is a layout reference only.

### Floating action button
- **Shared primary-page visibility:** Ledger, Statistics and Assets share `ScrollingFabController` for the 24dp direction threshold, 1.5-second fully-idle restoration, Material fade/scale, hidden-action accessibility and lifecycle cleanup. Statistics and Assets use the outer `FabScrollView` only; touch/fling events drive direction, not layout/restoration. Preserve the existing scroll listener, button position, click destination and navigation insets. Asset picker mode never binds this behavior and keeps Add hidden. This extends the Ledger-only scope stated below; month paging and Back to top remain Ledger-specific.
- **Structure:** 56dp black circular or 16dp rounded-square container with one 24dp vector icon.
- **Variants:** add record, add asset, add category.
- **Ledger scroll visibility:** keep existing FAB sizes/positions. Add is initially visible; Back to top is eligible only beyond two visible list viewports and when its existing setting is enabled, hiding again below 1.5 viewports (or at the top). Downward scrolling accumulated over 24dp hides both; upward scrolling over 24dp restores eligible actions. After vertical scrolling, including flings, is fully idle for 1.5 seconds, restore eligible actions; new scrolling cancels the timer. Month paging hides both, with eligibility recomputed for the destination month. Programmatic Back to top suppresses both until complete, then restores Add; a user drag interrupts suppression. Native Material FAB hide/show provides fade/scale; system animation scale zero switches immediately. Hidden/hiding actions cannot accept clicks or keyboard/accessibility focus. Pause/destruction cancels timers and tracked Material animations. These rules apply only to Ledger; bottom navigation, other pages and data behavior are unchanged.
- **States:** default, pressed, focused, disabled. No loading unless the FAB directly starts an async action.
- **Accessibility:** role Button and explicit verb-object label; never announce “plus.”

### Summary card
- **Structure:** concise label, primary tabular amount or sentence, up to three supporting metrics, optional one action.
- **Variants:** one-primary-two-secondary, two-by-two, primary-with-three-secondary, compact-list; status summary.
- **Profile:** overview.
- **States:** default, pressed/focused only if whole card opens a destination, selected in a settings preview, loading only for explicitly requested AI content, error, empty.
- **Accessibility:** one grouped summary description; individual values remain reachable when independently actionable. Income/expense announced in words and signs.

### Record photo count menu
- The per-record photo limit opens an anchored trailing popup rather than a wheel dialog. Show 1–9 in 48dp minimum rows, with a trailing check on the saved value; selecting saves immediately and closes. Outside tap/back dismisses without changing the value.
- Use an opaque themed surface and 20dp corners. Start with a 200dp preferred width, expand to fit complete option labels when possible, and constrain to the visible application window with an 8dp edge gap rather than to the anchor's width. Measure wrapping row heights, checkmark/selector space and all list padding before showing. Prefer below when the entire menu fits there; if below cannot fit the content and above has more room, open above. When neither side fits the whole menu, choose the larger side and cap height for internal vertical scrolling; ties prefer below. If neither side can display even one complete option plus padding, use the safe window area rather than an unusable sliver. Full-fit menus start at the first item; only overflowing menus scroll to reveal the checked item. Never add padding after display. Keep long labels wrapping without ellipsis/horizontal scrolling, clip the complete menu surface at its rounded outline, and dismiss on host destruction or anchor detachment. Limits, defaults and existing photos are unchanged.

### Profile settings consistency
- Profile shares `NavigationScrollTail` with Ledger, Statistics and Assets; see Bottom navigation style preference. Preserve full-height floating content and `clipToPadding=false`, without fixed 96dp padding or a separate reserved bottom region.
- Profile includes First day of week with Sunday/Monday in the existing rounded checkmark menu. Default Monday; summaries update immediately. Calendar weekday headers and cells always use the same saved order, and weekly statistics/search share those boundaries. Never reinterpret recurring task weekday identities.
- Profile rows use a 56dp minimum content-growing height, 16dp horizontal and 12dp vertical padding, 16sp titles and 14sp supporting text. Per the owner's revised preference, current option values occupy a separate end-aligned 14sp muted column immediately before the trailing affordance, rather than sitting under the title. Keep actual descriptions below the title and switches in their original trailing position. Explicitly map the ten existing option-result IDs; do not classify every secondary text as a value. Limit results to 42% of available text width after row padding, value spacing and trailing-icon space; long values use a static single-line end ellipsis, while titles/descriptions may wrap and the row grows. Full values remain in TextView text/accessibility and in the existing selection surface. Recompute the width cap on layout/window/font changes. Navigation affordances stay at the end; cloud backup and About also have chevrons. Preserve row/control IDs, click/consent handlers and preference persistence.
- SettingsRowLayout applies this shared binding once when Profile inflates. Toggle rows forward taps to the existing enabled switch handler, preserving any consent flow; disabled switches cannot be activated through the row. Informational hint actions remain individually available.
- Language, bottom-navigation style and entry-layout choice pages share 56dp minimum rows, 16sp labels, 14sp descriptions, trailing theme-aware radios and whole-row feedback. Their card contents scroll below the shared secondary header on small windows/large text. Native checked state is not independently restored over the preference; rebind after view-state restoration. Appearance retains the same trailing-choice language and cross-group mutual exclusion.
- Income/expense colors, week start and photo count share the rounded checkmark menu in SettingsChoiceMenu. Select to save and refresh the summary immediately; outside tap/back cancels. Color choices start at a 280dp preferred width and the others at 200dp; allow content-driven expansion within the visible window, measure all wrapping and padding before display, and fully reveal short lists without initial selection-induced scrolling. Placement/height adapts to visible-window and anchor changes without scrolling the underlying settings page. Right-aligned row summaries may remain ellipsized; the opened menu must show complete labels. Other account pickers and explicit-save forms retain their existing workflows.

### Appearance choice rows
- Solid/Picture palette options follow the Language page: 16sp start-aligned labels and a trailing single-choice circle, 56dp minimum row height, 16dp start padding and 24dp end inset. The entire row is clickable and grows for enlarged text. Checked uses onSurface, unchecked uses onSurfaceVariant, and disabled states remain perceivable.
- Retain native RadioButton/RadioGroup semantics and existing cross-group exclusivity, state restoration and import-time disabling. Only the indicator moves; wallpaper selection, opacity and apply behavior remain unchanged.

### Transfer account selection
- Source and destination use two independent compact 12dp neutral cards on a transparent container, each min 72dp high with 16dp padding. A compact 48dp row between them contains a small downward arrow and a labelled Swap accounts button. No large enclosing white surface, diagonal curve or decorative underlines.
- Each selected account presents its actual 32dp identity icon on the left, 16sp name (up to two lines with static end ellipsis) with a 12sp source/destination caption in the middle, and the complete 16sp balance on the right. Names and balances share the remaining width; long balances may wrap rather than truncate. Unselected accounts show only the explicit Choose source/destination account prompt. Match bank/brand/category icon resolution and preserve brand colors. Balance accessibility text retains the Current balance label without repeating it visually.
- Balances use full grouped values with two decimal places and tabular figures. Never marquee, abbreviate or ellipsize balances; allow wrapping. An unselected account shows an instruction, not a fabricated zero balance. The transaction amount remains the main numeric focus.
- Keep existing asset picker callbacks, exclusions, swap semantics and per-type draft restoration. The account card content scrolls vertically when the window or large text needs more space, without moving the pinned amount panel/keypad or changing wallpaper behavior. Card children remain transparent in picture mode.

### Record group and record row
- **Structure:** one outlined group card per date/section; rows contain category icon, title/description, metadata, and aligned signed amount, separated by subtle lines.
- **Variants:** overview today row, dense Ledger row, asset-record row, swipe-revealed destructive action.
- **Profile:** overview rows on Ledger and Assets; dense elsewhere.
- **States:** default, pressed, focused, selected during multi-step action, swipe/reveal, disabled while deletion transaction resolves, empty at group owner. No per-row card and no fake loading.
- **Accessibility:** row role Button when editable; announces category, description, date/time, income/expense, amount, and available actions. Swipe action has an equivalent accessibility action.

### Asset card
- **Structure:** account icon, name, type, tabular balance, optional status/action row inside one meaningful entity card.
- **Variants:** active, archived, summary compact.
- **Profile:** overview for list, dense for archived management.
- **States:** default, pressed, focused, selected, archive pending, disabled/protected, empty at list owner, error inline when a safeguard rejects deletion.
- **Accessibility:** role Button for open; archive/restore/edit are separately named actions. Copy acknowledges name-based association limits where relevant.

Asset-detail history also contains read-only Initial balance / Balance adjustment rows. Reuse the existing record-row geometry, themed card surface, 12dp group corners and long-amount fitting; use a quiet edit icon with the existing warning palette and a neutral signed amount, never income/expense colors. Show the event date and before → after balance. These rows have no bill-detail, edit, delete or swipe action, and their amount never enters the date header's income/expense totals. Ordinary bill rows retain ledger provenance and their existing detail navigation. Do not copy the reference screenshot's repayment action, monthly filter or whole-page styling as part of this addition.

Tap a closed archived asset row to open the same account detail, marked Archived below the account name. Keep the balance and paged history visible and hide account editing, the More menu, new record and transfer. The owning ledger has direct 48dp Unarchive and Delete icon buttons at the end of the toolbar, with accessible names and a destructive tint on Delete. Keep the equivalent swipe actions on the list for the owner: a tap on a revealed row closes it first. Successful unarchive or confirmed permanent deletion returns to the refreshed archive list. Sharing ledgers can view the account but have no archive management actions.

### Settings group and settings row
- **Structure:** one outlined group card with section label outside or in the card header; rows use title, current value/help, optional icon, and trailing switch/chevron.
- **Variants:** navigation, switch, value/dialog, status.
- **Profile:** overview group; dense rows when the group is long.
- **States:** default, pressed, focused, selected/value active, disabled, inline error. No individual row cards.
- **Accessibility:** row exposes one unambiguous role. A switch row does not create a second duplicate click target; state and action are announced.

### Dense row and category tree row
- **Structure:** stable 52dp row, optional ancestry rail/depth label, icon, wrapping label, trailing expand/select/action affordance.
- **Variants:** parent expanded/collapsed, leaf unselected/selected, depth-overflow, protected, session row, picker row.
- **Profile:** dense workflow.
- **States:** default, pressed, focused, selected, disabled/protected, empty at tree owner, inline error for rejected operations.
- **Stress:** levels 0–4 indent visually; levels 5–50 keep text aligned and expose `Lx` plus ancestry. Long labels wrap; 200+ rows virtualize.
- **Accessibility:** tree/item role, level, expanded/collapsed, selected state, parent versus selectable leaf, and available action are announced. Parent tap expands; only leaf confirms record binding.

### Segmented control and filters

Category management expense/income tabs use the Statistics type-selector visual language: a single 12dp neutral `cardSurfaceColor` fill, transparent tab children, centered 16sp labels, bold `colorOnSurface` for the selected tab, `editorial_text_muted` for the other, and a centered 28dp × 2dp underline moving with native 180ms tab selection. Category tabs retain their 48dp touch height and native tab accessibility.

- **Structure:** one outlined 8–10dp container with two to five choices; compact filter buttons sit in one scroll-free wrapping cluster or open a deeper filter sheet.
- **Variants:** two-way record type, Ledger Statistics/Details, chart mode, period presets, filter trigger.
- **States:** default, pressed, focused, selected, disabled, error for invalid range.
- **Accessibility:** tablist/tabs for view switching; radio group for mutually exclusive values. Selection is text/shape/weight plus tint.
- **Motion:** selected marker translates 180ms using transform and fades; reduced motion swaps immediately.

### Fields
- **Structure:** label above or within a vertical field group, editable value, optional helper, inline icon/action, and inline error below.
- **Variants:** text, secret with reveal, amount display/input, read-only picker row, multiline composer.
- **States:** default, pressed for picker, focused, selected text, disabled, loading only for async validation if introduced, error, empty.
- **Accessibility:** role EditText/Button as behavior requires; label is programmatically associated; error is announced and remains visible; secret reveal announces current masked state and resets masked on recreation.

### Fixed keypad
- **Structure:** fixed in-page 3×4 grid for digits, decimal, zero, and Backspace; expense/income switch remains separate above it.
- **States:** key default, pressed, focused, disabled on rejected input boundary; amount error appears at amount field, not on every key.
- **Accessibility:** every key is at least 48dp; announces “Digit N,” “Decimal point,” “Delete last digit,” and long-click “Clear amount.” Hardware and accessibility input use the same reducer.
- **Motion:** key press uses surface change and 0.98 scale; reduced motion uses surface change only.

### Bottom sheet
- **Structure:** scrim, 16dp top-corner outlined surface, drag handle, title/description, scroll owner, optional fixed actions.
- **Variants:** date, asset, category, period/filter, generic picker.
- **States:** opening, default, focused child, selected row, empty, inline error; loading only for true asynchronous content.
- **Accessibility:** modal dialog semantics, initial focus on heading or selected value, focus trapped, Back closes, dismiss action named, focus returns to trigger.
- **Motion:** secondary surface slides upward 24dp while fading over 260ms; scrim fades over 180ms. Reduced motion uses a 120ms fade with no translation.

### Default expense/income account picker
- Excluded-from-total accounts display an independent 14sp status badge immediately to the right of their name with a 4dp gap, using warning_container/warning_primary and 6dp corners. Wording is 不计入 / Excluded. Use a start-packed horizontal chain: reserve the badge's full content width and constrain/ellipsize the single-line name first, so short names keep the badge adjacent and long names never push it offscreen. The badge is never ellipsized or hidden for an excluded account; allow its height to grow for enlarged text and include the status in the accessible row description. Normal accounts and the No asset action hide this badge on every bind. This is informational only: no balance, selection or inclusion rule changes.
- Default account settings have a dedicated Material bottom sheet, not the full asset-management page. Use an opaque themed surface with 24dp top corners, a drag handle, a 22sp purpose-specific title and 14sp concise help, plus a 48dp close target. Fit content for small pools; cap height at 75% of available window height and scroll the list. Keep the header/search outside the list and respect system navigation insets/keyboard resizing.
- Rows are min 72dp with 36dp real asset/bank icons, single-line 16sp names (end ellipsis; full names exposed to accessibility), and full grouped 14sp balances underneath. Preserve bank/brand artwork colors and the excluded-from-total indication. Use a quiet neutral selected surface and a trailing check, with checkable accessibility state. No management actions, independent row cards, marquee or fake loading.
- Show search for more than five accounts (and while a saved query is active); match account names, category labels and localized bank names. Group accounts in the asset page's Funds, Credit, Top-up, Investment, Receivable and Payable order, with quiet 14sp section headings rather than nested cards. Hide empty groups, including during search. Pinned accounts lead only within their own type, preserving stored order within pinned/unpinned subsets; do not duplicate them in a separate pinned section. A freshly opened sheet starts at the list head (the No asset action when available, otherwise the first group header), never automatically at the selected account. Preserve the selected account's highlight/check without reordering it. Retain query/list restoration across recreation rather than forcibly scrolling back to the head.
- AssetPickerSheetFragment shares the grouped presentation between default settings and record entry/edit/recurring pickers; concrete fragments retain separate result keys. Tap a valid account to return its immutable ID; only the default Settings host saves a default preference. Back, scrim, close or swipe dismisses without saving. Empty pools/search results have clear distinct guidance.
- Optional ordinary income/expense entries alone may prepend the existing No asset action (ID 0 at their result boundary). Default settings, transfers and recurring entries keep it disabled. Preserve destination flags, excluded counterpart IDs, task-ledger scope and the entry keypad shown/dismissed hooks; never interpret ID 0 as a stored asset or share default-setting writes with drafts.

### Dialog
- Category management uses a shared rounded bottom-sheet family for add/edit, merge targets, merge confirmation and deletion confirmation. CategoryEditorSheetFragment shows a 22sp heading/close action, full path, a 52dp icon beside a rounded outlined 16sp name field, existing color choices with checkmarks, separate Merge/Delete actions on edit only, and one primary Save footer. Preserve existing icons/colors and state across picker cancellation/recreation; unsaved close requires confirmation, and merge/delete never implicitly save drafts. Disable editor swiping to avoid losing edits; Back/outside/close share the dirty-state guard. Icon foreground contrasts against the composited chosen background. CategorySheetUi supplies opaque themed surfaces, 24dp top corners, content-dependent height capped at 75% of visible space, IME-aware resizing, scrollable body and fixed actions with navigation inset handling. Search merge targets when there are more than five, show full wrapping paths in a virtualized list, keep compatibility validation unchanged, and show aggregate impact before optionally expanded details. Destructive actions use error semantics and separate confirmation; no three-button footer. Dismiss auxiliary sheets when the host view is destroyed; do not change drag/reorder, financial merge or migration rules. The old full-page AddCategoryFragment remains as unused compatibility code, not an active management route.
- **Structure:** scrim, 16dp outlined surface, heading, concise body/form, error region, and actions.
- **Variants:** confirmation, text entry, single choice, protected-action explanation.
- **States:** default, focused, selected choice, disabled confirm, loading only for async confirm, error.
- **Accessibility:** modal dialog role, heading relationship, trapped focus, ordered actions, destructive action named specifically, focus restored on close. Actions stack at enlarged text.

### Chat bubble
- **Structure:** sender label or accessible sender metadata plus one bubble; assistant aligns left on neutral surface, user aligns right on pale cyan; errors append a compact status line rather than a nested card. Model text uses a safe local Markdown subset (headings, unordered/ordered lists, blockquotes, bold/italic/strikethrough, inline code, fenced code) rendered with spans; raw stored content, history and provider payload stay unchanged. HTML is never interpreted, links are never auto-opened, and local notices/status lines stay outside the model bubble.
- **Variants:** assistant, user, partial assistant, generating placeholder, error-retained partial.
- **States:** default, selected text, streaming/loading, partial, error. No decorative AI gradient.
- **Accessibility:** announces sender then message. Streaming updates are throttled and announce meaningful completion/status changes rather than every chunk.

### AI financial operation cards and native confirmation preview
- **One card family:** successful chat create/update/delete receipts use the dedicated `view_ai_receipt_card` family (`bg_ai_receipt_card` / muted variant): a slightly lighter surface above the page background, 18dp rounded corners, no obvious outline and about 16dp inner padding, following the app light/dark palette. Query cards, read/status/options cards and the native pending preview keep the existing compact family (`bg_ai_record_card`, 12dp rhythm) so shared layouts never alter query or pre-confirmation surfaces. Ordinary chat bubbles and unrelated pages keep their existing treatment. Essential account, date, ledger, scope, status-detail, sharing/disclosure and technical-detail copy uses at least 14sp; 12–13sp is reserved for status/caption labels. Long ledger/category/account/note/destination text wraps instead of ellipsizing or silently clipping; balance preview rows stack name and full amount vertically for narrow/large-text layouts.
- **Successful-write reply presentation:** after exactly one successful native write, keep the native receipt card as the primary result. Unless the current request explicitly asks for detail, analysis or continuation, fold the model prose by semantic paragraph rather than a short-receipt/keyword whitelist: acknowledgements, factual query recaps, extra transaction lists, totals and routine narrative default behind “View AI reply”. Old-task follow-up questions fold only when the same paragraph refers to a prior/separate item and says it is unresolved or still awaiting confirmation; paragraph-level matching survives soft line wraps. A generic current-turn “please confirm” question, actual risk/warning and analysis/advice remain visible. Table rows fold independently even when adjacent prose is direct, and expand as readable labeled rows rather than raw pipes; fenced code remains literal. Explicit composite requests retain their native query cards and prose. Failed/partial outcomes and local safety notices are not split by this rule.
- **Record results:** successful create/update/delete chat receipts use one unified three-part card: (1) top row with a small check circle and muted status (`Recorded` / specific `Modified <field>` or `Modified N items` / `Deleted`) on the left, and `Details ›` on the right only for create/update when the detail callback exists; remove the old full-width bottom detail row. When the callback is available the whole create/update card is clickable/focusable with an 18dp clipped ripple, calls the existing local ledger/session/raw-row-anchor validation and history path, and carries an accessible description of status, title, amount, type, account, ledger/date, changed fields and detail action; deleted cards are never clickable/focusable and have no `Details` label or ripple. (2) Middle row with a 40dp circular category/transfer icon, the note as the prominent bold title and category path as secondary text; without a note the category/transfer title appears once with no repeated subtitle. Transfers preserve the transfer label plus both full accounts and any non-zero fee; all amounts use the larger bold project income/expense/transfer color with sign. Update cards keep the specific modified status and only actual changed fields as gray Before and pale-cyan After blocks with a downward arrow inside the same card. Delete cards stay muted with the amount struck through and a high-contrast neutral amount color. (3) A thin divider above an adaptive footer. The account(s) and ledger/date metadata share a row when measured width leaves a useful account column; when it does not, the account keeps the full row and metadata stacks below it. Ledger name and full date keep the non-breaking middle-dot separator only when that pair fits on one line; otherwise they use separate natural lines with no orphan separator. Transfers show both full accounts and `Incl. fee ¥x` when non-zero. Never ellipsize or cap account/context lines; large text and narrow windows wrap or stack. Layout switching occurs only when width or measured text requires it, so repeated binds do not request layout continuously. Pre-action reads/options in a write turn and all intermediate read/option/query cards in a clarification or clarification-fallback turn are collapsed under one default-closed expandable “View processing steps · N” toggle (`ai_process_*_count`), keeping evidence and the message-level partial-coverage warning outside the fold; explicit `query_records`/`get_record` native results keep compact direct cards, advice keeps its existing folded Analysis process with direct advice body (no nested process fold), and status-only paths keep a clear state. Whenever a partial query is actually folded (including via the local `fold_process_cards` flag), its coverage warning stays visible outside the fold. A model move from plain text to structured clarification is local-only: the fenced `cardtally-clarification` JSON signal is parsed/validated locally and never displayed raw; invalid markers degrade to a safe native error, while legacy services' short plain-text questions remain visible unchanged. A clarification turn never also shows the model's long duplicate prose bubble. Persistent YOU/Assistant labels are removed and the ready status does not reserve model-name space. No success label (`Recorded`/`Deleted`/`Completed`) may appear before native confirmation. Local wait/notice/terminal copy is never displayed as model text: stored transcripts retain existing local notice prefixes for history/context compatibility (`ai_record_no_writes`, `ai_record_followup_failed`, `ai_record_analysis_incomplete`; cancel/expire no longer add misleading follow-up/analysis text), `AiChatMessage.localNotice` persists native follow-up/analysis/write-already-completed notices in local supplement only, and both legacy and new stored prefixes are stripped for display while retaining original content/history and outbound boundary. If record-mode model text claims a write or expresses write intent without a native write/status card, a visible “No record was written” warning renders beside the text; native status titles distinguish cancel/expire/local failure from follow-up failure and successful-write follow-up failure (“Model follow-up incomplete”, with no-repeat guidance). For successful write cards, use Successful-write reply presentation above. For complete read-only combinations (query/read cards with optional options), retain the conservative receipt/detail-restatement fold: only affirmative natural acknowledgement and structured-field restatements fold, while unknown paragraphs, percentages/comparisons, cautious wording, advice, plain chat, follow-up questions, incomplete/failed results and options-only turns remain visible. Keep original text/history and per-row expanded state; explicit query cards and advice body stay visible. Partial coverage notices render outside folds as a message-level warning; streaming wait text uses a separate live-status line instead of a transient model bubble. All disclosure controls (thinking, analysis, processing steps, AI reply, sharing/technical details) share a 14sp medium label, right/down chevron, at least 48dp touch target and expanded/collapsed state description while preserving the 2-line thinking preview and full collapse of analysis/process/reply/disclosure bodies.
- **Query and status results:** query cards lead with date/keyword/category scope, returned count for the current page and whether more results follow; never invent totals or full-period claims. Explicit record-list requests show compact rows directly; spending advice keeps the model answer first and puts evidence rows in the default-collapsed analysis process. Empty, options, rejected, cancelled, expired and failed paths use compact semantic status cards; a status-only result does not duplicate the same sentence in a bubble. Pending confirmation uses the same surface with one primary review action and one secondary cancel action.
- **Native confirmation preview:** a single-layer Material bottom sheet titled by the action, with one quiet ledger line that adds the target record # only for update/delete (create omits it without placeholder), one compact summary card using the same compact result language (no repeated ledger/title), inline update field diffs, balance changes by account name without IDs, shared-ledger warnings only for other ledgers and only when this operation actually changes a balance, pending-deletion wording (never Deleted styling or amount strikethrough before confirmation) with irreversible/attachment consequence notes. Below balance impacts, sharing disclosure and technical details are two independent default-collapsed rows with the same small secondary-color chevron and 32–36dp perceived height inside at least a 48dp touch target. The sharing row always shows the concise real destination on its right, and includes that destination in its accessibility description: only the standard HTTPS 443 official `api.deepseek.com` endpoint uses the DeepSeek short name; non-standard schemes/ports preserve the real host and port, while other standard HTTPS 443 services show the actual host. A compact sharing summary and expiry remain visible, while the full disclosure and technical details expand separately without duplicating each other; share destination, ledger and detail copy wrap fully for long host/port, ledger names, narrow windows and enlarged text. A fixed footer provides secondary Cancel and primary Confirm record/update/delete buttons; swipe-down, outside tap and Back cancel through the same rejection path, while confirmation remains single-use. Only a successful delete result uses Deleted styling. Native confirmation/business rules, audit and outbound data remain unchanged by display-only normalization.
- **Clarification card:** when an explicit single new-record request (tools enabled) is missing details, show one compact `view_ai_clarification_card` (“Needs details · Not recorded” / 待补充 · 未记账) using the compact outlined card family, with a short description/title, known date/type/category summary, optional short question, remaining count, and only unresolved rows in priority order (payment account, destination account for transfers, amount, category, date, type). Each row has at least 48dp actions; approximate wording detected locally or in the signal keeps the amount as an explicit `是 ¥x.xx` candidate plus `修改金额` (empty input, project 2-decimal/positive/finite-integer-fen validation, never preselected); accounts open the existing local asset picker with real active accounts, and non-transfer rows explicitly offer `暂不关联`; dates/types/categories use local native pickers. Category/asset IDs are accepted only when returned by a real tool in this turn; channel words are detected locally and never mapped to a guessed account even without `payment_hint`; model `no_asset` never resolves the local choice; invalid fees are rejected rather than coerced to zero. If the model bypasses the explicit signal and directly calls `create_record` on the same single-new-record turn with approximate wording or a payment channel, validate the provided fields with the same rules and convert it into the same local card using current-turn sources/local channel+approximation constraints: no write, no model follow-up, no guessed account, no preselected approximate amount, no change to other tools; the unexecuted write is audited as a failed terminal with no confirmation time/raw arguments/target snapshot. Normal complete create, transfer, update and delete keep their existing flows. A natural-language supplement sent while a card is active still starts a new turn and invalidates the old card; only a conservative clear-field supplement in the same session/ledger with an active unexpired card retains one local clarification-continuation intent (generic prompt note, never local card fields), while query switches, chat, cancellations, edits and ambiguous messages stay normal turns. Missing fields are derived locally and must be complete before `预览账单` is enabled. The card is interactive only while it is the live last assistant suggestion from this view instance, matching current session/LedgerSession ledger, tools enabled, not sending, a live-only in-memory config check (no key-derived value persisted), and within its 10-minute TTL; history reload, session/ledger/config change, new message, pause/destroy or expiry leaves it read-only with an explicit unavailable/expired message. Before confirmation, re-check the current ledger and card/preview expiry; an expired confirmation audits as `expired`; the asset picker guards against duplicate opens. Clicking Preview builds one existing `create_record` proposal from explicit local values, validates through `AiRecordEngine.prepare`, audits propose, and uses the same native Material preview sheet with an explicit on-device-only disclosure (`sendResultToModel=false`): confirmation is single-use; write, audit success and the success receipt message commit atomically in the same SQLite transaction via an optional callback (row count checked; rollback on failure; existing callers unchanged); after commit the card is consumed immediately and UI refresh failures never become write failures or retry authority; historical processing cards, necessary notices and non-duplicate prose remain; no follow-up model request is made and selected local fields/results are never sent out. Cancellation, misclick, stale/late callbacks and double confirmation write nothing.
- **Trust boundary:** card snapshots are immutable operation-time local data generated from real records, stored only in local chat metadata (existing `reasoning_content` supplement, no migration), never parsed from model text or redrawn from record IDs, and never sent as model context. Clarification cards follow the same local supplement boundary (UUID, current session/ledger, explicit local edits, TTL, local process-fold flag; never sent as model context or confirmation); API keys and derived configuration fingerprints stay in live memory only and are never persisted in cards/backups. Display strips only the unique clarification marker without parsing JSON; generic JSON/examples/history remain untouched. When a card is present, non-duplicate prose/questions/risks stay visible and only long repetitive explanation folds behind an expandable reply toggle. Detail navigation validates the current ledger, session scope, current row presence and raw-row anchor so deleted, edited, cross-ledger or reused IDs do not navigate.

### Session row
- **Structure:** dense row with title, updated metadata, selected marker, and optional long-press rename action.
- **States:** default, pressed, focused, selected, disabled while sending, empty session list, inline error.
- **Accessibility:** role Button; selected session and rename action announced. Long press has an equivalent custom accessibility action.

### Skeleton
- **Structure:** neutral blocks matching final geometry inside the owning card/row, never a generic spinner.
- **Applicability:** explicit AI overview/chat network work or another proven asynchronous load only.
- **States:** loading and reduced-motion loading.
- **Accessibility:** owning region announces loading once; skeleton shapes are hidden from TalkBack.
- **Motion:** 800ms low-contrast opacity pulse; reduced motion uses a static neutral fill.

### Inline error
- **Structure:** pale-red icon, concise error text, and one local recovery action when recoverable.
- **States:** error default, focused action, retry loading, resolved.
- **Accessibility:** live region for new errors; does not steal focus unless the current action cannot continue.

### Concise empty state
- **Structure:** optional 24dp outline icon, one plain heading, one sentence, and at most one action. It lives in the content region, not another card nested in an empty card.
- **Variants:** no records, no filtered results, no assets, no categories, no sessions/configuration.
- **Accessibility:** heading plus next action; distinguishes globally empty from filter-empty.

### Undo Snackbar
- **Structure:** dark neutral bar above navigation/keypad/composer with concise result text and one “Undo” action.
- **States:** shown, focused action, undo in progress, restored, expired/dismissed.
- **Accessibility:** polite live announcement; Undo is a 48dp action and announces restored result exactly once.
- **Motion:** translates upward 16dp and fades over 180ms; reduced motion fades only. Placement never obscures navigation or fixed input.

## 6. Motion & Interaction

Motion communicates input, selection, spatial origin, and completion. It never decorates static content. Android interpolators approximate the referenced beui.dev Button, Tabs, and Bottom Sheet mechanisms without adding a motion library.

| Token | Duration | Easing / Android mapping | Usage |
| --- | --- | --- | --- |
| `motion.press` | 100ms | fast-out-linear-in | Button/key press scale and surface |
| `motion.micro` | 140ms | linear-out-slow-in | Icon/content fade and focus halo |
| `motion.selection` | 180ms | fast-out-slow-in | Segment/nav selected marker |
| `motion.surface` | 260ms | emphasized decelerate | Sheet/card secondary-surface slide |
| `motion.scrim` | 180ms | linear | Scrim fade |
| `motion.skeleton` | 800ms cycle | ease-in-out opacity | Async skeleton only |

### Interaction rules

- Spatial motion uses `translation`, `scale`, and alpha only. Do not animate layout width, height, margin, padding, top, or left.
- Secondary pages and sheets use the signature card slide: translate from the navigation edge or 24dp below while fading into the outlined surface. It clarifies origin; it is not a page-wide flourish.
- Bulk lists do not stagger. Selection changes may animate the indicator, not every row.
- Every interaction is interruptible. Repeated taps do not queue animations or duplicate transactions.
- Pressed feedback begins immediately. Async actions enter loading within 100ms and retain a stable accessible label.
- **Reduced motion:** when Android animator duration scale is off or accessibility reduce-motion behavior is available, remove translation/scale and use a 120–140ms alpha/state swap. Skeleton becomes static. No task or information is lost.

## 7. Depth & Surface

### Strategy: mixed outline plus very light shadow

One lighting direction applies everywhere: light falls from top center, so shadows fall subtly downward. The outline carries structure; shadow only separates meaningful floating/elevated surfaces.

| Level | Recipe | Android resource mapping | Usage |
| --- | --- | --- | --- |
| Flat group | White or subtle surface + 1dp `color.border`, 0dp elevation | `CardTally.Card.Group` (new) | Grouped settings, dense row groups, filters |
| Resting card | White + 1dp `color.border` + 1dp visual downward shadow at ~5% black | `CardTally.Card.Resting` (new), 1dp elevation | Summary, asset, record date group |
| Floating control | White/ink + 1dp border + 2dp downward shadow at ~7% black | `CardTally.Card.Floating` (new), 2dp elevation | Navigation shell, FAB, Snackbar |
| Modal | White + 1dp `color.border.strong` + 6dp downward shadow at ~10% black | `CardTally.Card.Modal` (new), 6dp elevation | Sheet, dialog, drawer |

### Surface rules

- Outer cards use 12dp radius; prominent summary, navigation, sheet, and dialog surfaces use 16dp. Inner controls use 8–10dp.
- Never nest two fully outlined/elevated cards. A card’s internal hierarchy uses spacing, typography, pale surface blocks, or subtle separators.
- Dense rows share one group outline. Individual rows have no radius or shadow.
- Cyan/red status containers are flat inside the parent and do not gain independent shadow.
- No broad blur or glass. Scrims are translucent neutral color only.
- Shadows use the same neutral hue and downward direction. No colored shadow, halo, or glow.

## 8. Accessibility Constraints & Accepted Debt

### Inclusive personas and constraints

| Persona / context | Design requirement | Primitive-showcase proof |
| --- | --- | --- |
| Screen-reader user managing finances | Clear role, name, state, value, and action; logical traversal; no color-only meaning | Navigation, field error, tree parent/leaf, chat sender, Undo semantics are annotated |
| Low-vision user with enlarged text | 1.3x and 2.0x text reflow without clipping, overlap, or lost actions | Long bilingual labels, stacked actions, wrapping rows, amount fallback scale |
| Motor-impaired or situational one-handed user | Every action at least 48×48dp; swipe and long-press have equivalent actions | Keypad, row delete, session rename, FAB, sheet close |
| Motion-sensitive user | No essential transform motion; reduced-motion fade/static alternatives | Sheet/card slide, selected marker, Snackbar, skeleton alternatives |
| User reviewing 200+ records | Stable geometry, virtualization, date grouping, no decorative list motion | Dense record group pattern and explicit virtualization note |
| User navigating a depth-50 category tree | Bounded indentation, level/path disclosure, parent/leaf distinction | Levels 1–4 plus L50 rail/breadcrumb stress row |
| Bilingual Chinese/English user | Natural CJK breaks, two-line English labels, system font glyph coverage | Long Chinese and English labels in overview and dense profiles |

### Accessibility constraints

- Target WCAG 2.2 AA-equivalent Android outcomes: 4.5:1 body text, 3:1 large text and meaningful icons, visible focus, non-color state cues, and no flashing.
- All interactive targets are at least 48dp even when the visible icon is 20–24dp.
- TalkBack exposes role, name, state, value, and action. Collection position/level is exposed for navigation, lists, and trees.
- Focus enters modal surfaces predictably, remains inside them, and returns to the invoking control after close.
- Focus order follows reading order. Conditional navigation changes do not strand focus; unavailable active destinations return to Ledger.
- Charts require text equivalents and labeled values; color is secondary.
- Async status announcements are concise and throttled. Streaming text does not announce every chunk.
- Error, empty, loading, and disabled states use plain language and preserve a recovery path where recovery exists.
- Secrets, API keys, personal finance values, user text, and device identifiers must not appear in screenshots, logs, evidence, or content descriptions.

### Primitive showcase gate

Before any product screen is generated or implemented, one primitive/state board must demonstrate:

1. Neutral and semantic tokens, typography, spacing, radii, border, and shadow direction.
2. Navigation in 3/4/5 variants; headers; buttons/FAB; summary, record, asset, and settings structures.
3. Dense rows, segmented controls/filters, fields, fixed keypad, sheets, dialogs, chat bubbles, and session rows.
4. Default, pressed, focused, selected, disabled, loading, error, and empty states where applicable.
5. Skeleton, inline error, concise empty state, and Undo Snackbar.
6. Depth-50 category strategy, 200+ record pattern, long Chinese/English labels, and enlarged-text reflow.
7. No product-page composition: the artifact is a labeled state harness, not a dashboard mockup.

### Accepted debt

| ID | Item | Location / affected users | Why accepted | Owner / exit condition |
| --- | --- | --- | --- | --- |
| `DEBT-ASSET-IDENTITY-001` | Resolved for newly created records: records now store immutable asset IDs; legacy name fields remain display-only compatibility data. | Asset cards, asset records, archive/delete messaging | The financial store is reset at the current development boundary, so new records no longer depend on asset names for balance mutation. | Keep ID-based binding in all future record and transfer changes; remove compatibility name queries after the next cleanup pass. |
| `DEBT-CONNECTED-QA-002` | Connected ADB/device QA is user-waived and was not run for this task because no connected target is available. | Runtime interaction, TalkBack, actual Android font scaling, and motion claims | This task creates the design contract and Stitch showcase only; static inspection cannot prove connected-device behavior. It must never be reported as passed. | Todo 18/19 on an agent-controlled Android target, or explicit future owner acceptance of remaining runtime evidence gaps. |

No accessibility defect is accepted by this document. Any newly discovered accessibility debt requires explicit user acknowledgement, affected-user detail, severity, exact location, and a remediation owner before it can be added.

## About and updates

Settings → About is a secondary page using `view_secondary_header`, 16dp gutters and 12dp neutral cards with 0dp stroke: app identity/version, manual updates and diagnostic logs. The Settings entries for About and Cloud backup use the same borderless cards. Cards resolve `cardSurfaceColor`; text retains full opacity. Update status, progress and actions remain inline. Download consent uses a native dialog and installation uses the system installer; actions have at least 48dp targets. The diagnostic card has an off-by-default recording switch with supporting text, Export logs via the system document picker, and a destructive Clear logs action with a native confirmation. Turning recording off keeps existing logs available for export.

## Cloud backup

The connection card offers Share QR code and Import QR code with 48dp-minimum actions, followed by a concise credential warning. Sharing reads the current form, not the full saved CloudConfig: endpoint, username, login password and directory only. A native scrollable consent dialog explains that the code is unencrypted; Also share backup encryption password is unchecked on every opening, and checking it reveals a bold, live-announced warning that recipients may download and decrypt financial backups. Generation requires explicit risk acceptance. The code dialog displays functional black/white QR artwork with a white quiet zone regardless of theme, and provides Share image via the system chooser. Consent, code and import-preview windows and the camera screen use FLAG_SECURE; exported images remain copyable by recipients. Import offers camera or a system image picker, then a native review with endpoint, username, directory and masked password presence only. Confirm fills the draft, never connects, saves, schedules or restores. An absent backup password clears the old draft password; Remember password and Automatic backup are unchecked in the draft, retention is unchanged, and saved settings/jobs remain untouched until Save. Invalid/unsupported codes change nothing and never appear verbatim in errors. QR image generation, decoding and export run off the UI thread with visible progress, bounded images and lifecycle cancellation; new QR actions are disabled during cloud operations.

Settings → Cloud backup is a secondary page with the shared header, 16dp gutters and two 12dp neutral cards with explicit 0dp stroke for connection/configuration and backup history. Only WebDAV is offered, as a static protocol label without a storage-type selector or S3-specific fields. Cloud configuration fields use persistent start-side titles and end-aligned editable values in 56dp minimum horizontal rows; titles wrap and inputs retain native horizontal editing. Labels are programmatically associated with their inputs. Connection credentials are labelled Username/Login password. Backup directory, encryption password and automatic retention have separate concise helper text; filled defaults never replace titles. Password fields are masked. Invalid configuration identifies and focuses the relevant field using native inline errors; remote status distinguishes authentication, vault password mismatch, missing paths, unsupported operations, redirects, rate limits and invalid remote data without exposing credentials. New configurations default to Remember password and Daily automatic backup checked; encryption storage and scheduling start only after confirming Save with valid configuration. Existing WebDAV choices remain unchanged. An unsupported legacy active target is stopped without automatic fallback: show a notice that remote files remain and leave automatic backup unchecked until the user explicitly re-enables and saves WebDAV. Saving replaces obsolete local connection settings, and disconnect clears local credentials; neither deletes remote files. Automatic backup is explicitly Wi-Fi only, without a speed control; retention is labelled 1–365 with default 15. Download preview and merge confirmation are separate actions; transfer totals and directory usage remain readable at full text opacity. All actions are at least 48dp and inputs inherit opaque working surfaces.

### Optional launch analytics

Settings adds a borderless 12dp grouped card with a 14sp label, 12sp explanation and accessible switch. It defaults on in configured release builds, preserves any saved opt-out, and offers a tappable explanation. Manually re-enabling after opting out opens a native consent dialog. Debug or unconfigured builds disable the switch with a clear explanation. The dialog names PostHog US, all transmitted fields, connection IP visibility and withdrawal limits. No financial data or hardware identifiers enter analytics; identifiers and consent remain device-local and are excluded from backups.

### Bottom navigation style preference

Ledger, Statistics, Assets and Profile share `NavigationScrollTail`: floating tail equals the measured navigation shell height minus its transparent top shadow padding, plus `navigation_scroll_gap` (12dp); docked/hidden navigation uses only 12dp. This supersedes the old Ledger 112dp floating/32dp docked and other fixed page-tail baselines. Floating pages stay full-height with `clipToPadding=false`, so content can pass behind the menu while the last content clears it at the scroll limit. Only whole-page containers receive this tail: Ledger's monthly `recycler_records`, Statistics' `scroll_content`, Assets' `asset_content_scroll` and Profile's root ScrollView. Remove redundant outer content bottom padding, not spacing inside cards. Recompute without accumulating padding when the menu changes size/style and on new/recycled month-page binding. Keep pagination, day-card spacing, nested lists, menu dimensions, FAB margins/visibility and system insets unchanged. The AI page is not a primary scrolling tail page; it hides the shell and manages its own header/composer/drawer insets.

Settings → Preferences → Bottom navigation style opens a secondary page with the shared back header, a pinned full-width live preview band, and native single-choice rows in borderless 12dp cards below. The preview reuses the same `view_bottom_navigation_shell` layout and `BottomNavigationShellRenderer` as the real navigation, with its own IDs so the real secondary-page navigation stays hidden. It reflects style, AI style/side, live drag order and reset, plus the current Assets and AI visibility; tapping preview items changes only the preview highlight and never navigates, writes preferences or alters the current page. The preview stays outside the scrolling settings list so it remains visible while dragging order rows, uses no extra surrounding card, and wraps/adapts for narrow windows, landscape and large text. The status line names the actual visible destinations and states when AI is off; the Settings summary shows `style · AI hidden` when the AI master switch is off. Floating is the default. Selection saves immediately; returning restores Me and the selected style. Docked uses a single full-width opaque card with 12dp top corners and square bottom corners, no shell outline or elevation beyond the shared row height plus 2dp vertical shell padding (64dp at standard scale), and page content stops above the measured shell. Floating pages keep their full-height overlay, dynamic tail clearance and extra FAB offsets; the immersive AI page hides the shell and handles its own IME/system safe areas. Both styles and the preview keep the exact same row/circle outer height rule, card RGB/opaque fill (wallpaper stays opaque), unified selection capsule/circle colors, light 3dp floating shadow, elastic motion and centered/narrow-safe touch targets. Programmatic selection uses the target item's exclusive check only, so non-last destinations (for example Ledger) stay selected without jumping to the last item. Secondary pages and the AI page always hide the real menu and fill the content area. Style is backed up as a normal setting; no database migration.

### Startup destination preference and immersive AI page

Settings → Preferences replaces the former Quick Add switch with a single-choice Start page row. Options are Ledger (default), New record (direct record entry using the existing Entry Layout mode) and AI Assistant. The AI option is selectable only while Show AI entry is on; otherwise its row is visibly disabled and explains the prerequisite. The page explains that the choice applies only to a fresh cold launch; returning from background, configuration recreation, process restoration, drawer visibility or toggling AI visibility never overrides the current page. Toggling AI on never selects AI automatically. Turning AI off when Start page is AI permanently writes Ledger as the start page; turning AI back on does not restore AI. The existing Quick Add enabled boolean inherits as New record and is mirrored/normalized into the new string key so legacy backups and older builds do not contradict the new value. Both the legacy boolean and the new string key use independent backup type validation.

AI Assistant opens as an immersive independent page from either the in-menu entry or separate circle, from any primary page. Entering hides the entire navigation shell without a flash, pushes the real source page on the Fragment back stack so its state is preserved, and prevents duplicate page/stack entries on rapid taps. Top-left Back and system Back share one path: an open session drawer or dialog closes itself first; otherwise Back returns to the actual source with the correct navigation highlight. AI cold start opens AI directly with no keyboard and no automatic request; first Back lands on Ledger, and the next Back follows normal exit. Recreation while AI is open restores AI with the shell hidden. The top bar has a 48dp Back action at start, a centered title (AI Assistant or a custom session name) and 48dp New session and History actions at end; the existing settings recovery affordance remains. The chat area uses the full page without legacy bottom-navigation padding. A separate rounded composer sits at the bottom with clear text/send/stop controls; header, composer and session drawer consume system-bar and IME safe insets without adding navigation-specific gaps. Chat/session persistence, native bill confirmation/cancel, audit, outbound permission and in-flight request safety remain unchanged.
