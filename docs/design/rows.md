# 照片菜单、设置、转账、账单、资产与分类行

### Record photo count menu
- The per-record photo limit opens an anchored trailing popup rather than a wheel dialog. Show 1–9 in 48dp minimum rows, with a trailing check on the saved value; selecting saves immediately and closes. Outside tap/back dismisses without changing the value.
- Use an opaque themed surface and 20dp corners.
  Start with a 200dp preferred width, expand to fit complete option labels when possible, and constrain to the visible application window with an 8dp edge gap rather than to the anchor's width.
  Measure wrapping row heights, checkmark/selector space and all list padding before showing.
  Prefer below when the entire menu fits there; if below cannot fit the content and above has more room, open above.
  When neither side fits the whole menu, choose the larger side and cap height for internal vertical scrolling; ties prefer below.
  If neither side can display even one complete option plus padding, use the safe window area rather than an unusable sliver.
  Full-fit menus start at the first item; only overflowing menus scroll to reveal the checked item.
  Never add padding after display.
  Keep long labels wrapping without ellipsis/horizontal scrolling, clip the complete menu surface at its rounded outline, and dismiss on host destruction or anchor detachment.
  Limits, defaults and existing photos are unchanged.

### Profile settings consistency
- Profile shares `NavigationScrollTail` with Ledger, Statistics and Assets; see Bottom navigation style preference. Preserve full-height floating content and `clipToPadding=false`, without fixed 96dp padding or a separate reserved bottom region.
- Profile includes First day of week with Sunday/Monday in the existing rounded checkmark menu. Default Monday; summaries update immediately. Calendar weekday headers and cells always use the same saved order, and weekly statistics/search share those boundaries. Never reinterpret recurring task weekday identities.
- Profile rows use a 56dp minimum content-growing height, 16dp horizontal and 12dp vertical padding, 16sp titles and 14sp supporting text.
  Per the owner's revised preference, current option values occupy a separate end-aligned 14sp muted column immediately before the trailing affordance, rather than sitting under the title.
  Keep actual descriptions below the title and switches in their original trailing position.
  Explicitly map the ten existing option-result IDs; do not classify every secondary text as a value.
  Limit results to 42% of available text width after row padding, value spacing and trailing-icon space; long values use a static single-line end ellipsis, while titles/descriptions may wrap and the row grows.
  Ordinary Profile rows start at 56dp and grow with content; titles share a normal-weight, start-aligned 16sp treatment, values end-align before the common trailing affordance, and redundant helper copy is omitted when the title/value already states the choice. Keep privacy consent and consequential behavior explanations.
  Full values remain in TextView text/accessibility and in the existing selection surface.
  Recompute the width cap on layout/window/font changes.
  Navigation affordances stay at the end; cloud backup and About also have chevrons.
  Preserve row/control IDs, click/consent handlers and preference persistence.
- SettingsRowLayout applies this shared binding once when Profile inflates. Toggle rows forward taps to the existing enabled switch handler, preserving any consent flow; disabled switches cannot be activated through the row. Informational hint actions remain individually available.
- Profile's SettingsRowLayout assembles purpose groups in this order: ledgers/categories/assets, record preferences, display/startup, AI assistant, backups, app behavior/analytics, then About. Category/ledger and record choices remain early; full/cloud backup actions stay together; About remains independent. Group membership and order are explicit, not inferred from secondary row text.
- AI Assistant settings group entry/session behavior, prompt/context shortcuts and automatic session archive separately from the API form. API configuration presents connection, model/thinking, then record-tool permission and audit; existing native save actions and nested-page Back behavior remain authoritative. It also includes one compact timeout card with four separately editable integer-second fields, a brief total-timeout explanation, and Save/Restore defaults actions, reusing existing neutral card, outlined input and 52dp button treatments.
- Language, bottom-navigation style and entry-layout choice pages share 56dp minimum rows, 16sp labels, 14sp descriptions, trailing theme-aware radios and whole-row feedback.
  Their card contents scroll below the shared secondary header on small windows/large text.
  Native checked state is not independently restored over the preference; rebind after view-state restoration.
  Appearance retains the same trailing-choice language and cross-group mutual exclusion.
- Income/expense colors, week start and photo count share the rounded checkmark menu in SettingsChoiceMenu.
  Select to save and refresh the summary immediately; outside tap/back cancels.
  Color choices start at a 280dp preferred width and the others at 200dp; allow content-driven expansion within the visible window, measure all wrapping and padding before display, and fully reveal short lists without initial selection-induced scrolling.
  Placement/height adapts to visible-window and anchor changes without scrolling the underlying settings page.
  Right-aligned row summaries may remain ellipsized; the opened menu must show complete labels.
  Other asset pickers and explicit-save forms retain their existing workflows.

### Appearance choice rows
- Solid/Picture palette options follow the Language page: 16sp start-aligned labels and a trailing single-choice circle, 56dp minimum row height, 16dp start padding and 24dp end inset. The entire row is clickable and grows for enlarged text. Checked uses onSurface, unchecked uses onSurfaceVariant, and disabled states remain perceivable.
- Retain native RadioButton/RadioGroup semantics and existing cross-group exclusivity, state restoration and import-time disabling. Only the indicator moves; wallpaper selection, opacity and apply behavior remain unchanged.

### Transfer asset selection
- Source and destination use two independent compact 12dp neutral cards on a transparent container, each min 72dp high with 16dp padding. A compact 48dp row between them contains a small downward arrow and a labelled Swap assets button. No large enclosing white surface, diagonal curve or decorative underlines.
- Each selected asset presents its actual 32dp identity icon on the left, 16sp name (up to two lines with static end ellipsis) with a 12sp source/destination caption in the middle, and the complete 16sp balance on the right.
  Names and balances share the remaining width; long balances may wrap rather than truncate.
  Unselected assets show only the explicit Choose source/destination asset prompt.
  Match bank/brand/category icon resolution and preserve brand colors.
  Balance accessibility text retains the Current balance label without repeating it visually.
- Balances use full grouped values with two decimal places and tabular figures. Never marquee, abbreviate or ellipsize balances; allow wrapping. An unselected asset shows an instruction, not a fabricated zero balance. The transaction amount remains the main numeric focus.
- Keep existing asset picker callbacks, exclusions, swap semantics and per-type draft restoration. The asset card content scrolls vertically when the window or large text needs more space, without moving the pinned amount panel/keypad or changing wallpaper behavior. Card children remain transparent in picture mode.

### Record group and record row
- **Structure:** one outlined group card per date/section; rows contain category icon, title/description, metadata, and aligned signed amount, separated by subtle lines.
- **Variants:** overview today row, dense Ledger row, asset-record row, swipe-revealed destructive action.
- **Profile:** overview rows on Ledger and Assets; dense elsewhere.
- **States:** default, pressed, focused, selected during multi-step action, swipe/reveal, disabled while deletion transaction resolves, empty at group owner. No per-row card and no fake loading.
- **Accessibility:** row role Button when editable; announces category, description, date/time, income/expense, amount, and available actions. Swipe action has an equivalent accessibility action.

### Asset card
- **Structure:** asset icon and name first; type is secondary; tabular balance is trailing and right-aligned. Keep the excluded-from-total badge with the name.
- **Variants:** active, archived flat-list row, summary compact, picker-only.
- **Profile:** overview for active assets, compact flat rows for archived management.
- **States:** default, pressed, focused, selected, archive pending, disabled/protected, empty at list owner, error inline when a safeguard rejects deletion.
- **Accessibility:** role Button for open; long-press and a named accessibility action expose edit, balance adjustment, pin and archive. Archived rows expose restore and protected delete. Picker rows expose selection only.

Asset-detail history also contains read-only Initial balance / Balance adjustment rows.
Reuse the existing record-row geometry, themed card surface, 12dp group corners and long-amount fitting; use a quiet edit icon with the existing warning palette and a neutral signed amount, never income/expense colors.
Show the event date and before → after balance. When asset balances are hidden, mask the signed delta, clear the before/after line and announce only the event type, date and hidden state. Keep ordinary bill amounts and daily totals unchanged.
These rows have no bill-detail, edit, delete or swipe action, and their amount never enters the date header's income/expense totals.
Ordinary bill rows retain ledger provenance and their existing detail navigation.
Keep the asset title, adjacent inclusion status and balance in one neutral summary card; respect shared amount visibility without a detail toggle. Below it, place Transfer and New record in their own same-width, same-radius neutral card with an 8dp gap. The action card is about 56dp tall and has two equal-width, centered text-only actions (Transfer left, New record right); use no icons, divider or persistent per-action fill. Hide the entire action card for archived details without leaving a gap.
Do not show applicable-ledger labels or values on asset detail, including archived detail. The history filter lists All ledgers followed by every currently existing ledger in normal ledger order, irrespective of asset availability or bill count. A selected empty ledger uses the ordinary empty state. All keeps bills with missing/invalid ledger references; there is no separate unlinked option. A deleted selected ledger falls back to All, and a surviving selection is restored with the detail state. Filtering affects only bill history rows, never balances or links.
Keep the top navigation fixed and place the summary card, history heading/filter, empty/scan state and history rows in one continuous vertical RecyclerView scroll with an optional header row; preserve filter, refresh anchor, paging and bottom safe spacing without a second scroll owner.
The compact history filter trigger uses a real downward vector chevron with text spacing inside a 48dp target rather than a text glyph. Its single-choice bottom sheet follows the shared opaque 24dp-corner sheet style with a concise title, drag handle, close action, scrollable list capped at 75% height, aligned icon/text columns, trailing selected check plus selected row surface, and the unlinked explanation placed directly under the unlinked option as secondary text rather than at the sheet footer.

Tap an archived asset row to open the same asset detail, marked Archived below the asset name.
Keep the balance and paged history visible and hide asset editing, active-row actions, new record and transfer.
The archive row-end More menu offers Restore and protected permanent Delete; both use the existing guarded write path and confirmation.
Successful restore or confirmed permanent deletion refreshes the archive list. Global asset management is not tied to a former owner ledger.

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
