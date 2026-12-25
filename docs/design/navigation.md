# Navigation shell、一级页、标题与按钮

## 5. Components

Every primitive uses the [shared design tokens](../../DESIGN.md) and Material Components or Android Views. “Applicable states” means the state is shown only when the component can genuinely enter it; synchronous SQLite lists do not receive fake loading.

### Navigation shell (3 / 4 / 5 destinations)
- **Structure:** use one rounded floating capsule whose outer contour is exactly as tall as the separate AI circle (minimum `60dp` at standard font scale), with at least `16dp` side spacing, `8dp` bottom spacing above the system navigation area, `8dp` transparent shadow room above, a `1dp` neutral outline and a light `3dp` elevation.
  No trailing start/pause button.
  The page container extends to the bottom of the available window behind the floating dock; only scrolling tails and anchored controls reserve enough space to remain reachable, and surrounding space shows the page canvas/wallpaper without a separate reserved strip.
- **Variants and width:** five entries: Ledger, Statistics, Assets, AI Assistant and Me.
  Assets and the AI entry remain conditionally hidden by settings.
  A floating capsule converges to its visible destinations using an ideal width of `80dp × visible destinations + 8dp`, capped by the width left after the `16dp` shell side padding and any separate AI entry; the whole row (circle plus capsule) is centered.
  With five visible destinations it uses the full available inner width and splits it evenly.
  Every visible slot keeps at least a 48dp touch target at normal phone widths, and narrow windows/wrapping labels borrow space from the ideal width before clipping.
  AI Assistant is an immersive independent page rather than a primary destination: opening it from either AI entry hides the entire `nav_shell` immediately, preserves the real source page on the Fragment back stack, and Back returns to that source with its correct navigation highlight.
- **Optional separate AI entry:** Settings → Bottom navigation style has independent Menu position and AI entry style groups.
  New installations without a saved style prefer In menu; installations upgraded from the legacy app with no saved style keep the old Separate circle default, and explicit saved choices are never overwritten.
  Separate circle removes the visible AI slot and places the navigation-specific robot line icon and localized label in an opaque circle on the chosen side, with an `8dp` gap to the destinations.
  The circle shares the `60dp` minimum height of the dock (growing as a true circle with large text) and one accessible checkable target.
  The AI page hides the whole shell, so neither the AI menu slot nor the circle shows a selected state while AI is open; closing the session drawer never restores the shell on the AI page.
  Both controls belong to nav_shell and hide together on secondary pages and the immersive AI page.
  With AI disabled the circle is gone, the remaining dock regains its available width and the chosen style is retained.
  Assets remain independently optional.
  Docked mode draws one full-width opaque card in `nav_shell` with `2dp` vertical shell padding around the shared row height (`64dp` at standard scale), a transparent inner dock, and a de-emphasized separate circle with `8dp` outer/inner spacing, without its own outline or shadow.
  The separate circle and dock share the exact same measured height in floating, docked and preview layouts.
  Floating scrolling tails and FABs clear the measured height of the whole shell; the AI page hides the shell and uses its own system-bar and IME safe insets rather than reserving navigation space.
  The ai_entry_style string lives in bottom_navigation_prefs and participates in existing backups; the one-time compatibility resolution never enables the separate Show AI entry master switch.
  Choices save immediately and rebind from preferences after view restoration.
- **AI entry side:** show an AI entry position radio group only while Separate circle is chosen.
  Left is the default for missing/unknown ai_entry_position values; Right is optional.
  Persist the independent left/right string in bottom_navigation_prefs and include it in existing backup/type validation.
  Move only the existing circle view before/after the destination capsule, keeping all other menu items in their original order, the same selected state and native click/accessibility semantics.
  Mirror the `8dp` inner gap and docked `8dp` outer/`2dp` vertical inset; floating centers the complete group inside the `16dp` side insets.
  Both floating and docked support either side.
  Hide the position group for In menu without clearing the saved side; disabling the AI master switch also retains it.
  Returning to the circle style or recreating the settings page rebinds the saved side, and missing preferences do not auto-enable AI.
- **Menu ordering:** the same secondary settings page has one neutral card with a short vertical list of currently visible in-menu destinations.
  Use 56dp-minimum rows, 24dp icons, 16sp labels and 48dp trailing grip targets; let the outer settings page scroll, not a nested list.
  Drag only from the grip and apply the live order to the preview while dragging, saving when released/settled; offer accessible Move up/Move down actions and a 48dp Restore default order text button.
  In-menu AI participates normally; independent AI stays outside sorting and retains its separately chosen side.
  Store the complete five-entry order as stable comma-separated keys in bottom_navigation_prefs/item_order, sharing the order across floating/docked appearances and existing backups.
  Reordering a visible subsequence preserves hidden/independent entries in their saved slots; never enable an entry through sorting.
  Missing/invalid keys use the default order, unknown/duplicate keys are ignored and missing valid entries are appended.
  Reset changes only order.
  MainActivity rebuilds menu entries with their original IDs/icons/localized labels and restores the checked ID directly without invoking navigation callbacks.
  NavigationBarMenu marks every item exclusive-checkable, so programmatic selection checks only the intended target once (never assigns `false` to other items, which would select them) and never fires navigation callbacks.
  Preserve current page, cold-start destination, restored selection, elastic geometry/accessibility traversal and insets.
  Rebind after settings recreation and clean up ItemTouchHelper with the view lifecycle.
- **Sorting touch ownership:** on a valid grip ACTION_DOWN, call ItemTouchHelper.startDrag and let the helper disallow interception only on RecyclerView's outer parent.
  Do not call requestDisallowInterceptTouchEvent from the grip/row: that also disables the RecyclerView interception needed to receive MOVE events.
  Keep the existing grip target, gesture-end persistence and cancel cleanup.
  Regression coverage must inject real window-level DOWN/MOVE/UP and DOWN/CANCEL sequences through the nested scroll hierarchy, including repeated immediate/held starts; accessibility moves alone do not test touch dragging.
- **Density and shared height:** the floating/docked row height and the separate AI circle share one content-driven outer height with a `60dp` minimum (standard font scale).
  Material's `BottomNavigationView` adds this view's padding in `makeMinHeightSpec`, so the custom fallback minimum subtracts padding and the shared renderer assigns the same explicit height to dock and circle, accounting for label padding and selected medium text width.
  Row height equals the greater of `60dp`, dock content (icon + 2dp gap + measured label + dock vertical padding) and the AI circle's intrinsic square side; large text grows both together without clipping.
  Keep `4dp` dock outer padding, navigation-specific icons above always-visible `12sp` labels with a 2dp icon-container-to-label-group gap, and center the visual icon/label stack while excluding label-group padding from centering.
  The selected capsule keeps an even `4dp` inset from the dock contour (width `min(72dp, itemWidth - 8dp)`, height `viewHeight - paddingTop - paddingBottom`).
  Each native item remains at least 48dp tall.
- **Icons, color and shape:** navigation uses its own 24dp-viewBox rounded 2dp-stroke line icon family (book, bar chart, wallet, robot, person) so other pages' existing icons are untouched; the robot silhouette is slightly enlarged to match the visual weight of the other four, and vectors carry no built-in tint and inherit only the navigation state selector.
  Dock resolves the current themed `cardSurfaceColor` RGB and forces alpha to 255 (opaque); `navigation_dock_surface` (`surface_light`) is the fallback, including wallpaper modes.
  Floating keeps a 1dp `navigation_dock_outline` perimeter from the navigation-only token (`#D5D8DC` light / `#4A525C` dark) and soft 3dp shadow; docked is a single full-width card with 12dp top corners, square bottom, no outline or elevation, and a transparent inner dock.
  One travelling `navigation_dock_selected` capsule (`#E9EBEE` light / `#353C45` dark) covers the selected icon and label; the separate AI circle uses the same selected fill and the same single-selection semantics.
  Selected icon/text use `onSurface_light`, inactive ones use `onSurfaceVariant_light`; labels are 12sp, normal inactive and `sans-serif-medium` selected.
  Theme resources provide both light and dark palettes; card-opacity settings do not affect navigation, and the darker navigation outline token is scoped to the bottom bar only.
- **Accessibility:** preserve native collection, destination names, checked/selected states, keyboard activation and elastic press feedback, following visual traversal order. Native item backgrounds/ripples are transparent to avoid a second grey pressed circle over the single selected capsule.
- **Motion:** `ElasticBottomNavigationView` draws a spring-driven selected capsule behind the entire destination.
  Travel stretches width up to 25% and compresses height, then settles with a damped rebound.
  Press gently enlarges the icon/capsule (about 6%); release springs back.
  The separate circle uses a light 1.04 scale press feedback rather than a ripple.
  Rapid taps retain velocity.
  System animation duration scale applies, with zero disabling elastic and press motion.
  Layout changes snap into place; hiding/detaching clears callbacks and transforms.
  This adapts FlClash NavigationDock motion within Android Views, without adding drag-to-select or background blur.

### Top-level page standard and Ledger reference
- **Top-level page standard:** every primary destination is composed of two parts only: page content and the shared bottom navigation bar. Each destination Fragment owns its own page header and content structure; `MainActivity` owns only the page container and navigation shell. The immersive AI Assistant page is outside this primary set and hides the shared shell while open.
- **Ledger reference status:** the Ledger page is the reference implementation for the top-level page shell, spacing tokens, header placement, scrolling behavior, summary surface, grouped records, and floating action placement. It is a standard-page example, not a template that requires Statistics, Assets, Agent, or Me to copy its content hierarchy.
- **Header behavior:** the Ledger account title, search, and calendar stay fixed above the month pager.
  Each month’s summary and grouped records scroll vertically together and move horizontally as one ViewPager2 page.
  Rightward swipes select the previous month; leftward swipes select the next month.
  Floating actions retain their fixed positions but the ledger shows/hides them according to the [scrolling rules](overview.md).
  Other primary pages may use a different header arrangement when their information architecture requires it, while preserving the same header tokens and touch-target rules.

Statistics uses a two-page ViewPager2 for expense and income charts plus rankings. Period controls and the combined summary remain shared. The tab indicator follows continuous page progress, including drag cancellation; tab clicks use the same smooth paging path.

### Headers
- **Structure:** primary title, optional supporting line, leading Back/Menu action, and no more than two trailing actions.
- **Variants:** top-level, secondary/back, dense section header, date-group header.
- **States:** action default, pressed, focused, disabled; title itself is not interactive.
- **Accessibility:** heading semantics; icon buttons have localized action labels, never duplicate the visible title.

### Buttons
- **Structure:** text label with optional leading icon; progress replaces the icon without replacing the accessible label.
- **Variants:** primary black filled, secondary outlined, tertiary text, destructive pale-red outlined.
- **States:** default, pressed, focused, selected/toggle where applicable, disabled, loading, error completion where an async action owns the result.
- **Accessibility:** role Button; state and resulting action announced; 48dp minimum; loading announces “in progress” once and blocks duplicate activation.
- **Motion:** press scales to 0.98 for 100ms; loading/result content crossfades. Reduced motion uses color/state swap only.
