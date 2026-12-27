import React, { useEffect, useMemo, useRef, useState } from 'react';
import {
  Archive,
  Check,
  ChevronLeft,
  ChevronRight,
  Copy,
  Database,
  Film,
  Maximize2,
  ScanLine,
  Sliders,
  Smartphone,
  Swords,
} from 'lucide-react';
import { AndroidApkPanel } from './components/AndroidApkPanel';
import { AndroidClosedBetaBanner } from './components/AndroidClosedBetaBanner';
import { OfflineIndicator, PWAInstallButton } from './components/PWAInstallControls';
import { NamingConfigPanel } from './components/NamingConfigPanel';
import { PvpScansPanel } from './components/PvpScansPanel';
import { ScannerPanel, type CaptureMode } from './components/ScannerPanel';
import { ScoreReadoutCard } from './components/ScoreReadoutCard';
import { ShowcaseBoxPanel } from './components/ShowcaseBoxPanel';
import { PvpLeagueCard, type SelectedNamingOptionMode } from './components/PvpLeagueCard';
import { SpeciesDatabasePanel } from './components/SpeciesDatabasePanel';
import {
  BUNDLED_SPECIES_DB,
  INITIAL_SEED_SCANS,
  SAMPLE_SCAN_PRESETS,
} from './data/pokemonSpecies';
import {
  loadCustomSpeciesOverrides,
  loadInitialSpeciesDatabase,
  mergeSpeciesWithOverrides,
  saveCustomSpeciesOverrides,
  syncSpeciesDatabaseNow,
} from './services/speciesDatabase';
import type {
  FormattedNickname,
  NamingConfig,
  PokemonSpecies,
  PvpCandidateRecord,
  SavedScan,
  ScanInput,
  SpeciesDatabasePayload,
} from './types/showcase';
import {
  clearDriveSessionToken,
  getConnectedGoogleDriveEmail,
  getLastGoogleDriveSyncMs,
  getLocalNamingConfigUpdatedAtMs,
  hasActiveDriveSessionToken,
  setLocalNamingConfigUpdatedAtMs,
  syncPvpCandidatesWithGoogleDrive,
} from './utils/googleDriveSync';
import {
  loadStoredPvpCandidates,
  markCandidatesSentToSilphScope,
  pruneSentPvpCandidates,
  saveStoredPvpCandidates,
  softDeletePvpCandidate,
  upsertPvpCandidate,
} from './utils/pvpCandidates';
import type { ScrollQueueEntry } from './utils/scanLinker';
import {
  DEFAULT_NAMING_CONFIG,
  DEFAULT_PVP_NAMING_CONFIG,
  calculateShowcaseScore,
  formatShowcaseNickname,
  sanitizePerfectIvSymbol,
  shouldShowShowcaseScore,
  sliceCodePoints,
  validateScanInput,
} from './utils/showcase';

type ActiveTab = 'scanner' | 'pvp' | 'box' | 'species' | 'format' | 'apk';

const STORAGE_SCANS_KEY = 'pokescale.savedScans.v3';
const STORAGE_CONFIG_KEY = 'pokescale.namingConfig.v1';

function buildSeedScans(): SavedScan[] {
  const now = Date.now();
  return INITIAL_SEED_SCANS.map((item, idx) => ({
    ...item,
    id: `seed-${idx + 1}`,
    createdAt: new Date(now - idx * 3600_000).toISOString(),
    score: calculateShowcaseScore(item),
    source: 'sample',
  }));
}

function loadSavedScans(): SavedScan[] {
  try {
    const raw = localStorage.getItem(STORAGE_SCANS_KEY);
    if (!raw) return buildSeedScans();
    const parsed = JSON.parse(raw);
    if (!Array.isArray(parsed)) return buildSeedScans();
    return parsed.map((item: SavedScan) => ({
      ...item,
      score: calculateShowcaseScore(item),
    }));
  } catch {
    return buildSeedScans();
  }
}

function loadNamingConfig(): NamingConfig {
  try {
    const raw = localStorage.getItem(STORAGE_CONFIG_KEY);
    if (!raw) return DEFAULT_NAMING_CONFIG;
    const parsed = JSON.parse(raw);
    const isPreXxsMigration = parsed?.xxsScoreDigits === undefined;
    const isPreXxsComboMigration = parsed?.pvpNaming?.defaultXxsCombo === undefined;
    const rawXxsSymbol = parsed?.symbols?.XXS;
    const resolvedXxsSymbol =
      isPreXxsMigration && (rawXxsSymbol === undefined || rawXxsSymbol === '')
        ? DEFAULT_NAMING_CONFIG.symbols.XXS
        : rawXxsSymbol ?? DEFAULT_NAMING_CONFIG.symbols.XXS;

    return {
      ...DEFAULT_NAMING_CONFIG,
      ...parsed,
      xxsScoreDigits:
        typeof parsed?.xxsScoreDigits === 'number'
          ? parsed.xxsScoreDigits
          : DEFAULT_NAMING_CONFIG.xxsScoreDigits,
      appendHexIvs: parsed?.appendHexIvs ?? true,
      ivFormat: parsed?.ivFormat === 'circled' ? 'circled' : 'hex',
      circledIvStyle:
        parsed?.circledIvStyle === 'all-black' ||
        parsed?.circledIvStyle === 'all-white' ||
        parsed?.circledIvStyle === '15-black-rest-white'
          ? parsed.circledIvStyle
          : '15-black-rest-white',
      perfectIvSymbol:
        typeof parsed?.perfectIvSymbol === 'string'
          ? sanitizePerfectIvSymbol(parsed.perfectIvSymbol)
          : DEFAULT_NAMING_CONFIG.perfectIvSymbol,
      symbols: {
        ...DEFAULT_NAMING_CONFIG.symbols,
        ...(parsed?.symbols ?? {}),
        XXS: resolvedXxsSymbol,
      },
      pvpNaming: {
        ...DEFAULT_PVP_NAMING_CONFIG,
        ...(parsed?.pvpNaming ?? {}),
        shadowPrefix:
          typeof parsed?.pvpNaming?.shadowPrefix === 'string'
            ? sliceCodePoints(parsed.pvpNaming.shadowPrefix, 2)
            : DEFAULT_PVP_NAMING_CONFIG.shadowPrefix,
        purifiedPrefix:
          typeof parsed?.pvpNaming?.purifiedPrefix === 'string'
            ? sliceCodePoints(parsed.pvpNaming.purifiedPrefix, 2)
            : DEFAULT_PVP_NAMING_CONFIG.purifiedPrefix,
        defaultXxlCombo: isPreXxsComboMigration
          ? true
          : typeof parsed?.pvpNaming?.defaultXxlCombo === 'boolean'
          ? parsed.pvpNaming.defaultXxlCombo
          : true,
        defaultXxsCombo:
          typeof parsed?.pvpNaming?.defaultXxsCombo === 'boolean'
            ? parsed.pvpNaming.defaultXxsCombo
            : true,
      },
    };
  } catch {
    return DEFAULT_NAMING_CONFIG;
  }
}

export default function App() {
  const [activeTab, setActiveTab] = useState<ActiveTab>('scanner');
  const [captureMode, setCaptureMode] = useState<CaptureMode>('overlay');
  const [isCompactView, setIsCompactView] = useState<boolean>(false);
  const [scrollQueue, setScrollQueue] = useState<ScrollQueueEntry[]>([]);
  const [activeQueueIndex, setActiveQueueIndex] = useState<number>(0);

  const [scanInput, setScanInput] = useState<ScanInput>(() => ({
    ...SAMPLE_SCAN_PRESETS[0].input,
  }));
  const [scanSource, setScanSource] = useState<'ocr' | 'manual' | 'sample'>('sample');
  const [showErrors, setShowErrors] = useState(false);

  const [speciesDb, setSpeciesDb] = useState<SpeciesDatabasePayload>(BUNDLED_SPECIES_DB);
  const [customOverrides, setCustomOverrides] = useState<PokemonSpecies[]>(
    loadCustomSpeciesOverrides
  );
  const [isSyncingSpecies, setIsSyncingSpecies] = useState(false);
  const [syncMessage, setSyncMessage] = useState<string | null>(null);
  const [syncError, setSyncError] = useState<string | null>(null);

  const [namingConfig, setNamingConfig] = useState<NamingConfig>(loadNamingConfig);
  const [savedScans, setSavedScans] = useState<SavedScan[]>(loadSavedScans);
  const [pvpCandidates, setPvpCandidates] = useState<PvpCandidateRecord[]>(
    loadStoredPvpCandidates
  );
  const [driveSyncing, setDriveSyncing] = useState<boolean>(false);
  const [driveConnected, setDriveConnected] = useState<boolean>(
    hasActiveDriveSessionToken
  );
  const [driveAccountEmail, setDriveAccountEmail] = useState<string | null>(
    getConnectedGoogleDriveEmail
  );
  const [lastDriveSyncMs, setLastDriveSyncMs] = useState<number | null>(
    getLastGoogleDriveSyncMs
  );
  const [driveError, setDriveError] = useState<string | null>(null);
  const [pvpToast, setPvpToast] = useState<string | null>(null);
  const [copiedQuickId, setCopiedQuickId] = useState<string | null>(null);
  const [scannerOverrideNick, setScannerOverrideNick] = useState<FormattedNickname | null>(null);
  const [scannerOverrideMode, setScannerOverrideMode] =
    useState<SelectedNamingOptionMode>('default');
  const [compactOverrideNick, setCompactOverrideNick] = useState<FormattedNickname | null>(null);
  const [compactOverrideMode, setCompactOverrideMode] =
    useState<SelectedNamingOptionMode>('default');

  const fileInputRef = useRef<HTMLInputElement | null>(null);
  const pvpCandidatesRef = useRef(pvpCandidates);
  pvpCandidatesRef.current = pvpCandidates;
  const namingConfigRef = useRef(namingConfig);
  namingConfigRef.current = namingConfig;
  const namingConfigUpdatedAtMsRef = useRef<number>(getLocalNamingConfigUpdatedAtMs());
  const debouncedSyncTimerRef = useRef<number | null>(null);

  useEffect(() => {
    let active = true;
    loadInitialSpeciesDatabase()
      .then((db) => {
        if (active) setSpeciesDb(db);
      })
      .catch(() => {
        // Bundled fallback already loaded
      });
    return () => {
      active = false;
    };
  }, []);

  useEffect(() => {
    try {
      localStorage.setItem(STORAGE_SCANS_KEY, JSON.stringify(savedScans));
    } catch {
      // Ignore storage quota errors
    }
  }, [savedScans]);

  useEffect(() => {
    saveStoredPvpCandidates(pvpCandidates);
  }, [pvpCandidates]);

  useEffect(() => {
    const onVisibility = () => {
      if (document.visibilityState === 'visible' && hasActiveDriveSessionToken()) {
        void handleSyncDriveNow(false);
      }
    };
    document.addEventListener('visibilitychange', onVisibility);
    return () => {
      document.removeEventListener('visibilitychange', onVisibility);
      if (debouncedSyncTimerRef.current !== null) {
        window.clearTimeout(debouncedSyncTimerRef.current);
      }
    };
  }, []);

  useEffect(() => {
    const serialized = JSON.stringify(namingConfig);
    try {
      localStorage.setItem(STORAGE_CONFIG_KEY, serialized);
    } catch {
      // Ignore storage quota errors
    }
    try {
      window.PokeScaleAndroid?.syncNamingConfig(serialized);
    } catch {
      // Ignore WebView bridge errors outside native APK
    }
  }, [namingConfig]);

  const speciesCatalog = useMemo(
    () => mergeSpeciesWithOverrides(speciesDb.species, customOverrides),
    [speciesDb.species, customOverrides]
  );

  const activeQueueEntry = scrollQueue[activeQueueIndex];
  const isActiveIvKnown = !activeQueueEntry || activeQueueEntry.ivStatus === 'linked';

  const validation = useMemo(() => validateScanInput(scanInput), [scanInput]);
  const liveScore = useMemo(() => calculateShowcaseScore(scanInput), [scanInput]);
  const liveNickname = useMemo(
    () =>
      formatShowcaseNickname(
        scanInput.speciesName,
        scanInput.sizeClass,
        liveScore.totalScore,
        namingConfig,
        isActiveIvKnown
          ? {
              ivAttack: scanInput.ivAttack,
              ivDefense: scanInput.ivDefense,
              ivHp: scanInput.ivHp,
            }
          : null,
        {
          dualMoved: Boolean(scanInput.dualMoved),
          legacyMove: Boolean(scanInput.legacyMove),
          isShadow: Boolean(scanInput.isShadow) && !scanInput.isPurified,
          isPurified: Boolean(scanInput.isPurified),
        }
      ),
    [
      scanInput.speciesName,
      scanInput.sizeClass,
      scanInput.ivAttack,
      scanInput.ivDefense,
      scanInput.ivHp,
      scanInput.dualMoved,
      scanInput.legacyMove,
      scanInput.isShadow,
      scanInput.isPurified,
      liveScore.totalScore,
      namingConfig,
      isActiveIvKnown,
    ]
  );

  function handleInputChange(next: ScanInput, source: 'ocr' | 'manual' | 'sample' = 'manual') {
    setScanInput(next);
    setScanSource(source);
    if (showErrors && validateScanInput(next).valid) {
      setShowErrors(false);
    }
  }

  async function handleSyncOpenSourceSpecies() {
    setIsSyncingSpecies(true);
    setSyncError(null);
    setSyncMessage(null);
    try {
      const updated = await syncSpeciesDatabaseNow();
      setSpeciesDb(updated);
      setSyncMessage(
        `Synced ${updated.species.length.toLocaleString()} entries (${updated.meta.speciesCount.toLocaleString()} species + ${updated.meta.formsCount.toLocaleString()} regional/size forms) from PokeMiners Game Master, PoGoAPI & PokéAPI.`
      );
    } catch (err) {
      setSyncError(
        err instanceof Error
          ? err.message
          : 'Could not sync from open-source endpoints right now. Using local database.'
      );
    } finally {
      setIsSyncingSpecies(false);
    }
  }

  function handleAddCustomOverride(sp: PokemonSpecies) {
    setCustomOverrides((prev) => {
      const filtered = prev.filter((item) => item.name.toLowerCase() !== sp.name.toLowerCase());
      const next = [...filtered, sp];
      saveCustomSpeciesOverrides(next);
      return next;
    });
  }

  function handleRemoveCustomOverride(name: string) {
    setCustomOverrides((prev) => {
      const next = prev.filter((item) => item.name.toLowerCase() !== name.toLowerCase());
      saveCustomSpeciesOverrides(next);
      return next;
    });
  }

  function handleSelectSpeciesFromDb(sp: PokemonSpecies) {
    const k = sp.xxlMaxRatio ?? 1.75;
    const sampleHRatio = Number(((1.5 + k) / 2).toFixed(2));
    const xxlHeight = Number((sp.baseHeight * sampleHRatio).toFixed(2));
    const xxlWeight = Number((sp.baseWeight * (sampleHRatio + 0.25)).toFixed(2));
    setScanInput((prev) => ({
      ...prev,
      speciesName: sp.name,
      baseHeight: sp.baseHeight,
      baseWeight: sp.baseWeight,
      xxlMaxRatio: sp.xxlMaxRatio,
      height: xxlHeight,
      weight: xxlWeight,
      sizeClass: 'XXL',
    }));
    setScanSource('manual');
    setShowErrors(false);
    setActiveTab('scanner');
  }

  function handleSaveToBox() {
    if (!validation.valid) {
      setShowErrors(true);
      return;
    }
    const newEntry: SavedScan = {
      ...scanInput,
      speciesName: scanInput.speciesName.trim(),
      id: `scan-${Date.now()}-${Math.random().toString(36).slice(2, 6)}`,
      createdAt: new Date().toISOString(),
      score: calculateShowcaseScore(scanInput),
      source: scanSource,
    };
    setSavedScans((prev) => [newEntry, ...prev]);
    setShowErrors(false);
  }

  function handleSaveQueueToBox(entries: ScrollQueueEntry[]) {
    if (entries.length === 0) return;
    const now = Date.now();
    const toAdd: SavedScan[] = entries
      .filter((e) => validateScanInput(e.input).valid)
      .map((e, idx) => ({
        ...e.input,
        speciesName: e.input.speciesName.trim(),
        id: `scroll-box-${now}-${idx}`,
        createdAt: new Date(now - idx * 1000).toISOString(),
        score: calculateShowcaseScore(e.input),
        source: 'ocr' as const,
      }));
    if (toAdd.length > 0) {
      setSavedScans((prev) => [...toAdd, ...prev]);
    }
  }

  function handleDeleteScan(id: string) {
    setSavedScans((prev) => prev.filter((item) => item.id !== id));
  }

  function handleLoadIntoScanner(scan: SavedScan) {
    setScanInput({
      speciesName: scan.speciesName,
      baseHeight: scan.baseHeight,
      baseWeight: scan.baseWeight,
      xxlMaxRatio: scan.xxlMaxRatio,
      height: scan.height,
      weight: scan.weight,
      sizeClass: scan.sizeClass,
      ivAttack: scan.ivAttack,
      ivDefense: scan.ivDefense,
      ivHp: scan.ivHp,
      cp: scan.cp,
      comparisonMode: scan.comparisonMode ?? 'species',
      baselineSpeciesName: scan.baselineSpeciesName,
      baselineHeight: scan.baselineHeight,
      baselineWeight: scan.baselineWeight,
      baselineXxlMaxRatio: scan.baselineXxlMaxRatio,
    });
    setScanSource(scan.source);
    setShowErrors(false);
    setActiveTab('scanner');
  }

  function handlePrimaryHeaderAction() {
    if (window.PokeScaleAndroid?.isNativeApk?.()) {
      window.PokeScaleAndroid.startRealtimeOverlay();
      return;
    }
    setActiveTab('apk');
    window.scrollTo({ top: 0, behavior: 'smooth' });
  }

  async function copyText(text: string) {
    try {
      await navigator.clipboard.writeText(text);
    } catch {
      const textarea = document.createElement('textarea');
      textarea.value = text;
      textarea.style.position = 'fixed';
      textarea.style.opacity = '0';
      document.body.appendChild(textarea);
      textarea.select();
      document.execCommand('copy');
      document.body.removeChild(textarea);
    }
  }

  async function handleQuickCopy(scan: SavedScan) {
    const text = formatShowcaseNickname(
      scan.speciesName,
      scan.sizeClass,
      scan.score.totalScore,
      namingConfig,
      {
        ivAttack: scan.ivAttack,
        ivDefense: scan.ivDefense,
        ivHp: scan.ivHp,
      },
      {
        dualMoved: Boolean(scan.dualMoved),
        legacyMove: Boolean(scan.legacyMove),
        isShadow: Boolean(scan.isShadow) && !scan.isPurified,
        isPurified: Boolean(scan.isPurified),
      }
    ).text;
    await copyText(text);
    setCopiedQuickId(scan.id);
    window.setTimeout(() => setCopiedQuickId((prev) => (prev === scan.id ? null : prev)), 1600);
  }

  async function handleLinkedComplete(completedInput: ScanInput): Promise<string | null> {
    if (!validateScanInput(completedInput).valid) return null;
    const computedScore = calculateShowcaseScore(completedInput);
    const nick = formatShowcaseNickname(
      completedInput.speciesName,
      completedInput.sizeClass,
      computedScore.totalScore,
      namingConfig,
      {
        ivAttack: completedInput.ivAttack,
        ivDefense: completedInput.ivDefense,
        ivHp: completedInput.ivHp,
      },
      {
        dualMoved: Boolean(completedInput.dualMoved),
        legacyMove: Boolean(completedInput.legacyMove),
        isShadow: Boolean(completedInput.isShadow) && !completedInput.isPurified,
        isPurified: Boolean(completedInput.isPurified),
      }
    ).text;
    if (!nick) return null;
    await copyText(nick);
    return nick;
  }

  async function handleSyncDriveNow(interactive = true) {
    setDriveSyncing(true);
    setDriveError(null);
    try {
      const result = await syncPvpCandidatesWithGoogleDrive(pvpCandidatesRef.current, {
        interactive,
        namingConfig: namingConfigRef.current,
        namingConfigUpdatedAtMs: namingConfigUpdatedAtMsRef.current,
      });
      setPvpCandidates(result.merged);
      if (result.appliedRemoteNamingConfig && result.namingConfig) {
        namingConfigUpdatedAtMsRef.current = result.namingConfigUpdatedAtMs;
        setLocalNamingConfigUpdatedAtMs(result.namingConfigUpdatedAtMs);
        setNamingConfig(result.namingConfig);
      }
      setLastDriveSyncMs(result.syncedAtMs);
      setDriveConnected(hasActiveDriveSessionToken());
      setDriveAccountEmail(result.connectedEmail ?? getConnectedGoogleDriveEmail());
    } catch (err) {
      setDriveConnected(hasActiveDriveSessionToken());
      if (interactive) {
        setDriveError(
          err instanceof Error ? err.message : 'Unable to sync with Google Drive.'
        );
      }
    } finally {
      setDriveSyncing(false);
    }
  }

  function handleUserNamingConfigChange(next: NamingConfig) {
    const ts = Date.now();
    namingConfigUpdatedAtMsRef.current = ts;
    setLocalNamingConfigUpdatedAtMs(ts);
    setNamingConfig(next);
    scheduleDebouncedDriveSync();
  }

  function handleDisconnectDrive() {
    clearDriveSessionToken();
    setDriveConnected(false);
    setDriveAccountEmail(null);
    setDriveError(null);
  }

  function scheduleDebouncedDriveSync() {
    if (!hasActiveDriveSessionToken()) return;
    if (debouncedSyncTimerRef.current !== null) {
      window.clearTimeout(debouncedSyncTimerRef.current);
    }
    debouncedSyncTimerRef.current = window.setTimeout(() => {
      debouncedSyncTimerRef.current = null;
      void handleSyncDriveNow(false);
    }, 2000);
  }

  function handleLogPvpCandidate(candidate: PvpCandidateRecord) {
    setPvpCandidates((prev) => upsertPvpCandidate(prev, candidate));
    const lgLabel =
      candidate.league === 'G' ? 'Great' : candidate.league === 'U' ? 'Ultra' : 'Master';
    setPvpToast(`Logged ${lgLabel} #${candidate.rank} ${candidate.targetSpecies}`);
    window.setTimeout(() => setPvpToast((prev) => (prev?.includes(candidate.targetSpecies) ? null : prev)), 2400);
    scheduleDebouncedDriveSync();
  }

  function handleDeletePvpCandidate(id: string) {
    setPvpCandidates((prev) => softDeletePvpCandidate(prev, id));
    scheduleDebouncedDriveSync();
  }

  function handleDeleteSelectedPvpCandidates(ids: string[]) {
    const nowMs = Date.now();
    setPvpCandidates((prev) => {
      let next = prev;
      for (const id of ids) {
        next = softDeletePvpCandidate(next, id, nowMs);
      }
      return next;
    });
    scheduleDebouncedDriveSync();
  }

  function handlePruneSentPvpCandidates() {
    setPvpCandidates((prev) => pruneSentPvpCandidates(prev));
    scheduleDebouncedDriveSync();
  }

  function handleMarkSentToSilphScope(ids: string[]) {
    setPvpCandidates((prev) => markCandidatesSentToSilphScope(prev, ids));
    scheduleDebouncedDriveSync();
  }

  function handleCommitCsvImport(imported: PvpCandidateRecord[]) {
    if (imported.length === 0) return;
    setPvpCandidates((prev) => {
      let next = prev;
      for (const rec of imported) {
        next = upsertPvpCandidate(next, rec);
      }
      return next;
    });
    scheduleDebouncedDriveSync();
  }

  const navItems: Array<{
    id: ActiveTab;
    label: string;
    shortLabel: string;
    icon: React.ComponentType<{ className?: string }>;
  }> = [
    { id: 'scanner', label: 'Scanner', shortLabel: 'Scan', icon: ScanLine },
    { id: 'pvp', label: 'PvP Scans', shortLabel: 'PvP', icon: Swords },
    { id: 'box', label: 'Showcase Box', shortLabel: 'Box', icon: Archive },
    { id: 'species', label: 'Species DB', shortLabel: 'Pokédex', icon: Database },
    { id: 'format', label: 'Name Format', shortLabel: 'Format', icon: Sliders },
    { id: 'apk', label: 'Android APK', shortLabel: 'APK', icon: Smartphone },
  ];

  const topSavedPreview = useMemo(() => {
    return [...savedScans]
      .filter((s) => shouldShowShowcaseScore(s.sizeClass, s.sizeClass === 'XL'))
      .sort((a, b) => b.score.totalScore - a.score.totalScore)
      .slice(0, 4);
  }, [savedScans]);

  const activeScannerNick = scannerOverrideNick ?? liveNickname;
  const showScannerScore = shouldShowShowcaseScore(
    scanInput.sizeClass,
    scannerOverrideMode === 'xl-size'
  );

  const compactInput = activeQueueEntry ? activeQueueEntry.input : scanInput;
  const compactScore = activeQueueEntry ? activeQueueEntry.score : liveScore;
  const compactNick = formatShowcaseNickname(
    compactInput.speciesName,
    compactInput.sizeClass,
    compactScore.totalScore,
    namingConfig,
    isActiveIvKnown
      ? {
          ivAttack: compactInput.ivAttack,
          ivDefense: compactInput.ivDefense,
          ivHp: compactInput.ivHp,
        }
      : null,
    {
      dualMoved: Boolean(compactInput.dualMoved),
      legacyMove: Boolean(compactInput.legacyMove),
      isShadow: Boolean(compactInput.isShadow) && !compactInput.isPurified,
      isPurified: Boolean(compactInput.isPurified),
    }
  );
  const displayedCompactNick = compactOverrideNick ?? compactNick;
  const showCompactScore = shouldShowShowcaseScore(
    compactInput.sizeClass,
    compactOverrideMode === 'xl-size'
  );
  const canAdvanceCompact = scrollQueue.length > 1 && activeQueueIndex < scrollQueue.length - 1;

  return (
    <div
      className={
        isCompactView
          ? 'min-h-screen bg-slate-950 text-white overflow-x-clip'
          : 'min-h-screen flex flex-col bg-[#F6F7F9] text-slate-900 pb-20 md:pb-0 overflow-x-clip'
      }
    >
      {/* Semi-Transparent Concept B Compact Overlay Strip for Android Pop-Up Window & Split-Screen */}
      {isCompactView && (
        <div
          data-testid="compact-overlay-view"
          className="min-h-screen bg-slate-950/85 backdrop-blur-md text-white p-3.5 flex flex-col justify-between gap-3"
        >
          <div className="flex items-center justify-between gap-2 text-xs text-slate-300">
            <span className="font-bold text-white">
              PokeScale Compact ·{' '}
              {scrollQueue.length > 0
                ? `#${activeQueueIndex + 1}/${scrollQueue.length}`
                : 'Ready'}
            </span>
            <button
              type="button"
              onClick={() => setIsCompactView(false)}
              className="inline-flex items-center gap-1 min-h-[34px] px-2.5 py-1 rounded-lg bg-slate-800/80 hover:bg-slate-700/80 text-xs font-semibold text-slate-200 whitespace-nowrap"
            >
              <Maximize2 className="w-3.5 h-3.5" aria-hidden="true" />
              Full View
            </button>
          </div>

          <div className="rounded-xl bg-slate-900/75 backdrop-blur-md border border-slate-700/60 p-3.5 flex flex-col gap-1.5">
            <div className="flex items-baseline justify-between gap-3">
              <code className="font-mono text-2xl font-bold tracking-wider text-white truncate">
                {displayedCompactNick.text || '—'}
              </code>
              <span className="font-mono text-lg font-bold text-amber-400 tabular-nums shrink-0">
                {showCompactScore
                  ? `${compactScore.totalScore.toLocaleString()} pts`
                  : `${compactScore.ivPercent}% IV`}
              </span>
            </div>
            <p className="text-xs font-mono text-slate-300 tabular-nums truncate">
              {[
                compactInput.isLucky ? 'Lucky' : null,
                compactInput.isShadow
                  ? 'Shadow'
                  : compactInput.isPurified
                  ? 'Purified'
                  : null,
                compactInput.speciesName,
              ]
                .filter(Boolean)
                .join(' · ')}{' '}
              · {compactInput.height.toFixed(2)}m · {compactInput.weight.toFixed(1)}kg · IVs{' '}
              {compactInput.ivAttack}/{compactInput.ivDefense}/{compactInput.ivHp}
            </p>
          </div>

          <PvpLeagueCard
            input={compactInput}
            score={compactScore}
            speciesCatalog={speciesCatalog}
            namingConfig={namingConfig}
            ivKnown={isActiveIvKnown}
            onSelectNicknameOverride={(nick, mode) => {
              setCompactOverrideNick(nick);
              setCompactOverrideMode(mode);
            }}
            onLogPvpCandidate={handleLogPvpCandidate}
            onUpdateInput={(next) => handleInputChange(next, 'manual')}
            variant="overlay"
          />

          <div className="grid grid-cols-12 gap-2">
            <button
              type="button"
              disabled={scrollQueue.length <= 1}
              aria-label="Previous Pokémon"
              onClick={() => {
                if (scrollQueue.length === 0) return;
                const prev = activeQueueIndex > 0 ? activeQueueIndex - 1 : scrollQueue.length - 1;
                setActiveQueueIndex(prev);
                setScanInput(scrollQueue[prev].input);
              }}
              className="col-span-2 min-h-[44px] rounded-xl bg-slate-800 hover:bg-slate-700 disabled:opacity-40 flex items-center justify-center"
            >
              <ChevronLeft className="w-4 h-4" aria-hidden="true" />
            </button>

            <button
              type="button"
              onClick={async () => {
                if (!displayedCompactNick.text) return;
                await copyText(displayedCompactNick.text);
                setCopiedQuickId('compact-copy');
                window.setTimeout(
                  () => setCopiedQuickId((prev) => (prev === 'compact-copy' ? null : prev)),
                  1500
                );
                if (canAdvanceCompact) {
                  const next = activeQueueIndex + 1;
                  setActiveQueueIndex(next);
                  setScanInput(scrollQueue[next].input);
                }
              }}
              className="col-span-5 min-h-[44px] px-3 rounded-xl bg-blue-600 hover:bg-blue-500 text-xs font-semibold text-white inline-flex items-center justify-center gap-1.5 whitespace-nowrap"
            >
              {copiedQuickId === 'compact-copy' ? (
                <>
                  <Check className="w-3.5 h-3.5" aria-hidden="true" />
                  Copied
                </>
              ) : (
                <>
                  <Copy className="w-3.5 h-3.5" aria-hidden="true" />
                  Copy{canAdvanceCompact ? ' & Next' : ''}
                </>
              )}
            </button>

            <button
              type="button"
              onClick={() => fileInputRef.current?.click()}
              className="col-span-3 min-h-[44px] px-2.5 rounded-xl bg-slate-800 hover:bg-slate-700 text-xs font-semibold text-slate-100 inline-flex items-center justify-center gap-1.5 whitespace-nowrap"
            >
              <Film className="w-3.5 h-3.5 text-sky-400" aria-hidden="true" />
              Scan
            </button>

            <button
              type="button"
              disabled={scrollQueue.length <= 1}
              aria-label="Next Pokémon"
              onClick={() => {
                if (scrollQueue.length === 0) return;
                const next = activeQueueIndex < scrollQueue.length - 1 ? activeQueueIndex + 1 : 0;
                setActiveQueueIndex(next);
                setScanInput(scrollQueue[next].input);
              }}
              className="col-span-2 min-h-[44px] rounded-xl bg-slate-800 hover:bg-slate-700 disabled:opacity-40 flex items-center justify-center"
            >
              <ChevronRight className="w-4 h-4" aria-hidden="true" />
            </button>
          </div>
        </div>
      )}

      <div className={isCompactView ? 'hidden' : 'contents'}>
      {/* Strict 3-Zone Top Navigation Bar */}
      <header className="sticky top-0 z-30 bg-white/95 backdrop-blur-sm border-b border-slate-200">
        <div className="max-w-7xl mx-auto px-4 sm:px-6 h-13 md:h-16 flex items-center justify-between gap-8">
          {/* Zone 1: Single-element brand wordmark */}
          <a
            href="#scanner"
            onClick={(e) => {
              e.preventDefault();
              setActiveTab('scanner');
            }}
            className="text-lg font-extrabold tracking-tight text-slate-900 whitespace-nowrap shrink-0"
            style={{ fontFamily: 'var(--font-display)' }}
          >
            PokeScale
          </a>

          {/* Zone 2: Concise single-line text nav links */}
          <nav
            aria-label="Primary navigation"
            className="hidden md:flex items-center gap-4 lg:gap-5 text-sm font-medium"
          >
            {navItems.map((item) => {
              const active = activeTab === item.id;
              return (
                <button
                  key={item.id}
                  type="button"
                  data-testid={`nav-tab-${item.id}`}
                  onClick={() => setActiveTab(item.id)}
                  aria-current={active ? 'page' : undefined}
                  className={`py-1.5 border-b-2 transition-colors whitespace-nowrap shrink-0 ${
                    active
                      ? 'border-blue-600 text-slate-900 font-semibold'
                      : 'border-transparent text-slate-600 hover:text-slate-900 hover:border-slate-300'
                  }`}
                >
                  {item.label}
                </button>
              );
            })}
          </nav>

          {/* Zone 3: Single Primary Action */}
          <div className="flex items-center shrink-0">
            <button
              type="button"
              onClick={handlePrimaryHeaderAction}
              className="px-4 py-2 min-h-[38px] text-xs font-semibold text-white bg-slate-900 hover:bg-slate-800 rounded-lg transition-colors whitespace-nowrap shrink-0"
            >
              {typeof window !== 'undefined' && window.PokeScaleAndroid?.isNativeApk?.()
                ? 'Start Native Overlay'
                : 'Get Android APK'}
            </button>
          </div>
        </div>
      </header>

      {/* Main Content Viewport */}
      <main className="flex-1 max-w-7xl w-full min-w-0 mx-auto px-4 sm:px-6 py-6 sm:py-8 flex flex-col gap-6">
        {/* Contextual Page Heading + In-App PWA Install Prompt */}
        <div className="flex flex-col sm:flex-row sm:items-end justify-between gap-3">
          <div>
            <h1 className="text-2xl sm:text-3xl font-bold tracking-tight text-slate-900 text-balance">
              {activeTab === 'scanner' && 'Showcase Overlay & Scroll Scanner'}
              {activeTab === 'pvp' && 'PvP Scans & SilphScope Export'}
              {activeTab === 'box' && 'Saved Showcase Box'}
              {activeTab === 'species' && 'Open-Source Species Database'}
              {activeTab === 'format' && 'Naming Convention'}
              {activeTab === 'apk' && 'Real-Time Android APK & Overlay Builder'}
            </h1>
            <p className="text-sm text-slate-500 mt-1">
              {activeTab === 'scanner' &&
                'Scroll through multiple Pokémon, ignore sprite-occluded CP, start fresh scans on new weight, and float a HUD over Pokémon GO.'}
              {activeTab === 'pvp' && (
                <>
                  Curated Great, Ultra &amp; &gt;93% Master League candidates logged on tap, synced
                  via your Google Drive, and exported to{' '}
                  <a
                    href="https://silphscopepvp.com"
                    target="_blank"
                    rel="noopener noreferrer"
                    data-testid="pvp-header-silphscope-link"
                    className="text-slate-600 underline decoration-slate-300 underline-offset-2 hover:text-blue-600 hover:decoration-blue-400 transition-colors"
                  >
                    SilphScope PvP
                  </a>
                  .
                </>
              )}
              {activeTab === 'box' &&
                'Rank, search, and copy your saved XXL showcase contenders using your active naming format.'}
              {activeTab === 'species' &&
                'Offline-ready National Dex and regional/size forms database with live sync from PokeMiners Game Master, PoGoAPI, and PokéAPI.'}
              {activeTab === 'format' &&
                'Configure size symbols, zero-padding, segment ordering, and Pokémon GO name length limits.'}
              {activeTab === 'apk' &&
                'Download the native Kotlin MediaProjection overlay APK project (read-only scan + clipboard copy, zero extra permissions) or build in GitHub Actions.'}
            </p>
            {pvpToast && (
              <p
                role="status"
                data-testid="pvp-tap-log-toast"
                className="text-xs font-semibold text-emerald-700 mt-1"
              >
                {pvpToast}
              </p>
            )}
          </div>
          <PWAInstallButton
            isOnGuideTab={activeTab === 'apk'}
            onOpenPhoneGuide={() => setActiveTab('apk')}
          />
        </div>

        {/* Active Workspace View */}
        {activeTab === 'scanner' && (
          <div className="flex flex-col gap-6">
            <AndroidClosedBetaBanner variant="banner" />
            {/* Mobile-only instant above-the-fold rename readout */}
            <div className="lg:hidden bg-slate-900 text-white rounded-2xl p-4 flex items-center justify-between gap-3">
              <div className="min-w-0">
                <p className="text-[11px] text-slate-400">
                  {showScannerScore
                    ? `${liveScore.totalScore.toLocaleString()} pts`
                    : `${scanInput.sizeClass} · ${liveScore.ivPercent}% IV`}{' '}
                  · {activeScannerNick.length}/{activeScannerNick.maxLength} chars
                </p>
                <code className="block font-mono text-xl font-bold tracking-wider truncate mt-0.5">
                  {activeScannerNick.text || '—'}
                </code>
              </div>
              <button
                type="button"
                onClick={async () => {
                  if (!activeScannerNick.text) return;
                  await copyText(activeScannerNick.text);
                  setCopiedQuickId('mobile-live');
                  window.setTimeout(
                    () => setCopiedQuickId((prev) => (prev === 'mobile-live' ? null : prev)),
                    1600
                  );
                }}
                className="min-h-[44px] px-4 rounded-xl bg-blue-600 hover:bg-blue-700 text-white text-xs font-semibold inline-flex items-center gap-1.5 whitespace-nowrap shrink-0"
              >
                {copiedQuickId === 'mobile-live' ? (
                  <>
                    <Check className="w-3.5 h-3.5" aria-hidden="true" />
                    Copied
                  </>
                ) : (
                  <>
                    <Copy className="w-3.5 h-3.5" aria-hidden="true" />
                    Copy
                  </>
                )}
              </button>
            </div>

            <div className="grid grid-cols-1 lg:grid-cols-12 gap-6 items-start">
              <div className="lg:col-span-6 flex flex-col min-w-0">
                <ScannerPanel
                  input={scanInput}
                  speciesCatalog={speciesCatalog}
                  namingConfig={namingConfig}
                  validation={validation}
                  showErrors={showErrors}
                  captureMode={captureMode}
                  onCaptureModeChange={setCaptureMode}
                  scrollQueue={scrollQueue}
                  activeQueueIndex={activeQueueIndex}
                  onScrollQueueChange={(q, idx) => {
                    setScrollQueue(q);
                    setActiveQueueIndex(idx);
                  }}
                  onSaveQueueToBox={handleSaveQueueToBox}
                  onEnterCompactView={() => setIsCompactView(true)}
                  onOpenApkStudio={() => setActiveTab('apk')}
                  onChange={handleInputChange}
                  onLinkedComplete={handleLinkedComplete}
                  fileInputRef={fileInputRef}
                />
              </div>

              <div className="lg:col-span-6 lg:sticky lg:top-20 flex flex-col min-w-0">
                <ScoreReadoutCard
                  input={scanInput}
                  score={liveScore}
                  nickname={liveNickname}
                  namingConfig={namingConfig}
                  speciesCatalog={speciesCatalog}
                  isValid={validation.valid}
                  ivKnown={isActiveIvKnown}
                  selectedOverride={scannerOverrideNick}
                  selectedMode={scannerOverrideMode}
                  onSelectOverride={(nick, mode) => {
                    setScannerOverrideNick(nick);
                    setScannerOverrideMode(mode);
                  }}
                  onLogPvpCandidate={handleLogPvpCandidate}
                  onUpdateInput={(next) => handleInputChange(next, 'manual')}
                  onSaveToBox={handleSaveToBox}
                  onOpenFormatConfig={() => setActiveTab('format')}
                />
              </div>
            </div>

            {/* Compact Top Showcase Roster Strip */}
            {topSavedPreview.length > 0 && (
              <section
                aria-label="Top Saved Showcase Contenders"
                className="bg-white border border-slate-200 rounded-2xl p-6"
              >
                <div className="flex items-center justify-between gap-4 mb-4">
                  <div>
                    <h2 className="text-base font-bold text-slate-900">
                      Top Saved Contenders
                    </h2>
                    <p className="text-xs text-slate-500">
                      {savedScans.length} Pokémon stored in your Showcase Box · click any string to
                      copy
                    </p>
                  </div>
                  <button
                    type="button"
                    onClick={() => setActiveTab('box')}
                    className="text-xs font-semibold text-blue-600 hover:text-blue-700 whitespace-nowrap shrink-0"
                  >
                    Open Full Box ({savedScans.length})
                  </button>
                </div>

                <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-4 gap-3">
                  {topSavedPreview.map((scan) => {
                    const formatted = formatShowcaseNickname(
                      scan.speciesName,
                      scan.sizeClass,
                      scan.score.totalScore,
                      namingConfig,
                      {
                        ivAttack: scan.ivAttack,
                        ivDefense: scan.ivDefense,
                        ivHp: scan.ivHp,
                      },
                      {
                        dualMoved: Boolean(scan.dualMoved),
                        legacyMove: Boolean(scan.legacyMove),
                        isShadow: Boolean(scan.isShadow) && !scan.isPurified,
                        isPurified: Boolean(scan.isPurified),
                      }
                    );
                    const isCopied = copiedQuickId === scan.id;
                    return (
                      <div
                        key={scan.id}
                        className="p-3.5 rounded-xl bg-slate-50/80 border border-slate-200/80 flex flex-col gap-2"
                      >
                        <div className="flex items-center justify-between gap-2">
                          <code className="font-mono text-sm font-bold text-slate-900 truncate">
                            {formatted.text}
                          </code>
                          <button
                            type="button"
                            onClick={() => handleQuickCopy(scan)}
                            aria-label={`Copy ${formatted.text}`}
                            className="p-1.5 rounded-md text-slate-500 hover:text-slate-900 hover:bg-white transition-colors shrink-0"
                          >
                            {isCopied ? (
                              <Check className="w-3.5 h-3.5 text-emerald-600" aria-hidden="true" />
                            ) : (
                              <Copy className="w-3.5 h-3.5" aria-hidden="true" />
                            )}
                          </button>
                        </div>

                        <div className="flex items-baseline justify-between gap-2 text-xs text-slate-500">
                          <span className="truncate">
                            {scan.speciesName} ·{' '}
                            <span
                              className={
                                scan.sizeClass === 'XXL' ? 'font-semibold text-amber-700' : ''
                              }
                            >
                              {scan.sizeClass}
                            </span>
                          </span>
                          <span className="font-mono font-semibold text-slate-800 tabular-nums shrink-0">
                            {scan.score.totalScore.toLocaleString()} pts
                          </span>
                        </div>
                      </div>
                    );
                  })}
                </div>
              </section>
            )}
          </div>
        )}

        {activeTab === 'pvp' && (
          <PvpScansPanel
            candidates={pvpCandidates}
            speciesCatalog={speciesCatalog}
            namingConfig={namingConfig}
            driveConnected={driveConnected && hasActiveDriveSessionToken()}
            driveAccountEmail={driveAccountEmail}
            driveSyncing={driveSyncing}
            lastDriveSyncMs={lastDriveSyncMs}
            driveError={driveError}
            onSyncDriveNow={() => handleSyncDriveNow(true)}
            onDisconnectDrive={handleDisconnectDrive}
            onDeleteCandidate={handleDeletePvpCandidate}
            onDeleteSelectedCandidates={handleDeleteSelectedPvpCandidates}
            onPruneSentCandidates={handlePruneSentPvpCandidates}
            onMarkSentToSilphScope={handleMarkSentToSilphScope}
            onCommitCsvImport={handleCommitCsvImport}
            onNavigateScanner={() => setActiveTab('scanner')}
          />
        )}

        {activeTab === 'box' && (
          <ShowcaseBoxPanel
            scans={savedScans}
            namingConfig={namingConfig}
            onLoadIntoScanner={handleLoadIntoScanner}
            onDeleteScan={handleDeleteScan}
            onNavigateScanner={() => setActiveTab('scanner')}
          />
        )}

        {activeTab === 'species' && (
          <SpeciesDatabasePanel
            speciesCatalog={speciesCatalog}
            meta={speciesDb.meta}
            customOverrides={customOverrides}
            isSyncing={isSyncingSpecies}
            syncMessage={syncMessage}
            syncError={syncError}
            onSyncNow={handleSyncOpenSourceSpecies}
            onSelectForScanner={handleSelectSpeciesFromDb}
            onAddCustomOverride={handleAddCustomOverride}
            onRemoveCustomOverride={handleRemoveCustomOverride}
          />
        )}

        {activeTab === 'format' && (
          <NamingConfigPanel config={namingConfig} onChange={handleUserNamingConfigChange} />
        )}

        {activeTab === 'apk' && (
          <AndroidApkPanel
            namingConfig={namingConfig}
            onLogPvpCandidate={handleLogPvpCandidate}
          />
        )}
      </main>

      {/* Quiet Footer (Visible on all viewports for Google OAuth Homepage Privacy Link check) */}
      <footer className="border-t border-slate-200/80 bg-white mt-auto pb-16 md:pb-0">
        <div className="max-w-7xl mx-auto px-4 sm:px-6 py-4 flex flex-col gap-1.5 text-xs text-slate-500">
          <div className="flex flex-col sm:flex-row items-center justify-between gap-2">
            <div className="flex flex-wrap items-center justify-center sm:justify-start gap-x-3 gap-y-1">
              <span className="font-medium text-slate-700">PokeScale</span>
              <span aria-hidden="true">·</span>
              <a href={`${import.meta.env.BASE_URL}privacy`} className="text-slate-600 hover:text-blue-600 underline">
                Privacy Policy
              </a>
              <span aria-hidden="true">·</span>
              <a href={`${import.meta.env.BASE_URL}terms`} className="text-slate-600 hover:text-blue-600 underline">
                Terms of Service
              </a>
              <span aria-hidden="true">·</span>
              <a
                href="https://silphscopepvp.com"
                target="_blank"
                rel="noopener noreferrer"
                className="text-slate-600 hover:text-blue-600 underline"
              >
                SilphScope PvP
              </a>
              <span aria-hidden="true">·</span>
              <a
                href={`${import.meta.env.BASE_URL}pokescale-logo-120.png`}
                download="pokescale-logo-120.png"
                className="text-slate-600 hover:text-blue-600 underline"
              >
                Logo (120×120 PNG)
              </a>
            </div>
            <span className="tabular-nums">
              {speciesCatalog.length.toLocaleString()} species &amp; forms · PokeMiners + PoGoAPI +
              PokéAPI
            </span>
          </div>
          <p className="text-[11px] text-slate-400 text-center sm:text-left">
            Independent unofficial companion utility — not affiliated with, endorsed, or sponsored
            by Niantic, Nintendo, or The Pokémon Company.
          </p>
        </div>
      </footer>

      {/* Mobile Fixed Bottom Navigation (56px height + 52px header = 108px < 15% of 844px) */}
      <nav
        aria-label="Mobile navigation"
        className="md:hidden fixed bottom-0 left-0 right-0 z-40 h-14 bg-white/95 backdrop-blur-md border-t border-slate-200 grid grid-cols-6 items-center"
      >
        {navItems.map((item) => {
          const Icon = item.icon;
          const active = activeTab === item.id;
          return (
            <button
              key={item.id}
              type="button"
              data-testid={`mobile-nav-tab-${item.id}`}
              onClick={() => setActiveTab(item.id)}
              aria-current={active ? 'page' : undefined}
              className={`h-full min-h-[44px] flex flex-col items-center justify-center gap-0.5 transition-colors ${
                active ? 'text-blue-600' : 'text-slate-500'
              }`}
            >
              <Icon className="w-5 h-5" aria-hidden="true" />
              <span className="text-[10px] font-semibold leading-none whitespace-nowrap">
                {item.shortLabel}
              </span>
            </button>
          );
        })}
      </nav>
      </div>
      <OfflineIndicator />
    </div>
  );
}
