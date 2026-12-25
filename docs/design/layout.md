# 间距、形状、图标、密度与响应布局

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
