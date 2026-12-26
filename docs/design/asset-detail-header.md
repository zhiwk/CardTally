# Asset detail header

The asset detail header is shared by active and archived asset details. Keep the inclusion indicator (“Included” / “Excluded”) visible on the same title line, immediately after the asset name; the header does not expose ledger scope.

Measure the complete inclusion indicator before the name. The name takes only the remaining width and keeps its intrinsic width when short, so the indicator stays adjacent instead of being pushed to the far edge by an empty weighted gap. On narrow layouts or enlarged text, reserve the indicator first and let the name use the remaining width without clipping or wrapping the indicator.

Short names remain still. Long names use a single-line horizontal marquee on the name view only; the indicator does not move. Marquee activation must not request or take input focus. Rebinding or reattaching a recycled header updates both the displayed name and its complete spoken name, with no stale text or position.

Keep the full asset name available to TalkBack even while its visible text is marquee-truncated, and expose the name before the inclusion state. Preserve the existing inclusion decision, privacy-controlled balance, archived status/actions, and all other header behavior.

Static source review and test-source coverage do not prove actual device font scaling, marquee timing, or TalkBack behavior; those require authorized runtime verification.
