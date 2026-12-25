# 无障碍、原语展示门槛与已知欠缺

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
