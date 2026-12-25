# Bottom navigation style preference、启动首页与沉浸 AI

### Bottom navigation style preference

Ledger, Statistics, Assets and Profile share `NavigationScrollTail`: floating tail equals the measured navigation shell height minus its transparent top shadow padding, plus `navigation_scroll_gap` (12dp); docked/hidden navigation uses only 12dp.
This supersedes the old Ledger 112dp floating/32dp docked and other fixed page-tail baselines.
Floating pages stay full-height with `clipToPadding=false`, so content can pass behind the menu while the last content clears it at the scroll limit.
Only whole-page containers receive this tail: Ledger's monthly `recycler_records`, Statistics' `scroll_content`, Assets' `asset_content_scroll` and Profile's root ScrollView.
Remove redundant outer content bottom padding, not spacing inside cards.
Recompute without accumulating padding when the menu changes size/style and on new/recycled month-page binding.
Keep pagination, day-card spacing, nested lists, menu dimensions, FAB margins/visibility and system insets unchanged.
The AI page is not a primary scrolling tail page; it hides the shell and manages its own header/composer/drawer insets.

Settings → Preferences → Bottom navigation style opens a secondary page with the shared back header, a pinned full-width live preview band, and native single-choice rows in borderless 12dp cards below.
The preview reuses the same `view_bottom_navigation_shell` layout and `BottomNavigationShellRenderer` as the real navigation, with its own IDs so the real secondary-page navigation stays hidden.
It reflects style, AI style/side, live drag order and reset, plus the current Assets and AI visibility; tapping preview items changes only the preview highlight and never navigates, writes preferences or alters the current page.
The preview stays outside the scrolling settings list so it remains visible while dragging order rows, uses no extra surrounding card, and wraps/adapts for narrow windows, landscape and large text.
The status line names the actual visible destinations and states when AI is off; the Settings summary shows `style · AI hidden` when the AI master switch is off.
Floating is the default.
Selection saves immediately; returning restores Me and the selected style.
Docked uses a single full-width opaque card with 12dp top corners and square bottom corners, no shell outline or elevation beyond the shared row height plus 2dp vertical shell padding (64dp at standard scale), and page content stops above the measured shell.
Floating pages keep their full-height overlay, dynamic tail clearance and extra FAB offsets; the immersive AI page hides the shell and handles its own IME/system safe areas.
Both styles and the preview keep the exact same row/circle outer height rule, card RGB/opaque fill (wallpaper stays opaque), unified selection capsule/circle colors, light 3dp floating shadow, elastic motion and centered/narrow-safe touch targets.
Programmatic selection uses the target item's exclusive check only, so non-last destinations (for example Ledger) stay selected without jumping to the last item.
Secondary pages and the AI page always hide the real menu and fill the content area.
Style is backed up as a normal setting; no database migration.

### Startup destination preference and immersive AI page

Settings → Preferences replaces the former Quick Add switch with a single-choice Start page row.
Options are Ledger (default), New record (direct record entry using the existing Entry Layout mode) and AI Assistant.
The AI option is selectable only while Show AI entry is on; otherwise its row is visibly disabled and explains the prerequisite.
The page explains that the choice applies only to a fresh cold launch; returning from background, configuration recreation, process restoration, drawer visibility or toggling AI visibility never overrides the current page.
Toggling AI on never selects AI automatically.
Turning AI off when Start page is AI permanently writes Ledger as the start page; turning AI back on does not restore AI.
The existing Quick Add enabled boolean inherits as New record and is mirrored/normalized into the new string key so legacy backups and older builds do not contradict the new value.
Both the legacy boolean and the new string key use independent backup type validation.

AI Assistant opens as an immersive independent page from either the in-menu entry or separate circle, from any primary page.
Entering hides the entire navigation shell without a flash, pushes the real source page on the Fragment back stack so its state is preserved, and prevents duplicate page/stack entries on rapid taps.
Top-left Back and system Back share one path: an open session drawer or dialog closes itself first; otherwise Back returns to the actual source with the correct navigation highlight.
AI cold start opens AI directly with no keyboard and no automatic request; first Back lands on Ledger, and the next Back follows normal exit.
Recreation while AI is open restores AI with the shell hidden.
The top bar has a 48dp Back action at start, a centered title (AI Assistant or a custom session name) and 48dp New session and History actions at end; the existing settings recovery affordance remains.
The chat area uses the full page without legacy bottom-navigation padding.
A separate rounded composer sits at the bottom with clear text/send/stop controls; header, composer and session drawer consume system-bar and IME safe insets without adding navigation-specific gaps.
Chat/session persistence, native bill confirmation/cancel, audit, outbound permission and in-flight request safety remain unchanged.
