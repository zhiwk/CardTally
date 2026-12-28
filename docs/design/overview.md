# Statistics donut、浮动按钮与汇总

### Statistics donut

The summary-to-chart card gap is 8dp, owned solely by the statistics ViewPager2 top margin in fragment_statistics.xml. Its first chart card in item_statistics_type_page.xml has no extra top margin; do not stack another 8dp inside the page. This applies to both income/expense pages and both chart types; internal card padding and the chart-to-ranking 8dp gap remain unchanged.

The custom-period sheet treats Reset as an unrestricted draft (All records), which is confirmable; a single selected endpoint remains incomplete and disables confirmation.
Reset, month browsing and date selection use the same validity check.
Only Confirm commits: normalize an empty range to the existing ALL preset, select the top-level Custom tab for that preset, and show an unrestricted draft when reopening even if the page holds record bounds internally.
Closing the sheet preserves the previously applied range and chart choice.

Chart type is a user choice independent of period selection: changing Week/Month/Year, shifting ranges or switching expense/income must not reset Line/Pie.
Custom/All continue to render Pie only, but this is a temporary display fallback, not a new user choice.
Return to a supported period restores the chosen type.
Save/restore the user's choice in the existing LedgerScreenState chartMode field, including while Custom/All is displayed; do not introduce a global preference.

Keep the ring centered and circular.
Every nonzero leaf-category total has its own sector, ordered by absolute amount; never merge residual categories into an automatic Other sector or tie sector count to palette length.
A real category named Other remains independent.
Search deterministic starting angles for short, non-crossing callouts; never reorder sectors during rotation or enlarge small shares.
Follow the ECharts `labelLine` alignment pattern: text is adjacent to the guide-line endpoint, not anchored to the card edge.
Guides have at most one elbow, start at the outer edge and their first segment is limited to 0.95 times the outer radius.
Outside labels use 14sp full leaf names plus percentages; duplicate leaf names retain their paths.
Measure and wrap names with StaticLayout rather than ellipsizing.
Label heights participate in collision detection.
Full slice names and percentages remain available to accessibility.
For three or more sectors, either a leading share of at least 85% or a top-two combined share of at least 90% limits callouts to the two largest items; otherwise consider at most the four largest callouts and drop smaller labels when necessary.
This limits labels only: all sectors remain drawn.
When two labels are shown, prefer opposite sides and compact placement around the horizontal center.
Do not add a complete-composition button, list or sheet; the existing ranking is unchanged.

Chart-only pastel blue, mint, apricot, lavender, rose, aqua, butter and sage use `values/chart_colors.xml` with a night palette.
Beyond eight sectors, extend hue from these theme colors while preserving saturation/lightness; the palette never limits sector count.
Leaders blend toward theme ink for contrast; text and amounts retain neutral ink.
Income/expense amount colors elsewhere are unchanged.
Center text uses localized Period expenses/income and the full amount, 16sp down to 14sp.
If long amounts or enlarged text cannot fit, place the full text below the ring instead of truncating or reducing below 14sp.
The compact donut viewport is 200dp, growing with font scale, with a 63dp maximum path radius; title is 16sp and the existing mode switch has a 48dp target and action-specific accessible name.
No chart library is introduced; ECharts is a layout reference only.

### Statistics period calendar
- A single selected date remains a full-cell inverse selection.
- For a multi-day selection, each contiguous selected run in a calendar row is a full-cell-height, low-contrast neutral band. Join neighboring cells edge-to-edge; round only the run's two outer edges.
- Only the actual range endpoints use the inset, four-corner inverse surface. Keep the neutral band beneath their rounded inner corners; do not expose page-colored gaps between cells.
- Keep 6dp vertical row separation without increasing the sheet's calendar footprint: use a 58dp cell with 3dp top/bottom margins. Preserve localized dates, adjacent-month and future amount rules; zero amounts remain visible in secondary ink.
- This treatment is opt-in for the Statistics period calendar. Ledger month and single-date hosts retain their existing rendering.

### Floating action button
- **Shared primary-page visibility:** Ledger, Statistics and Assets share `ScrollingFabController` for the 24dp direction threshold, 1.5-second fully-idle restoration, Material fade/scale, hidden-action accessibility and lifecycle cleanup.
  Statistics and Assets use the outer `FabScrollView` only; touch/fling events drive direction, not layout/restoration.
  Preserve the existing scroll listener, button position, click destination and navigation insets.
  Asset picker mode never binds this behavior and keeps Add hidden.
  This extends the Ledger-only scope stated below; month paging and Back to top remain Ledger-specific.
- **Structure:** 56dp black circular or 16dp rounded-square container with one 24dp vector icon.
- **Variants:** add record, add asset, add category.
- **Ledger scroll visibility:** keep existing FAB sizes/positions.
  Add is initially visible; Back to top is eligible only beyond two visible list viewports and when its existing setting is enabled, hiding again below 1.5 viewports (or at the top).
  Downward scrolling accumulated over 24dp hides both; upward scrolling over 24dp restores eligible actions.
  After vertical scrolling, including flings, is fully idle for 1.5 seconds, restore eligible actions; new scrolling cancels the timer.
  Month paging hides both, with eligibility recomputed for the destination month.
  Programmatic Back to top suppresses both until complete, then restores Add; a user drag interrupts suppression.
  Native Material FAB hide/show provides fade/scale; system animation scale zero switches immediately.
  Hidden/hiding actions cannot accept clicks or keyboard/accessibility focus.
  Pause/destruction cancels timers and tracked Material animations.
  These rules apply only to Ledger; bottom navigation, other pages and data behavior are unchanged.
- **States:** default, pressed, focused, disabled. No loading unless the FAB directly starts an async action.
- **Accessibility:** role Button and explicit verb-object label; never announce “plus.”

### Summary card
- **Structure:** concise label, primary tabular amount or sentence, up to three supporting metrics, optional one action.
- **Variants:** one-primary-two-secondary, two-by-two, primary-with-three-secondary, compact-list; status summary.
- **Profile:** overview.
- **States:** default, pressed/focused only if whole card opens a destination, selected in a settings preview, loading only for explicitly requested AI content, error, empty.
- **Accessibility:** one grouped summary description; individual values remain reachable when independently actionable. Income/expense announced in words and signs.
