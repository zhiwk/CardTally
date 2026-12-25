# 关于、云备份与启动统计

## About and updates

Settings → About is a secondary page using `view_secondary_header`, 16dp gutters and 12dp neutral cards with 0dp stroke: app identity/version, manual updates and diagnostic logs.
The Settings entries for About and Cloud backup use the same borderless cards.
Cards resolve `cardSurfaceColor`; text retains full opacity.
Update status, progress and actions remain inline.
Download consent uses a native dialog and installation uses the system installer; actions have at least 48dp targets.
The diagnostic card has an off-by-default recording switch with supporting text, Export logs via the system document picker, and a destructive Clear logs action with a native confirmation.
Turning recording off keeps existing logs available for export.

## Cloud backup

The connection card offers Share QR code and Import QR code with 48dp-minimum actions, followed by a concise credential warning.
Sharing reads the current form, not the full saved CloudConfig: endpoint, username, login password and directory only.
A native scrollable consent dialog explains that the code is unencrypted; Also share backup encryption password is unchecked on every opening, and checking it reveals a bold, live-announced warning that recipients may download and decrypt financial backups.
Generation requires explicit risk acceptance.
The code dialog displays functional black/white QR artwork with a white quiet zone regardless of theme, and provides Share image via the system chooser.
Consent, code and import-preview windows and the camera screen use FLAG_SECURE; exported images remain copyable by recipients.
Import offers camera or a system image picker, then a native review with endpoint, username, directory and masked password presence only.
Confirm fills the draft, never connects, saves, schedules or restores.
An absent backup password clears the old draft password; Remember password and Automatic backup are unchecked in the draft, retention is unchanged, and saved settings/jobs remain untouched until Save.
Invalid/unsupported codes change nothing and never appear verbatim in errors.
QR image generation, decoding and export run off the UI thread with visible progress, bounded images and lifecycle cancellation; new QR actions are disabled during cloud operations.

Settings → Cloud backup is a secondary page with the shared header, 16dp gutters and two 12dp neutral cards with explicit 0dp stroke for connection/configuration and backup history.
Only WebDAV is offered, as a static protocol label without a storage-type selector or S3-specific fields.
Cloud configuration fields use persistent start-side titles and end-aligned editable values in 56dp minimum horizontal rows; titles wrap and inputs retain native horizontal editing.
Labels are programmatically associated with their inputs.
Connection credentials are labelled Username/Login password.
Backup directory, encryption password and automatic retention have separate concise helper text; filled defaults never replace titles.
Password fields are masked.
Invalid configuration identifies and focuses the relevant field using native inline errors; remote status distinguishes authentication, vault password mismatch, missing paths, unsupported operations, redirects, rate limits and invalid remote data without exposing credentials.
New configurations default to Remember password and Daily automatic backup checked; encryption storage and scheduling start only after confirming Save with valid configuration.
Existing WebDAV choices remain unchanged.
An unsupported legacy active target is stopped without automatic fallback: show a notice that remote files remain and leave automatic backup unchecked until the user explicitly re-enables and saves WebDAV.
Saving replaces obsolete local connection settings, and disconnect clears local credentials; neither deletes remote files.
Automatic backup is explicitly Wi-Fi only, without a speed control; retention is labelled 1–365 with default 15.
Download preview and merge confirmation are separate actions; transfer totals and directory usage remain readable at full text opacity.
All actions are at least 48dp and inputs inherit opaque working surfaces.

### Optional launch analytics

Settings adds a borderless 12dp grouped card with a 14sp label, 12sp explanation and accessible switch.
It defaults on in configured release builds, preserves any saved opt-out, and offers a tappable explanation.
Manually re-enabling after opting out opens a native consent dialog.
Debug or unconfigured builds disable the switch with a clear explanation.
The dialog names PostHog US, all transmitted fields, connection IP visibility and withdrawal limits.
No financial data or hardware identifiers enter analytics; identifiers and consent remain device-local and are excluded from backups.
