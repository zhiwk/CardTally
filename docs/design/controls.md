# 分段、输入、键盘、底部选择器与弹窗

### Segmented control and filters

Category management expense/income tabs use the Statistics type-selector visual language: a single 12dp neutral `cardSurfaceColor` fill, transparent tab children, centered 16sp labels, bold `colorOnSurface` for the selected tab, `editorial_text_muted` for the other, and a centered 28dp × 2dp underline moving with native 180ms tab selection.
Category tabs retain their 48dp touch height and native tab accessibility.

- **Structure:** one outlined 8–10dp container with two to five choices; compact filter buttons sit in one scroll-free wrapping cluster or open a deeper filter sheet. A compact filter trigger keeps a 48dp touch target, real centered vector chevron with text spacing and no text arrow glyph; the opened single-choice sheet uses one aligned icon column, text start and trailing check, with any option explanation directly beneath that option.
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

### Default expense/income asset picker
- Excluded-from-total assets display an independent 14sp status badge immediately to the right of their name with a 4dp gap, using warning_container/warning_primary and 6dp corners.
  Wording is 不计入 / Excluded.
  Use a start-packed horizontal chain: reserve the badge's full content width and constrain/ellipsize the single-line name first, so short names keep the badge adjacent and long names never push it offscreen.
  The badge is never ellipsized or hidden for an excluded asset; allow its height to grow for enlarged text and include the status in the accessible row description.
  Normal assets and the No asset action hide this badge on every bind.
  This is informational only: no balance, selection or inclusion rule changes.
- Default asset settings have a dedicated Material bottom sheet, not the full asset-management page.
  Use an opaque themed surface with 24dp top corners, a drag handle, a 22sp purpose-specific title and 14sp concise help, plus a 48dp close target.
  Fit content for small pools; cap height at 75% of available window height and scroll the list.
  Keep the header/search outside the list and respect system navigation insets/keyboard resizing.
- Rows are min 72dp with 36dp real asset/bank icons, single-line 16sp names (end ellipsis; full names exposed to accessibility), and full grouped 14sp balances underneath.
  Preserve bank/brand artwork colors and the excluded-from-total indication.
  Use a quiet neutral selected surface and a trailing check, with checkable accessibility state.
  No management actions, independent row cards, marquee or fake loading.
- Show search for more than five assets (and while a saved query is active); match asset names, category labels and localized bank names.
  Group assets in the asset page's Funds, Credit, Top-up, Investment, Receivable and Payable order, with quiet 14sp section headings rather than nested cards.
  Hide empty groups, including during search.
  Pinned assets lead only within their own type, preserving stored order within pinned/unpinned subsets; do not duplicate them in a separate pinned section.
  A freshly opened sheet starts at the list head (the No asset action when available, otherwise the first group header), never automatically at the selected asset.
  Preserve the selected asset's highlight/check without reordering it.
  Retain query/list restoration across recreation rather than forcibly scrolling back to the head.
- AssetPickerSheetFragment shares the grouped presentation between default settings and record entry/edit/recurring pickers; concrete fragments retain separate result keys.
  Tap a valid asset to return its immutable ID; only the default Settings host saves a default preference.
  Back, scrim, close or swipe dismisses without saving.
  Empty pools/search results have clear distinct guidance.
- Optional ordinary income/expense entries alone may prepend the existing No asset action (ID 0 at their result boundary).
  Default settings, transfers and recurring entries keep it disabled.
  Preserve destination flags, excluded counterpart IDs, task-ledger scope and the entry keypad shown/dismissed hooks; never interpret ID 0 as a stored asset or share default-setting writes with drafts.

### Dialog
- Shared entry points live in `com.example.cardtally.util.AppDialogs`. `alertBuilder(context, dangerous = false)` returns a `MaterialAlertDialogBuilder` (`AlertDialog.Builder` subtype), retaining normal `create()`, `show()`, `getButton()` and listener behavior while applying the rounded Material surface; dangerous mode gives the affirmative action error semantics. Use `confirm(context, title, message, confirmLabel, onConfirm, cancelLabel?, dangerous?)` for simple confirmations; state the affected object and consequence in the message, and use `dangerous = true` only for irreversible/destructive actions. Keep OS permission prompts, native date/time pickers, required legal/consent content and domain-specific impact previews in their existing dedicated flows.
- `singleChoice(context, title, options, selectedIndex = -1, onSelected)` uses a 48dp row and commits/dismisses immediately. `multiChoice(context, title, options, initiallySelected = emptySet(), confirmLabel, onConfirmed)` edits a draft and writes nothing until explicit confirmation; dismiss/Back never calls the callback. For complex forms use the existing fragment/sheet mode rather than forcing fields into a generic alert.
- `textInput(context, title, label, confirmLabel, initialValue = "", inputType = TYPE_CLASS_TEXT, cancelLabel = null, validate = { null }, onConfirmed: (String) -> Unit)` uses a Material outlined field and DONE IME; validation errors remain in the open dialog and focus the field, while cancel/back never calls `onConfirmed`. Button and IME share one guarded submit path, so a rapid/delayed second activation cannot commit twice. Keep multi-field editors in their current dedicated form/sheet and wire their validation to preserve the same contract.
- New and migrated dialog actions must be guarded against repeat activation while the operation is pending. Inputs retain draft/error state on validation failure, do not write on cancel, focus the first invalid field, and request the suitable IME; long content scrolls without hiding actions. Apply these constraints to the concrete form, not a generic wrapper that cannot know business validation.
- Category management uses a shared rounded bottom-sheet family for add/edit, merge targets, merge confirmation and deletion confirmation.
  CategoryEditorSheetFragment shows a 22sp heading/close action, full path, a 52dp icon beside a rounded outlined 16sp name field, existing color choices with checkmarks, separate Merge/Delete actions on edit only, and one primary Save footer.
  Preserve existing icons/colors and state across picker cancellation/recreation; unsaved close requires confirmation, and merge/delete never implicitly save drafts.
  Disable editor swiping to avoid losing edits; Back/outside/close share the dirty-state guard.
  Icon foreground contrasts against the composited chosen background.
  CategorySheetUi supplies opaque themed surfaces, 24dp top corners, content-dependent height capped at 75% of visible space, IME-aware resizing, scrollable body and fixed actions with navigation inset handling.
  Search merge targets when there are more than five, show full wrapping paths in a virtualized list, keep compatibility validation unchanged, and show aggregate impact before optionally expanded details.
  Destructive actions use error semantics and separate confirmation; no three-button footer.
  Dismiss auxiliary sheets when the host view is destroyed; do not change drag/reorder, financial merge or migration rules.
  The old full-page AddCategoryFragment remains as unused compatibility code, not an active management route.
- **Structure:** scrim, 16dp outlined surface, heading, concise body/form, error region, and actions.
- **Variants:** confirmation, text entry, single choice, protected-action explanation.
- **States:** default, focused, selected choice, disabled confirm, loading only for async confirm, error.
- **Accessibility:** modal dialog role, heading relationship, trapped focus, ordered actions, destructive action named specifically, focus restored on close. Actions stack at enlarged text.
