# 骨架、错误、空态与撤销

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
