# 录入、快捷分类、账本与资产管理

### Record entry header and compact amount panel

New and edit record entry share a single top row without a separate title.
Keep the 48dp Back action on the transparent canvas, outside the rounded type-selector card.
Expense, Income and Transfer occupy the remaining width in that row, with 48dp targets and the existing bold selected label and 28dp underline.
Category and transfer content is constrained below the shared header, not a nested tab view.

Keep the visible type-card-to-category gap at 12dp, matching the category-to-note-card gap. The header has 8dp top padding, no bottom padding and a 56dp minimum height, so its padding does not add another gap below the type card. Transfer mode uses the same spacing.

The combined note/amount/date/asset/attachment card keeps its existing 16dp side gutters, aligned with the category card.
Reduce height through 8dp top/bottom padding and no extra gap above the metadata row; retain 48dp interactive targets and content-driven growth.
Notes use 14sp, amounts 26sp and the currency prefix 17sp.
Disable baseline alignment in the amount row and vertically center the currency prefix with the amount, without extra font padding on either.
Preserve long-amount autosizing, attachment expansion, theme surfaces and all existing selection/save behavior.

### Quick category creation from record entry

Quick entry appends a plus-icon Add category cell after all real leaf categories. Standard entry has an equivalent trailing add action. The action never becomes a selected category, drag source/target or persisted sort ID; it remains available in an empty category list and is absent for transfers. Existing picker hosts without this opt-in callback keep their original lists.

Open one compact opaque bottom sheet, not a management page.
Its form contains a name, icon and top-level parent control, followed by Add and use.
Selecting a parent replaces the content inside the same sheet with same-type parent choices and an inline New top-level category draft.
Keep child-name and icon drafts while switching content and recreating the view.
Existing top-level categories directly referenced by records, valid undo entries or recurring templates cannot become parents through this flow.
A new parent is only a draft until final submission; save parent and child atomically or neither.
Reuse same-name categories according to existing database matching, never overwrite their appearance or select a non-leaf result.
Cancel preserves the original record/category selection and writes no categories; success selects the saved leaf and restores the record keypad without clearing amount, notes, assets, date or attachments.
Keep the shared category editor and management flows unchanged.

Parent choices are three-column icon-above-name cells with a selected surface and check mark, not padded text-only buttons.
Below them, always show a new-parent icon picker and name input directly, without a New category button.
Focusing/typing a new name or choosing its icon activates the new-parent draft and clears existing-parent selection; choosing an existing parent clears the new-name input.
Keep committed and pending parent icons separately through form switches and recreation, then save the chosen new-parent icon in the same transaction as the leaf.
The selected-parent summary also displays its actual icon.

For either icon control in this modal, clear text focus and hide the system IME first.
Open the icon browser only after IME insets are hidden, its animation has ended and window bounds are stable; do not rely on a fixed sleep.
Locally constrain the browser to 75% of the restored visible window with a flexible scrolling content area, opaque rounded surface and navigation inset.
Closing it keeps the form draft and does not automatically reopen the keyboard.
Cancel pending openings when changing content, dismissing or stopping the host; do not change other shared icon-browser callers.

### Ledger creation and editing

Keep the two-card form and fixed bottom action.
The identity card has a persistent 14sp Ledger name label linked to an underlined 16sp text field with an example hint, plus a separate 48dp-minimum icon picker with an explicit Change icon caption.
The asset card uses user-facing Share existing assets / Use independent assets wording, with the default shared option first, whole-row targets and trailing radio indicators.
Its shared-group child is indented without a vertical accent or repeated dividers and is hidden in independent mode.
Supporting text is 14sp; clarify that shared assets have shared balances but ledger records remain separate.
Summarize up to two member names, using a ledger count for larger groups; the picker and accessibility description retain complete membership.

The existing-group choice survives switching to independent assets and back, including recreation.
Creation requires a nonblank trimmed name and a valid group when sharing; disabled save actions are visibly dimmed.
Prevent duplicate submission, leave the draft editable after failure, and explicitly confirm discarding changed drafts on toolbar or system back.
New-ledger forms disclose the existing automatic switch after creation; editing hides both asset relationship controls and this note.
Pickers and discard dialogs are dismissed with the view lifecycle.
Do not change asset ownership, copy balances or add a second save-confirmation step.

### Ledger / asset management actions

In the per-ledger action sheet, an unavailable Delete ledger action is disabled and rendered at 40% opacity using its existing semantic red, retaining a muted red cast rather than changing to neutral gray.
Do not add a separate deletion-protection explanation below it.
Unavailable merge actions are also visibly dimmed, including their arrow; their eligibility explanation remains.
These local action-sheet treatments do not change shared category-sheet styling or deletion rules.

The asset-pool management page uses a text Batch manage / Cancel entry, checkboxes for multi-selection, a selected-count header and a fixed neutral bottom action bar.
Ordinary row taps open a ledger-named action sheet, never switch the current ledger; a trailing arrow signals this interaction.
Offer Merge into another ledger and Delete ledger, with disabled actions and visible reasons for the main ledger or an empty eligible-target list.
Direct merge selects a same-pool target and then confirms the explicit source → retained ledger direction.
Keep ledger switching confined to the separate ledger selector.
Keep the existing same-pool batch selection scope; dim unavailable pools after the first selection.
Ledger names use 16sp, descriptions and pool summaries 14sp, and the current ledger has a quiet status badge.
Pool summaries may occupy a separate line to preserve complete amounts.
Delete is disabled for the main ledger; batch merge requires at least two same-pool ledgers, with no two-ledger maximum.
Select one retained target from the selection and merge all remaining sources in a single atomic transaction; when the main ledger is selected, it is the only retained-target option.
Confirmation lists every source and the combined record count.
Explain these restrictions in the selection header.
Deleting a non-current ledger must not switch the current ledger.

Keep-target selection, merge confirmation and deletion confirmation use the existing opaque 24dp-top-corner bottom-sheet surface with scrollable content, fixed actions and a 75% visible-window cap.
Merge confirmation explicitly shows source → retained ledger, record count, unchanged assets/balances and no one-tap undo.
Delete lists ledger names and record counts, explains whole-pool asset removal versus shared-pool retention, and states the existing non-reversal of balances.
No database behavior is changed by these surfaces.
Confirm/cancel actions sit side by side, stacking for narrow windows or enlarged text.
Dismissing a sheet never writes data.
