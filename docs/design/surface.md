# 描边、阴影与表面

## 7. Depth & Surface

### Strategy: mixed outline plus very light shadow

One lighting direction applies everywhere: light falls from top center, so shadows fall subtly downward. The outline carries structure; shadow only separates meaningful floating/elevated surfaces.

| Level | Recipe | Android resource mapping | Usage |
| --- | --- | --- | --- |
| Flat group | White or subtle surface + 1dp `color.border`, 0dp elevation | `CardTally.Card.Group` (new) | Grouped settings, dense row groups, filters |
| Resting card | White + 1dp `color.border` + 1dp visual downward shadow at ~5% black | `CardTally.Card.Resting` (new), 1dp elevation | Summary, asset, record date group |
| Floating control | White/ink + 1dp border + 2dp downward shadow at ~7% black | `CardTally.Card.Floating` (new), 2dp elevation | Navigation shell, FAB, Snackbar |
| Modal | White + 1dp `color.border.strong` + 6dp downward shadow at ~10% black | `CardTally.Card.Modal` (new), 6dp elevation | Sheet, dialog, drawer |

### Surface rules

- Outer cards use 12dp radius; prominent summary, navigation, sheet, and dialog surfaces use 16dp. Inner controls use 8–10dp.
- Never nest two fully outlined/elevated cards. A card’s internal hierarchy uses spacing, typography, pale surface blocks, or subtle separators.
- Dense rows share one group outline. Individual rows have no radius or shadow.
- Cyan/red status containers are flat inside the parent and do not gain independent shadow.
- No broad blur or glass. Scrims are translucent neutral color only.
- Shadows use the same neutral hue and downward direction. No colored shadow, halo, or glow.
