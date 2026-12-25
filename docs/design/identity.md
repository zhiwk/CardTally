# 品牌、启动图标与视觉基线

## 1. Atmosphere & Identity

The launcher display name is **卡片记账** in both supported locales; Debug retains the **(Dev)** suffix to distinguish the two installations.
The default icon remains the white-background black-and-white round-faced kitten holding a ledger (`docs/design/assets/app-icon/cardtally-app-icon-v6-round-cat.png`), with no lettering; its packaged artwork is unchanged.
The optional dark variant uses a fixed #2B2F36 exterior background while preserving the kitten's white face, paws and ledger details, not an inverted image.
Both adaptive icons use a 13% inset on every foreground edge for launcher masks; legacy launchers use the corresponding square artwork.
Internal CardTally identifiers and application IDs remain stable.

Appearance has an independent App icon card after the two background cards, with white/dark previews and two mutually exclusive 56dp-minimum radio rows: White kitten (default) and Dark kitten.
Choices save immediately in theme_prefs/launcher_icon_mode (0–1), independently of page appearance, and participate in existing backups.
Icons never follow app or system light/dark themes.
On first preference read, legacy follow values (2–3), including restored backups, freeze to the locally enabled launcher alias and are saved as a fixed choice; LauncherDark is dark only when explicitly enabled, otherwise use white.
Missing or unknown values default to white.
Apply the saved choice on exit from MainActivity (except configuration recreation), using launcher aliases and DONT_KILL_APP; no resident service, timer or new permission is added.
Android 13+ batches alias changes; older versions enable the destination before disabling the other.
Never disable MainActivity itself.
Aliases are applicationId-scoped for dev/release/verification isolation.
The screen explains delayed launcher refresh, possible shortcut re-addition on switching/upgrading, and that system-settings icons can remain unchanged.
Do not promise universal instantaneous switching or reuse the colored bitmap as a monochrome themed icon.

### Current visual baseline

The Ledger and Record-entry references override the generic outline and shadow defaults in [Depth & Surface](surface.md).
For light pages use `background_light` (`#EEEEEE`) as the canvas and opaque `surface_light` (`#FFFFFF`) for neutral working cards.
Dark pages resolve the same resource names through `values-night`.
Standard group radius is 12dp; the established prominent record-entry form may retain 20dp.
Neutral cards and bottom action bars have no stroke and no elevation; the owner-requested floating navigation dock uses the explicit radius and shadow exception under Navigation shell. `bg_card_surface` is the shared drawable for plain rounded cards; do not use alpha fills or background tints to simulate white.

Use system sans-serif, compact bold 22sp page/sheet titles, 16dp mobile gutters, and consistent grouped rows.
Preserve input boundaries, internal separators, pressed/focus feedback, selected markers, and semantic income/expense/transfer colors.
These are functional cues, not decorative card edges.
Floating actions and modal scrims remain distinct from neutral cards.
Existing navigation and data behavior are unchanged by this visual pass.
