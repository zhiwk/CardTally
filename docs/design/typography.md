# 字体、金额、中英文与大字

## 3. Typography

### Font stack

- **Android primary:** `sans-serif` using the platform Roboto/Noto Sans fallback chain. This is available on supported Android versions and robust across Simplified Chinese and English.
- **Android medium:** `sans-serif-medium` for emphasis without synthetic bold.
- **Financial numerals:** the same system sans with OpenType tabular figures (`fontFeatureSettings="tnum"`) where supported. Do not switch financial values to a narrow monospace face; alignment comes from tabular figures.
- **Stitch approximation:** Noto Sans for headline, body, and labels.
- Maximum one type family. No serif and no downloaded font dependency.

### Type scale and Android mappings

| Role | Size / line height | Weight | Tracking | Android resource mapping | Usage |
| --- | --- | --- | --- | --- | --- |
| Amount hero | 40sp / 48sp | 600 | `-0.01em` Latin, 0 CJK | `@style/TextAppearance.CardTally.AmountHero` (new) | Record entry and major balance only |
| Display metric | 32sp / 40sp | 600 | `-0.01em` Latin, 0 CJK | `@style/TextAppearance.CardTally.AmountLarge` | Total assets and major summaries |
| Page title | 24sp / 32sp | 600 | 0 | `@style/TextAppearance.CardTally.PageTitle` | Screen title |
| Section title | 20sp / 28sp | 600 | 0 | `@style/TextAppearance.CardTally.Title` | Major section heading |
| Card title | 17sp / 24sp | 600 | 0 | `@style/TextAppearance.CardTally.CardTitle` | Meaningful card heading |
| Body | 16sp / 24sp | 400 | 0 | `@style/TextAppearance.CardTally.Body1` | Default content and fields |
| Body medium | 15sp / 22sp | 500 | 0 | `@style/TextAppearance.CardTally.ListTitle` | Row title and button label |
| Supporting | 14sp / 20sp | 400 | 0 | `@style/TextAppearance.CardTally.Body2` | Secondary details and helper text |
| Caption | 12sp / 16sp | 500 | `0.01em` Latin, 0 CJK | `@style/TextAppearance.CardTally.Caption` | Metadata and concise labels |

### Numeric treatment

- Amounts use tabular figures, locale-aware grouping for committed display, a consistent currency prefix, and a reserved sign column where lists align amounts.
- Input follows the canonical ASCII decimal grammar in the preference/state contract; formatting never changes the edit buffer.
- Positive and negative meaning uses `+`/`−`, spoken income/expense labels, and semantic icons in addition to color.
- Large financial values may wrap only at semantic boundaries; do not ellipsize an amount. Reduce from Display metric to Section title before allowing horizontal overflow.

### Bilingual and enlarged-text rules

- Chinese text uses natural phrase boundaries. Do not orphan a one-character particle, split short subject/predicate clauses, or compress CJK with negative tracking.
- English labels wrap to two lines where needed. Buttons grow vertically instead of truncating the action.
- At 1.3x and 2.0x font scale, cards and rows grow in height; primary content does not clip, overlap, or horizontally scroll.
- All-caps is limited to short Latin-only metadata when localization explicitly supplies it. Do not transform Chinese or mixed labels.
- Body text never drops below 14sp. Caption at 12sp is reserved for nonessential metadata and still meets contrast requirements.
