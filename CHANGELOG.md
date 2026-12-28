# Changelog

All notable changes to **PokeScale** (`app.pokescale.scanner`) are documented in this file.

## [1.4.1] - 2026-12-28

### Added
- **Screen-Order Move Detection & `moveOrderReliable` Export Metadata (Web & Android)**: Unifies Elite/Legacy move matching into the main span-overlap pass, sorts accepted moves by top-to-bottom screen order with Fast-before-Charged normalization (`normalizeMoveOrder`), and persists/exports `moveOrderReliable` across 2-step linking, CSV imports, Drive sync, and SilphScope PvP handoffs so Charged Move 1 vs Charged Move 2 slot order is preserved accurately.
- **Web/PWA Android Closed Beta Banner**: Adds a compact 2-step Google Play Closed Beta signup banner to the Web/PWA companion.

## [1.4.0] - 2026-12-16

### Added
- **Gender-Branched PvP Evolutions & Dimorphic Stats (Web & Android)**: Differentiates male and female PvP evolutions and stats across **Lechonk → Oinkologne (Male / Female)**, **Ralts / Kirlia → Gardevoir / Gallade**, **Snorunt → Glalie / Froslass**, **Burmy → Wormadam (cloak-locked) / Mothim**, **Combee** & **Salandit** (Male cannot evolve), **Indeedee (Male / Female)**, and **Basculin (White-Striped) → Basculegion (Male / Female)**, with `♂`/`♀` stage labels, 2-step linker gender propagation, and quick `All / ♂ / ♀` selectors on the Floating HUD, Android Manual tab, and Web PvP card.
- **Default-ON XXL & XXS Size-Before-PvP Combo Naming**: Enables both `defaultXxlCombo` and `defaultXxsCombo` (`true` by default, with Settings toggles and legacy config migration) so XXL (`X####` / `▲####`) and XXS (`x###`) Showcase size prefixes automatically appear before PvP rank strings across the Android Floating HUD, Manual tab, and Web UI.

## [1.3.9] - 2026-12-14

### Added
- **Large-Batch SilphScope Intent Extra (`PvpCandidateStore.kt`)**: Attaches `EXTRA_POKESCALE_PVP_JSON` (`"pokescale_pvp_json"`, up to `200 KB`) on `silphscope://ivlab` Intents so batches over 15 PvP scans launch SilphScope PvP in 1 tap instead of falling back to clipboard-only copy.
- **Automatic SilphScope Web IV Lab Fallback (`PvpCandidateStore.kt`)**: When SilphScope PvP (`com.silphscopepvp.app`) is not installed (`ActivityNotFoundException`), automatically opens `https://silphscopepvp.com/?view=ivlab#import=<base64url>` (up to `24,000` chars) with JSON copied to clipboard as backup.

### Changed
- **URL Hash `#import=` Web Deep Links (`src/utils/pvpCandidates.ts`)**: Updates `buildSilphScopeWebExport()` to emit `#import=` URL hash fragments (`fitsInUrl < 24,000` chars), bypassing HTTP query-string/header length limits when exporting large candidate batches to SilphScope Web IV Lab.

## [1.3.8] - 2026-12-12

### Added
- **Tasker & Automation Overlay Intents**: Added exported transparent `OverlayControlActivity` and `OverlayControlReceiver` supporting `app.pokescale.scanner.action.START_OVERLAY`, `STOP_OVERLAY`, `TOGGLE_OVERLAY` (via Activity or silent BroadcastReceiver), plus `pokescale://overlay/{start|stop|toggle}` deep links and a 1-tap copy **Tasker & Automation Intents** card in Settings.
- **Haptic Test Button**: Added a 1-tap **Test** pill next to **Haptic Tick on IV Lock & Copy** in Settings (and immediate tactile confirmation when enabling the toggle).

### Fixed
- **Android 13–16 Overlay Haptics**: Added `android.permission.VIBRATE` and replaced `View.performHapticFeedback(CLOCK_TICK)` on non-focusable overlay windows with direct `VibratorManager` / `Vibrator` (`VibrationEffect.createOneShot`, `USAGE_MEDIA`) pulses debounced at 150 ms, and fixed `newlyLockedIvs` detection so consecutive Appraisal swipes trigger haptic feedback on every Pokémon.
- **Background-Safe Overlay Stop**: Unified overlay shutdown via `PokeScaleOverlayService.stopRunningOverlay(context)` using `stopService` instead of `startService` to avoid background `IllegalStateException` crashes on Android 8+.

## [1.3.7] - 2026-12-12

### Added
- **Dual Shadow & Purified PvP Ranks**: Shadow Pokémon now display both Shadow and Purified (`+2/+2/+2` IVs, Level ≥ 25) Great/Ultra League rankings (plus Purified Master League eligibility when ≥ 93.3%) across the Android Floating HUD, Android Manual tab, and Web PvP card with 1-tap copy & logging.
- **Shadow & Purified Name Prefix Settings**: Added configurable Shadow and Purified name prefixes in Settings with 1-tap presets (`Ⓢ / Ⓟ`, `● / ○`, `S / P`, or `Off` — e.g., `GⓈ24Pikachu` / `GⓅ24Pikachu`), synced across devices via Google Drive LWW.
- **Final League CP on Overlay & PvP Cards**: Great and Ultra League option buttons now show the target league CP directly (e.g., `G#55 Noctowl @1489CP`).

### Fixed
- **Fixed `XS` Falsely Receiving `XXS` Naming**: Blocked Appraisal left-column Weight size badges from leaking onto `XS` Pokémon, prevented Weight-column `XXS` badges from overriding Height-column `XS` badges, gave explicit `XS`/`XL` height badges precedence over ratio boundary guessing, and tightened teal height-pill geometry and RGB thresholds (`detectHeightTealSizePill`).

## [1.3.6] - 2026-12-11

### Changed
- **Direct Overlay Start (Removed Pokémon GO Auto-Launch)**: Removed `launchPokemonGoIfInstalled()` and the unused `com.nianticlabs.pokemongo` `<queries>` entry, updating the launch button to **Start Real-Time Floating Scanner** so Android's screen-capture picker opens directly without background activity launch issues.

### Fixed
- **Hardened XXS / XXL Size Detection**: Fixes wrapped `CANDY / XL` false positives (e.g., Wimpod), filters leaked PokeScale HUD lines on full-screen captures, adds physical height-ratio guards and visual teal height-pill detection (`detectHeightTealSizePill`), and upgrades stale post-Appraisal size classes when XXS/XXL lands on Summary frames.

## [1.3.5] - 2026-12-10

### Added
- **Appraisal-Only PvP Options**: Immediately displays Great, Ultra, and `IVs Only` / Master League rankings, 1-tap clipboard copy, and PvP candidate logging directly on Appraisal screens whenever IVs, CP, and species are detected without waiting for height/weight.

### Fixed
- **Reliable XXS Detection**: Prioritizes `XXL`/`XXS` height badges over left-column `XS`/`XL` weight badges, catches `XX5` OCR garbles and 2-decimal `0.50x` rounding (`<= baseHeight * 0.50 + 0.005`), widens ultra-tiny height plausibility (`0.12x`), and preserves `XXS` symmetrically with `XXL` across 2-step linking.

## [1.3.4] - 2026-12-10

### Added
- **Drag-Anywhere Floating HUD**: Replaced single-view touch handling with `DraggableOverlayLayout` (`onInterceptTouchEvent` + `scaledTouchSlop`) and a visible `⋮⋮` grip handle so you can drag the HUD from anywhere while keeping taps crisp, clamped to screen bounds and persisted across sessions.
- **1-Tap Mini-Pill Collapse (`—`)**: Added a minimize toggle next to `✕` that shrinks the HUD to a single-line pill (`⋮⋮` · nickname · score · `📋` Copy · `▾` Expand · `✕` Stop) without interrupting active `MediaProjection` screen sharing.
- **Floating HUD Behavior Card in Settings**: Added live **Overlay Opacity** slider (`50%–95%`, default `85%`), **Auto-Collapse on Copy** toggle (default `OFF`), **Haptic Tick on IV Lock & Copy** toggle (default `ON`), and **Reset Saved HUD Position** button.

### Improved
- **Compact Expanded HUD Layout**: Moved `Copy` inline next to the score readout (removing the tall bottom `Copy Active Nickname` bar) and raised the default top placement (`y = 52dp`) so creature names and rename pencils stay unblocked underneath.

## [1.3.3] - 2026-12-08

### Added
- **Size-Only Move Suffixes (`2` / `+`)**: `XXL Size`, `XXS Size`, `XL Size`, and default Showcase nicknames now append configured dual-move (`2`) and legacy-move (`+`) suffixes within the 12-character Pokémon GO limit across both Web and Android.
- **Full Offline Legacy Move Parity**: Synced Android's offline `speciesLegacyMoves` table to all 163 species from Web `SPECIES_LEGACY_MOVES`, adding 55 missing species (including Latios `Luster Purge` and Latias `Mist Ball`) plus missing moves on Gyarados (`Twister`), Flareon (`Heat Wave`), and Mewtwo (`Hyper Beam`).

### Fixed
- **Move Substring & Type-Header Collisions**: Replaced independent fast/charged regex passes with longest-match span deduplication and full-string matching so `Zen Headbutt` no longer triggers `Headbutt` and `Drill Peck` no longer triggers `Peck`. Dual-type headers (such as `DRAGON / PSYCHIC`) and unanchored top-summary `PSYCHIC` labels no longer trigger the charged move `Psychic`.
- **Sticky Single-Move Confirmation**: Seeing `NEW ATTACK` now persists across scrolling back up to the top Summary screen so 1-Fast + 1-Charged movesets never flip `2nd (2)` back ON.
- **Scrolled Legacy Move Re-Check**: Cross-frame merging now re-checks merged move names against the active Pokémon species even when `<SPECIES> CANDY` is scrolled off-screen.

## [1.3.2] - 2026-12-07

### Added
- **Dual-Move & Legacy Suffixes on `IVs Only` / Master League**: `IVs Only` and Master League nicknames append `2` and `+` symbols within the 12-character budget.
- **100% Free & Ad-Free Play Store Edition (API 36)**: Decoupled Play Store branding and removed all ad, billing, and tracker SDKs across both `github` and `play` flavors.
- **Google Drive Sync for Naming & HUD Settings**: Syncs naming and HUD preferences across devices via `drive.file` scope using Last-Write-Wins (LWW).

### Fixed
- **Ho-Oh & Dual-Moved 2nd-Move OCR**: Added spatial ML Kit OCR line sorting, `I`/`l` glitch normalization (`lncinerate` → `Incinerate`), 2-charged-move detection, and cross-frame move merging.
