# 图片背景、遮罩与图库

The user-selected Picture background appearance places the supplied image behind page canvases, centered and cropped to the available screen.
The Activity wallpaper uses a stable window viewport excluding system bars, independent of IME resizing: opening, closing or changing the software keyboard must not rescale or recenter the image.
Page content retains adjustResize and normal input scrolling.
Window size/configuration changes recompute the crop; this rule applies to the shared background, not gallery previews.
Appearance is organized into two 12dp neutral cards, Solid background and Picture background, separated by 16dp.
Each card offers Light, Dark and Follow system as 48dp minimum radio rows.
Only one of the six rows is selected across both cards; choosing any picture row activates that background.
Picture background defaults to Dark for existing users and Follow system resolves Android night mode.
Light uses a `#C0FFFFFF` scrim and white `#FFFFFF` neutral cards; Dark uses a `#C0121416` scrim and `#1D2024` cards.
Neutral page cards resolve `?attr/cardSurfaceColor` with user-selected opacity.
The default is 80% (`#CCFFFFFF` / `#CC1D2024`); Settings → Appearance provides a 0–100% slider in 5% steps, applying and saving on release while retaining the appearance page scroll position through recreation.
Text, amounts and icons retain full opacity.
Card children remain transparent where the parent already supplies a fill, avoiding stacked surfaces.
Ledger date groups paint the neutral fill once in the outer card; their record rows use transparent backgrounds, while standalone records paint their own fill and selected rows retain the opaque highlight.
Inputs, modal surfaces, navigation, selection highlights and archived swipe rows retain their opaque backgrounds.
Category management keeps translucent cards, but its edit/delete actions remain invisible when closed and are clipped to the uncovered area as the card moves; covered actions must never show through the card.
Drag and settle animation share this clipping, and recycled rows reset to the closed state.
No blur is introduced.
Other appearances resolve the card token to the original opaque `surface_light`.
Page canvases resolve `?attr/pageBackgroundColor`: the usual `background_light` token in other modes, transparent in Picture background.
Window, modal, input and navigation backgrounds retain the opaque colors of the selected palette.
Picture palette changes carry the currently displayed slider value, using one shared opacity across Light, Dark and Follow system.
Plain surfaces remain opaque; switching back to pictures keeps the latest value.
Import temporarily disables all six choices.

Appearance provides a local picture library below the rounded 180dp centerCrop preview.
Four packaged defaults labelled Default picture 1, 2, 3 and 4, existing custom and newly imported pictures appear in a horizontal RecyclerView with a fixed 16dp inset on both sides of its viewport, 104dp square rounded thumbnails, readable labels and a 2dp primary outline plus Selected text for the active image.
Thumbnail decoding runs off the UI thread with bounded sampling and a small cache; recycled views cancel stale loads, and leaving the page closes workers.
Recreation restores the gallery scroll offset after its asynchronous data load instead of scrolling back to the selected picture.
Add picture and Restore default picture share a row below the library, each at least 48dp tall, and can grow vertically for large text.
Each successful import adds a separately stored app-private image and activates Picture background; cancelling or failing preserves earlier images and selection.
Choosing a thumbnail switches the background; restoring default keeps all imported pictures available.
Only imported pictures, including the legacy custom picture, have a 16dp top-end × icon centered on a 24dp opaque neutral circle, inset 4dp from the top and end edges, within a 48dp touch target; all four packaged defaults never show this action and are also protected by the storage layer.
Defaults are always listed directly from package resources, keeping their existing IDs and fixed order.
Former suggestion copies and seed markers are ignored, so previously deleted packaged suggestions return as defaults without changing the active selection.
Each delete button has an accessible name identifying the picture.
Deletion responds independently from picture selection; deleting the active custom image selects Default picture 1.
Restore default picture also selects Default picture 1.
Deletion preserves the active background mode, palette and opacity, using the existing view state restoration after refresh.
These actions preserve the current palette and opacity.
Import or selection shows a stable busy label and temporarily disables appearance controls while processing off the UI thread.
No broad photo-library permission is requested.

The four default wallpapers are numbered in this order: the armored kitten with a pink bow (Default 1), the chibi cat-eared figure (Default 2), the cat-eared office figure with glasses (Default 3), and the black pantsuit figure (Default 4).
The 941×1672 PNG originals are packaged unchanged as `drawable-nodpi/appearance_wallpaper.png` and `raw/appearance_wallpaper_option_one.png` / `appearance_wallpaper_option_two.png` / `appearance_wallpaper_option_three.png`.
No selection migration or old-version compatibility mapping is added; saved default slots resolve to their new contents.
Cropping happens only when displayed.
