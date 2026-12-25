# 动效与交互

## 6. Motion & Interaction

Motion communicates input, selection, spatial origin, and completion. It never decorates static content. Android interpolators approximate the referenced beui.dev Button, Tabs, and Bottom Sheet mechanisms without adding a motion library.

| Token | Duration | Easing / Android mapping | Usage |
| --- | --- | --- | --- |
| `motion.press` | 100ms | fast-out-linear-in | Button/key press scale and surface |
| `motion.micro` | 140ms | linear-out-slow-in | Icon/content fade and focus halo |
| `motion.selection` | 180ms | fast-out-slow-in | Segment/nav selected marker |
| `motion.surface` | 260ms | emphasized decelerate | Sheet/card secondary-surface slide |
| `motion.scrim` | 180ms | linear | Scrim fade |
| `motion.skeleton` | 800ms cycle | ease-in-out opacity | Async skeleton only |

### Interaction rules

- Spatial motion uses `translation`, `scale`, and alpha only. Do not animate layout width, height, margin, padding, top, or left.
- Secondary pages and sheets use the signature card slide: translate from the navigation edge or 24dp below while fading into the outlined surface. It clarifies origin; it is not a page-wide flourish.
- Bulk lists do not stagger. Selection changes may animate the indicator, not every row.
- Every interaction is interruptible. Repeated taps do not queue animations or duplicate transactions.
- Pressed feedback begins immediately. Async actions enter loading within 100ms and retain a stable accessible label.
- **Reduced motion:** when Android animator duration scale is off or accessibility reduce-motion behavior is available, remove translation/scale and use a 120–140ms alpha/state swap. Skeleton becomes static. No task or information is lost.
