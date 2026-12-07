import 'dotenv/config';
import express from 'express';
import fs from 'fs';
import path from 'path';
import { fileURLToPath } from 'url';
import { fetchOpenSourceSpeciesDatabase } from './src/utils/openSourceSync.ts';
import { buildZipArchive, type ZipInputEntry } from './src/utils/zipBuilder.ts';
import type { SpeciesDatabasePayload } from './src/types/showcase.ts';

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);

const BUNDLED_SEED_PATH = path.resolve(__dirname, 'src/data/speciesSeed.json');
const ANDROID_ROOT_PATH = path.resolve(__dirname, 'android');
const GH_WORKFLOW_PATH = path.resolve(__dirname, '.github/workflows/build-android-apk.yml');
const DISK_CACHE_DIR = path.resolve(__dirname, '.cache');
const DISK_CACHE_PATH = path.resolve(DISK_CACHE_DIR, 'species-db.json');

const ANDROID_BUILD_README = `# PokeScale Native Android Project v1.3.2 (Read-Only Overlay + Clipboard Copy)

This archive contains the complete native Android Kotlin application (\`app.pokescale.scanner\`, Android SDK 35) with two product flavors:
- **\`github\` Flavor (100% Ad-Free Direct Release)**: Produces \`PokeScale.apk\` with zero ad or billing SDKs and a direct HTTPS link (\`github.com/<owner>/<repo>/releases/latest/download/PokeScale.apk\`) in Settings.
- **\`play\` Flavor (Google Play Store \`.aab\` Bundle)**: Produces a Play-compliant Android App Bundle (\`app-play-release.aab\`) with zero self-updater bytecode, an anchored adaptive AdMob bottom banner inside \`MainActivity\` only (never on the floating Pokémon GO overlay), and a one-time Google Play Billing v7 \`"remove_ads_pro"\` unlock + Play Console Promo Code redemption.
- **Real-Time Screen Scanning (\`MediaProjection\`)**: Reads Pokémon GO height, weight, XXL/XXS status, Shadow/Purified status (via \`PURIFY\` button & Power-Up Stardust/Candy ratios), gender icon (\`♂\`/\`♀\`), and 0–15 IV appraisal bars live as you scroll — 100% offline on-device using bundled Google ML Kit Latin OCR + pixel bar geometry.
- **Floating Semi-Transparent HUD (\`SYSTEM_ALERT_WINDOW\`)**: Displays \`X####NameHEX\` / \`x###NameHEX\` / \`4*\` / \`¹⁰⁰\` and Showcase points on a semi-transparent glass HUD directly over Pokémon GO, plus a 3-column (**Great**, **Ultra**, **IVs**) copy layout and an expandable **Stats ▾** drawer.
- **ToS-Safe Clipboard Copy Only (Zero Input Injection)**: Copies computed nicknames strictly to the Android system clipboard — requests **no** \`AccessibilityService\` and never injects touches or text into Pokémon GO.
- **1,148 Species & Forms Bundled**: Includes \`app/src/main/assets/speciesSeed.json\` from PokeMiners Game Master, PoGoAPI, and PokéAPI.

---

## Option A — Build Both Ad-Free APK & Play Store \`.aab\` via GitHub Actions

1. Push this project to GitHub (\`android/\` + \`.github/workflows/build-android-apk.yml\`).
2. GitHub Actions automatically builds:
   - **\`PokeScale.apk\`** (signed \`githubRelease\` ad-free APK published directly to GitHub Releases)
   - **\`PokeScale-PlayStore-Release-AAB\`** (signed \`playRelease\` \`.aab\` artifact ready for Google Play Console upload)

---

## Option B — Build Locally in Android Studio / CLI (JDK 17 + Android SDK 35)

1. Open the \`android\` folder in Android Studio or run from terminal:
   - Ad-free GitHub APK: \`./gradlew assembleGithubRelease\`
   - Google Play App Bundle: \`./gradlew bundlePlayRelease\`

---

## First-Run Setup on Your Android Phone

1. Open **PokeScale** and tap **Grant Floating Overlay Permission** (enable *Display over other apps*).
2. Tap **Start Real-Time Scanner & Open Pokémon GO**, approve Android's single-app screen-capture prompt, and scroll through your Pokémon!
3. Every scanned nickname is copied automatically to your system clipboard — tap Pokémon GO's rename pencil and paste from your keyboard clipboard bar.
`;

function collectDirectoryEntries(absDir: string, archivePrefix: string): ZipInputEntry[] {
  if (!fs.existsSync(absDir)) return [];
  const results: ZipInputEntry[] = [];
  const items = fs.readdirSync(absDir, { withFileTypes: true });
  for (const item of items) {
    if (
      item.name === 'build' ||
      item.name === '.gradle' ||
      item.name === '.DS_Store' ||
      item.name.endsWith('.keystore')
    ) {
      continue;
    }
    const fullPath = path.join(absDir, item.name);
    const relPath = `${archivePrefix}/${item.name}`;
    if (item.isDirectory()) {
      results.push(...collectDirectoryEntries(fullPath, relPath));
    } else if (item.isFile()) {
      results.push({
        path: relPath,
        content: fs.readFileSync(fullPath),
      });
    }
  }
  return results;
}

function readCurrentDatabase(): SpeciesDatabasePayload {
  try {
    if (fs.existsSync(DISK_CACHE_PATH)) {
      const raw = fs.readFileSync(DISK_CACHE_PATH, 'utf8');
      const parsed = JSON.parse(raw) as SpeciesDatabasePayload;
      if (Array.isArray(parsed?.species) && parsed.species.length > 0) {
        return parsed;
      }
    }
  } catch (err) {
    console.warn('Could not read cached species DB, falling back to bundled seed:', err);
  }

  const rawSeed = fs.readFileSync(BUNDLED_SEED_PATH, 'utf8');
  return JSON.parse(rawSeed) as SpeciesDatabasePayload;
}

async function startServer() {
  const app = express();
  const port = Number(process.env.PORT) || 3000;

  app.use(express.json({ limit: '4mb' }));

  // Serve local/cached open-source species database
  app.get('/api/species', (_req, res) => {
    try {
      const db = readCurrentDatabase();
      res.json(db);
    } catch (err) {
      const msg = err instanceof Error ? err.message : 'Failed to load species database.';
      res.status(500).json({ error: msg });
    }
  });

  // Dynamically sync latest species & form stats from open-source repositories (PokeMiners + PoGoAPI + PokéAPI)
  app.post('/api/species/sync', async (_req, res) => {
    try {
      const payload = await fetchOpenSourceSpeciesDatabase();
      fs.mkdirSync(DISK_CACHE_DIR, { recursive: true });
      fs.writeFileSync(DISK_CACHE_PATH, JSON.stringify(payload), 'utf8');
      res.json(payload);
    } catch (err) {
      const msg =
        err instanceof Error
          ? err.message
          : 'Unable to reach open-source data repositories right now.';
      console.error('[/api/species/sync] error:', msg);
      res.status(502).json({ error: `Open-source sync failed: ${msg}` });
    }
  });

  // Download standalone native Android Kotlin project + bundled 1,148-species seed + GitHub Actions APK builder
  app.get('/api/android/download-zip', (_req, res) => {
    try {
      const entries: ZipInputEntry[] = collectDirectoryEntries(ANDROID_ROOT_PATH, 'android');
      const seedAssetArchivePath = 'android/app/src/main/assets/speciesSeed.json';
      if (!entries.some((e) => e.path === seedAssetArchivePath) && fs.existsSync(BUNDLED_SEED_PATH)) {
        entries.push({
          path: seedAssetArchivePath,
          content: fs.readFileSync(BUNDLED_SEED_PATH),
        });
      }
      if (fs.existsSync(GH_WORKFLOW_PATH)) {
        entries.push({
          path: '.github/workflows/build-android-apk.yml',
          content: fs.readFileSync(GH_WORKFLOW_PATH),
        });
      }
      entries.push({
        path: 'BUILD_APK_README.md',
        content: ANDROID_BUILD_README,
      });

      const zipBuf = buildZipArchive(entries);
      res.setHeader('Content-Type', 'application/zip');
      res.setHeader(
        'Content-Disposition',
        'attachment; filename="PokeScale-Android-APK-Project.zip"'
      );
      res.setHeader('Content-Length', String(zipBuf.length));
      res.send(zipBuf);
    } catch (err) {
      const msg = err instanceof Error ? err.message : 'Failed to build Android project ZIP.';
      res.status(500).json({ error: msg });
    }
  });

  // Serve native Kotlin & Manifest source files for in-app inspection
  app.get('/api/android/source-files', (_req, res) => {
    try {
      const targets: Array<{ id: string; label: string; relPath: string; language: string }> = [
        {
          id: 'overlay-service',
          label: 'PokeScaleOverlayService.kt',
          relPath:
            'android/app/src/main/java/app/pokescale/scanner/overlay/PokeScaleOverlayService.kt',
          language: 'kotlin',
        },
        {
          id: 'showcase-engine',
          label: 'ShowcaseEngine.kt',
          relPath: 'android/app/src/main/java/app/pokescale/scanner/engine/ShowcaseEngine.kt',
          language: 'kotlin',
        },
        {
          id: 'pvp-ranking-engine',
          label: 'PvpRankingEngine.kt',
          relPath: 'android/app/src/main/java/app/pokescale/scanner/engine/PvpRankingEngine.kt',
          language: 'kotlin',
        },
        {
          id: 'pvp-candidate-store',
          label: 'PvpCandidateStore.kt',
          relPath: 'android/app/src/main/java/app/pokescale/scanner/pvp/PvpCandidateStore.kt',
          language: 'kotlin',
        },
        {
          id: 'google-drive-pvp-sync',
          label: 'GoogleDrivePvpSync.kt',
          relPath: 'android/app/src/main/java/app/pokescale/scanner/sync/GoogleDrivePvpSync.kt',
          language: 'kotlin',
        },
        {
          id: 'iv-bar-scanner',
          label: 'AppraisalBarScanner.kt',
          relPath: 'android/app/src/main/java/app/pokescale/scanner/engine/AppraisalBarScanner.kt',
          language: 'kotlin',
        },
        {
          id: 'main-activity',
          label: 'MainActivity.kt',
          relPath: 'android/app/src/main/java/app/pokescale/scanner/MainActivity.kt',
          language: 'kotlin',
        },
        {
          id: 'pro-unlock-store',
          label: 'ProUnlockStore.kt',
          relPath: 'android/app/src/main/java/app/pokescale/scanner/billing/ProUnlockStore.kt',
          language: 'kotlin',
        },
        {
          id: 'play-distribution-hooks',
          label: 'DistributionHooks.kt (play)',
          relPath: 'android/app/src/play/java/app/pokescale/scanner/platform/DistributionHooks.kt',
          language: 'kotlin',
        },
        {
          id: 'github-distribution-hooks',
          label: 'DistributionHooks.kt (github)',
          relPath:
            'android/app/src/github/java/app/pokescale/scanner/platform/DistributionHooks.kt',
          language: 'kotlin',
        },
        {
          id: 'github-updater',
          label: 'GithubApkUpdater.kt (github)',
          relPath: 'android/app/src/github/java/app/pokescale/scanner/update/GithubApkUpdater.kt',
          language: 'kotlin',
        },
        {
          id: 'app-build-gradle',
          label: 'app/build.gradle.kts',
          relPath: 'android/app/build.gradle.kts',
          language: 'kotlin',
        },
        {
          id: 'manifest',
          label: 'AndroidManifest.xml',
          relPath: 'android/app/src/main/AndroidManifest.xml',
          language: 'xml',
        },
        {
          id: 'workflow',
          label: 'build-android-apk.yml',
          relPath: '.github/workflows/build-android-apk.yml',
          language: 'yaml',
        },
      ];

      const files = targets
        .map((t) => {
          const abs = path.resolve(__dirname, t.relPath);
          if (!fs.existsSync(abs)) return null;
          return {
            ...t,
            content: fs.readFileSync(abs, 'utf8'),
          };
        })
        .filter(Boolean);

      res.json({ files });
    } catch (err) {
      const msg = err instanceof Error ? err.message : 'Failed to load Android source files.';
      res.status(500).json({ error: msg });
    }
  });

  app.get('/privacy', (_req, res) => {
    const file = fs.existsSync(path.resolve(__dirname, 'dist/privacy.html'))
      ? path.resolve(__dirname, 'dist/privacy.html')
      : path.resolve(__dirname, 'public/privacy.html');
    res.sendFile(file);
  });

  app.get('/terms', (_req, res) => {
    const file = fs.existsSync(path.resolve(__dirname, 'dist/terms.html'))
      ? path.resolve(__dirname, 'dist/terms.html')
      : path.resolve(__dirname, 'public/terms.html');
    res.sendFile(file);
  });

  if (process.env.NODE_ENV !== 'production') {
    const { createServer: createViteServer } = await import('vite');
    const vite = await createViteServer({
      server: { middlewareMode: true },
      appType: 'spa',
    });
    app.use((req, res, next) => {
      if (
        req.method === 'GET' &&
        (req.path === '/' || req.path.endsWith('.html') || req.headers.accept?.includes('text/html'))
      ) {
        res.setHeader('Cache-Control', 'no-store, no-cache, must-revalidate');
        vite.moduleGraph.invalidateAll();
      }
      next();
    });
    app.use(vite.middlewares);
  } else {
    const distPath = path.resolve(__dirname, 'dist');
    app.use(express.static(distPath));
    app.get('*', (_req, res) => {
      res.sendFile(path.join(distPath, 'index.html'));
    });
  }

  app.listen(port, '0.0.0.0', () => {
    console.log(`PokeScale server running on http://0.0.0.0:${port}`);
  });
}

startServer().catch((err) => {
  console.error('Failed to start PokeScale server:', err);
  process.exit(1);
});
