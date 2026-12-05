import { findSpeciesByName } from '../data/pokemonSpecies';
import type {
  LocalScanResult,
  PokemonSpecies,
  ScanInput,
  ScoreBreakdown,
  SizeClass,
} from '../types/showcase';
import { calculateShowcaseScore, inferSizeClassFromRatio } from './showcase';

export interface ScanStepCapture {
  timestamp: number;
  speciesName: string;
  matchedSpecies?: PokemonSpecies;
  cp?: number;
  height: number;
  weight: number;
  sizeClass: SizeClass;
  ivAttack: number;
  ivDefense: number;
  ivHp: number;
  ivVisible: boolean;
  previewUrl?: string;
}

export interface LinkedScanState {
  summaryStep: ScanStepCapture | null;
  appraisalStep: ScanStepCapture | null;
  isLinked: boolean;
  linkedHeightM: number | null;
  statusKind: 'idle' | 'awaiting-appraisal' | 'awaiting-summary' | 'linked' | 'single-complete';
  statusMessage: string;
}

export const INITIAL_LINKED_SCAN_STATE: LinkedScanState = {
  summaryStep: null,
  appraisalStep: null,
  isLinked: false,
  linkedHeightM: null,
  statusKind: 'idle',
  statusMessage:
    'Scan Pokémon Summary (height + weight + XXL), then Appraisal (IV bars + height) to auto-link.',
};

export interface ScrollQueueEntry {
  id: string;
  orderIndex: number;
  timestamp: number;
  input: ScanInput;
  score: ScoreBreakdown;
  ivStatus: 'linked' | 'estimated';
  linkedHeightM: number | null;
  previewUrl?: string;
  copied?: boolean;
}

const HEIGHT_MATCH_TOLERANCE_M = 0.015;
const WEIGHT_MATCH_TOLERANCE_KG = 0.05;

export function heightsMatchForLink(h1: number, h2: number): boolean {
  if (!(h1 > 0) || !(h2 > 0)) return false;
  return Math.abs(h1 - h2) <= HEIGHT_MATCH_TOLERANCE_M;
}

function weightsMatch(w1: number, w2: number): boolean {
  if (!(w1 > 0) || !(w2 > 0)) return false;
  return Math.abs(w1 - w2) <= WEIGHT_MATCH_TOLERANCE_KG;
}

function speciesConflict(a?: string, b?: string): boolean {
  if (!a || !b) return false;
  return a.trim().toLowerCase() !== b.trim().toLowerCase();
}

function cpConflict(cpA?: number, cpB?: number): boolean {
  if (typeof cpA !== 'number' || typeof cpB !== 'number') return false;
  return cpA !== cpB;
}

/**
 * Checks whether a newly scanned frame represents the exact same individual Pokémon
 * as an existing ScrollQueueEntry (used to deduplicate consecutive video/live stream frames
 * and to upgrade a Summary entry in-place when its Appraisal frame arrives).
 */
export function isSamePokemonEntry(entry: ScrollQueueEntry, candidate: ScanInput, candidateWeightKnown: boolean): boolean {
  if (speciesConflict(entry.input.speciesName, candidate.speciesName)) {
    return false;
  }
  if (cpConflict(entry.input.cp, candidate.cp)) {
    return false;
  }
  if (!heightsMatchForLink(entry.input.height, candidate.height)) {
    return false;
  }
  if (candidateWeightKnown && entry.input.weight > 0 && candidate.weight > 0) {
    if (!weightsMatch(entry.input.weight, candidate.weight)) {
      return false;
    }
  }
  return true;
}

export interface ApplyScanStepResult {
  nextLinkState: LinkedScanState;
  nextInput: ScanInput;
  completedFullPokemon: boolean;
}

/**
 * Pure state machine that links a Pokémon GO Summary scan (height + weight + XXL)
 * with a second Appraisal scan (IV bars + height) in either order using height (and optional CP/species) as the link key.
 */
export function applyScannedFrameToLinker(
  prevState: LinkedScanState,
  currentInput: ScanInput,
  scanned: LocalScanResult,
  catalog: PokemonSpecies[],
  options?: { previewUrl?: string; now?: number }
): ApplyScanStepResult {
  const now = options?.now ?? Date.now();
  const resolvedSpecies =
    scanned.matchedSpecies ??
    (scanned.speciesName ? findSpeciesByName(scanned.speciesName, catalog) : undefined);

  const capture: ScanStepCapture = {
    timestamp: now,
    speciesName: resolvedSpecies?.name ?? scanned.speciesName ?? '',
    matchedSpecies: resolvedSpecies,
    cp: scanned.cp,
    height: scanned.height,
    weight: scanned.weight,
    sizeClass: scanned.sizeClass,
    ivAttack: scanned.ivAttack,
    ivDefense: scanned.ivDefense,
    ivHp: scanned.ivHp,
    ivVisible: scanned.ivVisible,
    previewUrl: options?.previewUrl,
  };

  const hasSummary = capture.height > 0 && capture.weight > 0;
  const hasAppraisal = capture.ivVisible;

  // If we already captured Step 1 Summary for this Pokémon (matching Weight/CP/Species),
  // mask out any Appraisal height so Step 2 never overwrites Step 1's clean Summary height!
  const matchesWaitingSummaryMeta =
    hasAppraisal &&
    prevState.summaryStep !== null &&
    !speciesConflict(prevState.summaryStep.speciesName, capture.speciesName) &&
    !cpConflict(prevState.summaryStep.cp, capture.cp) &&
    !(capture.weight > 0 && !weightsMatch(prevState.summaryStep.weight, capture.weight));

  // Case 1: Single combined demo screenshot (only when no pending Summary step is waiting to link)
  if (hasSummary && hasAppraisal && !matchesWaitingSummaryMeta) {
    const sp =
      resolvedSpecies ?? findSpeciesByName(currentInput.speciesName, catalog);
    const baseHeight = sp?.baseHeight ?? currentInput.baseHeight;
    const baseWeight = sp?.baseWeight ?? currentInput.baseWeight;
    const xxlMaxRatio = sp?.xxlMaxRatio ?? currentInput.xxlMaxRatio;
    const sizeClass =
      capture.sizeClass !== 'Normal'
        ? capture.sizeClass
        : baseHeight > 0
        ? inferSizeClassFromRatio(capture.height / baseHeight, sp?.xxlThresholdRatio)
        : 'Normal';

    const nextInput: ScanInput = {
      ...currentInput,
      speciesName: sp?.name || capture.speciesName || currentInput.speciesName,
      baseHeight,
      baseWeight,
      xxlMaxRatio,
      height: capture.height,
      weight: capture.weight,
      sizeClass,
      ivAttack: capture.ivAttack,
      ivDefense: capture.ivDefense,
      ivHp: capture.ivHp,
      cp: capture.cp ?? currentInput.cp,
    };

    return {
      nextLinkState: {
        summaryStep: { ...capture, sizeClass },
        appraisalStep: capture,
        isLinked: true,
        linkedHeightM: capture.height,
        statusKind: 'single-complete',
        statusMessage: `Complete in 1 scan: ${nextInput.speciesName} (${capture.height.toFixed(
          2
        )} m · ${capture.weight.toFixed(2)} kg · IVs ${capture.ivAttack}/${capture.ivDefense}/${
          capture.ivHp
        }).`,
      },
      nextInput,
      completedFullPokemon: true,
    };
  }

  // Case 2: Summary screen scanned (height + weight visible, appraisal IV bars not open yet)
  if (hasSummary && !hasAppraisal) {
    const waitingAppraisal = prevState.appraisalStep;
    const canLinkWithPriorAppraisal =
      waitingAppraisal !== null &&
      !prevState.isLinked &&
      now - waitingAppraisal.timestamp <= 120_000 &&
      !(waitingAppraisal.weight > 0 && !weightsMatch(capture.weight, waitingAppraisal.weight)) &&
      !(
        waitingAppraisal.weight <= 0 &&
        waitingAppraisal.height > 0 &&
        !heightsMatchForLink(capture.height, waitingAppraisal.height)
      ) &&
      !speciesConflict(capture.speciesName, waitingAppraisal.speciesName) &&
      !cpConflict(capture.cp, waitingAppraisal.cp);

    const mergedSpecies =
      resolvedSpecies ??
      waitingAppraisal?.matchedSpecies ??
      findSpeciesByName(currentInput.speciesName, catalog);
    const baseHeight = mergedSpecies?.baseHeight ?? currentInput.baseHeight;
    const baseWeight = mergedSpecies?.baseWeight ?? currentInput.baseWeight;
    const xxlMaxRatio = mergedSpecies?.xxlMaxRatio ?? currentInput.xxlMaxRatio;
    const sizeClass =
      capture.sizeClass !== 'Normal'
        ? capture.sizeClass
        : baseHeight > 0
        ? inferSizeClassFromRatio(
            capture.height / baseHeight,
            mergedSpecies?.xxlThresholdRatio
          )
        : 'Normal';

    const enrichedSummary: ScanStepCapture = {
      ...capture,
      speciesName: mergedSpecies?.name || capture.speciesName || currentInput.speciesName,
      matchedSpecies: mergedSpecies,
      sizeClass,
    };

    if (canLinkWithPriorAppraisal && waitingAppraisal) {
      const nextInput: ScanInput = {
        ...currentInput,
        speciesName: enrichedSummary.speciesName,
        baseHeight,
        baseWeight,
        xxlMaxRatio,
        height: capture.height,
        weight: capture.weight,
        sizeClass,
        ivAttack: waitingAppraisal.ivAttack,
        ivDefense: waitingAppraisal.ivDefense,
        ivHp: waitingAppraisal.ivHp,
        cp: capture.cp ?? waitingAppraisal.cp,
      };
      return {
        nextLinkState: {
          summaryStep: enrichedSummary,
          appraisalStep: waitingAppraisal,
          isLinked: true,
          linkedHeightM: capture.height,
          statusKind: 'linked',
          statusMessage: `Linked Summary + Appraisal via ${capture.height.toFixed(
            2
          )} m height — ${enrichedSummary.speciesName} (${capture.weight.toFixed(2)} kg · IVs ${
            waitingAppraisal.ivAttack
          }/${waitingAppraisal.ivDefense}/${waitingAppraisal.ivHp}).`,
        },
        nextInput,
        completedFullPokemon: true,
      };
    }

    // Store Step 1 (Summary) and wait for Step 2 (Appraisal) — default IVs to 10/10/10 until linked
    const nextInput: ScanInput = {
      ...currentInput,
      speciesName: enrichedSummary.speciesName,
      baseHeight,
      baseWeight,
      xxlMaxRatio,
      height: capture.height,
      weight: capture.weight,
      sizeClass,
      ivAttack: 10,
      ivDefense: 10,
      ivHp: 10,
      cp: capture.cp,
    };

    return {
      nextLinkState: {
        summaryStep: enrichedSummary,
        appraisalStep: null,
        isLinked: false,
        linkedHeightM: null,
        statusKind: 'awaiting-appraisal',
        statusMessage: `Step 1 captured (${enrichedSummary.speciesName || 'Pokémon'} · ${capture.height.toFixed(
          2
        )} m · ${capture.weight.toFixed(
          2
        )} kg · ${sizeClass}). Open Appraisal & scan Step 2 to link IVs via ${capture.height.toFixed(
          2
        )} m height.`,
      },
      nextInput,
      completedFullPokemon: false,
    };
  }

  // Case 3: Appraisal screen scanned (Height masked on Appraisal; match via Weight & CP if visible!)
  if (hasAppraisal) {
    const waitingSummary = prevState.summaryStep;
    const weightMatches =
      waitingSummary !== null &&
      capture.weight > 0 &&
      weightsMatch(waitingSummary.weight, capture.weight);
    const cpMatches =
      waitingSummary !== null &&
      typeof waitingSummary.cp === 'number' &&
      typeof capture.cp === 'number' &&
      waitingSummary.cp === capture.cp;
    const heightMatchesWhenWeightAbsent =
      waitingSummary !== null &&
      capture.weight <= 0 &&
      capture.height > 0 &&
      heightsMatchForLink(waitingSummary.height, capture.height);
    const recentUnoccludedFallback =
      waitingSummary !== null &&
      capture.weight <= 0 &&
      capture.height <= 0 &&
      now - waitingSummary.timestamp <= 120_000;

    const compatibleMeta =
      waitingSummary !== null &&
      !speciesConflict(waitingSummary.speciesName, capture.speciesName) &&
      !cpConflict(waitingSummary.cp, capture.cp) &&
      !(capture.weight > 0 && !weightsMatch(waitingSummary.weight, capture.weight));

    if (
      waitingSummary &&
      compatibleMeta &&
      (weightMatches || cpMatches || heightMatchesWhenWeightAbsent || recentUnoccludedFallback)
    ) {
      const mergedSpecies =
        waitingSummary.matchedSpecies ??
        resolvedSpecies ??
        findSpeciesByName(waitingSummary.speciesName || currentInput.speciesName, catalog);

      const baseHeight = mergedSpecies?.baseHeight ?? currentInput.baseHeight;
      const baseWeight = mergedSpecies?.baseWeight ?? currentInput.baseWeight;
      const xxlMaxRatio = mergedSpecies?.xxlMaxRatio ?? currentInput.xxlMaxRatio;
      const finalSpeciesName =
        mergedSpecies?.name || waitingSummary.speciesName || capture.speciesName || currentInput.speciesName;

      // If appraisal frame also spotted an explicit XXL badge that summary missed, preserve XXL
      const finalSizeClass =
        waitingSummary.sizeClass === 'XXL' || capture.sizeClass === 'XXL'
          ? 'XXL'
          : waitingSummary.sizeClass;

      const nextInput: ScanInput = {
        ...currentInput,
        speciesName: finalSpeciesName,
        baseHeight,
        baseWeight,
        xxlMaxRatio,
        height: waitingSummary.height,
        weight: waitingSummary.weight,
        sizeClass: finalSizeClass,
        ivAttack: capture.ivAttack,
        ivDefense: capture.ivDefense,
        ivHp: capture.ivHp,
        cp: waitingSummary.cp ?? capture.cp,
      };

      const linkNote =
        cpMatches && weightMatches
          ? `via CP ${waitingSummary.cp} & ${waitingSummary.weight.toFixed(2)} kg`
          : cpMatches
          ? `via CP ${waitingSummary.cp}`
          : weightMatches
          ? `via ${waitingSummary.weight.toFixed(2)} kg weight`
          : `to active ${finalSpeciesName} summary`;

      return {
        nextLinkState: {
          summaryStep: { ...waitingSummary, speciesName: finalSpeciesName, sizeClass: finalSizeClass },
          appraisalStep: capture,
          isLinked: true,
          linkedHeightM: waitingSummary.height,
          statusKind: 'linked',
          statusMessage: `Linked Step 1 + Step 2 ${linkNote} — IVs ${capture.ivAttack}/${capture.ivDefense}/${capture.ivHp} applied!`,
        },
        nextInput,
        completedFullPokemon: true,
      };
    }

    // Either no summaryStep yet, OR height belonged to a different Pokémon -> start fresh with Step 2 (Appraisal)
    const sp =
      resolvedSpecies ?? findSpeciesByName(currentInput.speciesName, catalog);
    const baseHeight = sp?.baseHeight ?? currentInput.baseHeight;
    const baseWeight = sp?.baseWeight ?? currentInput.baseWeight;
    const xxlMaxRatio = sp?.xxlMaxRatio ?? currentInput.xxlMaxRatio;

    const mismatchReason =
      waitingSummary && capture.height > 0 && !heightsMatchForLink(waitingSummary.height, capture.height)
        ? `Height ${capture.height.toFixed(2)} m differs from prior ${waitingSummary.height.toFixed(
            2
          )} m — started new Pokémon. `
        : '';

    const nextInput: ScanInput = {
      ...currentInput,
      speciesName: sp?.name || capture.speciesName || currentInput.speciesName,
      baseHeight,
      baseWeight,
      xxlMaxRatio,
      height: capture.height > 0 ? capture.height : currentInput.height,
      sizeClass:
        capture.sizeClass !== 'Normal' ? capture.sizeClass : currentInput.sizeClass,
      ivAttack: capture.ivAttack,
      ivDefense: capture.ivDefense,
      ivHp: capture.ivHp,
      cp: capture.cp ?? currentInput.cp,
    };

    return {
      nextLinkState: {
        summaryStep: null,
        appraisalStep: capture,
        isLinked: false,
        linkedHeightM: null,
        statusKind: 'awaiting-summary',
        statusMessage: `${mismatchReason}Captured Appraisal IVs (${capture.ivAttack}/${capture.ivDefense}/${capture.ivHp}${
          capture.height > 0 ? ` · ${capture.height.toFixed(2)} m` : ''
        }). Scan Summary screen to link weight & XXL.`,
      },
      nextInput,
      completedFullPokemon: false,
    };
  }

  // Case 4: Partial frame (e.g. only height or only species read during transition)
  const sp = resolvedSpecies ?? findSpeciesByName(currentInput.speciesName, catalog);
  return {
    nextLinkState: prevState,
    nextInput: {
      ...currentInput,
      speciesName: sp?.name || capture.speciesName || currentInput.speciesName,
      baseHeight: sp?.baseHeight ?? currentInput.baseHeight,
      baseWeight: sp?.baseWeight ?? currentInput.baseWeight,
      xxlMaxRatio: sp?.xxlMaxRatio ?? currentInput.xxlMaxRatio,
      height: capture.height > 0 ? capture.height : currentInput.height,
      weight: capture.weight > 0 ? capture.weight : currentInput.weight,
    },
    completedFullPokemon: false,
  };
}

export interface ScrollQueueUpdateResult {
  nextLinkState: LinkedScanState;
  nextInput: ScanInput;
  nextQueue: ScrollQueueEntry[];
  activeQueueIndex: number;
  completedFullPokemon: boolean;
  addedOrUpdatedEntry: ScrollQueueEntry | null;
}

/**
 * Processes a stream of scanned frames as a trainer scrolls through multiple Pokémon in Pokémon GO.
 * - Captures Summary-only swipes immediately into the Scroll Queue (with estimated 10/10/10 IVs).
 * - Deduplicates repeated video frames of the same Pokémon while dwelling on a screen.
 * - Automatically upgrades the matching entry in-place to exact IVs (`ivStatus: 'linked'`) as soon
 *   as the trainer taps Appraise and height links Step 1 + Step 2!
 */
export function applyScannedFrameToScrollQueue(
  prevState: LinkedScanState,
  currentInput: ScanInput,
  prevQueue: ScrollQueueEntry[],
  scanned: LocalScanResult,
  catalog: PokemonSpecies[],
  options?: { previewUrl?: string; now?: number }
): ScrollQueueUpdateResult {
  const now = options?.now ?? Date.now();
  const stepResult = applyScannedFrameToLinker(
    prevState,
    currentInput,
    scanned,
    catalog,
    options
  );

  const { nextLinkState, nextInput, completedFullPokemon } = stepResult;
  const hasValidSummary =
    Boolean(nextInput.speciesName.trim()) && nextInput.height > 0 && nextInput.weight > 0;

  if (!hasValidSummary) {
    return {
      nextLinkState,
      nextInput,
      nextQueue: prevQueue,
      activeQueueIndex: Math.max(0, prevQueue.length - 1),
      completedFullPokemon,
      addedOrUpdatedEntry: null,
    };
  }

  const candidateScore = calculateShowcaseScore(nextInput);
  const candidateIvStatus: 'linked' | 'estimated' = completedFullPokemon ? 'linked' : 'estimated';
  const weightWasInThisFrame = scanned.weight > 0;

  // Check if this matches an existing entry in the recent scroll queue (prefer most recent match)
  let matchIdx = -1;
  for (let i = prevQueue.length - 1; i >= Math.max(0, prevQueue.length - 6); i--) {
    if (isSamePokemonEntry(prevQueue[i], nextInput, weightWasInThisFrame)) {
      matchIdx = i;
      break;
    }
  }

  if (matchIdx !== -1) {
    const existing = prevQueue[matchIdx];
    // Upgrade estimated -> linked, or refresh if newly linked with exact IVs
    if (existing.ivStatus === 'estimated' && candidateIvStatus === 'linked') {
      const updatedEntry: ScrollQueueEntry = {
        ...existing,
        timestamp: now,
        input: nextInput,
        score: candidateScore,
        ivStatus: 'linked',
        linkedHeightM: nextLinkState.linkedHeightM ?? nextInput.height,
        previewUrl: options?.previewUrl ?? existing.previewUrl,
      };
      const nextQueue = [...prevQueue];
      nextQueue[matchIdx] = updatedEntry;
      return {
        nextLinkState,
        nextInput,
        nextQueue,
        activeQueueIndex: matchIdx,
        completedFullPokemon,
        addedOrUpdatedEntry: updatedEntry,
      };
    }

    // Duplicate dwell frame of an already-recorded Pokémon — keep existing entry untouched
    return {
      nextLinkState,
      nextInput,
      nextQueue: prevQueue,
      activeQueueIndex: matchIdx,
      completedFullPokemon: false,
      addedOrUpdatedEntry: null,
    };
  }

  // Brand-new Pokémon encountered during scroll! Append in swipe order
  if (scanned.height > 0 && (scanned.weight > 0 || completedFullPokemon)) {
    const newEntry: ScrollQueueEntry = {
      id: `scroll-${now}-${prevQueue.length + 1}`,
      orderIndex: prevQueue.length + 1,
      timestamp: now,
      input: nextInput,
      score: candidateScore,
      ivStatus: candidateIvStatus,
      linkedHeightM: completedFullPokemon ? nextLinkState.linkedHeightM ?? nextInput.height : null,
      previewUrl: options?.previewUrl,
    };
    const nextQueue = [...prevQueue, newEntry];
    return {
      nextLinkState,
      nextInput,
      nextQueue,
      activeQueueIndex: nextQueue.length - 1,
      completedFullPokemon,
      addedOrUpdatedEntry: newEntry,
    };
  }

  return {
    nextLinkState,
    nextInput,
    nextQueue: prevQueue,
    activeQueueIndex: Math.max(0, prevQueue.length - 1),
    completedFullPokemon,
    addedOrUpdatedEntry: null,
  };
}
