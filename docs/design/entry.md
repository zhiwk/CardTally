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
Keep a compact identity card with a persistent Ledger name label, icon picker and editable name, followed by one account card.
Show every active account with an explicit checked state. Whole rows toggle; Select all / Clear all applies to currently existing active accounts only. Keep “Automatically include new accounts” as a separate switch. New ledgers default to all accounts allowed by the opposite asset-side policy and automatic inclusion on; neither default nor implicit save may override an explicit asset-side restriction.
Existing ledgers initialize from their effective account availability and future-account policy. Editing an account range applies to ordinary income/expense availability only, never copies accounts or changes balances/history. Editing an existing ledger preserves its archived-account relationships.
Hide the bottom action until the name, icon or account settings change. If the effective account set or future-account policy changes, show one inline review with added/removed active account names and future scope; Cancel writes nothing. The final confirmation saves identity and range together, revalidates the preview revision and commits one transaction.
Require a nonblank trimmed name, prevent duplicate submission, keep drafts editable on failure and explicitly confirm discarding changed drafts on toolbar/system back. New-ledger creation retains its established automatic switch after successful creation. Dismiss icon pickers with the view lifecycle.

### Ledger / asset management actions

The management list shows each ledger’s icon, name, actual available active-account summary, a quiet Main and Current status, and a trailing arrow. Ordinary row taps enter account management directly; do not interpose an action menu or switch the current ledger.
The top-right Select mode is the sole merge/delete entry. One selected non-main ledger offers deletion; two or more offer merge. Protect the main ledger from deletion, and when selected alongside other ledgers require it to be the retained merge target. Keep multi-source merge atomic and preserve existing scheduled-record, AI authorization and reference safeguards.
Merge target choice and both deletion/merge impact confirmations use AppDialogs. The second confirmation names every affected ledger and record count, shows the explicit source → retained target direction, and states that balances/assets are unchanged and merge has no one-tap undo. Deletion states that ledger records are removed while global accounts/balances remain.
Ledger switching remains confined to the separate home selector. Deleting a non-current ledger must not switch the current ledger.

### Global asset overview

The toolbar keeps Archive and Add as clear trailing icon actions. Put the ledger filter in the overview card; All ledgers is the default.
Net assets, positive assets and liabilities all use the same selected ledger scope and the same distinct included asset IDs. Net = total assets − total liabilities.
Changing the filter changes only the displayed scope, never an asset balance. Amount visibility is shared by the overview, list and archive.
Search filters the account list by name only; keep an explicit note that the overview remains on the selected ledger scope.
Keep Pinned, Funds, Credit, Recharge, Investment, Receivable and Payable groups. Hide empty groups, show count and included subtotal, expand by default, and persist each group’s collapsed state.
Pinned accounts appear once, outside the normal category groups. Rows lead with account icon/name, keep type secondary and align the amount at the trailing edge; retain the excluded-from-total badge.
The asset menu provides edit, balance adjustment, pin, applicable ledgers and archive. Active accounts do not expose permanent delete. Picker mode has no account-management actions.

### Archived assets and asset history

Archived accounts are a compact flat list with name search, no category subtotals or global summary, and a visible “excluded from current totals” note. Order by actual archive time descending; legacy unknown timestamps use a stable ID fallback and are never fabricated.
Rows show icon, name, type and privacy-controlled balance. Tap opens a read-only detail; row-end More offers restore and protected permanent delete with confirmation.
Asset detail shows current balance, type, applicable-ledger entry and whether the account participates in totals. History defaults to All ledgers and can filter by any historical ledger reference, including one no longer in the current availability scope.
Ledger filtering changes only paged bill rows, not account-only balance events or the account balance. Each bill row retains its original ledger provenance.
Dismissing a sheet never writes data.
