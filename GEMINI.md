# PokeScale — Antigravity Workspace & Architecture Guide

PokeScale (`app.pokescale.scanner`, currently `v1.3.7`, Android API 36) is an offline Pokémon GO Showcase score calculator, 12-character nickname formatter, and PvP candidate logger/exporter (with companion handoff to `https://silphscopepvp.com`).

This single repository houses **both** the **Web / PWA companion app** (`/src`, `/server.ts`) and the **100% Native Kotlin Android app** (`/android`) with dual distribution flavors (`github` and `play`).

---

## 1. Repository Layout & Core Modules

- **Web / PWA (`/src`, `/server.ts`, `/public`)**
  - `/src/utils/showcase.ts` — Showcase scoring math (`calculateShowcaseScore`), 12-char nickname formatting (`formatShowcaseNickname`), HEX (`0–F`) & Circled (`⓪–⑭` + `⓯`) IV encoding, Perfect IV symbol (`4*` default, `¹⁰⁰` superscript option — **never** `💯` emoji, which Pokémon GO rejects), XXL (`X`, `⇑`, `⇈`, `▲`) & XXS (`x`, `⇓`, `⇊`, `▽`, `▾`) presets.
  - `/src/utils/localScanner.ts` — On-device pixel IV bar reader (`analyzeAppraisalBarsFromImageData`), gender icon detector, species/form disambiguator (candy family + evolve cost + typing + moves), `PURIFY` + Power-Up Stardust-to-Candy ratio Shadow/Purified classifier (`classifyPowerUpStardustCandy`, including Unity float32 `800 * 1.2f -> 961`), and Appraisal occlusion masking (right-side Team Leader height mask + left-side >3-tag 3-star medallion clipped-weight mask).
  - `/src/utils/scanLinker.ts` — Fresh-first 2-Step Summary ↔ Appraisal linker (`applyScannedFrameToLinker`) and multi-Pokémon scroll queue (`applyScannedFrameToScrollQueue`). Uses **Weight as primary link** (protecting tall sprites whose animations occlude CP) and **CP as secondary link** (when >3 tags push `WEIGHT` under the 3-star Appraisal medallion).
  - `/src/utils/pvpRanking.ts` & `/src/utils/pvpCandidateStore.ts` — Offline Great/Ultra/Master League (`>= 42/45` IVs on `IVs Only`) stat-product ranker, Last-Write-Wins (LWW) candidate store, CSV importer (PokéGenie/CalcyIV), and `silphscope://ivlab?p=` deep-link / clipboard exporter.
  - `/src/utils/googleDriveSync.ts` — Client-only Google Identity Services (`drive.file` scope ONLY) two-way LWW sync to `PokeScale_PvP_Scans_v1.json`.
  - `/src/utils/showcase.test.ts` — **35-test fast regression suite (`node:test`)** covering all math, OCR edge cases, pixel IV bar screenshots, linker state machines, AND static Kotlin cross-package symbol/brace verification across both `github` and `play` flavors.

- **Native Android (`/android`, Kotlin, `minSdk = 26`, `targetSdk = 36`, `compileSdk = 36`)**
  - `/android/app/src/main/java/app/pokescale/scanner/engine/ShowcaseEngine.kt` — Native Kotlin mirror of `showcase.ts` + `localScanner.ts` + `TwoStepScanLinker` (`scanLinker.ts`), powered by bundled Google ML Kit Latin Text Recognition (`com.google.mlkit:text-recognition:16.0.1` — 100% offline, zero LLM/cloud calls).
  - `/android/app/src/main/java/app/pokescale/scanner/engine/AppraisalBarScanner.kt` — Native pixel IV bar & gender icon analyzer.
  - `/android/app/src/main/java/app/pokescale/scanner/engine/PvpRankingEngine.kt` — Native offline Great/Ultra/Master League ranker & move detector.
  - `/android/app/src/main/java/app/pokescale/scanner/overlay/PokeScaleOverlayService.kt` — Foreground `MediaProjection` + `TYPE_APPLICATION_OVERLAY` floating HUD over Pokémon GO (`foregroundServiceType="mediaProjection"`).
  - `/android/app/src/main/java/app/pokescale/scanner/pvp/PvpCandidateStore.kt` & `sync/GoogleDrivePvpSync.kt` — Native PvP store, `silphscope://` deep-link handoff (`com.silphscopepvp.app`), and native `Identity.getAuthorizationClient` (`drive.file`) sync.
  - `/android/app/src/main/java/app/pokescale/scanner/MainActivity.kt` — 4-tab native UI (`Overlay HUD`, `PvP Scans`, `Manual / Format`, `Settings`).
  - **Product Flavors (`dimension = "distribution"`)**:
    - `github` (`/android/app/src/github/...`) — **100% Ad-Free GitHub Edition**. Zero AdMob/Billing dependencies; includes on-demand `GithubApkUpdater` in `Settings`. Built as `PokeScale.apk` and published to GitHub Releases.
    - `play` (`/android/app/src/play/...`) — **Google Play Store Edition**. Zero external self-updater bytecode (strict Google Play Device & Network Abuse compliance). 100% free, ad-free, and zero-tracker distribution (zero AdMob, UMP, AD_ID, or Play Billing SDKs).

---

## 2. Hard Invariants (Never Violate)

1. **Web ↔ Android Parity**: Whenever modifying scoring math, nickname formatting, OCR parsing, Shadow/Purified detection, or 2-step linking in `/src/utils/*`, mirror the exact change in `/android/app/src/main/java/app/pokescale/scanner/engine/*` and add a unit test in `/src/utils/showcase.test.ts`.
2. **Never Render Ads on the Floating Overlay**: `PokeScaleOverlayService.kt` must NEVER import or render `AdView` or `MobileAds`. Ads exist exclusively in the `play` flavor's `MainActivity` bottom banner when Pro is not unlocked.
3. **Never Include Self-Update APK Installers in `play`**: `GithubApkUpdater` must exist ONLY in `src/github/`, never in `src/main/` or `src/play/`.
4. **100% Offline On-Device Scanning & Narrow `drive.file` Scope**: No cloud OCR, no LLM calls, no `client_secret` in Web or Android code, and never request broad Drive scopes beyond `https://www.googleapis.com/auth/drive.file`.
5. **Preserve Deterministic Signing SHA-1**: Local and CI builds derive `pokescale-release.keystore` from `SIGNING_SEED=pokescale-owner-sportsfan986` (`android/scripts/generate_deterministic_keystore.py`) so USB ADB installs update in-place over GitHub Releases and match the registered Google Cloud Android OAuth SHA-1 (`236324788978-uhd0gdang6li7j6533lefo2kb0li6ncm.apps.googleusercontent.com`).
6. **Always Rev App Version & Push to GitHub on Release**: Whenever preparing, building, or uploading a release (Play Store `.aab` or GitHub `.apk`), ALWAYS bump the semantic app version (increment patch by default, e.g., `1.3.7` → `1.3.8`, unless minor/major is specified) across all version-tracked files, update `CHANGELOG.md`, run the verification gate, commit, and push to GitHub so GitHub Releases and Play Store stay in sync. Use the `release-pokescale` skill (`.agents/skills/release-pokescale/SKILL.md`) for the exact file checklist and steps.

---

## 3. Essential Commands in Antigravity

```bash
# 1. Web + Static Kotlin Verification Gate (run after EVERY change — finishes in ~8s)
npm test
npm run lint
npm run build

# 2. Run Web Dev Server locally (http://localhost:3000)
npm run dev

# 3. Build & Install Ad-Free GitHub Edition onto USB-connected Android phone via ADB
cd android
gradle installGithubDebug
# Or build signed release artifacts locally:
gradle assembleGithubRelease bundlePlayRelease
```
