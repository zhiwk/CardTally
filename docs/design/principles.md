# 设计原则与禁用模式

CardTally is simple, neutral, structured, calm, and card-led.
It should feel like a clear personal ledger arranged on a bright desk: white working surfaces, black financial figures, quiet gray structure, and pale color only when meaning requires it.
The signature is the **outlined financial card**: a white or whisper-gray surface with a fine cool-gray edge, a very light downward shadow, medium outer corners, and disciplined information grouping.
Cards mark a meaningful summary, entity, or control group; rows inside a group remain rows rather than becoming nested cards.
This is not the former “静奢理财日记” identity, not a dashboard template, and not a decorative lifestyle surface.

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
