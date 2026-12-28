import { findSpeciesByName } from '../data/pokemonSpecies';
import type {
  LocalScanResult,
  PokemonGender,
  PokemonSpecies,
  ScanInput,
  ScoreBreakdown,
  SizeClass,
} from '../types/showcase';
import { calculateShowcaseScore, inferSizeClassFromRatio } from './showcase';
import {
  hasLegacyMoveForSpecies,
  inferDualMovedFromMoves,
  normalizeMoveOrder,
} from './pvpRanking';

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
  dualMoved?: boolean | null;
  legacyMove?: boolean;
  isShadow?: boolean;
  isPurified?: boolean;
  isLucky?: boolean;
  gender?: PokemonGender;
  detectedMoves?: string[];
  moveOrderReliable?: boolean;
  previewUrl?: string;
}

function mergeGender(
  primary?: PokemonGender,
  secondary?: PokemonGender
): PokemonGender {
  if (primary && primary !== 'unknown') return primary;
  if (secondary && secondary !== 'unknown') return secondary;
  return 'unknown';
}

export interface LinkedScanState {
  summaryStep: ScanStepCapture | null;
  appraisalStep: ScanStepCapture | null;
  isLinked: boolean;
  linkedHeightM: number | null;
  lastSeenWeightKg?: number;
  statusKind: 'idle' | 'awaiting-appraisal' | 'awaiting-summary' | 'linked' | 'single-complete';
  statusMessage: string;
}

export const INITIAL_LINKED_SCAN_STATE: LinkedScanState = {
  summaryStep: null,
  appraisalStep: null,
  isLinked: false,
  linkedHeightM: null,
  lastSeenWeightKg: 0,
  statusKind: 'idle',
  statusMessage:
    'Scan Pokémon Summary (height + weight + XXL), then Appraisal (IV bars) to auto-link by weight (or CP fallback).',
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

function baseSpeciesKey(name?: string): string {
  if (!name) return '';
  return name.split(' (')[0].trim().toLowerCase();
}

function speciesConflict(a?: string, b?: string): boolean {
  const keyA = baseSpeciesKey(a);
  const keyB = baseSpeciesKey(b);
  if (!keyA || !keyB) return false;
  return keyA !== keyB;
}

/**
 * Secondary CP link check used when the Appraisal 3-star medallion overlaps or clips WEIGHT
 * (e.g. Pokémon with >3 tags pushing 141.66kg behind the medallion -> 0kg / 66kg / 41.66kg).
 */
export function cpsMatchForSecondaryLink(cpA?: number, cpB?: number): boolean {
  if (!cpA || !cpB || cpA < 10 || cpB < 10) return false;
  return cpA === cpB;
}

/**
 * When Appraisal weight is completely occluded (0kg) and CP is read on both frames, reject linking
 * only if the two CPs are genuinely unrelated (protecting tall-sprite partial digit reads like 84 vs 2984).
 */
function cpsClearlyConflictWhenWeightMissing(cpA?: number, cpB?: number): boolean {
  if (!cpA || !cpB || cpA < 10 || cpB < 10) return false;
  if (cpA === cpB) return false;
  const sA = String(cpA);
  const sB = String(cpB);
  if (sA.includes(sB) || sB.includes(sA)) return false;
  return true;
}

/**
 * Checks whether a newly scanned frame represents the exact same individual Pokémon
 * as an existing ScrollQueueEntry. Ignores CP completely (tall Pokémon sprites occlude CP).
 */
export function isSamePokemonEntry(entry: ScrollQueueEntry, candidate: ScanInput, candidateWeightKnown: boolean): boolean {
  if (speciesConflict(entry.input.speciesName, candidate.speciesName)) {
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
  didResetForNewWeight?: boolean;
}

/**
 * Pure state machine that links a Pokémon GO Summary scan (height + weight + XXL)
 * with a second Appraisal scan (IV bars) while ignoring CP and immediately discarding
 * cached previous scans whenever a new weight is detected.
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
    dualMoved: scanned.moveDetection?.hasSecondMove ?? null,
    legacyMove: scanned.moveDetection?.hasLegacyMove ?? false,
    isShadow: Boolean(scanned.isShadow) && !scanned.isPurified,
    isPurified: Boolean(scanned.isPurified),
    isLucky: Boolean(scanned.isLucky),
    gender: scanned.gender ?? 'unknown',
    detectedMoves: scanned.moveDetection?.detectedMoveNames ?? [],
    moveOrderReliable: scanned.moveDetection?.moveOrderReliable ?? false,
    previewUrl: options?.previewUrl,
  };

  const hasSummary = capture.height > 0 && capture.weight > 0;
  const hasAppraisal = capture.ivVisible;
  const isAppraisalOrPartialWithoutHeight = hasAppraisal || capture.height <= 0;

  // Fresh-Scan Guarantee with Secondary CP Protection:
  // Once a new weight is detected (> 0.01 kg difference), wipe cached previous scan steps UNLESS
  // we are transitioning between Summary <-> Appraisal of the SAME Pokémon where the 3-star Appraisal
  // stamp clipped the weight (e.g. >3 tags clipping 141.66kg -> 66kg or 41.66kg while CP 4679 matches!).
  const priorWeight =
    prevState.lastSeenWeightKg ||
    prevState.summaryStep?.weight ||
    prevState.appraisalStep?.weight ||
    0;

  const isAppraisalClippedWeightSameCpAsSummary =
    isAppraisalOrPartialWithoutHeight &&
    prevState.summaryStep !== null &&
    now - prevState.summaryStep.timestamp <= 120_000 &&
    !speciesConflict(prevState.summaryStep.speciesName, capture.speciesName) &&
    cpsMatchForSecondaryLink(prevState.summaryStep.cp, capture.cp);

  const isSummaryRestoringTrueWeightAfterClippedAppraisal =
    hasSummary &&
    !hasAppraisal &&
    !prevState.isLinked &&
    prevState.appraisalStep !== null &&
    now - prevState.appraisalStep.timestamp <= 120_000 &&
    !speciesConflict(capture.speciesName, prevState.appraisalStep.speciesName) &&
    cpsMatchForSecondaryLink(capture.cp, prevState.appraisalStep.cp);

  const didResetForNewWeight =
    capture.weight > 0 &&
    priorWeight > 0 &&
    Math.abs(capture.weight - priorWeight) > 0.01 &&
    !isAppraisalClippedWeightSameCpAsSummary &&
    !isSummaryRestoringTrueWeightAfterClippedAppraisal;

  const activePrevState: LinkedScanState = didResetForNewWeight
    ? {
        ...INITIAL_LINKED_SCAN_STATE,
        lastSeenWeightKg: capture.weight,
      }
    : prevState;
  const nextSeenWeight = isAppraisalClippedWeightSameCpAsSummary
    ? prevState.summaryStep?.weight || priorWeight
    : capture.weight > 0
    ? capture.weight
    : priorWeight;

  // If we already captured Step 1 Summary for this Pokémon (matching primary Weight OR secondary CP),
  // mask out any Appraisal height so Step 2 never overwrites Step 1's clean Summary height!
  const matchesWaitingSummaryMeta =
    hasAppraisal &&
    activePrevState.summaryStep !== null &&
    !speciesConflict(activePrevState.summaryStep.speciesName, capture.speciesName) &&
    (!(capture.weight > 0 && !weightsMatch(activePrevState.summaryStep.weight, capture.weight)) ||
      cpsMatchForSecondaryLink(activePrevState.summaryStep.cp, capture.cp));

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

    const nextSpeciesName = sp?.name || capture.speciesName || currentInput.speciesName;
    const nextMoves = normalizeMoveOrder(capture.detectedMoves ?? []);
    const nextOrderReliable = Boolean(capture.moveOrderReliable);
    const nextInput: ScanInput = {
      ...currentInput,
      speciesName: nextSpeciesName,
      baseHeight,
      baseWeight,
      xxlMaxRatio,
      height: capture.height,
      weight: capture.weight,
      sizeClass,
      ivAttack: capture.ivAttack,
      ivDefense: capture.ivDefense,
      ivHp: capture.ivHp,
      cp: capture.cp,
      dualMoved: capture.dualMoved === true,
      confirmedSingleMoved: capture.dualMoved === false,
      legacyMove:
        Boolean(capture.legacyMove) ||
        hasLegacyMoveForSpecies(nextSpeciesName, nextMoves, sp?.eliteMoves),
      isShadow: Boolean(capture.isShadow) && !capture.isPurified,
      isPurified: Boolean(capture.isPurified),
      isLucky: Boolean(capture.isLucky),
      gender: capture.gender ?? 'unknown',
      detectedMoves: nextMoves,
      moveOrderReliable: nextOrderReliable,
    };

    return {
      nextLinkState: {
        summaryStep: { ...capture, sizeClass },
        appraisalStep: capture,
        isLinked: true,
        linkedHeightM: capture.height,
        lastSeenWeightKg: nextSeenWeight,
        statusKind: 'single-complete',
        statusMessage: `Complete in 1 scan: ${nextInput.speciesName} (${capture.height.toFixed(
          2
        )} m · ${capture.weight.toFixed(2)} kg · IVs ${capture.ivAttack}/${capture.ivDefense}/${
          capture.ivHp
        }).`,
      },
      nextInput,
      completedFullPokemon: true,
      didResetForNewWeight,
    };
  }

  // Case 2: Summary screen scanned (height + weight visible, appraisal IV bars not open yet)
  if (hasSummary && !hasAppraisal) {
    // If this Pokémon is ALREADY linked (user closed Appraisal and scrolled down on the same Summary screen
    // to reveal PURIFY, POWER UP, EVOLVE, or moves), preserve linked IVs and merge newly detected flags!
    const existingSummary = activePrevState.summaryStep;
    const existingAppraisal = activePrevState.appraisalStep;
    const isPostAppraisalSameSummary =
      activePrevState.isLinked &&
      existingSummary !== null &&
      existingAppraisal !== null &&
      weightsMatch(capture.weight, existingSummary.weight) &&
      heightsMatchForLink(capture.height, existingSummary.height) &&
      !speciesConflict(capture.speciesName, existingSummary.speciesName);

    if (isPostAppraisalSameSummary && existingSummary && existingAppraisal) {
      const mergedPurified =
        !capture.isShadow && Boolean(currentInput.isPurified || capture.isPurified);
      const mergedShadow =
        !mergedPurified && Boolean(currentInput.isShadow || capture.isShadow);
      const mergedLucky = Boolean(currentInput.isLucky || capture.isLucky);
      const mergedMoves = normalizeMoveOrder([
        ...(currentInput.detectedMoves ?? []),
        ...(capture.detectedMoves ?? []),
      ]);
      const mergedOrderReliable = Boolean(
        currentInput.moveOrderReliable || capture.moveOrderReliable
      );
      const mergedConfirmedSingle = Boolean(
        currentInput.confirmedSingleMoved ||
          existingSummary.dualMoved === false ||
          capture.dualMoved === false
      );
      const mergedDualMoved = mergedConfirmedSingle
        ? false
        : Boolean(currentInput.dualMoved || capture.dualMoved === true) ||
          inferDualMovedFromMoves(mergedMoves);
      const mergedLegacyMove =
        Boolean(currentInput.legacyMove || capture.legacyMove) ||
        hasLegacyMoveForSpecies(currentInput.speciesName, mergedMoves, resolvedSpecies?.eliteMoves);
      const upgradedSizeClass: SizeClass =
        capture.sizeClass === 'XXS' || capture.sizeClass === 'XXL'
          ? capture.sizeClass
          : currentInput.sizeClass === 'Normal' && capture.sizeClass !== 'Normal'
          ? capture.sizeClass
          : currentInput.sizeClass;
      const mergedGender = mergeGender(existingSummary.gender, capture.gender);
      const mergedSummaryStep: ScanStepCapture = {
        ...existingSummary,
        cp: existingSummary.cp ?? capture.cp,
        sizeClass: upgradedSizeClass,
        dualMoved: mergedConfirmedSingle
          ? false
          : mergedDualMoved
          ? true
          : existingSummary.dualMoved,
        legacyMove: mergedLegacyMove,
        isShadow: mergedShadow,
        isPurified: mergedPurified,
        isLucky: mergedLucky,
        gender: mergedGender,
        detectedMoves: mergedMoves,
        moveOrderReliable: mergedOrderReliable,
      };
      const nextInput: ScanInput = {
        ...currentInput,
        cp: currentInput.cp ?? capture.cp,
        sizeClass: upgradedSizeClass,
        dualMoved: mergedDualMoved,
        confirmedSingleMoved: mergedConfirmedSingle,
        legacyMove: mergedLegacyMove,
        isShadow: mergedShadow,
        isPurified: mergedPurified,
        isLucky: mergedLucky,
        gender: mergeGender(currentInput.gender, capture.gender),
        detectedMoves: mergedMoves,
        moveOrderReliable: mergedOrderReliable,
      };
      return {
        nextLinkState: {
          ...activePrevState,
          summaryStep: mergedSummaryStep,
          lastSeenWeightKg: nextSeenWeight,
        },
        nextInput,
        completedFullPokemon: true,
        didResetForNewWeight: false,
      };
    }

    const waitingAppraisal = activePrevState.appraisalStep;
    const priorAppraisalWeightMatches =
      waitingAppraisal !== null &&
      waitingAppraisal.weight > 0 &&
      weightsMatch(capture.weight, waitingAppraisal.weight);
    const priorAppraisalCpMatches =
      waitingAppraisal !== null &&
      cpsMatchForSecondaryLink(capture.cp, waitingAppraisal.cp);
    const priorAppraisalUnoccludedFallback =
      waitingAppraisal !== null &&
      waitingAppraisal.weight <= 0 &&
      !cpsClearlyConflictWhenWeightMissing(capture.cp, waitingAppraisal.cp) &&
      !(
        waitingAppraisal.height > 0 &&
        !heightsMatchForLink(capture.height, waitingAppraisal.height)
      );
    const canLinkWithPriorAppraisal =
      waitingAppraisal !== null &&
      !activePrevState.isLinked &&
      now - waitingAppraisal.timestamp <= 120_000 &&
      !speciesConflict(capture.speciesName, waitingAppraisal.speciesName) &&
      (priorAppraisalWeightMatches ||
        priorAppraisalCpMatches ||
        priorAppraisalUnoccludedFallback);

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
      const linkedMoves = normalizeMoveOrder([
        ...(capture.detectedMoves ?? []),
        ...(waitingAppraisal.detectedMoves ?? []),
      ]);
      const linkedOrderReliable = Boolean(
        capture.moveOrderReliable || waitingAppraisal.moveOrderReliable
      );
      const linkedConfirmedSingle =
        capture.dualMoved === false || waitingAppraisal.dualMoved === false;
      const linkedDualMoved = linkedConfirmedSingle
        ? false
        : capture.dualMoved === true ||
          waitingAppraisal.dualMoved === true ||
          inferDualMovedFromMoves(linkedMoves);
      const linkedLegacyMove =
        Boolean(capture.legacyMove || waitingAppraisal.legacyMove) ||
        hasLegacyMoveForSpecies(
          enrichedSummary.speciesName,
          linkedMoves,
          mergedSpecies?.eliteMoves
        );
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
        dualMoved: linkedDualMoved,
        confirmedSingleMoved: linkedConfirmedSingle,
        legacyMove: linkedLegacyMove,
        isPurified: Boolean(capture.isPurified || waitingAppraisal.isPurified),
        isShadow:
          !Boolean(capture.isPurified || waitingAppraisal.isPurified) &&
          Boolean(capture.isShadow || waitingAppraisal.isShadow),
        isLucky: Boolean(capture.isLucky || waitingAppraisal.isLucky),
        gender: mergeGender(capture.gender, waitingAppraisal.gender),
        detectedMoves: linkedMoves,
        moveOrderReliable: linkedOrderReliable,
      };
      const appraisalFirstLinkVia = priorAppraisalWeightMatches
        ? `${capture.weight.toFixed(2)} kg weight`
        : priorAppraisalCpMatches
        ? `CP ${capture.cp} secondary link`
        : `${capture.weight.toFixed(2)} kg summary`;
      return {
        nextLinkState: {
          summaryStep: enrichedSummary,
          appraisalStep: waitingAppraisal,
          isLinked: true,
          linkedHeightM: capture.height,
          lastSeenWeightKg: nextSeenWeight,
          statusKind: 'linked',
          statusMessage: `Linked Summary + Appraisal via ${appraisalFirstLinkVia} — ${enrichedSummary.speciesName} (${capture.height.toFixed(
            2
          )} m · IVs ${waitingAppraisal.ivAttack}/${waitingAppraisal.ivDefense}/${
            waitingAppraisal.ivHp
          }).`,
        },
        nextInput,
        completedFullPokemon: true,
        didResetForNewWeight,
      };
    }

    // Store Step 1 (Summary) and wait for Step 2 (Appraisal) — default IVs to 10/10/10 until linked
    const step1Moves = normalizeMoveOrder(capture.detectedMoves ?? []);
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
      dualMoved: capture.dualMoved === true,
      confirmedSingleMoved: capture.dualMoved === false,
      legacyMove:
        Boolean(capture.legacyMove) ||
        hasLegacyMoveForSpecies(enrichedSummary.speciesName, step1Moves, mergedSpecies?.eliteMoves),
      isShadow: Boolean(capture.isShadow) && !capture.isPurified,
      isPurified: Boolean(capture.isPurified),
      isLucky: Boolean(capture.isLucky),
      gender: capture.gender ?? 'unknown',
      detectedMoves: step1Moves,
      moveOrderReliable: Boolean(capture.moveOrderReliable),
    };

    return {
      nextLinkState: {
        summaryStep: enrichedSummary,
        appraisalStep: null,
        isLinked: false,
        linkedHeightM: null,
        lastSeenWeightKg: nextSeenWeight,
        statusKind: 'awaiting-appraisal',
        statusMessage: `Step 1 captured (${enrichedSummary.speciesName || 'Pokémon'} · ${capture.height.toFixed(
          2
        )} m · ${capture.weight.toFixed(
          2
        )} kg · ${sizeClass}). Open Appraisal & scan Step 2 to link IVs via ${capture.weight.toFixed(
          2
        )} kg weight.`,
      },
      nextInput,
      completedFullPokemon: false,
      didResetForNewWeight,
    };
  }

  // Case 3: Appraisal screen scanned (Height masked on Appraisal; link via primary Weight, or secondary CP when >3 tags overlap Weight!)
  if (hasAppraisal) {
    const waitingSummary = activePrevState.summaryStep;
    const weightMatches =
      waitingSummary !== null &&
      capture.weight > 0 &&
      weightsMatch(waitingSummary.weight, capture.weight);
    const cpSecondaryMatches =
      waitingSummary !== null &&
      now - waitingSummary.timestamp <= 120_000 &&
      cpsMatchForSecondaryLink(waitingSummary.cp, capture.cp);
    const heightMatchesWhenWeightAbsent =
      waitingSummary !== null &&
      capture.weight <= 0 &&
      capture.height > 0 &&
      !cpsClearlyConflictWhenWeightMissing(waitingSummary.cp, capture.cp) &&
      heightsMatchForLink(waitingSummary.height, capture.height);
    const recentUnoccludedFallback =
      waitingSummary !== null &&
      capture.weight <= 0 &&
      capture.height <= 0 &&
      !cpsClearlyConflictWhenWeightMissing(waitingSummary.cp, capture.cp) &&
      now - waitingSummary.timestamp <= 120_000;

    const compatibleMeta =
      waitingSummary !== null &&
      !speciesConflict(waitingSummary.speciesName, capture.speciesName) &&
      (weightMatches ||
        cpSecondaryMatches ||
        !(capture.weight > 0 && !weightsMatch(waitingSummary.weight, capture.weight)));

    if (
      waitingSummary &&
      compatibleMeta &&
      (weightMatches ||
        cpSecondaryMatches ||
        heightMatchesWhenWeightAbsent ||
        recentUnoccludedFallback)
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

      // If appraisal frame also spotted an explicit XXL or XXS badge that summary missed, preserve it
      const finalSizeClass =
        waitingSummary.sizeClass === 'XXL' || capture.sizeClass === 'XXL'
          ? 'XXL'
          : waitingSummary.sizeClass === 'XXS' || capture.sizeClass === 'XXS'
          ? 'XXS'
          : waitingSummary.sizeClass;

      const linkedMoves = normalizeMoveOrder([
        ...(waitingSummary.detectedMoves ?? []),
        ...(capture.detectedMoves ?? []),
      ]);
      const linkedOrderReliable = Boolean(
        waitingSummary.moveOrderReliable || capture.moveOrderReliable
      );
      const linkedConfirmedSingle =
        waitingSummary.dualMoved === false || capture.dualMoved === false;
      const linkedDualMoved = linkedConfirmedSingle
        ? false
        : waitingSummary.dualMoved === true ||
          capture.dualMoved === true ||
          inferDualMovedFromMoves(linkedMoves);
      const linkedLegacyMove =
        Boolean(waitingSummary.legacyMove || capture.legacyMove) ||
        hasLegacyMoveForSpecies(finalSpeciesName, linkedMoves, mergedSpecies?.eliteMoves);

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
        dualMoved: linkedDualMoved,
        confirmedSingleMoved: linkedConfirmedSingle,
        legacyMove: linkedLegacyMove,
        isPurified: Boolean(waitingSummary.isPurified || capture.isPurified),
        isShadow:
          !Boolean(waitingSummary.isPurified || capture.isPurified) &&
          Boolean(waitingSummary.isShadow || capture.isShadow),
        isLucky: Boolean(waitingSummary.isLucky || capture.isLucky),
        gender: mergeGender(waitingSummary.gender, capture.gender),
        detectedMoves: linkedMoves,
        moveOrderReliable: linkedOrderReliable,
      };

      const linkNote = weightMatches
        ? `via ${waitingSummary.weight.toFixed(2)} kg weight`
        : cpSecondaryMatches
        ? `via CP ${waitingSummary.cp} secondary link`
        : `to active ${finalSpeciesName} summary`;

      return {
        nextLinkState: {
          summaryStep: {
            ...waitingSummary,
            speciesName: finalSpeciesName,
            sizeClass: finalSizeClass,
            gender: mergeGender(waitingSummary.gender, capture.gender),
          },
          appraisalStep: capture,
          isLinked: true,
          linkedHeightM: waitingSummary.height,
          lastSeenWeightKg: nextSeenWeight,
          statusKind: 'linked',
          statusMessage: `Linked Step 1 + Step 2 ${linkNote} — IVs ${capture.ivAttack}/${capture.ivDefense}/${capture.ivHp} applied!`,
        },
        nextInput,
        completedFullPokemon: true,
        didResetForNewWeight,
      };
    }

    // Either no summaryStep yet, OR weight/species belonged to a different Pokémon -> start fresh with Step 2 (Appraisal)
    const sp =
      resolvedSpecies ?? findSpeciesByName(currentInput.speciesName, catalog);
    const baseHeight = sp?.baseHeight ?? currentInput.baseHeight;
    const baseWeight = sp?.baseWeight ?? currentInput.baseWeight;
    const xxlMaxRatio = sp?.xxlMaxRatio ?? currentInput.xxlMaxRatio;

    const mismatchReason = didResetForNewWeight
      ? `New weight ${capture.weight.toFixed(2)} kg detected — started fresh Pokémon scan. `
      : waitingSummary && capture.height > 0 && !heightsMatchForLink(waitingSummary.height, capture.height)
      ? `Height ${capture.height.toFixed(2)} m differs from prior ${waitingSummary.height.toFixed(
          2
        )} m — started new Pokémon. `
      : '';

    const step2SpeciesName = sp?.name || capture.speciesName || currentInput.speciesName;
    const step2Moves = normalizeMoveOrder(capture.detectedMoves ?? []);
    const nextInput: ScanInput = {
      ...currentInput,
      speciesName: step2SpeciesName,
      baseHeight,
      baseWeight,
      xxlMaxRatio,
      height: capture.height > 0 ? capture.height : 0,
      weight: capture.weight > 0 ? capture.weight : 0,
      sizeClass: capture.sizeClass !== 'Normal' ? capture.sizeClass : 'Normal',
      ivAttack: capture.ivAttack,
      ivDefense: capture.ivDefense,
      ivHp: capture.ivHp,
      cp: capture.cp,
      dualMoved: capture.dualMoved === true,
      confirmedSingleMoved: capture.dualMoved === false,
      legacyMove:
        Boolean(capture.legacyMove) ||
        hasLegacyMoveForSpecies(step2SpeciesName, step2Moves, sp?.eliteMoves),
      isShadow: Boolean(capture.isShadow) && !capture.isPurified,
      isPurified: Boolean(capture.isPurified),
      isLucky: Boolean(capture.isLucky),
      gender: capture.gender ?? 'unknown',
      detectedMoves: step2Moves,
      moveOrderReliable: Boolean(capture.moveOrderReliable),
    };

    return {
      nextLinkState: {
        summaryStep: null,
        appraisalStep: capture,
        isLinked: false,
        linkedHeightM: null,
        lastSeenWeightKg: nextSeenWeight,
        statusKind: 'awaiting-summary',
        statusMessage: `${mismatchReason}Captured Appraisal IVs (${capture.ivAttack}/${capture.ivDefense}/${capture.ivHp}${
          capture.height > 0 ? ` · ${capture.height.toFixed(2)} m` : ''
        }). Scan Summary screen to link weight & XXL.`,
      },
      nextInput,
      completedFullPokemon: false,
      didResetForNewWeight,
    };
  }

  // Case 4: Partial frame (e.g. new weight read mid-swipe before height settled, or Appraisal intro speech)
  const sp = resolvedSpecies ?? findSpeciesByName(currentInput.speciesName, catalog);
  if (didResetForNewWeight) {
    return {
      nextLinkState: activePrevState,
      nextInput: {
        ...currentInput,
        speciesName: sp?.name || capture.speciesName || '',
        baseHeight: sp?.baseHeight ?? currentInput.baseHeight,
        baseWeight: sp?.baseWeight ?? currentInput.baseWeight,
        xxlMaxRatio: sp?.xxlMaxRatio ?? currentInput.xxlMaxRatio,
        height: capture.height > 0 ? capture.height : 0,
        weight: capture.weight,
        sizeClass: capture.sizeClass,
        ivAttack: 10,
        ivDefense: 10,
        ivHp: 10,
        cp: undefined,
        dualMoved: false,
        confirmedSingleMoved: false,
        legacyMove: false,
        isShadow: Boolean(capture.isShadow) && !capture.isPurified,
        isPurified: Boolean(capture.isPurified),
        isLucky: Boolean(capture.isLucky),
        gender: capture.gender ?? 'unknown',
        detectedMoves: normalizeMoveOrder(capture.detectedMoves ?? []),
        moveOrderReliable: Boolean(capture.moveOrderReliable),
      },
      completedFullPokemon: false,
      didResetForNewWeight: true,
    };
  }

  // Partial/scrolled Summary frame of the same Pokémon (e.g. scrolled down below WEIGHT/HEIGHT to reveal PURIFY, POWER UP, or moves)
  const sameSpeciesOnScroll = !speciesConflict(currentInput.speciesName, capture.speciesName);
  const sameCpOnScroll =
    !currentInput.cp || !capture.cp || currentInput.cp === capture.cp;
  const canMergeScrolledFlags = sameSpeciesOnScroll && sameCpOnScroll;

  const mergedPurified = canMergeScrolledFlags
    ? !capture.isShadow && Boolean(currentInput.isPurified || capture.isPurified)
    : Boolean(currentInput.isPurified);
  const mergedShadow = canMergeScrolledFlags
    ? !mergedPurified && Boolean(currentInput.isShadow || capture.isShadow)
    : Boolean(currentInput.isShadow);
  const mergedLucky = canMergeScrolledFlags
    ? Boolean(currentInput.isLucky || capture.isLucky)
    : Boolean(currentInput.isLucky);
  const mergedMoves = canMergeScrolledFlags
    ? normalizeMoveOrder([...(currentInput.detectedMoves ?? []), ...(capture.detectedMoves ?? [])])
    : currentInput.detectedMoves ?? [];
  const mergedOrderReliable = canMergeScrolledFlags
    ? Boolean(currentInput.moveOrderReliable || capture.moveOrderReliable)
    : Boolean(currentInput.moveOrderReliable);
  const mergedConfirmedSingle = canMergeScrolledFlags
    ? Boolean(
        currentInput.confirmedSingleMoved ||
          activePrevState.summaryStep?.dualMoved === false ||
          capture.dualMoved === false
      )
    : Boolean(currentInput.confirmedSingleMoved);
  const mergedDualMoved = canMergeScrolledFlags
    ? mergedConfirmedSingle
      ? false
      : Boolean(currentInput.dualMoved || capture.dualMoved === true) ||
        inferDualMovedFromMoves(mergedMoves)
    : Boolean(currentInput.dualMoved);
  const mergedLegacyMove = canMergeScrolledFlags
    ? Boolean(currentInput.legacyMove || capture.legacyMove) ||
      hasLegacyMoveForSpecies(
        sp?.name || currentInput.speciesName,
        mergedMoves,
        sp?.eliteMoves
      )
    : Boolean(currentInput.legacyMove);

  return {
    nextLinkState: {
      ...activePrevState,
      summaryStep:
        canMergeScrolledFlags && activePrevState.summaryStep
          ? {
              ...activePrevState.summaryStep,
              isShadow: mergedShadow,
              isPurified: mergedPurified,
              isLucky: mergedLucky,
              dualMoved: mergedConfirmedSingle
                ? false
                : mergedDualMoved
                ? true
                : activePrevState.summaryStep.dualMoved,
              legacyMove: mergedLegacyMove,
              detectedMoves: mergedMoves,
              moveOrderReliable: mergedOrderReliable,
            }
          : activePrevState.summaryStep,
      lastSeenWeightKg: nextSeenWeight,
    },
    nextInput: {
      ...currentInput,
      speciesName: sp?.name || capture.speciesName || currentInput.speciesName,
      baseHeight: sp?.baseHeight ?? currentInput.baseHeight,
      baseWeight: sp?.baseWeight ?? currentInput.baseWeight,
      xxlMaxRatio: sp?.xxlMaxRatio ?? currentInput.xxlMaxRatio,
      height: capture.height > 0 ? capture.height : currentInput.height,
      weight: capture.weight > 0 ? capture.weight : currentInput.weight,
      cp: currentInput.cp ?? capture.cp,
      isShadow: mergedShadow,
      isPurified: mergedPurified,
      isLucky: mergedLucky,
      gender: canMergeScrolledFlags
        ? mergeGender(currentInput.gender, capture.gender)
        : currentInput.gender ?? 'unknown',
      dualMoved: mergedDualMoved,
      confirmedSingleMoved: mergedConfirmedSingle,
      legacyMove: mergedLegacyMove,
      detectedMoves: mergedMoves,
      moveOrderReliable: mergedOrderReliable,
    },
    completedFullPokemon: activePrevState.isLinked,
    didResetForNewWeight: false,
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
    const modifiersEnriched =
      Boolean(nextInput.isShadow) !== Boolean(existing.input.isShadow) ||
      Boolean(nextInput.isPurified) !== Boolean(existing.input.isPurified) ||
      Boolean(nextInput.isLucky) !== Boolean(existing.input.isLucky) ||
      Boolean(nextInput.dualMoved) !== Boolean(existing.input.dualMoved) ||
      Boolean(nextInput.legacyMove) !== Boolean(existing.input.legacyMove) ||
      (nextInput.detectedMoves?.length ?? 0) > (existing.input.detectedMoves?.length ?? 0);

    // Upgrade estimated -> linked, or enrich an existing entry with newly scrolled Shadow/Purified/Move flags
    if (
      (existing.ivStatus === 'estimated' && candidateIvStatus === 'linked') ||
      modifiersEnriched
    ) {
      const nextStatus: 'linked' | 'estimated' =
        existing.ivStatus === 'linked' || candidateIvStatus === 'linked' ? 'linked' : 'estimated';
      const updatedEntry: ScrollQueueEntry = {
        ...existing,
        timestamp: now,
        input: nextInput,
        score: candidateScore,
        ivStatus: nextStatus,
        linkedHeightM:
          nextStatus === 'linked'
            ? nextLinkState.linkedHeightM ?? existing.linkedHeightM ?? nextInput.height
            : existing.linkedHeightM,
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
