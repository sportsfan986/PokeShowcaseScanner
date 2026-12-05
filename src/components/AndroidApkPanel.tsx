import React, { useEffect, useMemo, useState } from 'react';
import {
  Check,
  ChevronLeft,
  ChevronRight,
  Code2,
  Copy,
  Download,
  ExternalLink,
  Pencil,
  Play,
  RefreshCw,
  ShieldCheck,
} from 'lucide-react';
import {
  POKEMON_SPECIES,
  formatFormVariantLabel,
  getFormVariantsForSpecies,
} from '../data/pokemonSpecies';
import type { NamingConfig, ScanInput } from '../types/showcase';
import {
  type GithubReleaseCheckResult,
  buildDirectLatestApkUrl,
  buildReleasesPageUrl,
  checkGithubLatestRelease,
  normalizeGithubRepoSlug,
} from '../utils/githubReleaseUpdater';
import { calculateShowcaseScore, formatShowcaseNickname } from '../utils/showcase';
import { FormulaGuidePanel } from './FormulaGuidePanel';

interface AndroidApkPanelProps {
  namingConfig: NamingConfig;
}

interface SourceFileEntry {
  id: string;
  label: string;
  relPath: string;
  language: string;
  content: string;
}

interface SimPokemon {
  id: string;
  cp: number;
  renamedTo?: string;
  input: ScanInput;
}

const SIM_ROSTER: SimPokemon[] = [
  {
    id: 'sim-jigglypuff',
    cp: 418,
    input: {
      speciesName: 'Jigglypuff',
      baseHeight: 0.5,
      baseWeight: 5.5,
      xxlMaxRatio: 1.75,
      height: 0.79,
      weight: 8.01,
      sizeClass: 'XXL',
      ivAttack: 3,
      ivDefense: 1,
      ivHp: 6,
    },
  },
  {
    id: 'sim-snorlax',
    cp: 2941,
    input: {
      speciesName: 'Snorlax',
      baseHeight: 2.1,
      baseWeight: 460,
      xxlMaxRatio: 1.75,
      height: 3.44,
      weight: 920.5,
      sizeClass: 'XXL',
      ivAttack: 14,
      ivDefense: 12,
      ivHp: 15,
    },
  },
  {
    id: 'sim-wailord',
    cp: 1988,
    input: {
      speciesName: 'Wailord',
      baseHeight: 14.5,
      baseWeight: 398,
      xxlMaxRatio: 2.0,
      height: 26.8,
      weight: 884.2,
      sizeClass: 'XXL',
      ivAttack: 15,
      ivDefense: 14,
      ivHp: 15,
    },
  },
  {
    id: 'sim-vulpix-alolan',
    cp: 883,
    input: {
      speciesName: 'Vulpix (Alolan)',
      baseHeight: 0.6,
      baseWeight: 9.9,
      xxlMaxRatio: 1.55,
      height: 0.93,
      weight: 20.2,
      sizeClass: 'XXL',
      ivAttack: 15,
      ivDefense: 15,
      ivHp: 15,
    },
  },
];

async function copyToClipboardSafe(text: string): Promise<void> {
  try {
    await navigator.clipboard.writeText(text);
  } catch {
    const ta = document.createElement('textarea');
    ta.value = text;
    ta.style.position = 'fixed';
    ta.style.opacity = '0';
    document.body.appendChild(ta);
    ta.select();
    document.execCommand('copy');
    document.body.removeChild(ta);
  }
}

export function AndroidApkPanel({ namingConfig }: AndroidApkPanelProps) {
  const [subView, setSubView] = useState<'apk' | 'guide'>('apk');

  // Native WebView Bridge Detection (when running inside compiled PokeScale.apk)
  const nativeBridge = typeof window !== 'undefined' ? window.PokeScaleAndroid : undefined;
  const isInsideNativeApk = Boolean(nativeBridge?.isNativeApk?.());
  const [nativeStatusTick, setNativeStatusTick] = useState(0);

  // Interactive Overlay + Auto-Paste Simulator State
  const [simRoster, setSimRoster] = useState<SimPokemon[]>(SIM_ROSTER);
  const [simIndex, setSimIndex] = useState(0);
  const [appraisedIds, setAppraisedIds] = useState<Record<string, boolean>>({});
  const [isShowingAppraisal, setIsShowingAppraisal] = useState(false);
  const [autoPasteEnabled, setAutoPasteEnabled] = useState<boolean>(() => {
    try {
      if (typeof window !== 'undefined' && window.PokeScaleAndroid?.isAutoPasteEnabled) {
        return window.PokeScaleAndroid.isAutoPasteEnabled();
      }
      const saved = localStorage.getItem('pokescale:auto-paste-enabled');
      return saved === null ? true : saved === 'true';
    } catch {
      return true;
    }
  });
  const [pastedUniqueNames, setPastedUniqueNames] = useState<Record<string, boolean>>({});
  const [isRenameModalOpen, setIsRenameModalOpen] = useState(false);
  const [renameFieldValue, setRenameFieldValue] = useState('');
  const [autoPasteEventBanner, setAutoPasteEventBanner] = useState<string | null>(null);
  const [hudPasteFlash, setHudPasteFlash] = useState(false);

  // Native Source Inspector State
  const [sourceFiles, setSourceFiles] = useState<SourceFileEntry[]>([]);
  const [selectedFileId, setSelectedFileId] = useState<string>('overlay-service');
  const [copiedCode, setCopiedCode] = useState(false);
  const [downloadingZip, setDownloadingZip] = useState(false);

  // GitHub Releases Update Checker State
  const [githubRepoInput, setGithubRepoInput] = useState<string>(() => {
    try {
      return localStorage.getItem('pokescale:github-repo') || '';
    } catch {
      return '';
    }
  });
  const [checkingRelease, setCheckingRelease] = useState(false);
  const [releaseCheckError, setReleaseCheckError] = useState<string | null>(null);
  const [releaseResult, setReleaseResult] = useState<GithubReleaseCheckResult | null>(null);

  useEffect(() => {
    let active = true;
    fetch('/api/android/source-files')
      .then((r) => (r.ok ? r.json() : Promise.reject(new Error('Failed'))))
      .then((data: { files?: SourceFileEntry[] }) => {
        if (active && Array.isArray(data.files) && data.files.length > 0) {
          setSourceFiles(data.files);
          setSelectedFileId(data.files[0].id);
        }
      })
      .catch(() => {
        // Offline or standalone mode
      });
    return () => {
      active = false;
    };
  }, []);

  const currentMon = simRoster[simIndex];
  const isCurrentLinked = Boolean(appraisedIds[currentMon.id]);

  // Before Appraisal is tapped, Summary-only estimates 10/10/10 IVs just like the real Kotlin TwoStepScanLinker
  const effectiveSimInput: ScanInput = useMemo(
    () =>
      isCurrentLinked
        ? currentMon.input
        : {
            ...currentMon.input,
            ivAttack: 10,
            ivDefense: 10,
            ivHp: 10,
          },
    [currentMon.input, isCurrentLinked]
  );

  const simScore = useMemo(() => calculateShowcaseScore(effectiveSimInput), [effectiveSimInput]);
  const simNickname = useMemo(
    () =>
      formatShowcaseNickname(
        effectiveSimInput.speciesName,
        effectiveSimInput.sizeClass,
        simScore.totalScore,
        namingConfig,
        isCurrentLinked
          ? {
              ivAttack: effectiveSimInput.ivAttack,
              ivDefense: effectiveSimInput.ivDefense,
              ivHp: effectiveSimInput.ivHp,
            }
          : null
      ),
    [
      effectiveSimInput.speciesName,
      effectiveSimInput.sizeClass,
      effectiveSimInput.ivAttack,
      effectiveSimInput.ivDefense,
      effectiveSimInput.ivHp,
      simScore.totalScore,
      namingConfig,
      isCurrentLinked,
    ]
  );

  const simFormVariants = useMemo(
    () => getFormVariantsForSpecies(currentMon.input.speciesName, POKEMON_SPECIES),
    [currentMon.input.speciesName]
  );

  function handleCycleSimForm() {
    if (simFormVariants.length <= 1) return;
    const curIdx = simFormVariants.findIndex(
      (v) => v.name.toLowerCase() === currentMon.input.speciesName.toLowerCase()
    );
    const nextVariant = simFormVariants[(curIdx >= 0 ? curIdx + 1 : 0) % simFormVariants.length];
    setSimRoster((prev) =>
      prev.map((item, idx) =>
        idx === simIndex
          ? {
              ...item,
              input: {
                ...item.input,
                speciesName: nextVariant.name,
                baseHeight: nextVariant.baseHeight,
                baseWeight: nextVariant.baseWeight,
                xxlMaxRatio: nextVariant.xxlMaxRatio,
              },
            }
          : item
      )
    );
    setAutoPasteEventBanner(
      `Overrode form to ${nextVariant.name} (kept ${currentMon.input.height.toFixed(2)}m · ${currentMon.input.weight.toFixed(2)}kg)`
    );
  }

  function handleSelectPokemonIndex(nextIdx: number) {
    setSimIndex(nextIdx);
    setIsShowingAppraisal(false);
    setIsRenameModalOpen(false);
    setAutoPasteEventBanner(null);
  }

  function handleToggleAppraisal() {
    const nextShowing = !isShowingAppraisal;
    setIsShowingAppraisal(nextShowing);
    if (nextShowing) {
      setAppraisedIds((prev) => ({ ...prev, [currentMon.id]: true }));
    }
  }

  function toggleAutoPasteSetting(next: boolean) {
    setAutoPasteEnabled(next);
    try {
      localStorage.setItem('pokescale:auto-paste-enabled', String(next));
      nativeBridge?.setAutoPasteEnabled?.(next);
    } catch {
      // Ignore storage errors
    }
  }

  async function handleOpenRenameModal() {
    setIsRenameModalOpen(true);
    const targetName = simNickname.text;
    if (autoPasteEnabled && targetName && !pastedUniqueNames[targetName]) {
      setPastedUniqueNames((prev) => ({ ...prev, [targetName]: true }));
      setRenameFieldValue(targetName);
      await copyToClipboardSafe(targetName);
      setAutoPasteEventBanner(
        `Auto-pasted unique name "${targetName}" once (will not auto-paste "${targetName}" again)`
      );
    } else if (autoPasteEnabled && targetName && pastedUniqueNames[targetName]) {
      setRenameFieldValue(currentMon.renamedTo ?? currentMon.input.speciesName);
      setAutoPasteEventBanner(
        `Skipped auto-paste — "${targetName}" was already auto-pasted once (tap Paste / Copy on HUD to paste manually)`
      );
    } else {
      setRenameFieldValue(currentMon.renamedTo ?? currentMon.input.speciesName);
      setAutoPasteEventBanner(null);
    }
  }

  async function handleManualHudPaste() {
    if (!simNickname.text) return;
    await copyToClipboardSafe(simNickname.text);
    if (isRenameModalOpen) {
      setRenameFieldValue(simNickname.text);
      setAutoPasteEventBanner(`Injected "${simNickname.text}" via floating HUD Paste button`);
    }
    setHudPasteFlash(true);
    window.setTimeout(() => setHudPasteFlash(false), 1200);
  }

  function handleConfirmPokemonGoRename() {
    const trimmed = renameFieldValue.trim();
    if (!trimmed) return;
    setSimRoster((prev) =>
      prev.map((item, idx) => (idx === simIndex ? { ...item, renamedTo: trimmed } : item))
    );
    setIsRenameModalOpen(false);
    setAutoPasteEventBanner(`Saved Pokémon GO nickname: ${trimmed}`);
  }

  function handleDownloadAndroidZip() {
    setDownloadingZip(true);
    const link = document.createElement('a');
    link.href = '/api/android/download-zip';
    link.download = 'PokeScale-Android-APK-Project.zip';
    document.body.appendChild(link);
    link.click();
    document.body.removeChild(link);
    window.setTimeout(() => setDownloadingZip(false), 1200);
  }

  async function handleCheckGithubRelease(e?: React.FormEvent) {
    if (e) e.preventDefault();
    setReleaseCheckError(null);
    const normalized = normalizeGithubRepoSlug(githubRepoInput);
    if (!normalized) {
      setReleaseResult(null);
      setReleaseCheckError('Enter your GitHub repository in "owner/repo" format (e.g. sportsfan986/pokescale).');
      return;
    }
    setGithubRepoInput(normalized);
    try {
      localStorage.setItem('pokescale:github-repo', normalized);
    } catch {
      // Ignore storage errors
    }

    setCheckingRelease(true);
    try {
      const res = await checkGithubLatestRelease(normalized, '1.2.10');
      setReleaseResult(res);
    } catch (err) {
      setReleaseResult(null);
      setReleaseCheckError(
        err instanceof Error ? err.message : 'Unable to check GitHub Releases right now.'
      );
    } finally {
      setCheckingRelease(false);
    }
  }

  const activeSourceFile =
    sourceFiles.find((f) => f.id === selectedFileId) ?? sourceFiles[0] ?? null;

  void nativeStatusTick;
  const overlayGranted = nativeBridge?.hasOverlayPermission?.() ?? false;
  const a11yEnabled = nativeBridge?.isAccessibilityPasteEnabled?.() ?? false;
  const overlayRunning = nativeBridge?.isOverlayRunning?.() ?? false;

  return (
    <div className="flex flex-col gap-6">
      {/* Sub-navigation switcher preserving access to Phone PWA & Showcase Math Guide */}
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="grid grid-cols-2 sm:inline-flex items-center gap-1 p-1 bg-slate-200/75 rounded-xl w-full sm:w-auto">
          <button
            type="button"
            onClick={() => setSubView('apk')}
            className={`px-3.5 py-2 sm:py-1.5 text-xs font-semibold rounded-lg transition-colors whitespace-nowrap text-center ${
              subView === 'apk'
                ? 'bg-white text-slate-900 shadow-xs'
                : 'text-slate-600 hover:text-slate-900'
            }`}
          >
            Native Android APK
          </button>
          <button
            type="button"
            onClick={() => setSubView('guide')}
            className={`px-3.5 py-2 sm:py-1.5 text-xs font-semibold rounded-lg transition-colors whitespace-nowrap text-center ${
              subView === 'guide'
                ? 'bg-white text-slate-900 shadow-xs'
                : 'text-slate-600 hover:text-slate-900'
            }`}
          >
            PWA &amp; Math Guide
          </button>
        </div>

        <p className="text-xs text-slate-500">
          Android 8.0+ (API 26–34) · Offline Google ML Kit OCR · MediaProjection HUD ·
          Accessibility Auto-Paste
        </p>
      </div>

      {subView === 'guide' ? (
        <FormulaGuidePanel />
      ) : (
        <>
          {/* Live Native APK Launcher Card (automatically shown when running inside compiled PokeScale.apk) */}
          {isInsideNativeApk && nativeBridge && (
            <section
              aria-label="Native Android Overlay Controls"
              className="bg-slate-900 text-white rounded-2xl p-6 flex flex-col gap-4"
            >
              <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-3">
                <div>
                  <h2 className="text-lg font-bold">PokeScale Native APK Active</h2>
                  <p className="text-xs text-slate-300 mt-0.5">
                    Overlay Permission: {overlayGranted ? 'Granted' : 'Required'} · Auto-Paste
                    Accessibility: {a11yEnabled ? 'Enabled' : 'Optional'}
                  </p>
                </div>

                <div className="flex flex-wrap items-center gap-2">
                  {!overlayGranted && (
                    <button
                      type="button"
                      onClick={() => {
                        nativeBridge.openOverlaySettings();
                        window.setTimeout(() => setNativeStatusTick((n) => n + 1), 1000);
                      }}
                      className="min-h-[42px] px-3.5 py-2 rounded-xl bg-slate-800 hover:bg-slate-700 text-xs font-semibold text-white whitespace-nowrap"
                    >
                      1. Grant Overlay
                    </button>
                  )}
                  <button
                    type="button"
                    onClick={() => {
                      toggleAutoPasteSetting(!autoPasteEnabled);
                      window.setTimeout(() => setNativeStatusTick((n) => n + 1), 300);
                    }}
                    className={`min-h-[42px] px-3.5 py-2 rounded-xl text-xs font-semibold whitespace-nowrap ${
                      autoPasteEnabled
                        ? 'bg-emerald-600 hover:bg-emerald-500 text-white'
                        : 'bg-slate-800 hover:bg-slate-700 text-slate-300'
                    }`}
                  >
                    Auto-Paste: {autoPasteEnabled ? 'ON (1× per name)' : 'OFF'}
                  </button>
                  {!a11yEnabled && (
                    <button
                      type="button"
                      onClick={() => {
                        nativeBridge.openAccessibilitySettings();
                        window.setTimeout(() => setNativeStatusTick((n) => n + 1), 1000);
                      }}
                      className="min-h-[42px] px-3.5 py-2 rounded-xl bg-slate-800 hover:bg-slate-700 text-xs font-semibold text-white whitespace-nowrap"
                    >
                      2. Enable Accessibility
                    </button>
                  )}
                  <button
                    type="button"
                    onClick={() => {
                      if (overlayRunning) {
                        nativeBridge.stopRealtimeOverlay();
                      } else {
                        nativeBridge.startRealtimeOverlay();
                      }
                      window.setTimeout(() => setNativeStatusTick((n) => n + 1), 600);
                    }}
                    className={`min-h-[42px] px-4 py-2 rounded-xl text-xs font-semibold text-white inline-flex items-center gap-1.5 whitespace-nowrap ${
                      overlayRunning
                        ? 'bg-rose-600 hover:bg-rose-700'
                        : 'bg-blue-600 hover:bg-blue-500'
                    }`}
                  >
                    <Play className="w-3.5 h-3.5" aria-hidden="true" />
                    {overlayRunning
                      ? 'Stop Real-Time Overlay'
                      : 'Start Real-Time Overlay & Open Pokémon GO'}
                  </button>
                </div>
              </div>
            </section>
          )}

          {/* Top 2-Column Split: Left = Download & 90s Cloud APK Build | Right = Interactive Real-Time Overlay & Auto-Paste Simulator */}
          <div className="grid grid-cols-1 lg:grid-cols-12 gap-6 items-start">
            {/* Left Column: Download Native Kotlin Project + Build APK in 90s */}
            <section
              aria-label="Download and Build Native Android APK"
              className="lg:col-span-6 bg-white border border-slate-200 rounded-2xl p-6 flex flex-col gap-6"
            >
              <div className="flex flex-col gap-2">
                <h2 className="text-lg font-bold text-slate-900">
                  Real-Time Android Overlay &amp; Auto-Paste APK
                </h2>
                <p className="text-sm text-slate-600 leading-relaxed">
                  Native Kotlin Android package (<code className="font-mono text-xs">app.pokescale.scanner</code>)
                  engineered like CalcyIV and PokéGenie: floats over Pokémon GO, scans height,
                  weight, XXL status, and IV bars live as you swipe, and pastes{' '}
                  <code className="font-mono text-xs font-semibold text-slate-900">
                    {simNickname.text}
                  </code>{' '}
                  straight into Pokémon GO&apos;s rename box the instant you tap the pencil icon.
                </p>
              </div>

              {/* Primary Download Action */}
              <div className="rounded-xl bg-slate-900 text-white p-5 flex flex-col sm:flex-row sm:items-center justify-between gap-4">
                <div className="min-w-0">
                  <p className="text-sm font-bold">PokeScale-Android-APK-Project.zip</p>
                  <p className="text-xs text-slate-300 mt-0.5">
                    Includes Kotlin source · 1,148 bundled species · GitHub Actions cloud APK
                    builder
                  </p>
                </div>
                <button
                  type="button"
                  onClick={handleDownloadAndroidZip}
                  data-testid="download-android-zip-btn"
                  className="min-h-[44px] px-4 py-2.5 rounded-xl bg-blue-600 hover:bg-blue-500 text-xs font-semibold text-white inline-flex items-center justify-center gap-2 transition-colors whitespace-nowrap shrink-0"
                >
                  <Download className="w-4 h-4" aria-hidden="true" />
                  {downloadingZip ? 'Preparing ZIP…' : 'Download Android Project (.zip)'}
                </button>
              </div>

              {/* How Native Real-Time Scanning + Auto-Paste Works */}
              <div className="divide-y divide-slate-100">
                <div className="pb-3.5">
                  <h3 className="text-xs font-bold text-slate-900">
                    01. Live MediaProjection + Regional, Type, Move &amp; Evolve Matching (Zero AI)
                  </h3>
                  <p className="text-xs text-slate-600 mt-1 leading-relaxed">
                    Captures 720p single-app frames via bundled offline Google ML Kit OCR, auto-detects
                    regional &amp; size forms using <code className="font-mono">TYPE</code> badges,
                    STAB move types, regional <code className="font-mono">EVOLVE</code> costs, and
                    Pumpkaboo/XXL ceilings, plus a 1-tap <strong>Form Override</strong> button right
                    on the floating HUD and <strong>Manual / What-If</strong> tab.
                  </p>
                </div>

                <div className="py-3.5">
                  <h3 className="text-xs font-bold text-slate-900">
                    02. Hex IVs + 4* Hundo Suffix (X1178Vulp4*) &amp; Optional Auto-Paste
                  </h3>
                  <p className="text-xs text-slate-600 mt-1 leading-relaxed">
                    Appends uppercase hex IVs (<code className="font-mono">0–F</code>) once
                    Appraisal links — and automatically marks <code className="font-mono">15/15/15</code>{' '}
                    hundos as <code className="font-mono">4*</code> at the end instead of{' '}
                    <code className="font-mono">FFF</code>. Includes an optional 1× Accessibility
                    auto-paste toggle.
                  </p>
                </div>

                <div className="pt-3.5">
                  <h3 className="text-xs font-bold text-slate-900">
                    03. Direct GitHub APK Download Link &amp; In-Place Updates (v1.2.10)
                  </h3>
                  <ol className="mt-2 space-y-2 text-xs text-slate-600 list-decimal list-inside leading-relaxed">
                    <li>
                      <strong>Direct GitHub download link inside the app:</strong> No background
                      auto-updater or extra install permissions needed—PokeScale gives you a direct
                      one-tap link to{' '}
                      <code className="font-mono">
                        github.com/&lt;owner&gt;/&lt;repo&gt;/releases/latest/download/PokeScale.apk
                      </code>{' '}
                      (plus an optional <strong>Check</strong> button) to download updates straight
                      from GitHub whenever you want.
                    </li>
                    <li>
                      <strong>Zero-config repo baking:</strong> GitHub Actions automatically stamps{' '}
                      <code className="font-mono">{'${{ github.repository }}'}</code> + a monotonic
                      UTC <code className="font-mono">versionCode</code> + your{' '}
                      <code className="font-mono">repository_owner</code> signing certificate into{' '}
                      <code className="font-mono">v1.2.10</code>, preserving Overlay &amp;
                      Accessibility permissions across every update.
                    </li>
                    <li>
                      <strong>Local Android Studio / CLI:</strong> Open the{' '}
                      <code className="font-mono">android/</code> folder in Android Studio (JDK 17,
                      SDK 34) and run <code className="font-mono">gradle assembleRelease</code>.
                    </li>
                  </ol>
                </div>
              </div>

              {/* Direct GitHub Release APK Download Card */}
              <form
                onSubmit={(e) => void handleCheckGithubRelease(e)}
                aria-label="Direct GitHub APK Download"
                className="rounded-xl border border-slate-200 bg-slate-50/80 p-4 flex flex-col gap-3"
              >
                <div>
                  <h3 className="text-xs font-bold text-slate-900">
                    Download Latest APK from GitHub
                  </h3>
                  <p className="text-[11px] text-slate-500 mt-0.5">
                    Enter your <code className="font-mono">owner/repo</code> for a direct{' '}
                    <code className="font-mono">PokeScale.apk</code> download link (or tap{' '}
                    <strong>Check Version</strong> to see the latest release tag).
                  </p>
                </div>

                <div className="flex flex-col sm:flex-row items-stretch sm:items-center gap-2">
                  <label htmlFor="github-repo-slug-input" className="sr-only">
                    GitHub Repository (owner/repo)
                  </label>
                  <input
                    id="github-repo-slug-input"
                    type="text"
                    value={githubRepoInput}
                    onChange={(e) => setGithubRepoInput(e.target.value)}
                    placeholder="owner/repo (e.g. sportsfan986/pokescale)"
                    className="flex-1 min-h-[40px] px-3 rounded-lg bg-white border border-slate-300 text-xs font-mono text-slate-900 focus:outline-none focus:border-blue-600"
                  />
                  <button
                    type="submit"
                    disabled={checkingRelease}
                    className="min-h-[40px] px-3.5 py-2 rounded-lg bg-slate-900 hover:bg-slate-800 disabled:opacity-60 text-xs font-semibold text-white inline-flex items-center justify-center gap-1.5 whitespace-nowrap"
                  >
                    <RefreshCw
                      className={`w-3.5 h-3.5 ${checkingRelease ? 'animate-spin' : ''}`}
                      aria-hidden="true"
                    />
                    {checkingRelease ? 'Checking…' : 'Check Version'}
                  </button>
                </div>

                {buildDirectLatestApkUrl(githubRepoInput) && (
                  <div className="rounded-lg bg-white border border-slate-200 p-3 flex flex-col gap-2 text-xs">
                    <p className="font-mono text-[11px] text-blue-700 break-all">
                      {releaseResult?.apkDownloadUrl ?? buildDirectLatestApkUrl(githubRepoInput)}
                    </p>
                    <div className="flex flex-wrap items-center gap-2">
                      <a
                        href={releaseResult?.apkDownloadUrl ?? buildDirectLatestApkUrl(githubRepoInput)}
                        target="_blank"
                        rel="noopener noreferrer"
                        className="min-h-[36px] px-3.5 py-1.5 rounded-lg bg-emerald-600 hover:bg-emerald-500 text-white font-semibold inline-flex items-center gap-1.5"
                      >
                        <Download className="w-3.5 h-3.5" aria-hidden="true" />
                        Download {releaseResult?.apkFileName ?? 'PokeScale.apk'} Directly
                      </a>
                      <a
                        href={releaseResult?.htmlUrl ?? buildReleasesPageUrl(githubRepoInput)}
                        target="_blank"
                        rel="noopener noreferrer"
                        className="min-h-[36px] px-3 py-1.5 rounded-lg bg-slate-100 hover:bg-slate-200 text-slate-800 font-semibold inline-flex items-center gap-1.5"
                      >
                        <ExternalLink className="w-3.5 h-3.5" aria-hidden="true" />
                        GitHub Releases
                      </a>
                    </div>
                  </div>
                )}

                {releaseCheckError && (
                  <p role="alert" className="text-xs text-amber-800 bg-amber-50 border border-amber-200 rounded-lg px-3 py-2">
                    {releaseCheckError}
                  </p>
                )}

                {releaseResult && (
                  <div className="rounded-lg bg-white border border-slate-200 px-3 py-2 flex flex-wrap items-center justify-between gap-2 text-xs">
                    <span className="font-bold text-slate-900 font-mono">
                      {releaseResult.tagName || `v${releaseResult.remoteVersionName}`}
                    </span>
                    <span
                      className={`font-semibold ${
                        releaseResult.isUpdateAvailable ? 'text-emerald-700' : 'text-slate-600'
                      }`}
                    >
                      {releaseResult.isUpdateAvailable
                        ? `Newer than v1.2.10`
                        : 'Matches latest Release'}
                    </span>
                  </div>
                )}
              </form>
            </section>

            {/* Right Column: Interactive Real-Time Floating Bubble + Auto-Paste Simulator */}
            <section
              aria-label="Interactive Real-Time Android Overlay and Auto-Paste Simulator"
              className="lg:col-span-6 bg-white border border-slate-200 rounded-2xl p-6 flex flex-col gap-4"
            >
              <div>
                <h2 className="text-lg font-bold text-slate-900">
                  Interactive Overlay &amp; Auto-Paste Preview
                </h2>
                <p className="text-xs text-slate-500 mt-0.5">
                  Test how the native Android floating bubble links Summary + Appraisal and
                  auto-fills Pokémon GO&apos;s nickname box using your active naming format.
                </p>
              </div>

              {/* Simulated Android Screen Running Pokémon GO + Floating PokeScale Overlay */}
              <div
                data-testid="apk-overlay-simulator"
                className="relative rounded-2xl bg-gradient-to-b from-emerald-800 via-teal-900 to-slate-950 p-4 text-white flex flex-col gap-3.5 overflow-hidden"
              >
                {/* Floating Native Android SYSTEM_ALERT_WINDOW Bubble */}
                <div
                  data-testid="simulated-android-bubble"
                  className="rounded-2xl bg-slate-950/95 border border-slate-700 p-3.5 shadow-xl flex flex-col gap-2"
                >
                  <div className="flex items-center justify-between gap-2 text-[11px]">
                    <span className="font-bold text-sky-400 truncate">
                      PokeScale ·{' '}
                      {isCurrentLinked
                        ? `Linked ${currentMon.input.weight.toFixed(2)}kg ✓`
                        : 'Step 1/2 · Tap Appraise'}
                    </span>
                    <span className="font-mono text-slate-400 tabular-nums shrink-0">
                      #{simIndex + 1}/{simRoster.length}
                    </span>
                  </div>

                  <div className="flex items-baseline justify-between gap-3">
                    <code
                      data-testid="sim-hud-nickname"
                      className="font-mono text-xl font-bold tracking-wider text-white truncate"
                    >
                      {simNickname.text}
                    </code>
                    <span
                      data-testid="sim-hud-score"
                      className="font-mono text-base font-bold text-amber-400 tabular-nums shrink-0"
                    >
                      {simScore.totalScore.toLocaleString()} pts
                    </span>
                  </div>

                  <div className="text-[11px] font-mono text-slate-300 tabular-nums truncate">
                    {currentMon.input.speciesName} ({currentMon.input.sizeClass}) ·{' '}
                    {currentMon.input.height.toFixed(2)}m · {currentMon.input.weight.toFixed(2)}kg ·{' '}
                    {isCurrentLinked
                      ? `IVs ${currentMon.input.ivAttack}/${currentMon.input.ivDefense}/${currentMon.input.ivHp}`
                      : 'Est IVs'}
                  </div>

                  {simFormVariants.length > 1 && (
                    <button
                      type="button"
                      onClick={handleCycleSimForm}
                      data-testid="sim-hud-form-override"
                      className="w-full min-h-[32px] px-2.5 py-1 rounded-lg bg-slate-900 hover:bg-slate-800 border border-sky-600/80 text-[11px] font-semibold text-sky-300 transition-colors"
                    >
                      Form: {formatFormVariantLabel(currentMon.input.speciesName)} ↻ (Tap to switch)
                    </button>
                  )}

                  <div className="flex items-center gap-2 pt-1">
                    <button
                      type="button"
                      onClick={() => toggleAutoPasteSetting(!autoPasteEnabled)}
                      className={`flex-1 min-h-[38px] px-3 rounded-xl text-xs font-semibold transition-colors whitespace-nowrap ${
                        autoPasteEnabled
                          ? 'bg-emerald-600 hover:bg-emerald-500 text-white'
                          : 'bg-slate-800 hover:bg-slate-700 text-slate-300'
                      }`}
                    >
                      Auto-Paste: {autoPasteEnabled ? 'ON (1×)' : 'OFF'}
                    </button>

                    <button
                      type="button"
                      onClick={() => void handleManualHudPaste()}
                      className="min-h-[38px] px-3.5 rounded-xl bg-blue-600 hover:bg-blue-500 text-xs font-semibold text-white inline-flex items-center gap-1.5 transition-colors whitespace-nowrap"
                    >
                      {hudPasteFlash ? (
                        <>
                          <Check className="w-3.5 h-3.5" aria-hidden="true" />
                          Pasted ✓
                        </>
                      ) : (
                        <>
                          <Copy className="w-3.5 h-3.5" aria-hidden="true" />
                          Paste / Copy
                        </>
                      )}
                    </button>
                  </div>
                </div>

                {/* Simulated Pokémon GO Card Beneath the Overlay */}
                <div className="rounded-2xl bg-white text-slate-900 p-4 flex flex-col gap-3">
                  <div className="flex items-center justify-between gap-2">
                    <span className="font-mono text-xs font-bold text-slate-500 tabular-nums">
                      CP {currentMon.cp}
                    </span>
                    <span className="text-xs font-semibold text-emerald-700">
                      Pokémon GO {isShowingAppraisal ? '· Appraisal' : '· Summary'}
                    </span>
                  </div>

                  {/* Species Name + Rename Pencil Trigger */}
                  <div className="flex items-center justify-center gap-2 py-1">
                    <span
                      data-testid="sim-pogo-displayed-name"
                      className="text-xl font-extrabold tracking-tight text-slate-900 font-mono"
                    >
                      {currentMon.renamedTo ?? currentMon.input.speciesName}
                    </span>
                    <button
                      type="button"
                      onClick={() => void handleOpenRenameModal()}
                      data-testid="sim-pogo-rename-pencil"
                      aria-label="Tap Pokémon GO Rename Pencil"
                      className="min-h-[40px] px-2.5 py-1.5 rounded-lg bg-slate-100 hover:bg-blue-50 text-slate-700 hover:text-blue-700 text-xs font-semibold inline-flex items-center gap-1 transition-colors whitespace-nowrap"
                    >
                      <Pencil className="w-3.5 h-3.5" aria-hidden="true" />
                      Rename
                    </button>
                  </div>

                  {/* Summary Stats Row (Team Leader stands on right during Appraisal, masking Height while Weight & CP link!) */}
                  <div className="grid grid-cols-2 gap-3 py-2 border-y border-slate-100 text-center">
                    <div>
                      <p className="font-mono text-sm font-bold text-slate-900 tabular-nums">
                        {currentMon.input.weight.toFixed(2)} kg
                      </p>
                      <p className="text-[11px] text-slate-500">Weight</p>
                    </div>
                    <div>
                      <p className="font-mono text-sm font-bold text-slate-900 tabular-nums">
                        {isShowingAppraisal ? (
                          <span className="text-slate-400">Masked on Appraise</span>
                        ) : (
                          <>
                            {currentMon.input.height.toFixed(2)} m ·{' '}
                            <span className="text-amber-700">{currentMon.input.sizeClass}</span>
                          </>
                        )}
                      </p>
                      <p className="text-[11px] text-slate-500">Height</p>
                    </div>
                  </div>

                  {/* Appraisal IV Bars Overlay (Step 2) */}
                  {isShowingAppraisal && (
                    <div className="rounded-xl bg-slate-50 p-3 flex flex-col gap-2">
                      {(
                        [
                          ['Attack', currentMon.input.ivAttack],
                          ['Defense', currentMon.input.ivDefense],
                          ['HP', currentMon.input.ivHp],
                        ] as const
                      ).map(([statName, val]) => {
                        const ivWidthClass = [
                          'w-0',
                          'w-[7%]',
                          'w-[13%]',
                          'w-[20%]',
                          'w-[27%]',
                          'w-[33%]',
                          'w-[40%]',
                          'w-[47%]',
                          'w-[53%]',
                          'w-[60%]',
                          'w-[67%]',
                          'w-[73%]',
                          'w-[80%]',
                          'w-[87%]',
                          'w-[93%]',
                          'w-full',
                        ][Math.max(0, Math.min(15, val))];
                        return (
                          <div key={statName} className="flex items-center gap-2 text-xs">
                            <span className="w-14 font-semibold text-slate-600">{statName}</span>
                            <div className="flex-1 h-2.5 rounded-full bg-slate-200 overflow-hidden">
                              <div
                                className={`h-full rounded-full ${ivWidthClass} ${
                                  val === 15 ? 'bg-rose-500' : 'bg-amber-500'
                                }`}
                              />
                            </div>
                            <span className="w-8 text-right font-mono font-bold text-slate-700 tabular-nums">
                              {val}/15
                            </span>
                          </div>
                        );
                      })}
                    </div>
                  )}

                  {/* Pokémon GO Nickname EditText Modal (auto-filled by AccessibilityService) */}
                  {isRenameModalOpen && (
                    <div className="rounded-xl bg-slate-900 text-white p-3.5 flex flex-col gap-2.5">
                      <label
                        htmlFor="sim-pogo-nickname-input"
                        className="text-xs font-semibold text-slate-300"
                      >
                        Pokémon GO Nickname Input (android.widget.EditText)
                      </label>
                      <input
                        id="sim-pogo-nickname-input"
                        type="text"
                        maxLength={namingConfig.maxLength}
                        value={renameFieldValue}
                        onChange={(e) => setRenameFieldValue(e.target.value)}
                        className="w-full min-h-[42px] px-3 rounded-lg bg-slate-800 text-white font-mono text-base font-bold tracking-wider focus:outline-none focus:ring-2 focus:ring-blue-500"
                      />
                      <div className="flex items-center justify-end gap-2">
                        <button
                          type="button"
                          onClick={() => setIsRenameModalOpen(false)}
                          className="min-h-[38px] px-3 rounded-lg bg-slate-800 hover:bg-slate-700 text-xs font-semibold text-slate-300"
                        >
                          Cancel
                        </button>
                        <button
                          type="button"
                          onClick={handleConfirmPokemonGoRename}
                          className="min-h-[38px] px-4 rounded-lg bg-emerald-600 hover:bg-emerald-500 text-xs font-semibold text-white whitespace-nowrap"
                        >
                          Save Rename
                        </button>
                      </div>
                    </div>
                  )}

                  {/* Simulator Interaction Controls: Scroll Left/Right + Appraise */}
                  <div className="flex items-center justify-between gap-2 pt-1">
                    <button
                      type="button"
                      onClick={() =>
                        handleSelectPokemonIndex(
                          simIndex > 0 ? simIndex - 1 : simRoster.length - 1
                        )
                      }
                      aria-label="Scroll to previous Pokémon"
                      className="min-h-[42px] px-3 rounded-xl bg-slate-100 hover:bg-slate-200 text-xs font-semibold text-slate-700 inline-flex items-center gap-1 whitespace-nowrap"
                    >
                      <ChevronLeft className="w-4 h-4" aria-hidden="true" />
                      Swipe Prev
                    </button>

                    <button
                      type="button"
                      onClick={handleToggleAppraisal}
                      data-testid="sim-pogo-appraise-btn"
                      className={`flex-1 min-h-[42px] px-3 rounded-xl text-xs font-semibold transition-colors whitespace-nowrap ${
                        isShowingAppraisal
                          ? 'bg-amber-600 hover:bg-amber-700 text-white'
                          : 'bg-slate-900 hover:bg-slate-800 text-white'
                      }`}
                    >
                      {isShowingAppraisal ? 'Close Appraisal' : 'Tap Appraise (Step 2)'}
                    </button>

                    <button
                      type="button"
                      onClick={() =>
                        handleSelectPokemonIndex(
                          simIndex < simRoster.length - 1 ? simIndex + 1 : 0
                        )
                      }
                      aria-label="Scroll to next Pokémon"
                      className="min-h-[42px] px-3 rounded-xl bg-slate-100 hover:bg-slate-200 text-xs font-semibold text-slate-700 inline-flex items-center gap-1 whitespace-nowrap"
                    >
                      Swipe Next
                      <ChevronRight className="w-4 h-4" aria-hidden="true" />
                    </button>
                  </div>
                </div>

                {autoPasteEventBanner && (
                  <div
                    role="status"
                    className="rounded-xl bg-emerald-950/90 px-3 py-2 text-xs text-emerald-200 flex items-center gap-2"
                  >
                    <ShieldCheck className="w-4 h-4 text-emerald-400 shrink-0" aria-hidden="true" />
                    <span>{autoPasteEventBanner}</span>
                  </div>
                )}
              </div>
            </section>
          </div>

          {/* Native Android Kotlin Source Code Inspector */}
          {sourceFiles.length > 0 && activeSourceFile && (
            <section
              aria-label="Native Kotlin Source Code Inspector"
              className="min-w-0 overflow-hidden bg-white border border-slate-200 rounded-2xl p-6 flex flex-col gap-4"
            >
              <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-3 min-w-0">
                <div className="flex items-center gap-2 min-w-0">
                  <Code2 className="w-4 h-4 text-blue-600 shrink-0" aria-hidden="true" />
                  <div className="min-w-0">
                    <h2 className="text-base font-bold text-slate-900">
                      Native Android Kotlin Source Files
                    </h2>
                    <p className="text-xs text-slate-500 font-mono break-all">
                      {activeSourceFile.relPath}
                    </p>
                  </div>
                </div>

                <div className="flex items-center gap-2">
                  <button
                    type="button"
                    onClick={async () => {
                      await copyToClipboardSafe(activeSourceFile.content);
                      setCopiedCode(true);
                      window.setTimeout(() => setCopiedCode(false), 1400);
                    }}
                    className="min-h-[38px] px-3 py-1.5 rounded-lg bg-slate-100 hover:bg-slate-200 text-xs font-semibold text-slate-800 inline-flex items-center gap-1.5 whitespace-nowrap"
                  >
                    {copiedCode ? (
                      <>
                        <Check className="w-3.5 h-3.5 text-emerald-600" aria-hidden="true" />
                        Copied File
                      </>
                    ) : (
                      <>
                        <Copy className="w-3.5 h-3.5" aria-hidden="true" />
                        Copy File
                      </>
                    )}
                  </button>

                  <a
                    href="/api/android/download-zip"
                    download="PokeScale-Android-APK-Project.zip"
                    className="min-h-[38px] px-3 py-1.5 rounded-lg bg-slate-900 hover:bg-slate-800 text-xs font-semibold text-white inline-flex items-center gap-1.5 whitespace-nowrap"
                  >
                    <ExternalLink className="w-3.5 h-3.5" aria-hidden="true" />
                    Download Full ZIP
                  </a>
                </div>
              </div>

              <div className="flex flex-wrap items-center gap-1.5 p-1 bg-slate-100 rounded-xl">
                {sourceFiles.map((file) => {
                  const selected = file.id === activeSourceFile.id;
                  return (
                    <button
                      key={file.id}
                      type="button"
                      onClick={() => setSelectedFileId(file.id)}
                      className={`px-3 py-1.5 rounded-lg text-xs font-mono font-medium transition-colors whitespace-nowrap ${
                        selected
                          ? 'bg-white text-slate-900 shadow-xs font-semibold'
                          : 'text-slate-600 hover:text-slate-900'
                      }`}
                    >
                      {file.label}
                    </button>
                  );
                })}
              </div>

              <pre className="rounded-xl bg-slate-950 text-slate-100 p-4 text-xs font-mono leading-relaxed overflow-x-auto max-h-96 overflow-y-auto">
                <code>{activeSourceFile.content}</code>
              </pre>
            </section>
          )}
        </>
      )}
    </div>
  );
}
