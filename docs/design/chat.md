# 聊天气泡、财务操作卡与会话

### Chat bubble
- **Structure:** sender label or accessible sender metadata plus one bubble; assistant aligns left on neutral surface, user aligns right on pale cyan; errors append a compact status line rather than a nested card.
  Model text uses a safe local Markdown subset (headings, unordered/ordered lists, blockquotes, bold/italic/strikethrough, inline code, fenced code) rendered with spans; raw stored content, history and provider payload stay unchanged.
  HTML is never interpreted, links are never auto-opened, and local notices/status lines stay outside the model bubble.
- **Variants:** assistant, user, partial assistant, generating placeholder, error-retained partial.
- **States:** default, selected text, streaming/loading, partial, error. No decorative AI gradient.
- **Accessibility:** announces sender then message. Streaming updates are throttled and announce meaningful completion/status changes rather than every chunk.

### AI financial operation cards and native confirmation preview

See [native confirmation, clarification and image input](ai-preview.md).

- **One card family:** successful chat create/update/delete receipts use the dedicated `view_ai_receipt_card` family (`bg_ai_receipt_card` / muted variant): a slightly lighter surface above the page background, 18dp rounded corners, no obvious outline and about 16dp inner padding, following the app light/dark palette.
  Query cards, read/status/options cards and the native pending preview keep the existing compact family (`bg_ai_record_card`, 12dp rhythm) so shared layouts never alter query or pre-confirmation surfaces.
  The clarification card uses the same borderless receipt-card surface and full chat content width as the receipt family, with status/remaining count, title/amount and metadata hierarchy; it keeps unresolved field rows as pale grouped blocks with labels above actions and never repeats local candidate paths outside the category picker.
  Ordinary chat bubbles and unrelated pages keep their existing treatment.
  Essential account, date, ledger, scope, status-detail, sharing/disclosure and technical-detail copy uses at least 14sp; 12–13sp is reserved for status/caption labels.
  Long ledger/category/account/note/destination text wraps instead of ellipsizing or silently clipping; balance preview rows stack name and full amount vertically for narrow/large-text layouts.
- **Successful-write reply presentation:** after exactly one successful native write, keep the native receipt card as the primary result.
  Unless the current request explicitly asks for detail, analysis or continuation, fold the model prose by semantic paragraph rather than a short-receipt/keyword whitelist: acknowledgements, factual query recaps, extra transaction lists, totals and routine narrative default behind “View AI reply”.
  Old-task follow-up questions fold only when the same paragraph refers to a prior/separate item and says it is unresolved or still awaiting confirmation; paragraph-level matching survives soft line wraps.
  A generic current-turn “please confirm” question, actual risk/warning and analysis/advice remain visible.
  Table rows fold independently even when adjacent prose is direct, and expand as readable labeled rows rather than raw pipes; fenced code remains literal.
  Explicit composite requests retain their native query cards and prose.
  Failed/partial outcomes and local safety notices are not split by this rule.
- **Record results:** successful create/update/delete chat receipts use one unified three-part card: (1) top row with a small check circle and muted status (`Recorded` / specific `Modified <field>` or `Modified N items` / `Deleted`) on the left, and `Details ›` on the right only for create/update when the detail callback exists; remove the old full-width bottom detail row.
  When the callback is available the whole create/update card is clickable/focusable with an 18dp clipped ripple, calls the existing local ledger/session/raw-row-anchor validation and history path, and carries an accessible description of status, title, amount, type, account, ledger/date, changed fields and detail action; deleted cards are never clickable/focusable and have no `Details` label or ripple. (2) Middle row with a 40dp circular category/transfer icon, the note as the prominent bold title and category path as secondary text; without a note the category/transfer title appears once with no repeated subtitle.
  Transfers preserve the transfer label plus both full accounts and any non-zero fee; all amounts use the larger bold project income/expense/transfer color with sign.
  Update cards keep the specific modified status and only actual changed fields as gray Before and pale-cyan After blocks with a downward arrow inside the same card.
  Delete cards stay muted with the amount struck through and a high-contrast neutral amount color. (3) A thin divider above an adaptive footer.
  The account(s) and ledger/date metadata share a row when measured width leaves a useful account column; when it does not, the account keeps the full row and metadata stacks below it.
  Ledger name and full date keep the non-breaking middle-dot separator only when that pair fits on one line; otherwise they use separate natural lines with no orphan separator.
  Transfers show both full accounts and `Incl. fee ¥x` when non-zero.
  Never ellipsize or cap account/context lines; large text and narrow windows wrap or stack.
  Layout switching occurs only when width or measured text requires it, so repeated binds do not request layout continuously.
  Pre-action reads/options in a write turn and all intermediate read/option/query cards in a clarification or clarification-fallback turn are collapsed under one default-closed expandable “View processing steps · N” toggle (`ai_process_*_count`), keeping evidence and the message-level partial-coverage warning outside the fold; explicit `query_records`/`get_record` native results keep compact direct cards, advice keeps its existing folded Analysis process with direct advice body (no nested process fold), and status-only paths keep a clear state.
  Whenever a partial query is actually folded (including via the local `fold_process_cards` flag), its coverage warning stays visible outside the fold.
  A model move from plain text to structured clarification is local-only: the fenced `cardtally-clarification` JSON signal is parsed/validated locally and never displayed raw; invalid markers degrade to a safe native error, while legacy services' short plain-text questions remain visible unchanged.
  A clarification turn never also shows the model's long duplicate prose bubble.
  Persistent YOU/Assistant labels are removed and the ready status does not reserve model-name space.
  No success label (`Recorded`/`Deleted`/`Completed`) may appear before native confirmation.
  Local wait/notice/terminal copy is never displayed as model text: stored transcripts retain existing local notice prefixes for history/context compatibility (`ai_record_no_writes`, `ai_record_followup_failed`, `ai_record_analysis_incomplete`; cancel/expire no longer add misleading follow-up/analysis text), `AiChatMessage.localNotice` persists native follow-up/analysis/write-already-completed notices in local supplement only, and both legacy and new stored prefixes are stripped for display while retaining original content/history and outbound boundary.
  If record-mode model text claims a write or expresses write intent without a native write/status card, a visible “No record was written” warning renders beside the text; native status titles distinguish cancel/expire/local failure from follow-up failure and successful-write follow-up failure (“Model follow-up incomplete”, with no-repeat guidance).
  For successful write cards, use Successful-write reply presentation above.
  For complete read-only combinations (query/read cards with optional options), retain the conservative receipt/detail-restatement fold: only affirmative natural acknowledgement and structured-field restatements fold, while unknown paragraphs, percentages/comparisons, cautious wording, advice, plain chat, follow-up questions, incomplete/failed results and options-only turns remain visible.
  Keep original text/history and per-row expanded state; explicit query cards and advice body stay visible.
  Partial coverage notices render outside folds as a message-level warning; streaming wait text uses a separate live-status line instead of a transient model bubble.
  All disclosure controls (thinking, analysis, processing steps, AI reply, sharing/technical details) share a 14sp medium label, right/down chevron, at least 48dp touch target and expanded/collapsed state description while preserving the 2-line thinking preview and full collapse of analysis/process/reply/disclosure bodies.
- **Query and status results:** query cards lead with date/keyword/category scope, returned count for the current page and whether more results follow; never invent totals or full-period claims.
  Explicit record-list requests show compact rows directly; spending advice keeps the model answer first and puts evidence rows in the default-collapsed analysis process.
  Empty, options, rejected, cancelled, expired and failed paths use compact semantic status cards; a status-only result does not duplicate the same sentence in a bubble.
  Pending confirmation uses the same surface with one primary review action and one secondary cancel action.
- **Structured local analysis:** highest/lowest, Top N, sum, average, count, category ranking and period comparison use one parameterized SQLite statement per operation on a cancellable background worker, with a 50,000-row database-side scan cap and bounded hit output.
  The app fixes dates, metric, type, Top N/direction and permitted filters from the current request; uncertain wording asks for clarification instead of letting the model choose a narrower range.
  Meal scopes derive from the complete local expense-leaf catalog, show their actual paths, and never trigger an unrelated account-options read.
  Show denominator, incomplete-scan or tie-cap warning, and only bounded ranked hits; ranked rows may open the existing locally validated detail path.
  Keep aggregate cards direct.
  A separate non-ranking itemized list continues to use the existing paged query card; ranked hits remain in the bounded native card even if the user asks to display them.
  Never replace an incomplete result with silent full-page retrieval or duplicate its numbers in model prose.
- **Trust boundary:** card snapshots are immutable operation-time local data generated from real records, stored only in local chat metadata (existing `reasoning_content` supplement, no migration), never parsed from model text or redrawn from record IDs, and never sent as model context.
  Structured analytics runs bounded, parameterized current-ledger reads, has no SQL input, registers only for structured requests, and returns the metric, effective scope, completeness and limited hits rather than candidate rows.
  Ranking requests do not register or accept paged row tools unless the user explicitly asks for itemized records.
  Cross-turn context uses visible message text without prepending local query receipts; tool cards and their snapshots remain local.
  Clarification cards follow the same local supplement boundary (UUID, current session/ledger, explicit local edits, TTL, local process-fold flag; never sent as model context or confirmation); API keys and derived configuration fingerprints stay in live memory only and are never persisted in cards/backups.
  Display strips only the unique clarification marker without parsing JSON; generic JSON/examples/history remain untouched.
  When a card is present, non-duplicate prose/questions/risks stay visible and only long repetitive explanation folds behind an expandable reply toggle.
  Detail navigation validates the current ledger, session scope, current row presence and raw-row anchor so deleted, edited, cross-ledger or reused IDs do not navigate.

### Session row
- **Structure:** dense row with title, updated metadata, selected marker, and optional long-press rename action. Updated time shows the last real sent/received message time; sessions with messages sort by that time descending with stable tie order, while empty sessions (including legacy greeting-only rows) show no fabricated time and sort after them. Opening, switching, renaming, drafts, thumbnail binding and background status updates never change the displayed time or pin a row.
- **States:** default, pressed, focused, selected, disabled while sending, empty session list, inline error.
- **Accessibility:** role Button; selected session and rename action announced. Long press has an equivalent custom accessibility action.
