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

Use the same ledger detail page for creation and editing. A ledger row in My → Ledger management opens this page directly and never changes the current ledger; the ledger selector opened from the home ledger control remains the only switching route.
Keep a compact identity card with a persistent Ledger name label, icon picker and editable name. Follow it with separate future-policy and available-assets cards.
Place “Automatically include new assets” title, description and switch together in their own card directly below the identity card and above the available-assets card. Show every active asset with an explicit checked state. Whole rows toggle; Select all / Clear all uses a two-state Material checkbox: checked only when every active asset is selected, otherwise unchecked (including partial selection); an empty asset list disables it. Clicking unchecked selects all currently existing active assets, while clicking checked clears them. New ledgers default to currently available active assets and automatic inclusion on; neither default nor implicit save may silently discard existing compatibility restrictions.
Existing ledgers initialize from effective availability and future-asset policy. The ledger page is the only UI to select applicable active assets; archived assets are absent and cannot be added or managed. Archiving clears that asset's per-ledger allow/override and legacy asset-side rows without changing ledger future switches; restoring treats it as new and adds it only to ledgers whose future-asset switch is on at restore time. Asset create/edit/detail/archive surfaces contain no applicable-ledger controls, summaries, dialogs or prompts. Editing a ledger never copies assets or changes balances/history.
Hide the bottom action until the name, icon or asset settings change. If the effective asset set or future-asset policy changes, show one inline review with added/removed active asset names and future scope; Cancel writes nothing. The final confirmation saves identity and range together, revalidates the preview revision and commits one transaction.
Require a nonblank trimmed name, prevent duplicate submission, keep drafts editable on failure and explicitly confirm discarding changed drafts on toolbar/system back. New-ledger creation retains its established automatic switch after successful creation. Dismiss icon pickers with the view lifecycle.

### Ledger / asset management actions

The management list shows every active ledger’s icon, name, actual available active-asset summary, Current status when applicable, and a trailing arrow. There is no Main status or privileged ledger. Ordinary active-row taps enter asset management directly; do not interpose an action menu or switch the current ledger.
The top-right selection-mode entry uses a checkbox-plus-list icon, not a merge-only icon, and has a 48dp target with a spoken description of multi-ledger merge/archive/delete. Keep the cancel icon after entering selection mode. In selection mode, keep full-width, vertically stacked Merge, Archive and red Permanently delete buttons present for zero, one, multiple or all selections; disable Merge below two and disable Archive/Delete when none or when all active ledgers are selected. The stack remains reachable on narrow layouts and scales with enlarged text. One-or-more ledgers may be archived/deleted; at least one active ledger must remain.
Show each selected ledger and its historical-record/recurring-task counts in the native confirmation preview (merge also names the retained target). Deletion additionally shows per-ledger future-asset auto-inclusion state, distinguishing an implicit default-on setting from explicit on/off policy; lists affected assets by stable ID, selected-ledger records to remove, retained-ledger references (including archived ledgers), explicit selected-ledger scope links removed, legacy name-only snapshots without identity matching, shared-pool link changes, retained `ledger_shared_assets` compatibility rows, and the actual current-ledger fallback. State that global asset rows/balances and retained-ledger records remain; never display amounts. Keep long previews scrollable inside the native confirmation. Cancellation writes nothing. Revalidate selected active IDs, the remaining-active-ledger invariant and deletion impact fingerprint (including the effective/explicit future-asset policy state) inside the SQLite transaction; reject stale batches without partial writes. Archive preserves history, asset associations/balances and AI session ownership while saving recurring-task enabled state. Delete retains the established record deletion, global asset/balance and AI attribution protections. If archive/delete includes the current ledger, switch only after transaction success to an unselected active ledger. Every active ledger remains equally eligible as a merge source or retained target; preserve existing scheduled-record, AI authorization and reference safeguards.
Management also shows archived ledgers separately with record-history counts and Restore only; do not offer permanent deletion there. Archiving is atomic, preserves ledger identity, records, asset associations/balances, and AI session ownership, and pauses recurring records while saving their prior enabled state. Restoring keeps those references and resumes only recurring records that were enabled before archive. Archiving the current ledger safely selects another active ledger. Archived ledgers are absent from the home selector, ordinary setup, new bill writes and recurring execution; All in asset history still includes their records, but they are not individually selectable as a filter.
The management toolbar uses the merge icon in its normal state and a cancel icon in selection mode. Toolbar Back, system Back and either edge gesture first clear the selection and exit selection mode without leaving management; only the next Back leaves the page. An open dialog or sheet consumes Back before selection mode does.
Merge target choice and both deletion/merge impact confirmations use AppDialogs. The second confirmation names every affected ledger and record count, shows the explicit source → retained target direction, and states that balances/assets are unchanged and merge has no one-tap undo. Deletion states that ledger records are removed while global assets/balances remain.
Ledger switching remains confined to the separate home selector. Deleting a non-current ledger must not switch the current ledger.

### Global asset overview

The toolbar keeps Archive and Add as clear trailing icon actions. Put the ledger filter in the overview card; All ledgers is the default.
Net assets, positive assets and liabilities all use the same selected ledger scope and the same distinct included asset IDs. Net = total assets − total liabilities.
Changing the filter changes only the displayed scope, never an asset balance. Amount visibility is shared by the overview, list and archive.
Search filters the asset list by name only; keep an explicit note that the overview remains on the selected ledger scope.
Keep Pinned, Funds, Credit, Top-up, Investment, Receivable and Payable groups. Hide empty groups, show count and included subtotal, expand by default, and persist each group’s collapsed state.
Pinned assets appear once, outside the normal category groups. Rows lead with asset icon/name, keep type secondary and align the amount at the trailing edge. In the active main list, show the compact “Excluded” status immediately after the name only when the asset is excluded from totals; included assets have no status label and use the freed width. Keep long names on one auto-scrolling line in either state, measuring the excluded status first so it remains fully visible. Preserve the amount, privacy visibility and whole-row action. Archived-list and picker presentations stay unchanged.
The asset menu provides edit, balance adjustment, pin and archive. It has no applicable-ledger action; ledger availability is managed only in ledger creation/editing. Active assets do not expose permanent delete. Picker mode has no asset-management actions.

### Add and edit asset

Group the type, full-width labeled name and balance in one neutral card. Only a changeable bank has a disclosure arrow. Group inclusion in totals in the second card. Keep archive secondary and confirm it separately. Asset forms contain no ledger-scope selection or prompt; name, balance and inclusion use the page save action.

### Archived assets and asset history

Archived assets are a compact flat list with name search, no category subtotals or global summary, and a visible “excluded from current totals” note. Order by actual archive time descending; legacy unknown timestamps use a stable ID fallback and are never fabricated.
Rows show icon, name, type and privacy-controlled balance. Tap opens a read-only detail; row-end More offers restore and protected permanent delete with confirmation.
Asset detail shows the privacy-controlled balance, type and whether the asset participates in totals, but no ledger scope. History defaults to All ledgers and can filter by every currently existing unarchived ledger, in ledger order, regardless of whether it currently uses the asset or has matching bills. A ledger with no matching history shows the normal filtered empty state. All includes archived-ledger history and records with missing/invalid ledger references; an archived or deleted ledger selection falls back to All and the “unlinked” filter choice is absent.
Ledger filtering changes only paged bill rows, not asset-only balance events or the asset balance. Each bill row retains its original ledger provenance.
Dismissing a sheet never writes data.
