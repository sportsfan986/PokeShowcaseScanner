import React, { useEffect, useMemo, useRef, useState } from 'react';
import {
  AlertCircle,
  Camera,
  CheckCircle2,
  Link2,
  Loader2,
  RotateCcw,
  Search,
  SlidersHorizontal,
  Sparkles,
  Upload,
  X,
} from 'lucide-react';
import {
  SAMPLE_SCAN_PRESETS,
  findSpeciesByName,
  formatFormVariantLabel,
  getFormVariantsForSpecies,
} from '../data/pokemonSpecies';
import type { HudDisplayData } from '../hooks/useFloatingOverlayHud';
import type {
  NamingConfig,
  PokemonSpecies,
  SampleScanPreset,
  ScanInput,
  ScanValidationResult,
} from '../types/showcase';
import {
  computeFrameSignature,
  frameSignatureDelta,
  renderDemoMultiScrollFrames,
  renderDemoTwoStepPair,
  scanCanvasElementLocally,
  scanPokemonScreenshotLocally,
  scanPokemonVideoLocally,
} from '../utils/localScanner';
import {
  INITIAL_LINKED_SCAN_STATE,
  type LinkedScanState,
  type ScrollQueueEntry,
  applyScannedFrameToScrollQueue,
} from '../utils/scanLinker';
import {
  SIZE_CLASSES,
  calculateShowcaseScore,
  formatShowcaseNickname,
  inferSizeClassFromRatio,
  shouldShowShowcaseScore,
} from '../utils/showcase';
import { OverlayScannerDeck } from './OverlayScannerDeck';

export type CaptureMode = 'overlay' | 'screenshots' | 'manual';

interface ScannerPanelProps {
  input: ScanInput;
  speciesCatalog: PokemonSpecies[];
  namingConfig: NamingConfig;
  validation: ScanValidationResult;
  showErrors: boolean;
  captureMode: CaptureMode;
  onCaptureModeChange: (mode: CaptureMode) => void;
  scrollQueue: ScrollQueueEntry[];
  activeQueueIndex: number;
  onScrollQueueChange: (queue: ScrollQueueEntry[], activeIdx: number) => void;
  onSaveQueueToBox: (entries: ScrollQueueEntry[]) => void;
  onEnterCompactView: () => void;
  onOpenApkStudio: () => void;
  onChange: (next: ScanInput, source?: 'ocr' | 'manual' | 'sample') => void;
  onLinkedComplete?: (completedInput: ScanInput) => Promise<string | null> | string | null;
  fileInputRef: React.RefObject<HTMLInputElement | null>;
}

export function ScannerPanel({
  input,
  speciesCatalog,
  namingConfig,
  validation,
  showErrors,
  captureMode,
  onCaptureModeChange,
  scrollQueue,
  activeQueueIndex,
  onScrollQueueChange,
  onSaveQueueToBox,
  onEnterCompactView,
  onOpenApkStudio,
  onChange,
  onLinkedComplete,
  fileInputRef,
}: ScannerPanelProps) {
  const [linkState, setLinkState] = useState<LinkedScanState>(INITIAL_LINKED_SCAN_STATE);
  const [autoCopyOnLink, setAutoCopyOnLink] = useState<boolean>(() => {
    try {
      const saved = localStorage.getItem('pokescale:auto-copy-enabled');
      return saved === null ? true : saved === 'true';
    } catch {
      return true;
    }
  });
  const autoCopiedUniqueNamesRef = useRef<Set<string>>(new Set());

  const [speciesQuery, setSpeciesQuery] = useState(input.speciesName);
  const [dropdownOpen, setDropdownOpen] = useState(false);
  const [showCustomBase, setShowCustomBase] = useState(false);

  const [baselineQuery, setBaselineQuery] = useState(input.baselineSpeciesName || 'Wailord');
  const [baselineDropdownOpen, setBaselineDropdownOpen] = useState(false);

  const [previewUrl, setPreviewUrl] = useState<string | null>(null);
  const [isScanning, setIsScanning] = useState(false);
  const [scanProgress, setScanProgress] = useState<number>(0);
  const [scanStage, setScanStage] = useState<string>('');
  const [scanError, setScanError] = useState<string | null>(null);
  const [scanNotice, setScanNotice] = useState<string | null>(null);
  const [isDragging, setIsDragging] = useState(false);

  // Live screen stream state (getDisplayMedia)
  const [isLiveStreaming, setIsLiveStreaming] = useState(false);
  const [liveStatusText, setLiveStatusText] = useState<string>(
    'Share your mirrored Pokémon GO window to scan & queue every Pokémon as you scroll in real time.'
  );
  const liveVideoRef = useRef<HTMLVideoElement | null>(null);
  const liveStreamRef = useRef<MediaStream | null>(null);
  const liveTimerRef = useRef<number | null>(null);
  const liveBusyRef = useRef<boolean>(false);
  const lastLiveSigRef = useRef<Uint8Array | null>(null);

  // Up-to-date refs to avoid stale closures in sequential batches & live interval ticks
  const inputRef = useRef<ScanInput>(input);
  inputRef.current = input;
  const linkStateRef = useRef<LinkedScanState>(linkState);
  linkStateRef.current = linkState;
  const scrollQueueRef = useRef<ScrollQueueEntry[]>(scrollQueue);
  scrollQueueRef.current = scrollQueue;
  const catalogRef = useRef<PokemonSpecies[]>(speciesCatalog);
  catalogRef.current = speciesCatalog;
  const autoCopyRef = useRef<boolean>(autoCopyOnLink);
  autoCopyRef.current = autoCopyOnLink;

  const comboboxRef = useRef<HTMLDivElement>(null);
  const baselineComboboxRef = useRef<HTMLDivElement>(null);

  useEffect(() => {
    setSpeciesQuery(input.speciesName);
  }, [input.speciesName]);

  useEffect(() => {
    const handleOutside = (e: MouseEvent) => {
      if (comboboxRef.current && !comboboxRef.current.contains(e.target as Node)) {
        setDropdownOpen(false);
      }
      if (
        baselineComboboxRef.current &&
        !baselineComboboxRef.current.contains(e.target as Node)
      ) {
        setBaselineDropdownOpen(false);
      }
    };
    document.addEventListener('mousedown', handleOutside);
    return () => document.removeEventListener('mousedown', handleOutside);
  }, []);

  // Cleanup live screen stream on unmount
  useEffect(() => {
    return () => {
      stopLiveScreenScan();
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  // Support Ctrl+V / Cmd+V screenshot pasting anywhere on the Scanner view
  useEffect(() => {
    const handlePaste = (event: ClipboardEvent) => {
      const items = event.clipboardData?.items;
      if (!items) return;
      const imageFiles: File[] = [];
      for (const item of items) {
        if (item.type.startsWith('image/')) {
          const file = item.getAsFile();
          if (file) imageFiles.push(file);
        }
      }
      if (imageFiles.length > 0) {
        event.preventDefault();
        void processSelectedFiles(imageFiles);
      }
    };
    window.addEventListener('paste', handlePaste);
    return () => window.removeEventListener('paste', handlePaste);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  const filteredSpecies = useMemo(() => {
    const q = speciesQuery.trim().toLowerCase();
    if (!q) return speciesCatalog.slice(0, 12);
    const dexQuery = q.replace(/^#/, '');
    return speciesCatalog
      .filter(
        (s) =>
          s.name.toLowerCase().includes(q) ||
          String(s.dexNumber) === dexQuery
      )
      .sort((a, b) => {
        const aLow = a.name.toLowerCase();
        const bLow = b.name.toLowerCase();
        const aExact = aLow === q || String(a.dexNumber) === dexQuery ? 0 : 1;
        const bExact = bLow === q || String(b.dexNumber) === dexQuery ? 0 : 1;
        if (aExact !== bExact) return aExact - bExact;
        const aStarts = aLow.startsWith(q) ? 0 : 1;
        const bStarts = bLow.startsWith(q) ? 0 : 1;
        if (aStarts !== bStarts) return aStarts - bStarts;
        if (aLow.length !== bLow.length) return aLow.length - bLow.length;
        return a.dexNumber - b.dexNumber;
      })
      .slice(0, 12);
  }, [speciesQuery, speciesCatalog]);

  const filteredBaselineSpecies = useMemo(() => {
    const q = baselineQuery.trim().toLowerCase();
    if (!q) return speciesCatalog.slice(0, 10);
    const dexQuery = q.replace(/^#/, '');
    return speciesCatalog
      .filter(
        (s) =>
          s.name.toLowerCase().includes(q) ||
          String(s.dexNumber) === dexQuery
      )
      .sort((a, b) => {
        const aLow = a.name.toLowerCase();
        const bLow = b.name.toLowerCase();
        const aExact = aLow === q || String(a.dexNumber) === dexQuery ? 0 : 1;
        const bExact = bLow === q || String(b.dexNumber) === dexQuery ? 0 : 1;
        if (aExact !== bExact) return aExact - bExact;
        const aStarts = aLow.startsWith(q) ? 0 : 1;
        const bStarts = bLow.startsWith(q) ? 0 : 1;
        if (aStarts !== bStarts) return aStarts - bStarts;
        if (aLow.length !== bLow.length) return aLow.length - bLow.length;
        return a.dexNumber - b.dexNumber;
      })
      .slice(0, 10);
  }, [baselineQuery, speciesCatalog]);

  const matchedSpecies = useMemo(
    () => findSpeciesByName(input.speciesName, speciesCatalog),
    [input.speciesName, speciesCatalog]
  );

  const formVariants = useMemo(
    () => getFormVariantsForSpecies(input.speciesName, speciesCatalog),
    [input.speciesName, speciesCatalog]
  );

  const heightRatio =
    input.baseHeight > 0 && input.height > 0 ? input.height / input.baseHeight : 0;
  const weightRatio =
    input.baseWeight > 0 && input.weight > 0 ? input.weight / input.baseWeight : 0;

  const currentHudData = useMemo<HudDisplayData>(() => {
    const activeEntry = scrollQueue[activeQueueIndex];
    const targetInput = activeEntry ? activeEntry.input : input;
    const targetScore = activeEntry ? activeEntry.score : calculateShowcaseScore(targetInput);
    const hasKnownIvs = activeEntry
      ? activeEntry.ivStatus === 'linked'
      : linkState.statusKind !== 'awaiting-appraisal';
    const nick = formatShowcaseNickname(
      targetInput.speciesName,
      targetInput.sizeClass,
      targetScore.totalScore,
      namingConfig,
      hasKnownIvs
        ? {
            ivAttack: targetInput.ivAttack,
            ivDefense: targetInput.ivDefense,
            ivHp: targetInput.ivHp,
          }
        : null,
      {
        dualMoved: Boolean(targetInput.dualMoved),
        legacyMove: Boolean(targetInput.legacyMove),
        isShadow: Boolean(targetInput.isShadow) && !targetInput.isPurified,
        isPurified: Boolean(targetInput.isPurified),
      }
    ).text;

    const showScore = shouldShowShowcaseScore(targetInput.sizeClass, false);
    const ivLabel = activeEntry
      ? activeEntry.ivStatus === 'linked'
        ? `IVs ${targetInput.ivAttack}/${targetInput.ivDefense}/${targetInput.ivHp} (Linked)`
        : showScore
        ? `Est. IVs (${targetScore.totalScore - targetScore.ivPoints}–${
            targetScore.totalScore - targetScore.ivPoints + 50
          } pts)`
        : 'Est. IVs'
      : `IVs ${targetInput.ivAttack}/${targetInput.ivDefense}/${targetInput.ivHp}`;

    const linkBadge = isLiveStreaming
      ? 'Live Stream'
      : activeEntry
      ? activeEntry.ivStatus === 'linked'
        ? `Linked ${activeEntry.linkedHeightM?.toFixed(2) ?? targetInput.height.toFixed(2)}m`
        : 'Summary Swipe'
      : linkState.isLinked && linkState.linkedHeightM
      ? `Linked ${linkState.linkedHeightM.toFixed(2)}m`
      : 'Ready';

    const queuePositionLabel =
      scrollQueue.length > 0
        ? `#${activeQueueIndex + 1} of ${scrollQueue.length}`
        : 'Current Scan';

    return {
      nickname: nick,
      speciesName: targetInput.speciesName,
      sizeClass: targetInput.sizeClass,
      totalScore: targetScore.totalScore,
      showScore,
      heightM: targetInput.height,
      weightKg: targetInput.weight,
      ivLabel,
      linkBadge,
      queuePositionLabel,
      isLiveStreaming,
    };
  }, [scrollQueue, activeQueueIndex, input, namingConfig, isLiveStreaming, linkState]);

  function handleToggleAutoCopy(next: boolean) {
    setAutoCopyOnLink(next);
    try {
      localStorage.setItem('pokescale:auto-copy-enabled', String(next));
    } catch {
      // Ignore storage errors
    }
  }

  async function notifyIfLinkedComplete(completed: boolean, nextInput: ScanInput, baseMsg: string) {
    if (completed && autoCopyRef.current && onLinkedComplete) {
      const previewScore = calculateShowcaseScore(nextInput);
      const formatted = formatShowcaseNickname(
        nextInput.speciesName,
        nextInput.sizeClass,
        previewScore.totalScore,
        namingConfig,
        {
          ivAttack: nextInput.ivAttack,
          ivDefense: nextInput.ivDefense,
          ivHp: nextInput.ivHp,
        },
        {
          dualMoved: Boolean(nextInput.dualMoved),
          legacyMove: Boolean(nextInput.legacyMove),
          isShadow: Boolean(nextInput.isShadow) && !nextInput.isPurified,
          isPurified: Boolean(nextInput.isPurified),
        }
      ).text;
      if (formatted && !autoCopiedUniqueNamesRef.current.has(formatted)) {
        const copiedNick = await onLinkedComplete(nextInput);
        if (copiedNick) {
          autoCopiedUniqueNamesRef.current.add(copiedNick);
          setScanNotice(`${baseMsg} Auto-copied "${copiedNick}" to clipboard.`);
          return;
        }
      }
    }
    setScanNotice(baseMsg);
  }

  async function processSingleImageSource(
    fileOrDataUrl: File | string,
    stepLabel?: string
  ): Promise<void> {
    const displayUrl =
      typeof fileOrDataUrl === 'string'
        ? fileOrDataUrl
        : URL.createObjectURL(fileOrDataUrl);

    setPreviewUrl(displayUrl);
    setScanStage(stepLabel || 'Scanning screenshot locally…');

    const scanned = await scanPokemonScreenshotLocally(
      fileOrDataUrl,
      catalogRef.current,
      (pct, stage) => {
        setScanProgress(pct);
        setScanStage(stepLabel ? `${stepLabel} — ${stage}` : stage);
      }
    );

    const {
      nextLinkState,
      nextInput,
      nextQueue,
      activeQueueIndex: nextIdx,
      completedFullPokemon,
    } = applyScannedFrameToScrollQueue(
      linkStateRef.current,
      inputRef.current,
      scrollQueueRef.current,
      scanned,
      catalogRef.current,
      { previewUrl: displayUrl }
    );

    linkStateRef.current = nextLinkState;
    inputRef.current = nextInput;
    scrollQueueRef.current = nextQueue;
    setLinkState(nextLinkState);
    onScrollQueueChange(nextQueue, nextIdx);
    onChange(nextInput, 'ocr');

    if (
      completedFullPokemon &&
      !findSpeciesByName(nextInput.speciesName, catalogRef.current)
    ) {
      setShowCustomBase(true);
    }

    await notifyIfLinkedComplete(
      completedFullPokemon,
      nextInput,
      nextLinkState.statusMessage
    );
  }

  async function processSelectedFiles(files: File[]) {
    if (files.length === 0) return;
    setScanError(null);
    setScanNotice(null);
    setIsScanning(true);
    setScanProgress(6);

    try {
      for (let i = 0; i < files.length; i++) {
        const file = files[i];
        if (file.size > 150 * 1024 * 1024) {
          throw new Error(`"${file.name}" exceeds 150 MB.`);
        }

        if (file.type.startsWith('video/')) {
          setScanStage('Sampling scroll screen-recording frames locally…');
          await scanPokemonVideoLocally(
            file,
            catalogRef.current,
            (frameResult, framePreviewUrl) => {
              setPreviewUrl(framePreviewUrl);
              const {
                nextLinkState,
                nextInput,
                nextQueue,
                activeQueueIndex: nextIdx,
                completedFullPokemon,
              } = applyScannedFrameToScrollQueue(
                linkStateRef.current,
                inputRef.current,
                scrollQueueRef.current,
                frameResult,
                catalogRef.current,
                { previewUrl: framePreviewUrl }
              );
              linkStateRef.current = nextLinkState;
              inputRef.current = nextInput;
              scrollQueueRef.current = nextQueue;
              setLinkState(nextLinkState);
              onScrollQueueChange(nextQueue, nextIdx);
              onChange(nextInput, 'ocr');
              if (completedFullPokemon) {
                void notifyIfLinkedComplete(
                  true,
                  nextInput,
                  nextLinkState.statusMessage
                );
              } else {
                setScanNotice(nextLinkState.statusMessage);
              }
            },
            (pct, stage) => {
              setScanProgress(pct);
              setScanStage(stage);
            }
          );
        } else if (file.type.startsWith('image/')) {
          const prefix =
            files.length > 1 ? `Image ${i + 1}/${files.length}` : undefined;
          await processSingleImageSource(file, prefix);
        } else {
          throw new Error(
            'Unsupported file format. Choose PNG/JPEG/WebP screenshots or an MP4/MOV/WebM screen recording.'
          );
        }
      }
    } catch (err) {
      const msg =
        err instanceof Error ? err.message : 'Local scan failed on the selected media.';
      setScanError(msg);
    } finally {
      setIsScanning(false);
    }
  }

  async function startLiveScreenScan() {
    setScanError(null);
    setScanNotice(null);

    if (
      typeof navigator === 'undefined' ||
      !navigator.mediaDevices ||
      typeof navigator.mediaDevices.getDisplayMedia !== 'function'
    ) {
      setScanError(
        'This mobile browser does not expose cross-app getDisplayMedia screen capture. Use "Scan Scroll Video / Batch" + "Float HUD Over Pokémon GO" instead.'
      );
      return;
    }

    try {
      const stream = await navigator.mediaDevices.getDisplayMedia({
        video: { frameRate: { ideal: 5, max: 10 } },
        audio: false,
      });

      liveStreamRef.current = stream;
      lastLiveSigRef.current = null;
      setIsLiveStreaming(true);
      setLiveStatusText(
        'Live stream active — scroll through Pokémon GO (Summary or Summary → Appraise) to auto-queue and score each Pokémon.'
      );

      const videoTrack = stream.getVideoTracks()[0];
      if (videoTrack) {
        videoTrack.addEventListener('ended', () => {
          stopLiveScreenScan();
        });
      }

      if (liveVideoRef.current) {
        liveVideoRef.current.srcObject = stream;
        await liveVideoRef.current.play().catch(() => {});
      }

      const offscreen = document.createElement('canvas');

      liveTimerRef.current = window.setInterval(async () => {
        if (liveBusyRef.current) return;
        const videoEl = liveVideoRef.current;
        if (!videoEl || videoEl.readyState < 2 || videoEl.videoWidth === 0) return;

        liveBusyRef.current = true;
        try {
          offscreen.width = videoEl.videoWidth;
          offscreen.height = videoEl.videoHeight;
          const ctx = offscreen.getContext('2d');
          if (!ctx) return;

          ctx.drawImage(videoEl, 0, 0, offscreen.width, offscreen.height);
          const sig = computeFrameSignature(ctx, offscreen.width, offscreen.height);
          if (frameSignatureDelta(lastLiveSigRef.current, sig) < 4.0) {
            return;
          }
          lastLiveSigRef.current = sig;

          const scanned = await scanCanvasElementLocally(offscreen, catalogRef.current);
          if (scanned.height <= 0 && scanned.weight <= 0 && !scanned.ivVisible) {
            return;
          }

          const {
            nextLinkState,
            nextInput,
            nextQueue,
            activeQueueIndex: nextIdx,
            completedFullPokemon,
          } = applyScannedFrameToScrollQueue(
            linkStateRef.current,
            inputRef.current,
            scrollQueueRef.current,
            scanned,
            catalogRef.current
          );

          linkStateRef.current = nextLinkState;
          inputRef.current = nextInput;
          scrollQueueRef.current = nextQueue;
          setLinkState(nextLinkState);
          onScrollQueueChange(nextQueue, nextIdx);
          onChange(nextInput, 'ocr');
          setLiveStatusText(nextLinkState.statusMessage);

          await notifyIfLinkedComplete(
            completedFullPokemon,
            nextInput,
            nextLinkState.statusMessage
          );
        } catch {
          // Ignore transient frame errors during live stream
        } finally {
          liveBusyRef.current = false;
        }
      }, 900);
    } catch (err) {
      stopLiveScreenScan();
      const rawMsg = err instanceof Error ? err.message : '';
      if (/permission|denied|notallowed|disallowed/i.test(rawMsg)) {
        setScanError(
          'Screen capture permission was declined or blocked by an embedded preview frame. Open PokeScale in a standalone browser tab, or use Scan Scroll Video.'
        );
      } else {
        setScanError(
          rawMsg || 'Could not start live screen sharing. Try Scan Scroll Video instead.'
        );
      }
    }
  }

  function stopLiveScreenScan() {
    if (liveTimerRef.current !== null) {
      window.clearInterval(liveTimerRef.current);
      liveTimerRef.current = null;
    }
    if (liveStreamRef.current) {
      for (const track of liveStreamRef.current.getTracks()) {
        track.stop();
      }
      liveStreamRef.current = null;
    }
    if (liveVideoRef.current) {
      liveVideoRef.current.srcObject = null;
    }
    liveBusyRef.current = false;
    setIsLiveStreaming(false);
  }

  async function handleRunDemoTwoStepLink() {
    setScanError(null);
    setScanNotice(null);
    setLinkState(INITIAL_LINKED_SCAN_STATE);
    linkStateRef.current = INITIAL_LINKED_SCAN_STATE;

    const { summaryDataUrl, appraisalDataUrl } = renderDemoTwoStepPair();
    if (!summaryDataUrl || !appraisalDataUrl) return;

    setIsScanning(true);
    setScanProgress(10);
    try {
      await processSingleImageSource(summaryDataUrl, 'Step 1/2 (Summary)');
      await new Promise((r) => window.setTimeout(r, 250));
      await processSingleImageSource(appraisalDataUrl, 'Step 2/2 (Appraisal)');
    } catch (err) {
      setScanError(err instanceof Error ? err.message : 'Demo 2-step scan failed.');
    } finally {
      setIsScanning(false);
    }
  }

  async function handleRunDemoMultiScroll() {
    setScanError(null);
    setScanNotice(null);
    setLinkState(INITIAL_LINKED_SCAN_STATE);
    linkStateRef.current = INITIAL_LINKED_SCAN_STATE;
    scrollQueueRef.current = [];
    onScrollQueueChange([], 0);

    const frames = renderDemoMultiScrollFrames();
    if (frames.length === 0) return;

    setIsScanning(true);
    setScanProgress(8);
    try {
      for (let i = 0; i < frames.length; i++) {
        await processSingleImageSource(frames[i].dataUrl, `Scroll ${i + 1}/${frames.length}: ${frames[i].label}`);
      }
      setScanNotice(
        `Queued ${scrollQueueRef.current.length} scrolled Pokémon in swipe order — click "Pop Out Floating HUD" or "Copy & Next" to step through them.`
      );
    } catch (err) {
      setScanError(err instanceof Error ? err.message : 'Demo scroll scan failed.');
    } finally {
      setIsScanning(false);
    }
  }

  function handleSelectQueueIndex(idx: number) {
    const entry = scrollQueue[idx];
    if (!entry) return;
    onScrollQueueChange(scrollQueue, idx);
    onChange(entry.input, 'ocr');
    if (entry.previewUrl) {
      setPreviewUrl(entry.previewUrl);
    }
  }

  function handleClearScrollQueue() {
    scrollQueueRef.current = [];
    onScrollQueueChange([], 0);
    setLinkState(INITIAL_LINKED_SCAN_STATE);
    linkStateRef.current = INITIAL_LINKED_SCAN_STATE;
  }

  function handleResetLinkSession() {
    setLinkState(INITIAL_LINKED_SCAN_STATE);
    linkStateRef.current = INITIAL_LINKED_SCAN_STATE;
    setPreviewUrl(null);
    setScanNotice(null);
    setScanError(null);
  }

  function handleSelectSpecies(sp: PokemonSpecies) {
    setSpeciesQuery(sp.name);
    setDropdownOpen(false);
    const currentHRatio =
      input.baseHeight > 0 && input.height > 0 ? input.height / input.baseHeight : 1.65;
    const currentWRatio =
      input.baseWeight > 0 && input.weight > 0 ? input.weight / input.baseWeight : 1.95;
    onChange(
      {
        ...input,
        speciesName: sp.name,
        baseHeight: sp.baseHeight,
        baseWeight: sp.baseWeight,
        xxlMaxRatio: sp.xxlMaxRatio,
        height: Number((sp.baseHeight * currentHRatio).toFixed(2)),
        weight: Number((sp.baseWeight * currentWRatio).toFixed(2)),
      },
      'manual'
    );
  }

  function handleOverrideFormVariant(variant: PokemonSpecies) {
    setSpeciesQuery(variant.name);
    setDropdownOpen(false);
    const nextInput: ScanInput = {
      ...input,
      speciesName: variant.name,
      baseHeight: variant.baseHeight,
      baseWeight: variant.baseWeight,
      xxlMaxRatio: variant.xxlMaxRatio,
    };

    const activeEntry = scrollQueue[activeQueueIndex];
    if (activeEntry) {
      const activeBase = activeEntry.input.speciesName.split(' (')[0].trim().toLowerCase();
      const targetBase = variant.name.split(' (')[0].trim().toLowerCase();
      if (activeBase === targetBase) {
        const updatedEntryInput: ScanInput = {
          ...activeEntry.input,
          speciesName: variant.name,
          baseHeight: variant.baseHeight,
          baseWeight: variant.baseWeight,
          xxlMaxRatio: variant.xxlMaxRatio,
        };
        const updatedQueue = scrollQueue.map((entry, idx) =>
          idx === activeQueueIndex
            ? {
                ...entry,
                input: updatedEntryInput,
                score: calculateShowcaseScore(updatedEntryInput),
              }
            : entry
        );
        scrollQueueRef.current = updatedQueue;
        onScrollQueueChange(updatedQueue, activeQueueIndex);
      }
    }

    inputRef.current = nextInput;
    onChange(nextInput, 'manual');
    setScanNotice(
      `Overrode form to ${variant.name} (kept ${input.height} m · ${input.weight} kg).`
    );
  }

  function handleSelectBaselineSpecies(sp: PokemonSpecies) {
    setBaselineQuery(sp.name);
    setBaselineDropdownOpen(false);
    onChange(
      {
        ...input,
        comparisonMode: 'baseline',
        baselineSpeciesName: sp.name,
        baselineHeight: sp.baseHeight,
        baselineWeight: sp.baseWeight,
        baselineXxlMaxRatio: sp.xxlMaxRatio,
      },
      'manual'
    );
  }

  function handleHeightChange(raw: string) {
    const parsed = raw === '' ? 0 : Number(raw);
    const nextHeight = Number.isFinite(parsed) ? parsed : 0;
    const ratio = input.baseHeight > 0 ? nextHeight / input.baseHeight : 0;
    const inferredSize =
      nextHeight > 0
        ? inferSizeClassFromRatio(ratio, matchedSpecies?.xxlThresholdRatio)
        : input.sizeClass;
    onChange(
      {
        ...input,
        height: nextHeight,
        sizeClass: inferredSize,
      },
      'manual'
    );
  }

  function handleWeightChange(raw: string) {
    const parsed = raw === '' ? 0 : Number(raw);
    onChange(
      {
        ...input,
        weight: Number.isFinite(parsed) ? parsed : 0,
      },
      'manual'
    );
  }

  function applySamplePreset(preset: SampleScanPreset) {
    setScanError(null);
    setScanNotice(`Loaded sample scan: ${preset.label} (${preset.summary}).`);
    setPreviewUrl(null);
    setLinkState(INITIAL_LINKED_SCAN_STATE);
    linkStateRef.current = INITIAL_LINKED_SCAN_STATE;
    onChange(
      {
        ...preset.input,
        comparisonMode: input.comparisonMode ?? 'species',
        baselineSpeciesName: input.baselineSpeciesName,
        baselineHeight: input.baselineHeight,
        baselineWeight: input.baselineWeight,
        baselineXxlMaxRatio: input.baselineXxlMaxRatio,
      },
      'sample'
    );
  }

  function setIvPreset(val: number) {
    onChange(
      {
        ...input,
        ivAttack: val,
        ivDefense: val,
        ivHp: val,
      },
      'manual'
    );
  }

  function applyWhatIfScenario(
    scenario: 'min-xxl' | 'avg-xxl' | 'max-xxl-hundo' | 'max-normal'
  ) {
    const baseH = input.baseHeight > 0 ? input.baseHeight : 1;
    const baseW = input.baseWeight > 0 ? input.baseWeight : 10;
    const k = input.xxlMaxRatio ?? matchedSpecies?.xxlMaxRatio ?? 1.75;
    const midRatio = (1.5 + k) / 2;

    if (scenario === 'min-xxl') {
      onChange(
        {
          ...input,
          height: Number((baseH * 1.5).toFixed(2)),
          weight: Number((baseW * 1.5).toFixed(2)),
          sizeClass: 'XXL',
        },
        'manual'
      );
      return;
    }

    if (scenario === 'avg-xxl') {
      onChange(
        {
          ...input,
          height: Number((baseH * midRatio).toFixed(2)),
          weight: Number((baseW * (midRatio + 0.25)).toFixed(2)),
          sizeClass: 'XXL',
        },
        'manual'
      );
      return;
    }

    if (scenario === 'max-xxl-hundo') {
      onChange(
        {
          ...input,
          height: Number((baseH * k).toFixed(3)),
          weight: Number((baseW * (k + 0.5)).toFixed(3)),
          sizeClass: 'XXL',
          ivAttack: 15,
          ivDefense: 15,
          ivHp: 15,
        },
        'manual'
      );
      return;
    }

    onChange(
      {
        ...input,
        height: Number((baseH * 1.49).toFixed(2)),
        weight: Number((baseW * 1.49).toFixed(2)),
        sizeClass: 'Normal',
      },
      'manual'
    );
  }

  const nextActionButtonLabel =
    linkState.statusKind === 'awaiting-appraisal'
      ? 'Scan Step 2 (Appraisal)'
      : linkState.statusKind === 'awaiting-summary'
      ? 'Scan Step 1 (Summary)'
      : 'Choose Screenshots or Scroll Video';

  const ivRows: Array<{
    key: 'ivAttack' | 'ivDefense' | 'ivHp';
    label: string;
    value: number;
  }> = [
    { key: 'ivAttack', label: 'Attack', value: input.ivAttack },
    { key: 'ivDefense', label: 'Defense', value: input.ivDefense },
    { key: 'ivHp', label: 'HP', value: input.ivHp },
  ];

  return (
    <section
      aria-label="Pokémon Scanner and Measurements"
      className="flex-1 bg-white border border-slate-200 rounded-2xl p-6 flex flex-col gap-6"
    >
      {/* Overlay & Multi-Pokémon Scroll + 2-Step Height-Linked Scanner */}
      <div className="flex flex-col gap-3.5">
        <div className="flex flex-wrap items-start justify-between gap-3">
          <div>
            <h2 className="text-lg font-bold text-slate-900 tracking-tight">
              {captureMode === 'manual'
                ? 'Manual & "What-If" Showcase Calculator'
                : 'Overlay HUD & Multi-Pokémon Scroll Scanner'}
            </h2>
            <p className="text-sm text-slate-500">
              {captureMode === 'manual'
                ? 'Test hypothetical heights, weights, IV spreads, or Type Showcase baselines across all 1,148 species.'
                : 'Queue multiple Pokémon as you scroll, ignore sprite-occluded CP, mask Appraisal height, and start a fresh scan whenever a new weight is detected.'}
            </p>
          </div>

          {/* Capture Mode Segmented Control */}
          <div
            role="group"
            aria-label="Scan capture mode"
            className="inline-flex flex-wrap items-center gap-1 p-1 bg-slate-100 rounded-lg shrink-0"
          >
            <button
              type="button"
              aria-pressed={captureMode === 'overlay'}
              onClick={() => onCaptureModeChange('overlay')}
              className={`px-3 py-1.5 text-xs font-semibold rounded-md transition-colors whitespace-nowrap ${
                captureMode === 'overlay'
                  ? 'bg-white text-slate-900 shadow-xs'
                  : 'text-slate-600 hover:text-slate-900'
              }`}
            >
              Overlay &amp; Scroll
            </button>
            <button
              type="button"
              aria-pressed={captureMode === 'screenshots'}
              onClick={() => {
                if (isLiveStreaming) stopLiveScreenScan();
                onCaptureModeChange('screenshots');
              }}
              className={`px-3 py-1.5 text-xs font-semibold rounded-md transition-colors whitespace-nowrap ${
                captureMode === 'screenshots'
                  ? 'bg-white text-slate-900 shadow-xs'
                  : 'text-slate-600 hover:text-slate-900'
              }`}
            >
              2-Step Screenshots
            </button>
            <button
              type="button"
              aria-pressed={captureMode === 'manual'}
              onClick={() => {
                if (isLiveStreaming) stopLiveScreenScan();
                onCaptureModeChange('manual');
              }}
              className={`px-3 py-1.5 text-xs font-semibold rounded-md transition-colors whitespace-nowrap ${
                captureMode === 'manual'
                  ? 'bg-white text-slate-900 shadow-xs'
                  : 'text-slate-600 hover:text-slate-900'
              }`}
            >
              Manual / What-If
            </button>
          </div>
        </div>

        <input
          ref={fileInputRef}
          type="file"
          multiple
          accept="image/png,image/jpeg,image/webp,video/mp4,video/quicktime,video/webm"
          tabIndex={-1}
          aria-hidden="true"
          className="hidden"
          onChange={(e) => {
            const selected = e.target.files ? Array.from(e.target.files) : [];
            if (selected.length > 0) {
              void processSelectedFiles(selected);
            }
            e.target.value = '';
          }}
        />

        {captureMode !== 'manual' && (
          <>
        {/* 2-Step Height-Link Status Tracker */}
        <div
          data-testid="two-step-link-tracker"
          className="rounded-xl border border-slate-200 bg-slate-50/70 grid grid-cols-1 sm:grid-cols-3 divide-y sm:divide-y-0 sm:divide-x divide-slate-200 text-xs"
        >
          {/* Step 1: Summary */}
          <div className="p-3 flex flex-col gap-0.5">
            <div className="flex items-center justify-between gap-2">
              <span className="font-semibold text-slate-800">1. Summary Screen</span>
              {linkState.summaryStep && (
                <CheckCircle2 className="w-3.5 h-3.5 text-emerald-600 shrink-0" aria-hidden="true" />
              )}
            </div>
            <span className="font-mono text-slate-600 tabular-nums truncate">
              {linkState.summaryStep
                ? `${linkState.summaryStep.height.toFixed(2)} m · ${linkState.summaryStep.weight.toFixed(
                    2
                  )} kg · ${linkState.summaryStep.sizeClass}`
                : 'Height + Weight + XXL'}
            </span>
          </div>

          {/* Weight + Secondary CP Link Bridge */}
          <div className="p-3 flex flex-col gap-0.5">
            <div className="flex items-center justify-between gap-2">
              <span className="font-semibold text-slate-800">Weight + CP Link</span>
              <Link2
                className={`w-3.5 h-3.5 shrink-0 ${
                  linkState.isLinked ? 'text-emerald-600' : 'text-slate-400'
                }`}
                aria-hidden="true"
              />
            </div>
            <span
              className={`font-mono tabular-nums truncate ${
                linkState.isLinked
                  ? 'text-emerald-700 font-semibold'
                  : linkState.summaryStep || linkState.appraisalStep
                  ? 'text-blue-700 font-medium'
                  : 'text-slate-500'
              }`}
            >
              {linkState.isLinked && linkState.summaryStep
                ? linkState.appraisalStep &&
                  (!linkState.appraisalStep.weight ||
                    Math.abs(linkState.summaryStep.weight - linkState.appraisalStep.weight) > 0.05) &&
                  linkState.summaryStep.cp &&
                  linkState.summaryStep.cp === linkState.appraisalStep.cp
                  ? `Linked CP ${linkState.summaryStep.cp} ✓`
                  : `Linked ${linkState.summaryStep.weight.toFixed(2)} kg ✓`
                : linkState.summaryStep
                ? `Waiting (${linkState.summaryStep.weight.toFixed(2)} kg${
                    linkState.summaryStep.cp ? ` · CP ${linkState.summaryStep.cp}` : ''
                  })`
                : linkState.appraisalStep && linkState.appraisalStep.weight > 0
                ? `Waiting (${linkState.appraisalStep.weight.toFixed(2)} kg)`
                : linkState.appraisalStep && linkState.appraisalStep.cp
                ? `Waiting (CP ${linkState.appraisalStep.cp})`
                : 'Primary weight · CP fallback'}
            </span>
          </div>

          {/* Step 2: Appraisal */}
          <div className="p-3 flex flex-col gap-0.5">
            <div className="flex items-center justify-between gap-2">
              <span className="font-semibold text-slate-800">2. Appraisal Screen</span>
              {linkState.appraisalStep && (
                <CheckCircle2 className="w-3.5 h-3.5 text-emerald-600 shrink-0" aria-hidden="true" />
              )}
            </div>
            <span className="font-mono text-slate-600 tabular-nums truncate">
              {linkState.appraisalStep
                ? `IVs ${linkState.appraisalStep.ivAttack}/${linkState.appraisalStep.ivDefense}/${linkState.appraisalStep.ivHp} · Height Masked`
                : 'IV Bars · Height Masked'}
            </span>
          </div>
        </div>

        <video
          ref={liveVideoRef}
          muted
          playsInline
          className={`w-full max-h-48 rounded-lg bg-slate-900 object-contain ${
            isLiveStreaming && captureMode === 'overlay' ? 'block' : 'hidden'
          }`}
        />

        {isScanning && captureMode === 'overlay' && (
          <div className="rounded-xl border border-blue-200 bg-blue-50/70 px-4 py-3 flex items-center gap-3">
            <Loader2 className="w-4 h-4 text-blue-600 animate-spin shrink-0" aria-hidden="true" />
            <div className="min-w-0 flex-1">
              <p className="text-xs font-semibold text-slate-900 truncate">
                {scanStage || 'Scanning scroll frames locally…'}
              </p>
              <div className="mt-1.5 w-full h-1.5 rounded-full bg-blue-100 overflow-hidden">
                <div
                  className="h-full bg-blue-600 transition-all duration-150"
                  style={{ width: `${scanProgress}%` }}
                />
              </div>
            </div>
          </div>
        )}

        {captureMode === 'overlay' ? (
          <OverlayScannerDeck
            scrollQueue={scrollQueue}
            activeQueueIndex={activeQueueIndex}
            onSelectQueueIndex={handleSelectQueueIndex}
            onClearQueue={handleClearScrollQueue}
            onSaveQueueToBox={() => onSaveQueueToBox(scrollQueue)}
            namingConfig={namingConfig}
            currentHudData={currentHudData}
            isLiveStreaming={isLiveStreaming}
            liveStatusText={liveStatusText}
            isScanning={isScanning}
            onStartLiveStream={startLiveScreenScan}
            onStopLiveStream={stopLiveScreenScan}
            onPickScrollMedia={() => fileInputRef.current?.click()}
            onRunDemoScroll={handleRunDemoMultiScroll}
            onEnterCompactView={onEnterCompactView}
            onOpenApkStudio={onOpenApkStudio}
          />
        ) : (
          <div
            onDragOver={(e) => {
              e.preventDefault();
              setIsDragging(true);
            }}
            onDragLeave={() => setIsDragging(false)}
            onDrop={(e) => {
              e.preventDefault();
              setIsDragging(false);
              const dropped = e.dataTransfer.files ? Array.from(e.dataTransfer.files) : [];
              if (dropped.length > 0) {
                void processSelectedFiles(dropped);
              }
            }}
            className={`relative rounded-xl border border-dashed transition-colors ${
              isDragging
                ? 'border-blue-600 bg-blue-50/60'
                : 'border-slate-300 bg-slate-50/70 hover:border-slate-400'
            }`}
          >
            {previewUrl ? (
              <div className="p-4 flex items-center gap-4">
                <div className="relative w-20 h-28 rounded-lg overflow-hidden bg-slate-900 shrink-0 border border-slate-200">
                  <img
                    src={previewUrl}
                    alt="Scanned Pokémon GO frame preview"
                    className="w-full h-full object-cover"
                  />
                  {isScanning && (
                    <div className="absolute inset-0 bg-slate-900/60 flex items-center justify-center">
                      <Loader2 className="w-5 h-5 text-white animate-spin" aria-hidden="true" />
                    </div>
                  )}
                </div>
                <div className="min-w-0 flex-1">
                  <p className="text-sm font-semibold text-slate-900">
                    {isScanning
                      ? scanStage || 'Scanning locally…'
                      : linkState.isLinked
                      ? 'Step 1 + Step 2 Linked'
                      : linkState.statusKind === 'awaiting-appraisal'
                      ? 'Step 1 Ready — Waiting for Appraisal Scan'
                      : 'Step 2 Ready — Waiting for Summary Scan'}
                  </p>
                  {isScanning ? (
                    <div className="mt-2 w-full max-w-xs h-2 rounded-full bg-slate-200 overflow-hidden">
                      <div
                        className="h-full bg-blue-600 transition-all duration-150"
                        style={{ width: `${scanProgress}%` }}
                      />
                    </div>
                  ) : (
                    <p className="text-xs text-slate-500 mt-1">
                      {linkState.isLinked
                        ? 'Scan your next Pokémon Summary (new weight resets cached scan immediately).'
                        : 'Select the second screenshot (or paste via Ctrl+V) to auto-link via Weight.'}
                    </p>
                  )}
                  <div className="mt-3 flex flex-wrap items-center gap-2">
                    <button
                      type="button"
                      disabled={isScanning}
                      onClick={() => fileInputRef.current?.click()}
                      className="inline-flex items-center gap-1.5 px-3 py-1.5 min-h-[36px] text-xs font-semibold text-white bg-blue-600 hover:bg-blue-700 rounded-lg transition-colors disabled:opacity-50 whitespace-nowrap"
                    >
                      <Upload className="w-3.5 h-3.5" aria-hidden="true" />
                      {nextActionButtonLabel}
                    </button>
                    <button
                      type="button"
                      disabled={isScanning}
                      onClick={handleResetLinkSession}
                      className="inline-flex items-center gap-1 px-2.5 py-1.5 min-h-[36px] text-xs font-medium text-slate-600 hover:text-slate-900 bg-white border border-slate-200 rounded-lg transition-colors whitespace-nowrap"
                    >
                      <X className="w-3.5 h-3.5" aria-hidden="true" />
                      Reset Link
                    </button>
                  </div>
                </div>
              </div>
            ) : (
              <button
                type="button"
                onClick={() => fileInputRef.current?.click()}
                className="w-full px-5 py-5 flex flex-col sm:flex-row items-center justify-between gap-4 text-left focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-blue-600 rounded-xl"
              >
                <div className="flex items-center gap-3.5">
                  <div className="w-11 h-11 rounded-xl bg-white border border-slate-200 flex items-center justify-center text-blue-600 shrink-0">
                    <Camera className="w-5 h-5" aria-hidden="true" />
                  </div>
                  <div>
                    <span className="block text-sm font-semibold text-slate-900">
                      Select Summary + Appraisal screenshots (or a screen-recording clip)
                    </span>
                    <span className="block text-xs text-slate-500 mt-0.5">
                      Pick 1 by 1, select both screenshots together, or drop an MP4/MOV clip — links
                      automatically by height
                    </span>
                  </div>
                </div>
                <span className="px-3.5 py-2 text-xs font-semibold text-blue-700 bg-blue-50 rounded-lg whitespace-nowrap shrink-0">
                  {nextActionButtonLabel}
                </span>
              </button>
            )}
          </div>
        )}

        {/* Clipboard Auto-Copy Toggle (ToS-Safe, Read-Only) */}
        <div className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-slate-200 bg-slate-50/80 px-3.5 py-2.5 text-xs">
          <div className="min-w-0">
            <span className="font-semibold text-slate-900">Auto-Copy to Clipboard</span>
            <span className="text-slate-500 ml-2">
              {autoCopyOnLink
                ? `ON · Copies linked nickname (${
                    namingConfig.appendHexIvs !== false ? 'X####NameHEX / 4*' : 'X####Name'
                  }) to clipboard`
                : 'OFF · Manual copy button only'}
            </span>
          </div>
          <button
            type="button"
            role="switch"
            aria-checked={autoCopyOnLink}
            aria-label="Toggle Auto-Copy to Clipboard"
            onClick={() => handleToggleAutoCopy(!autoCopyOnLink)}
            className={`px-3 py-1.5 min-h-[32px] rounded-lg text-xs font-semibold transition-colors whitespace-nowrap ${
              autoCopyOnLink
                ? 'bg-emerald-600 hover:bg-emerald-500 text-white'
                : 'bg-slate-200 hover:bg-slate-300 text-slate-700'
            }`}
          >
            {autoCopyOnLink ? 'Auto-Copy: ON' : 'Auto-Copy: OFF'}
          </button>
        </div>

        {scanError && (
          <div
            role="alert"
            className="flex items-start gap-2.5 p-3 rounded-xl bg-rose-50 border border-rose-200 text-rose-800 text-xs"
          >
            <AlertCircle className="w-4 h-4 text-rose-600 shrink-0 mt-0.5" aria-hidden="true" />
            <span>{scanError}</span>
          </div>
        )}

        {scanNotice && !scanError && (
          <div
            role="status"
            className="flex items-start gap-2.5 p-3 rounded-xl bg-emerald-50 border border-emerald-200 text-emerald-900 text-xs"
          >
            <CheckCircle2 className="w-4 h-4 text-emerald-600 shrink-0 mt-0.5" aria-hidden="true" />
            <span>{scanNotice}</span>
          </div>
        )}

        {/* Quick Sample Scans + Live 2-Step Height-Link OCR Demo */}
        <div className="flex flex-wrap items-center gap-2 pt-0.5">
          <span className="text-xs font-medium text-slate-500 mr-1">Presets:</span>
          {SAMPLE_SCAN_PRESETS.map((preset) => {
            const active =
              input.speciesName === preset.input.speciesName &&
              input.height === preset.input.height &&
              input.weight === preset.input.weight;
            return (
              <button
                key={preset.id}
                type="button"
                onClick={() => applySamplePreset(preset)}
                className={`px-3 py-1.5 min-h-[36px] text-xs font-medium rounded-lg border transition-colors whitespace-nowrap shrink-0 ${
                  active
                    ? 'bg-slate-900 text-white border-slate-900'
                    : 'bg-white text-slate-700 border-slate-200 hover:border-slate-300 hover:bg-slate-50'
                }`}
              >
                {preset.label}
              </button>
            );
          })}
          <button
            type="button"
            disabled={isScanning}
            onClick={() => void handleRunDemoTwoStepLink()}
            className="inline-flex items-center gap-1.5 px-3 py-1.5 min-h-[36px] text-xs font-semibold text-blue-700 bg-blue-50 hover:bg-blue-100 border border-blue-200 rounded-lg transition-colors whitespace-nowrap shrink-0 disabled:opacity-50"
          >
            <Sparkles className="w-3.5 h-3.5" aria-hidden="true" />
            Demo 2-Step Link
          </button>
        </div>
          </>
        )}
      </div>

      <hr className="border-slate-200/80" />

      {/* Precision Measurement Inputs */}
      <div className="flex flex-col gap-5">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <h3 className="text-base font-bold text-slate-900">Measurements &amp; IV Appraisal</h3>

          <div className="flex items-center gap-3">
            {/* Single-Species vs Category Baseline Showcase Mode */}
            <div
              role="group"
              aria-label="Showcase Normalization Mode"
              className="inline-flex items-center gap-1 p-1 bg-slate-100 rounded-lg"
            >
              <button
                type="button"
                aria-pressed={(input.comparisonMode ?? 'species') === 'species'}
                onClick={() => onChange({ ...input, comparisonMode: 'species' }, 'manual')}
                className={`px-2.5 py-1 text-xs font-semibold rounded-md transition-colors whitespace-nowrap ${
                  (input.comparisonMode ?? 'species') === 'species'
                    ? 'bg-white text-slate-900 shadow-xs'
                    : 'text-slate-600 hover:text-slate-900'
                }`}
              >
                Single Species
              </button>
              <button
                type="button"
                aria-pressed={input.comparisonMode === 'baseline'}
                onClick={() => {
                  const defaultRef =
                    findSpeciesByName(input.baselineSpeciesName || 'Wailord', speciesCatalog) ??
                    speciesCatalog[0];
                  onChange(
                    {
                      ...input,
                      comparisonMode: 'baseline',
                      baselineSpeciesName: defaultRef?.name ?? 'Wailord',
                      baselineHeight: defaultRef?.baseHeight ?? 14.5,
                      baselineWeight: defaultRef?.baseWeight ?? 398,
                      baselineXxlMaxRatio: defaultRef?.xxlMaxRatio ?? 2.0,
                    },
                    'manual'
                  );
                }}
                className={`px-2.5 py-1 text-xs font-semibold rounded-md transition-colors whitespace-nowrap ${
                  input.comparisonMode === 'baseline'
                    ? 'bg-white text-slate-900 shadow-xs'
                    : 'text-slate-600 hover:text-slate-900'
                }`}
              >
                Type / Baseline
              </button>
            </div>

            <button
              type="button"
              onClick={() => setShowCustomBase((prev) => !prev)}
              className="inline-flex items-center gap-1.5 text-xs font-medium text-slate-600 hover:text-slate-900 transition-colors whitespace-nowrap shrink-0"
            >
              <SlidersHorizontal className="w-3.5 h-3.5" aria-hidden="true" />
              {showCustomBase ? 'Hide Base' : 'Edit Base'}
            </button>
          </div>
        </div>

        {/* Category Baseline Species Selector when in Type / Baseline Mode */}
        {input.comparisonMode === 'baseline' && (
          <div
            ref={baselineComboboxRef}
            className="p-3.5 rounded-xl bg-blue-50/50 border border-blue-200/80 relative"
          >
            <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-2 mb-1.5">
              <label
                htmlFor="baseline-species-input"
                className="text-xs font-semibold text-slate-800"
              >
                Category Reference Baseline Species
              </label>
              <span className="text-xs font-mono text-slate-600 tabular-nums">
                Ref: {input.baselineHeight ?? 14.5} m · {input.baselineWeight ?? 398} kg ·{' '}
                {(input.baselineXxlMaxRatio ?? 2.0).toFixed(2)}× XXL
              </span>
            </div>
            <input
              id="baseline-species-input"
              type="text"
              value={baselineQuery}
              onFocus={() => setBaselineDropdownOpen(true)}
              onChange={(e) => {
                setBaselineQuery(e.target.value);
                setBaselineDropdownOpen(true);
              }}
              placeholder="Choose reference species for Type Showcase (e.g. Wailord, Onix)"
              className="w-full h-10 px-3 text-sm font-medium bg-white border border-slate-300 rounded-lg focus:outline-none focus:border-blue-600"
            />
            {baselineDropdownOpen && filteredBaselineSpecies.length > 0 && (
              <ul
                role="listbox"
                aria-label="Reference baseline species"
                className="absolute left-3.5 right-3.5 z-20 mt-1 max-h-52 overflow-y-auto bg-white border border-slate-200 rounded-xl shadow-lg py-1"
              >
                {filteredBaselineSpecies.map((sp) => (
                  <li key={`base-${sp.id}`}>
                    <button
                      type="button"
                      onClick={() => handleSelectBaselineSpecies(sp)}
                      className="w-full px-3 py-2 text-left flex items-center justify-between gap-2 hover:bg-slate-50"
                    >
                      <span className="text-sm font-medium text-slate-900">{sp.name}</span>
                      <span className="text-xs font-mono text-slate-500 tabular-nums">
                        {sp.baseHeight}m · {sp.baseWeight}kg
                      </span>
                    </button>
                  </li>
                ))}
              </ul>
            )}
          </div>
        )}

        {/* Species Combobox + Size Class */}
        <div className="grid grid-cols-1 md:grid-cols-12 gap-4 items-start">
          <div ref={comboboxRef} className="md:col-span-6 relative">
            <label
              htmlFor="species-input"
              className="block text-xs font-semibold text-slate-700 mb-1.5"
            >
              Pokémon Species ({speciesCatalog.length.toLocaleString()} in local DB)
            </label>
            <div className="relative">
              <Search
                className="w-4 h-4 text-slate-400 absolute left-3 top-1/2 -translate-y-1/2 pointer-events-none"
                aria-hidden="true"
              />
              <input
                id="species-input"
                type="text"
                value={speciesQuery}
                autoComplete="off"
                placeholder="Search 1,148+ species & forms"
                onFocus={() => setDropdownOpen(true)}
                onChange={(e) => {
                  const val = e.target.value;
                  setSpeciesQuery(val);
                  setDropdownOpen(true);
                  const exact = speciesCatalog.find(
                    (s) => s.name.toLowerCase() === val.trim().toLowerCase()
                  );
                  onChange(
                    {
                      ...input,
                      speciesName: val,
                      baseHeight: exact ? exact.baseHeight : input.baseHeight,
                      baseWeight: exact ? exact.baseWeight : input.baseWeight,
                      xxlMaxRatio: exact ? exact.xxlMaxRatio : input.xxlMaxRatio,
                    },
                    'manual'
                  );
                }}
                aria-invalid={showErrors && Boolean(validation.errors.speciesName)}
                className={`w-full h-11 pl-9 pr-3 text-sm font-medium text-slate-900 bg-white border rounded-xl focus:outline-none focus:ring-2 focus:ring-blue-600/20 focus:border-blue-600 ${
                  showErrors && validation.errors.speciesName
                    ? 'border-rose-500'
                    : 'border-slate-300'
                }`}
              />
            </div>

            {dropdownOpen && filteredSpecies.length > 0 && (
              <ul
                role="listbox"
                aria-label="Matching Pokémon species"
                className="absolute z-20 mt-1.5 w-full max-h-60 overflow-y-auto bg-white border border-slate-200 rounded-xl shadow-lg py-1"
              >
                {filteredSpecies.map((species) => (
                  <li key={species.id}>
                    <button
                      type="button"
                      onClick={() => handleSelectSpecies(species)}
                      className="w-full px-3.5 py-2.5 text-left flex items-center justify-between gap-2 hover:bg-slate-50 transition-colors"
                    >
                      <span className="text-sm font-medium text-slate-900 truncate">
                        <span className="text-xs font-mono text-slate-400 mr-2 tabular-nums">
                          #{String(species.dexNumber).padStart(4, '0')}
                        </span>
                        {species.name}
                      </span>
                      <span className="text-xs font-mono text-slate-500 tabular-nums shrink-0">
                        {species.baseHeight}m · {species.baseWeight}kg ·{' '}
                        {(species.xxlMaxRatio ?? 1.75).toFixed(2)}×
                      </span>
                    </button>
                  </li>
                ))}
              </ul>
            )}

            {formVariants.length > 1 && (
              <div
                role="group"
                aria-label="Form Override"
                className="mt-2 flex flex-wrap items-center gap-1.5 rounded-xl border border-slate-200 bg-slate-50/90 px-2.5 py-1.5"
              >
                <span className="text-[11px] font-semibold text-slate-600 mr-0.5">
                  Form:
                </span>
                {formVariants.map((variant) => {
                  const isCurrentForm =
                    variant.name.toLowerCase() === input.speciesName.trim().toLowerCase() ||
                    (!input.speciesName.includes('(') && !variant.name.includes('('));
                  const label = formatFormVariantLabel(variant.name);
                  return (
                    <button
                      key={variant.id}
                      type="button"
                      aria-pressed={isCurrentForm}
                      onClick={() => handleOverrideFormVariant(variant)}
                      className={`px-2.5 py-1 min-h-[28px] rounded-lg text-xs font-semibold transition-colors whitespace-nowrap ${
                        isCurrentForm
                          ? 'bg-blue-600 text-white shadow-xs'
                          : 'bg-white text-slate-700 hover:text-slate-900 border border-slate-200 hover:bg-slate-100'
                      }`}
                    >
                      {label}
                    </button>
                  );
                })}
              </div>
            )}

            <p className="text-xs text-slate-500 mt-1.5 font-mono tabular-nums">
              {matchedSpecies
                ? `Dex #${String(matchedSpecies.dexNumber).padStart(4, '0')} · Base ${input.baseHeight} m · ${input.baseWeight} kg · XXL max ${(input.xxlMaxRatio ?? matchedSpecies.xxlMaxRatio ?? 1.75).toFixed(2)}×`
                : `Custom species · Base ${input.baseHeight} m · ${input.baseWeight} kg · XXL max ${(input.xxlMaxRatio ?? 1.75).toFixed(2)}×`}
            </p>
            {showErrors && validation.errors.speciesName && (
              <p className="text-xs text-rose-600 mt-1" role="alert">
                {validation.errors.speciesName}
              </p>
            )}
          </div>

          <div className="md:col-span-6">
            <span className="block text-xs font-semibold text-slate-700 mb-1.5">
              Size Classification
            </span>
            <div
              role="group"
              aria-label="Pokémon Size Class"
              className="grid grid-cols-5 gap-1 p-1 bg-slate-100 rounded-xl h-11"
            >
              {SIZE_CLASSES.map((size) => {
                const isActive = input.sizeClass === size;
                const isXxl = size === 'XXL';
                return (
                  <button
                    key={size}
                    type="button"
                    aria-pressed={isActive}
                    onClick={() => onChange({ ...input, sizeClass: size }, 'manual')}
                    className={`h-full rounded-lg text-xs font-semibold transition-all whitespace-nowrap ${
                      isActive
                        ? isXxl
                           ? 'bg-amber-500 text-white shadow-xs'
                           : 'bg-white text-slate-900 shadow-xs'
                        : 'text-slate-600 hover:text-slate-900'
                    }`}
                  >
                    {size}
                  </button>
                );
              })}
            </div>
            <p className="text-xs text-slate-500 mt-1.5">
              {input.sizeClass === 'XXL'
                ? 'XXL active: adds +178 showcase bonus points.'
                : 'Non-XXL size: no +178 XXL showcase bonus.'}
            </p>
          </div>
        </div>

        {/* 1-Tap "What-If" Scenario Quick-Fill Bar */}
        <div
          role="group"
          aria-label="What-If size scenarios"
          className="flex flex-wrap items-center justify-between gap-2 rounded-xl border border-slate-200/90 bg-slate-50/75 px-3.5 py-2.5"
        >
          <span className="text-xs font-semibold text-slate-700 whitespace-nowrap">
            What-If Quick Fill:
          </span>
          <div className="flex flex-wrap items-center gap-1.5">
            <button
              type="button"
              onClick={() => applyWhatIfScenario('min-xxl')}
              className="px-2.5 py-1.5 min-h-[34px] text-xs font-medium text-slate-700 hover:text-slate-900 bg-white hover:bg-slate-100 border border-slate-200 rounded-lg transition-colors whitespace-nowrap shrink-0"
            >
              Min XXL (1.50×)
            </button>
            <button
              type="button"
              onClick={() => applyWhatIfScenario('avg-xxl')}
              className="px-2.5 py-1.5 min-h-[34px] text-xs font-medium text-slate-700 hover:text-slate-900 bg-white hover:bg-slate-100 border border-slate-200 rounded-lg transition-colors whitespace-nowrap shrink-0"
            >
              Typical XXL ({(((1.5 + (input.xxlMaxRatio ?? matchedSpecies?.xxlMaxRatio ?? 1.75)) / 2)).toFixed(2)}×)
            </button>
            <button
              type="button"
              onClick={() => applyWhatIfScenario('max-xxl-hundo')}
              className="px-2.5 py-1.5 min-h-[34px] text-xs font-semibold text-amber-900 bg-amber-50 hover:bg-amber-100 border border-amber-200 rounded-lg transition-colors whitespace-nowrap shrink-0"
            >
              Max XXL + 100% ({(input.xxlMaxRatio ?? matchedSpecies?.xxlMaxRatio ?? 1.75).toFixed(2)}×)
            </button>
            <button
              type="button"
              onClick={() => applyWhatIfScenario('max-normal')}
              className="px-2.5 py-1.5 min-h-[34px] text-xs font-medium text-slate-700 hover:text-slate-900 bg-white hover:bg-slate-100 border border-slate-200 rounded-lg transition-colors whitespace-nowrap shrink-0"
            >
              Max Normal (1.49×)
            </button>
          </div>
        </div>

        {/* Optional Pokédex Base Override */}
        {showCustomBase && (
          <div className="grid grid-cols-1 sm:grid-cols-3 gap-4 p-4 rounded-xl bg-slate-50 border border-slate-200">
            <div>
              <label
                htmlFor="base-height-input"
                className="block text-xs font-semibold text-slate-700 mb-1"
              >
                Pokédex Base Height (m)
              </label>
              <input
                id="base-height-input"
                type="number"
                step="0.01"
                min="0.01"
                value={input.baseHeight || ''}
                onChange={(e) =>
                  onChange({ ...input, baseHeight: Number(e.target.value) || 0 }, 'manual')
                }
                className="w-full h-10 px-3 text-sm font-mono tabular-nums bg-white border border-slate-300 rounded-lg focus:outline-none focus:border-blue-600"
              />
            </div>
            <div>
              <label
                htmlFor="base-weight-input"
                className="block text-xs font-semibold text-slate-700 mb-1"
              >
                Pokédex Base Weight (kg)
              </label>
              <input
                id="base-weight-input"
                type="number"
                step="0.1"
                min="0.01"
                value={input.baseWeight || ''}
                onChange={(e) =>
                  onChange({ ...input, baseWeight: Number(e.target.value) || 0 }, 'manual')
                }
                className="w-full h-10 px-3 text-sm font-mono tabular-nums bg-white border border-slate-300 rounded-lg focus:outline-none focus:border-blue-600"
              />
            </div>
            <div>
              <label
                htmlFor="xxl-max-ratio-input"
                className="block text-xs font-semibold text-slate-700 mb-1"
              >
                XXL Ceiling Factor (k)
              </label>
              <input
                id="xxl-max-ratio-input"
                type="number"
                step="0.05"
                min="1.1"
                max="3.0"
                value={input.xxlMaxRatio ?? 1.75}
                onChange={(e) =>
                  onChange({ ...input, xxlMaxRatio: Number(e.target.value) || 1.75 }, 'manual')
                }
                className="w-full h-10 px-3 text-sm font-mono tabular-nums bg-white border border-slate-300 rounded-lg focus:outline-none focus:border-blue-600"
              />
            </div>
          </div>
        )}

        {/* Height & Weight Measurements */}
        <div className="grid grid-cols-1 sm:grid-cols-2 gap-4">
          <div>
            <div className="flex items-baseline justify-between mb-1.5">
              <label htmlFor="height-input" className="text-xs font-semibold text-slate-700">
                Height (m)
              </label>
              <span className="text-xs font-mono text-slate-500 tabular-nums">
                {heightRatio > 0 ? `${heightRatio.toFixed(2)}× species` : '—'}
              </span>
            </div>
            <div className="relative">
              <input
                id="height-input"
                type="number"
                inputMode="decimal"
                step="0.01"
                min="0"
                value={input.height === 0 ? '' : input.height}
                placeholder="e.g. 0.79"
                onChange={(e) => handleHeightChange(e.target.value)}
                aria-invalid={showErrors && Boolean(validation.errors.height)}
                className={`w-full h-11 px-3.5 pr-10 text-base font-mono font-semibold tabular-nums text-slate-900 bg-white border rounded-xl focus:outline-none focus:ring-2 focus:ring-blue-600/20 focus:border-blue-600 ${
                  showErrors && validation.errors.height ? 'border-rose-500' : 'border-slate-300'
                }`}
              />
              <span className="absolute right-3.5 top-1/2 -translate-y-1/2 text-xs font-mono text-slate-400">
                m
              </span>
            </div>
            {showErrors && validation.errors.height && (
              <p className="text-xs text-rose-600 mt-1" role="alert">
                {validation.errors.height}
              </p>
            )}
          </div>

          <div>
            <div className="flex items-baseline justify-between mb-1.5">
              <label htmlFor="weight-input" className="text-xs font-semibold text-slate-700">
                Weight (kg)
              </label>
              <span className="text-xs font-mono text-slate-500 tabular-nums">
                {weightRatio > 0 ? `${weightRatio.toFixed(2)}× species` : '—'}
              </span>
            </div>
            <div className="relative">
              <input
                id="weight-input"
                type="number"
                inputMode="decimal"
                step="0.01"
                min="0"
                value={input.weight === 0 ? '' : input.weight}
                placeholder="e.g. 8.01"
                onChange={(e) => handleWeightChange(e.target.value)}
                aria-invalid={showErrors && Boolean(validation.errors.weight)}
                className={`w-full h-11 px-3.5 pr-11 text-base font-mono font-semibold tabular-nums text-slate-900 bg-white border rounded-xl focus:outline-none focus:ring-2 focus:ring-blue-600/20 focus:border-blue-600 ${
                  showErrors && validation.errors.weight ? 'border-rose-500' : 'border-slate-300'
                }`}
              />
              <span className="absolute right-3.5 top-1/2 -translate-y-1/2 text-xs font-mono text-slate-400">
                kg
              </span>
            </div>
            {showErrors && validation.errors.weight && (
              <p className="text-xs text-rose-600 mt-1" role="alert">
                {validation.errors.weight}
              </p>
            )}
          </div>
        </div>

        {/* Authentic 3-Segment IV Appraisal Bars */}
        <div className="flex flex-col gap-3 pt-1">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <div className="flex items-baseline gap-2">
              <span className="text-xs font-semibold text-slate-700">IV Appraisal</span>
              <span className="text-xs font-mono text-slate-500 tabular-nums">
                {input.ivAttack}/{input.ivDefense}/{input.ivHp} ·{' '}
                {Math.round(((input.ivAttack + input.ivDefense + input.ivHp) / 45) * 100)}%
              </span>
            </div>
            <div className="flex items-center gap-1.5">
              <button
                type="button"
                onClick={() => setIvPreset(15)}
                className="px-2.5 py-1 text-xs font-medium text-slate-600 hover:text-slate-900 bg-slate-100 hover:bg-slate-200/70 rounded-md transition-colors"
              >
                100%
              </button>
              <button
                type="button"
                onClick={() => setIvPreset(10)}
                className="px-2.5 py-1 text-xs font-medium text-slate-600 hover:text-slate-900 bg-slate-100 hover:bg-slate-200/70 rounded-md transition-colors"
              >
                10/10/10
              </button>
              <button
                type="button"
                onClick={() => setIvPreset(0)}
                aria-label="Reset IVs to zero"
                className="inline-flex items-center gap-1 px-2.5 py-1 text-xs font-medium text-slate-600 hover:text-slate-900 bg-slate-100 hover:bg-slate-200/70 rounded-md transition-colors"
              >
                <RotateCcw className="w-3 h-3" aria-hidden="true" />
                0
              </button>
            </div>
          </div>

          <div className="flex flex-col gap-3">
            {ivRows.map(({ key, label, value }) => {
              const isPerfect = value === 15;
              const pct = (value / 15) * 100;
              return (
                <div key={key} className="grid grid-cols-12 items-center gap-3">
                  <label
                    htmlFor={`iv-${key}`}
                    className="col-span-3 sm:col-span-2 text-xs font-semibold text-slate-700"
                  >
                    {label}
                  </label>

                  <div className="col-span-7 sm:col-span-8 relative flex items-center h-8">
                    <div
                      aria-hidden="true"
                      className="w-full h-2.5 rounded-full bg-slate-200 overflow-hidden relative"
                    >
                      <div
                        className={`h-full rounded-full transition-all duration-150 ${
                          isPerfect ? 'bg-rose-500' : 'bg-amber-500'
                        }`}
                        style={{ width: `${pct}%` }}
                      />
                      <span className="absolute left-1/3 top-0 bottom-0 w-0.5 bg-white" />
                      <span className="absolute left-2/3 top-0 bottom-0 w-0.5 bg-white" />
                    </div>
                    <input
                      id={`iv-${key}`}
                      type="range"
                      min={0}
                      max={15}
                      step={1}
                      value={value}
                      aria-label={`${label} IV`}
                      onChange={(e) =>
                        onChange({ ...input, [key]: Number(e.target.value) }, 'manual')
                      }
                      className="iv-slider absolute inset-0 w-full opacity-100"
                    />
                  </div>

                  <div className="col-span-2 flex justify-end">
                    <input
                      type="number"
                      min={0}
                      max={15}
                      aria-label={`${label} IV numeric value`}
                      value={value}
                      onChange={(e) => {
                        const next = Math.min(
                          15,
                          Math.max(0, Math.round(Number(e.target.value) || 0))
                        );
                        onChange({ ...input, [key]: next }, 'manual');
                      }}
                      className={`w-14 h-9 text-center text-sm font-mono font-semibold tabular-nums rounded-lg border focus:outline-none focus:border-blue-600 ${
                        isPerfect
                          ? 'border-rose-300 bg-rose-50 text-rose-700'
                          : 'border-slate-300 bg-white text-slate-900'
                      }`}
                    />
                  </div>
                </div>
              );
            })}
          </div>
        </div>
      </div>
    </section>
  );
}
