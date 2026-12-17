import React, { useEffect, useMemo, useRef, useState } from 'react';
import { Check, ChevronDown, ChevronUp, Copy, Crown, Swords } from 'lucide-react';
import { findSpeciesByName } from '../data/pokemonSpecies';
import type {
  FormattedNickname,
  NamingConfig,
  PokemonGender,
  PokemonSpecies,
  PvpCandidateRecord,
  PvpSourceDevice,
  ScanInput,
  ScoreBreakdown,
} from '../types/showcase';
import {
  buildPvpCandidateFromTap,
  isMasterLeagueEligibleIv,
} from '../utils/pvpCandidates';
import {
  calculateMasterLeagueCandidate,
  computePurifiedIvs,
  evaluatePurifiedPvpStages,
  evaluatePvpStages,
  formatPvpNickname,
  formatPvpStageLabel,
  isGenderSensitivePvpSpecies,
  requiredGenderForSpecies,
} from '../utils/pvpRanking';
import {
  DEFAULT_PVP_NAMING_CONFIG,
  buildCustomFormattedNickname,
  formatShowcaseNickname,
  sliceCodePoints,
} from '../utils/showcase';

export type SelectedNamingOptionMode = 'default' | 'pvp' | 'ivs-only' | 'xl-size';

interface PvpLeagueCardProps {
  input: ScanInput;
  score: ScoreBreakdown;
  speciesCatalog: PokemonSpecies[];
  namingConfig: NamingConfig;
  onUpdateInput: (next: ScanInput) => void;
  ivKnown?: boolean;
  sourceDevice?: PvpSourceDevice;
  onSelectNicknameOverride?: (
    override: FormattedNickname | null,
    mode: SelectedNamingOptionMode
  ) => void;
  onLogPvpCandidate?: (candidate: PvpCandidateRecord) => void;
  variant?: 'panel' | 'overlay';
}

function shortStageLabel(name: string): string {
  const formatted = formatPvpStageLabel(name);
  const genderMatch = /\s([♂♀])$/.exec(formatted);
  const genderSuffix = genderMatch ? genderMatch[1] : '';
  const base = formatted.replace(/\s[♂♀]$/, '').split(' (')[0].trim();
  const shortBase = base.length > (genderSuffix ? 6 : 7) ? base.slice(0, genderSuffix ? 5 : 6) : base;
  return genderSuffix ? `${shortBase}${genderSuffix}` : shortBase;
}

async function copyStringSafe(text: string): Promise<void> {
  if (!text) return;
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

export function PvpLeagueCard({
  input,
  score,
  speciesCatalog,
  namingConfig,
  onUpdateInput,
  ivKnown = true,
  sourceDevice = 'web',
  onSelectNicknameOverride,
  onLogPvpCandidate,
  variant = 'panel',
}: PvpLeagueCardProps) {
  const pvpNaming = useMemo(
    () => ({
      ...DEFAULT_PVP_NAMING_CONFIG,
      ...(namingConfig.pvpNaming ?? {}),
    }),
    [namingConfig.pvpNaming]
  );

  const [drawerOpen, setDrawerOpen] = useState<boolean>(false);
  const [includeXxlCombo, setIncludeXxlCombo] = useState<boolean>(
    pvpNaming.defaultXxlCombo ?? true
  );
  const [includeXxsCombo, setIncludeXxsCombo] = useState<boolean>(
    pvpNaming.defaultXxsCombo ?? true
  );
  const [selectedOptionKey, setSelectedOptionKey] = useState<string>('default');
  const [copiedKey, setCopiedKey] = useState<string | null>(null);
  const [lastCopiedString, setLastCopiedString] = useState<string | null>(null);

  const onSelectRef = useRef(onSelectNicknameOverride);
  onSelectRef.current = onSelectNicknameOverride;

  useEffect(() => {
    setIncludeXxlCombo(pvpNaming.defaultXxlCombo ?? true);
  }, [pvpNaming.defaultXxlCombo]);

  useEffect(() => {
    setIncludeXxsCombo(pvpNaming.defaultXxsCombo ?? true);
  }, [pvpNaming.defaultXxsCombo]);

  // Reset manual option lock ONLY when a different Pokémon (species/height/weight) is loaded or scanned
  const pokemonIdentity = `${input.speciesName.split(' (')[0].trim().toLowerCase()}|${input.height}|${input.weight}`;
  const prevIdentityRef = useRef(pokemonIdentity);
  useEffect(() => {
    if (prevIdentityRef.current !== pokemonIdentity) {
      prevIdentityRef.current = pokemonIdentity;
      setSelectedOptionKey('default');
      setLastCopiedString(null);
      setCopiedKey(null);
      onSelectRef.current?.(null, 'default');
    }
  }, [pokemonIdentity]);

  // If XL-size override was active and sizeClass is no longer XL, return to default mode
  useEffect(() => {
    if (selectedOptionKey === 'xl-size' && input.sizeClass !== 'XL') {
      setSelectedOptionKey('default');
      onSelectRef.current?.(null, 'default');
    }
  }, [input.sizeClass, selectedOptionKey]);

  const matchedSpecies = useMemo(
    () => findSpeciesByName(input.speciesName, speciesCatalog),
    [input.speciesName, speciesCatalog]
  );

  const isGenderSensitive = useMemo(
    () => (matchedSpecies ? isGenderSensitivePvpSpecies(matchedSpecies, speciesCatalog) : false),
    [matchedSpecies, speciesCatalog]
  );

  const activeGender: PokemonGender = useMemo(() => {
    if (input.gender && input.gender !== 'unknown') return input.gender;
    if (matchedSpecies) {
      const req = requiredGenderForSpecies(matchedSpecies);
      if (req !== 'unknown') return req;
    }
    return 'unknown';
  }, [input.gender, matchedSpecies]);

  const evaluation = useMemo(() => {
    if (!matchedSpecies) return null;
    return evaluatePvpStages(
      matchedSpecies,
      input.ivAttack,
      input.ivDefense,
      input.ivHp,
      speciesCatalog,
      input.cp,
      activeGender
    );
  }, [
    matchedSpecies,
    input.ivAttack,
    input.ivDefense,
    input.ivHp,
    speciesCatalog,
    input.cp,
    activeGender,
  ]);

  const dualMoved = Boolean(input.dualMoved);
  const legacyMove = Boolean(input.legacyMove);
  const isPurified = Boolean(input.isPurified);
  const isShadow = !isPurified && Boolean(input.isShadow);
  const isLucky = Boolean(input.isLucky);
  const isXxl = input.sizeClass === 'XXL';
  const isXxs = input.sizeClass === 'XXS';
  const isXl = input.sizeClass === 'XL';
  const xxlSymbol = namingConfig.symbols.XXL || 'X';
  const xxsSymbol = namingConfig.symbols.XXS || 'x';
  const xxsScoreDigits = namingConfig.xxsScoreDigits ?? 3;
  const activeComboScore =
    isXxl && includeXxlCombo && score.totalScore > 0
      ? score.totalScore
      : isXxs && includeXxsCombo && score.totalScore > 0
      ? score.totalScore
      : null;
  const activeComboSymbol = isXxs ? xxsSymbol : xxlSymbol;
  const activeComboDigits = isXxs ? xxsScoreDigits : namingConfig.scoreDigits;
  const shadowSym = sliceCodePoints(pvpNaming.shadowPrefix ?? 'Ⓢ', 2);
  const purifiedSym = sliceCodePoints(pvpNaming.purifiedPrefix ?? 'Ⓟ', 2);
  const activeStatusSym = isPurified ? purifiedSym : isShadow ? shadowSym : '';

  const ivTotal = input.ivAttack + input.ivDefense + input.ivHp;
  const ivPercentRounded = Math.round((ivTotal / 45) * 100);
  const isMasterEligible = ivKnown && isMasterLeagueEligibleIv(input.ivAttack, input.ivDefense, input.ivHp);

  const purifiedEval = useMemo(() => {
    if (!isShadow || !matchedSpecies) return null;
    return evaluatePurifiedPvpStages(
      matchedSpecies,
      input.ivAttack,
      input.ivDefense,
      input.ivHp,
      speciesCatalog,
      input.cp,
      activeGender
    );
  }, [
    isShadow,
    matchedSpecies,
    input.ivAttack,
    input.ivDefense,
    input.ivHp,
    speciesCatalog,
    input.cp,
    activeGender,
  ]);

  const purifiedIvs = useMemo(
    () => computePurifiedIvs(input.ivAttack, input.ivDefense, input.ivHp),
    [input.ivAttack, input.ivDefense, input.ivHp]
  );
  const purifiedIvPercentRounded = Math.round(
    ((purifiedIvs.ivAttack + purifiedIvs.ivDefense + purifiedIvs.ivHp) / 45) * 100
  );
  const isPurifiedMasterEligible =
    ivKnown &&
    isShadow &&
    isMasterLeagueEligibleIv(purifiedIvs.ivAttack, purifiedIvs.ivDefense, purifiedIvs.ivHp);

  const purifiedMasterPreview = useMemo(() => {
    if (!isPurifiedMasterEligible || !matchedSpecies) return null;
    return calculateMasterLeagueCandidate(
      matchedSpecies,
      purifiedIvs.ivAttack,
      purifiedIvs.ivDefense,
      purifiedIvs.ivHp,
      speciesCatalog,
      activeGender
    );
  }, [
    isPurifiedMasterEligible,
    matchedSpecies,
    purifiedIvs.ivAttack,
    purifiedIvs.ivDefense,
    purifiedIvs.ivHp,
    speciesCatalog,
    activeGender,
  ]);

  const masterPreview = useMemo(() => {
    if (!isMasterEligible || !matchedSpecies) return null;
    return calculateMasterLeagueCandidate(
      matchedSpecies,
      input.ivAttack,
      input.ivDefense,
      input.ivHp,
      speciesCatalog,
      activeGender
    );
  }, [
    isMasterEligible,
    matchedSpecies,
    input.ivAttack,
    input.ivDefense,
    input.ivHp,
    speciesCatalog,
    activeGender,
  ]);

  const ivPayload = useMemo(
    () =>
      ivKnown
        ? {
            ivAttack: input.ivAttack,
            ivDefense: input.ivDefense,
            ivHp: input.ivHp,
          }
        : null,
    [ivKnown, input.ivAttack, input.ivDefense, input.ivHp]
  );

  const ivsOnlyNick = useMemo(
    () =>
      formatShowcaseNickname(
        input.speciesName,
        input.sizeClass,
        score.totalScore,
        namingConfig,
        ivPayload,
        { ivsOnly: true, dualMoved, legacyMove, isShadow, isPurified }
      ),
    [
      input.speciesName,
      input.sizeClass,
      score.totalScore,
      namingConfig,
      ivPayload,
      dualMoved,
      legacyMove,
      isShadow,
      isPurified,
    ]
  );

  const purifiedIvsOnlyNick = useMemo(
    () =>
      isShadow && ivKnown
        ? formatShowcaseNickname(
            input.speciesName,
            input.sizeClass,
            score.totalScore,
            namingConfig,
            purifiedIvs,
            { ivsOnly: true, dualMoved, legacyMove, isShadow: false, isPurified: true }
          )
        : null,
    [
      isShadow,
      ivKnown,
      input.speciesName,
      input.sizeClass,
      score.totalScore,
      namingConfig,
      purifiedIvs,
      dualMoved,
      legacyMove,
    ]
  );

  const xlSizeNick = useMemo(
    () =>
      isXl
        ? formatShowcaseNickname(
            input.speciesName,
            'XL',
            score.totalScore,
            namingConfig,
            ivPayload,
            { forceIncludeSize: true, dualMoved, legacyMove, isShadow, isPurified }
          )
        : null,
    [isXl, input.speciesName, score.totalScore, namingConfig, ivPayload, dualMoved, legacyMove, isShadow, isPurified]
  );

  const defaultSizeNick = useMemo(
    () =>
      isXxl || isXxs
        ? formatShowcaseNickname(
            input.speciesName,
            input.sizeClass,
            score.totalScore,
            namingConfig,
            ivPayload,
            { dualMoved, legacyMove, isShadow, isPurified }
          )
        : null,
    [isXxl, isXxs, input.speciesName, input.sizeClass, score.totalScore, namingConfig, ivPayload, dualMoved, legacyMove, isShadow, isPurified]
  );

  const copyItems = useMemo(() => {
    if (!evaluation) return [];
    return evaluation.stages.flatMap((stage) =>
      stage.leagues.map((entry) => {
        const text = formatPvpNickname({
          speciesName: stage.species.name,
          league: entry.league,
          rank: entry.rank,
          dualMoved,
          legacyMove,
          isShadow,
          isPurified,
          shadowPrefix: pvpNaming.shadowPrefix,
          purifiedPrefix: pvpNaming.purifiedPrefix,
          xxlScore: activeComboScore,
          xxlSymbol: activeComboSymbol,
          scoreDigits: activeComboDigits,
          maxLength: namingConfig.maxLength,
          greatPrefix: pvpNaming.greatPrefix,
          ultraPrefix: pvpNaming.ultraPrefix,
          dualMoveSymbol: pvpNaming.dualMoveSymbol,
          legacyMoveSymbol: pvpNaming.legacyMoveSymbol,
          rankDigits: pvpNaming.rankDigits,
        });
        return {
          key: `pvp:${stage.species.id}-${entry.league}`,
          rawKey: `${stage.species.id}-${entry.league}`,
          stage,
          entry,
          text,
          asPurified: false,
        };
      })
    );
  }, [
    evaluation,
    dualMoved,
    legacyMove,
    isShadow,
    isPurified,
    activeComboScore,
    activeComboSymbol,
    activeComboDigits,
    namingConfig.maxLength,
    pvpNaming,
  ]);

  const purifiedCopyItems = useMemo(() => {
    if (!isShadow || !purifiedEval) return [];
    return purifiedEval.evaluation.stages.flatMap((stage) =>
      stage.leagues.map((entry) => {
        const text = formatPvpNickname({
          speciesName: stage.species.name,
          league: entry.league,
          rank: entry.rank,
          dualMoved,
          legacyMove,
          isShadow: false,
          isPurified: true,
          shadowPrefix: pvpNaming.shadowPrefix,
          purifiedPrefix: pvpNaming.purifiedPrefix,
          xxlScore: activeComboScore,
          xxlSymbol: activeComboSymbol,
          scoreDigits: activeComboDigits,
          maxLength: namingConfig.maxLength,
          greatPrefix: pvpNaming.greatPrefix,
          ultraPrefix: pvpNaming.ultraPrefix,
          dualMoveSymbol: pvpNaming.dualMoveSymbol,
          legacyMoveSymbol: pvpNaming.legacyMoveSymbol,
          rankDigits: pvpNaming.rankDigits,
        });
        return {
          key: `pvp-pur:${stage.species.id}-${entry.league}`,
          rawKey: `pur-${stage.species.id}-${entry.league}`,
          stage,
          entry,
          text,
          asPurified: true,
        };
      })
    );
  }, [
    isShadow,
    purifiedEval,
    dualMoved,
    legacyMove,
    activeComboScore,
    activeComboSymbol,
    activeComboDigits,
    namingConfig.maxLength,
    pvpNaming,
  ]);

  const greatItems = useMemo(
    () => copyItems.filter((item) => item.entry.league === 'G'),
    [copyItems]
  );

  const ultraItems = useMemo(
    () => copyItems.filter((item) => item.entry.league === 'U'),
    [copyItems]
  );

  const purifiedGreatItems = useMemo(
    () => purifiedCopyItems.filter((item) => item.entry.league === 'G'),
    [purifiedCopyItems]
  );

  const purifiedUltraItems = useMemo(
    () => purifiedCopyItems.filter((item) => item.entry.league === 'U'),
    [purifiedCopyItems]
  );

  // Keep parent readout synchronized whenever flags/IVs/config update while a non-default option is locked
  useEffect(() => {
    if (!onSelectRef.current) return;
    if (selectedOptionKey === 'default') {
      onSelectRef.current(null, 'default');
      return;
    }
    if (selectedOptionKey === 'ivs-only') {
      onSelectRef.current(ivsOnlyNick, 'ivs-only');
      return;
    }
    if (selectedOptionKey === 'ivs-only-purified' && purifiedIvsOnlyNick) {
      onSelectRef.current(purifiedIvsOnlyNick, 'ivs-only');
      return;
    }
    if (selectedOptionKey === 'xl-size' && xlSizeNick) {
      onSelectRef.current(xlSizeNick, 'xl-size');
      return;
    }
    if (selectedOptionKey.startsWith('pvp:') || selectedOptionKey.startsWith('pvp-pur:')) {
      const found =
        copyItems.find((item) => item.key === selectedOptionKey) ??
        purifiedCopyItems.find((item) => item.key === selectedOptionKey);
      if (found) {
        onSelectRef.current(
          buildCustomFormattedNickname(found.text, namingConfig.maxLength),
          'pvp'
        );
      }
    }
  }, [
    selectedOptionKey,
    ivsOnlyNick,
    purifiedIvsOnlyNick,
    xlSizeNick,
    copyItems,
    purifiedCopyItems,
    namingConfig.maxLength,
  ]);

  const skippedSummary = useMemo(() => {
    if (!evaluation) return [];
    const notes: string[] = [];
    for (const stage of evaluation.stages) {
      for (const skipped of stage.skippedLeagues) {
        if (skipped.reason.includes('>1500') || skipped.reason.includes('>2500')) {
          notes.push(
            `${stage.species.name} ${skipped.league === 'G' ? 'Great' : 'Ultra'}: ${skipped.reason}`
          );
        }
      }
    }
    return notes;
  }, [evaluation]);

  async function selectAndCopyOption(
    optionKey: string,
    mode: SelectedNamingOptionMode,
    formatted: FormattedNickname | null,
    copyTextValue: string,
    pvpStageItem?: (typeof copyItems)[number]
  ) {
    setSelectedOptionKey(optionKey);
    setCopiedKey(optionKey);
    setLastCopiedString(copyTextValue);
    onSelectRef.current?.(formatted, mode);

    // Strict tap-to-log: log ONLY explicit GL/UL clicks OR IVs Only when >93% (ivTotal >= 42).
    // Never log Normal/XS/<=93% IVs Only or XL/XXL/XXS Showcase-only clicks.
    if (onLogPvpCandidate) {
      if (mode === 'pvp' && pvpStageItem) {
        const cand = buildPvpCandidateFromTap({
          tap: {
            kind: 'pvp-league',
            stage: pvpStageItem.stage,
            rankEntry: pvpStageItem.entry,
            nickname: pvpStageItem.text,
          },
          input,
          scannedSpeciesObj: matchedSpecies,
          catalog: speciesCatalog,
          namingConfig,
          sourceDevice,
          ...(pvpStageItem.asPurified && purifiedEval
            ? {
                overrideIvs: {
                  atkIv: purifiedIvs.ivAttack,
                  defIv: purifiedIvs.ivDefense,
                  staIv: purifiedIvs.ivHp,
                },
                overrideCurrentCp: purifiedEval.purifiedCurrentCp,
                overrideCurrentLevel: purifiedEval.purifiedLevel,
                overrideIsShadow: false,
                overrideIsPurified: true,
              }
            : {}),
        });
        if (cand) onLogPvpCandidate(cand);
      } else if (mode === 'ivs-only' && optionKey === 'ivs-only-purified' && isPurifiedMasterEligible && purifiedEval) {
        const cand = buildPvpCandidateFromTap({
          tap: {
            kind: 'ivs-only',
            nickname: copyTextValue,
          },
          input,
          scannedSpeciesObj: matchedSpecies,
          catalog: speciesCatalog,
          namingConfig,
          sourceDevice,
          overrideIvs: {
            atkIv: purifiedIvs.ivAttack,
            defIv: purifiedIvs.ivDefense,
            staIv: purifiedIvs.ivHp,
          },
          overrideCurrentCp: purifiedEval.purifiedCurrentCp,
          overrideCurrentLevel: purifiedEval.purifiedLevel,
          overrideIsShadow: false,
          overrideIsPurified: true,
        });
        if (cand) onLogPvpCandidate(cand);
      } else if (mode === 'ivs-only' && isMasterEligible) {
        const cand = buildPvpCandidateFromTap({
          tap: {
            kind: 'ivs-only',
            nickname: copyTextValue,
          },
          input,
          scannedSpeciesObj: matchedSpecies,
          catalog: speciesCatalog,
          namingConfig,
          sourceDevice,
        });
        if (cand) onLogPvpCandidate(cand);
      }
    }

    await copyStringSafe(copyTextValue);
    window.setTimeout(() => {
      setCopiedKey((prev) => (prev === optionKey ? null : prev));
    }, 1500);
  }

  const isOverlay = variant === 'overlay';

  return (
    <div
      data-testid="pvp-league-card"
      className={
        isOverlay
          ? 'rounded-xl bg-slate-900/75 backdrop-blur-md border border-slate-700/60 p-2.5 sm:p-3 flex flex-col gap-2.5 text-white'
          : 'rounded-xl bg-slate-50/90 border border-slate-200 p-2.5 sm:p-4 flex flex-col gap-2.5 sm:gap-3'
      }
    >
      {/* Header Row: Title + Compact Stats Drawer Toggle */}
      <div className="flex items-center justify-between gap-2">
        <div className="flex items-center gap-1.5 min-w-0">
          <Swords
            className={`w-4 h-4 shrink-0 ${isOverlay ? 'text-sky-400' : 'text-blue-600'}`}
            aria-hidden="true"
          />
          <h3
            className={`text-xs font-bold truncate ${
              isOverlay ? 'text-slate-100' : 'text-slate-900'
            }`}
          >
            <span className="sm:hidden">PvP &amp; IVs</span>
            <span className="hidden sm:inline">PvP Leagues &amp; IV Options</span>
          </h3>
          {evaluation?.inferredLevel !== null && evaluation?.inferredLevel !== undefined && (
            <span
              className={`text-[11px] font-mono tabular-nums shrink-0 ${
                isOverlay ? 'text-slate-400' : 'text-slate-500'
              }`}
            >
              · Lv {evaluation.inferredLevel.toFixed(1)}
            </span>
          )}
        </div>

        {matchedSpecies && evaluation && (
          <button
            type="button"
            data-testid="pvp-stats-drawer-toggle"
            onClick={() => setDrawerOpen((v) => !v)}
            className={`inline-flex items-center gap-1 px-2.5 py-1 rounded-lg text-xs font-semibold border transition-colors shrink-0 ${
              isOverlay
                ? 'bg-slate-800/80 border-slate-700 text-slate-200 hover:bg-slate-700/80'
                : 'bg-white border-slate-200 text-slate-700 hover:bg-slate-100'
            }`}
          >
            Stats
            {drawerOpen ? (
              <ChevronUp className="w-3.5 h-3.5" aria-hidden="true" />
            ) : (
              <ChevronDown className="w-3.5 h-3.5" aria-hidden="true" />
            )}
          </button>
        )}
      </div>

      {/* 1-Tap Flag Strip: Dual Move, Legacy, Shadow / Purified (mutually exclusive), Lucky */}
      <div
        data-testid="pvp-flag-strip"
        className="flex flex-wrap items-center gap-1"
      >
        <button
          type="button"
          data-testid="pvp-toggle-dual-move"
          aria-pressed={dualMoved}
          onClick={() => onUpdateInput({ ...input, dualMoved: !dualMoved })}
          className={`px-2 py-1 rounded-md text-[11px] font-semibold border transition-colors whitespace-nowrap ${
            dualMoved
              ? isOverlay
                ? 'bg-emerald-500/25 border-emerald-400/70 text-emerald-200'
                : 'bg-emerald-600 border-emerald-600 text-white'
              : isOverlay
              ? 'bg-slate-800/80 border-slate-700 text-slate-300'
              : 'bg-white border-slate-200 text-slate-600 hover:bg-slate-100'
          }`}
        >
          2nd ({pvpNaming.dualMoveSymbol || '2'})
        </button>

        <button
          type="button"
          data-testid="pvp-toggle-legacy-move"
          aria-pressed={legacyMove}
          onClick={() => onUpdateInput({ ...input, legacyMove: !legacyMove })}
          className={`px-2 py-1 rounded-md text-[11px] font-semibold border transition-colors whitespace-nowrap ${
            legacyMove
              ? isOverlay
                ? 'bg-sky-500/25 border-sky-400/70 text-sky-200'
                : 'bg-blue-600 border-blue-600 text-white'
              : isOverlay
              ? 'bg-slate-800/80 border-slate-700 text-slate-300'
              : 'bg-white border-slate-200 text-slate-600 hover:bg-slate-100'
          }`}
        >
          Legacy ({pvpNaming.legacyMoveSymbol || '+'})
        </button>

        <button
          type="button"
          data-testid="pvp-toggle-shadow"
          aria-pressed={isShadow}
          onClick={() =>
            onUpdateInput({
              ...input,
              isShadow: !isShadow,
              isPurified: false,
            })
          }
          className={`px-2 py-1 rounded-md text-[11px] font-semibold border transition-colors whitespace-nowrap ${
            isShadow
              ? isOverlay
                ? 'bg-purple-500/30 border-purple-400 text-purple-100'
                : 'bg-purple-700 border-purple-700 text-white'
              : isOverlay
              ? 'bg-slate-800/80 border-slate-700 text-slate-300'
              : 'bg-white border-slate-200 text-slate-600 hover:bg-slate-100'
          }`}
        >
          Shd
        </button>

        <button
          type="button"
          data-testid="pvp-toggle-purified"
          aria-pressed={isPurified}
          onClick={() =>
            onUpdateInput({
              ...input,
              isPurified: !isPurified,
              isShadow: false,
            })
          }
          className={`px-2 py-1 rounded-md text-[11px] font-semibold border transition-colors whitespace-nowrap ${
            isPurified
              ? isOverlay
                ? 'bg-sky-400/25 border-sky-300 text-sky-100'
                : 'bg-sky-600 border-sky-600 text-white'
              : isOverlay
              ? 'bg-slate-800/80 border-slate-700 text-slate-300'
              : 'bg-white border-slate-200 text-slate-600 hover:bg-slate-100'
          }`}
        >
          Pur
        </button>

        <button
          type="button"
          data-testid="pvp-toggle-lucky"
          aria-pressed={isLucky}
          onClick={() => onUpdateInput({ ...input, isLucky: !isLucky })}
          className={`px-2 py-1 rounded-md text-[11px] font-semibold border transition-colors whitespace-nowrap ${
            isLucky
              ? isOverlay
                ? 'bg-amber-400/25 border-amber-300 text-amber-100'
                : 'bg-amber-500 border-amber-500 text-slate-950'
              : isOverlay
              ? 'bg-slate-800/80 border-slate-700 text-slate-300'
              : 'bg-white border-slate-200 text-slate-600 hover:bg-slate-100'
          }`}
        >
          Lck
        </button>

        {isGenderSensitive && (
          <div
            role="group"
            aria-label="Pokémon gender for PvP evolutions"
            data-testid="pvp-gender-selector"
            className="inline-flex items-center rounded-md overflow-hidden border border-slate-300/60 ml-auto"
          >
            {(
              [
                { value: 'unknown', label: 'All' },
                { value: 'male', label: '♂' },
                { value: 'female', label: '♀' },
              ] as const
            ).map((opt) => {
              const active = activeGender === opt.value;
              return (
                <button
                  key={opt.value}
                  type="button"
                  data-testid={`pvp-gender-btn-${opt.value}`}
                  aria-pressed={active}
                  onClick={() => {
                    const targetSibling =
                      matchedSpecies && opt.value !== 'unknown'
                        ? speciesCatalog.find(
                            (s) =>
                              s.dexNumber === matchedSpecies.dexNumber &&
                              (s.form ?? '').toUpperCase() === opt.value.toUpperCase()
                          )
                        : undefined;
                    onUpdateInput({
                      ...input,
                      gender: opt.value,
                      ...(targetSibling
                        ? {
                            speciesName: targetSibling.name,
                            baseHeight: targetSibling.baseHeight,
                            baseWeight: targetSibling.baseWeight,
                            xxlMaxRatio: targetSibling.xxlMaxRatio,
                          }
                        : {}),
                    });
                  }}
                  className={`px-2 py-1 text-[11px] font-semibold transition-colors ${
                    active
                      ? opt.value === 'male'
                        ? isOverlay
                          ? 'bg-sky-500/40 text-sky-100'
                          : 'bg-sky-600 text-white'
                        : opt.value === 'female'
                        ? isOverlay
                          ? 'bg-pink-500/40 text-pink-100'
                          : 'bg-pink-600 text-white'
                        : isOverlay
                        ? 'bg-slate-600 text-white'
                        : 'bg-slate-800 text-white'
                      : isOverlay
                      ? 'bg-slate-800/80 text-slate-300 hover:bg-slate-700/80'
                      : 'bg-white text-slate-600 hover:bg-slate-100'
                  }`}
                >
                  {opt.label}
                </button>
              );
            })}
          </div>
        )}
      </div>

      {/* Three-Column Options Grid: Col 1 = Great League | Col 2 = Ultra League | Col 3 = IVs (+ Conditional Size) */}
      <div
        data-testid="pvp-three-col-options"
        className="grid grid-cols-3 gap-1.5 sm:gap-2 items-start"
      >
        {/* Column 1: Reachable Great League (<= 1500 CP) Copy Buttons */}
        <div data-testid="pvp-great-column" className="flex flex-col gap-1.5 min-w-0">
          <span
            className={`text-[11px] font-semibold ${
              isOverlay ? 'text-sky-300' : 'text-blue-700'
            }`}
          >
            Great
          </span>

          {greatItems.length > 0 ? (
            greatItems.map((item) => {
              const isSelected = selectedOptionKey === item.key;
              const isCopied = copiedKey === item.key;
              const btnClass =
                isCopied || isSelected
                  ? isOverlay
                    ? 'bg-emerald-600/40 border-emerald-400 text-emerald-50 ring-1 ring-emerald-400/50'
                    : 'bg-emerald-600 border-emerald-600 text-white'
                  : isOverlay
                  ? 'bg-blue-600/25 border-blue-400/50 text-sky-100 hover:bg-blue-600/40'
                  : 'bg-blue-50 border-blue-200 text-blue-900 hover:bg-blue-100';

              return (
                <button
                  key={item.key}
                  type="button"
                  data-testid={`pvp-copy-btn-${item.stage.species.id}-${item.entry.league}`}
                  aria-pressed={isSelected}
                  onClick={() =>
                    void selectAndCopyOption(
                      item.key,
                      'pvp',
                      buildCustomFormattedNickname(item.text, namingConfig.maxLength),
                      item.text,
                      item
                    )
                  }
                  title={`Select, copy & log ${item.text} (${item.stage.species.name} Great League #${item.entry.rank})`}
                  className={`w-full min-h-[44px] px-1.5 sm:px-2 py-1.5 rounded-lg border text-[11px] font-semibold flex flex-col items-stretch justify-center gap-0.5 text-left transition-colors ${btnClass}`}
                >
                  <span className="flex items-center justify-between gap-1 min-w-0 w-full">
                    <span className="truncate flex items-center gap-1 min-w-0">
                      <span className="font-mono tabular-nums shrink-0">
                        {pvpNaming.greatPrefix}
                        {activeStatusSym}#{item.entry.rank}
                      </span>
                      <span className="truncate">{shortStageLabel(item.stage.species.name)}</span>
                      <span className="font-mono text-[9.5px] opacity-80 shrink-0">
                        @{item.entry.targetCp}CP
                      </span>
                    </span>
                    {isCopied || isSelected ? (
                      <Check className="w-3 h-3 shrink-0" aria-hidden="true" />
                    ) : (
                      <Copy className="hidden sm:block w-3 h-3 opacity-60 shrink-0" aria-hidden="true" />
                    )}
                  </span>
                  <span className="font-mono text-[9.5px] sm:text-[10.5px] tracking-tighter sm:tracking-normal opacity-90 truncate">
                    {item.text}
                  </span>
                </button>
              );
            })
          ) : (
            <p
              className={`text-[11px] leading-snug py-1.5 ${
                isOverlay ? 'text-slate-400' : 'text-slate-400'
              }`}
            >
              {input.cp && input.cp > 1500 ? '>1500 CP' : '—'}
            </p>
          )}

          {isShadow && purifiedGreatItems.length > 0 && (
            <div
              data-testid="pvp-purified-great-section"
              className="flex flex-col gap-1 pt-1 mt-0.5 border-t border-sky-400/30"
            >
              <span
                className={`text-[10px] font-semibold font-mono ${
                  isOverlay ? 'text-sky-300' : 'text-sky-700'
                }`}
              >
                Purify (+2) · {purifiedIvs.ivAttack}/{purifiedIvs.ivDefense}/{purifiedIvs.ivHp}
              </span>
              {purifiedGreatItems.map((item) => {
                const isSelected = selectedOptionKey === item.key;
                const isCopied = copiedKey === item.key;
                const btnClass =
                  isCopied || isSelected
                    ? isOverlay
                      ? 'bg-emerald-600/40 border-emerald-400 text-emerald-50 ring-1 ring-emerald-400/50'
                      : 'bg-emerald-600 border-emerald-600 text-white'
                    : isOverlay
                    ? 'bg-sky-500/20 border-sky-300/50 text-sky-100 hover:bg-sky-500/35'
                    : 'bg-sky-50 border-sky-200 text-sky-900 hover:bg-sky-100';

                return (
                  <button
                    key={item.key}
                    type="button"
                    data-testid={`pvp-pur-copy-btn-${item.stage.species.id}-${item.entry.league}`}
                    aria-pressed={isSelected}
                    onClick={() =>
                      void selectAndCopyOption(
                        item.key,
                        'pvp',
                        buildCustomFormattedNickname(item.text, namingConfig.maxLength),
                        item.text,
                        item
                      )
                    }
                    title={`Purified (+2): ${item.text} (${item.stage.species.name} Great League #${item.entry.rank} @${item.entry.targetCp}CP)`}
                    className={`w-full min-h-[44px] px-1.5 sm:px-2 py-1.5 rounded-lg border text-[11px] font-semibold flex flex-col items-stretch justify-center gap-0.5 text-left transition-colors ${btnClass}`}
                  >
                    <span className="flex items-center justify-between gap-1 min-w-0 w-full">
                      <span className="truncate flex items-center gap-1 min-w-0">
                        <span className="font-mono tabular-nums shrink-0">
                          {pvpNaming.greatPrefix}
                          {purifiedSym}#{item.entry.rank}
                        </span>
                        <span className="truncate">{shortStageLabel(item.stage.species.name)}</span>
                        <span className="font-mono text-[9.5px] opacity-80 shrink-0">
                          @{item.entry.targetCp}CP
                        </span>
                      </span>
                      {isCopied || isSelected ? (
                        <Check className="w-3 h-3 shrink-0" aria-hidden="true" />
                      ) : (
                        <Copy className="hidden sm:block w-3 h-3 opacity-60 shrink-0" aria-hidden="true" />
                      )}
                    </span>
                    <span className="font-mono text-[9.5px] sm:text-[10.5px] tracking-tighter sm:tracking-normal opacity-90 truncate">
                      {item.text}
                    </span>
                  </button>
                );
              })}
            </div>
          )}
        </div>

        {/* Column 2: Reachable Ultra League (<= 2500 CP) Copy Buttons */}
        <div data-testid="pvp-ultra-column" className="flex flex-col gap-1.5 min-w-0">
          <span
            className={`text-[11px] font-semibold ${
              isOverlay ? 'text-amber-300' : 'text-amber-700'
            }`}
          >
            Ultra
          </span>

          {ultraItems.length > 0 ? (
            ultraItems.map((item) => {
              const isSelected = selectedOptionKey === item.key;
              const isCopied = copiedKey === item.key;
              const btnClass =
                isCopied || isSelected
                  ? isOverlay
                    ? 'bg-emerald-600/40 border-emerald-400 text-emerald-50 ring-1 ring-emerald-400/50'
                    : 'bg-emerald-600 border-emerald-600 text-white'
                  : isOverlay
                  ? 'bg-amber-500/20 border-amber-400/50 text-amber-100 hover:bg-amber-500/35'
                  : 'bg-amber-50 border-amber-200 text-amber-900 hover:bg-amber-100';

              return (
                <button
                  key={item.key}
                  type="button"
                  data-testid={`pvp-copy-btn-${item.stage.species.id}-${item.entry.league}`}
                  aria-pressed={isSelected}
                  onClick={() =>
                    void selectAndCopyOption(
                      item.key,
                      'pvp',
                      buildCustomFormattedNickname(item.text, namingConfig.maxLength),
                      item.text,
                      item
                    )
                  }
                  title={`Select, copy & log ${item.text} (${item.stage.species.name} Ultra League #${item.entry.rank})`}
                  className={`w-full min-h-[44px] px-1.5 sm:px-2 py-1.5 rounded-lg border text-[11px] font-semibold flex flex-col items-stretch justify-center gap-0.5 text-left transition-colors ${btnClass}`}
                >
                  <span className="flex items-center justify-between gap-1 min-w-0 w-full">
                    <span className="truncate flex items-center gap-1 min-w-0">
                      <span className="font-mono tabular-nums shrink-0">
                        {pvpNaming.ultraPrefix}
                        {activeStatusSym}#{item.entry.rank}
                      </span>
                      <span className="truncate">{shortStageLabel(item.stage.species.name)}</span>
                      <span className="font-mono text-[9.5px] opacity-80 shrink-0">
                        @{item.entry.targetCp}CP
                      </span>
                    </span>
                    {isCopied || isSelected ? (
                      <Check className="w-3 h-3 shrink-0" aria-hidden="true" />
                    ) : (
                      <Copy className="hidden sm:block w-3 h-3 opacity-60 shrink-0" aria-hidden="true" />
                    )}
                  </span>
                  <span className="font-mono text-[9.5px] sm:text-[10.5px] tracking-tighter sm:tracking-normal opacity-90 truncate">
                    {item.text}
                  </span>
                </button>
              );
            })
          ) : (
            <p
              className={`text-[11px] leading-snug py-1.5 ${
                isOverlay ? 'text-slate-400' : 'text-slate-400'
              }`}
            >
              {input.cp && input.cp > 2500 ? '>2500 CP' : 'Max ≤1500'}
            </p>
          )}

          {isShadow && purifiedUltraItems.length > 0 && (
            <div
              data-testid="pvp-purified-ultra-section"
              className="flex flex-col gap-1 pt-1 mt-0.5 border-t border-sky-400/30"
            >
              <span
                className={`text-[10px] font-semibold font-mono ${
                  isOverlay ? 'text-sky-300' : 'text-sky-700'
                }`}
              >
                Purify (+2) · {purifiedIvs.ivAttack}/{purifiedIvs.ivDefense}/{purifiedIvs.ivHp}
              </span>
              {purifiedUltraItems.map((item) => {
                const isSelected = selectedOptionKey === item.key;
                const isCopied = copiedKey === item.key;
                const btnClass =
                  isCopied || isSelected
                    ? isOverlay
                      ? 'bg-emerald-600/40 border-emerald-400 text-emerald-50 ring-1 ring-emerald-400/50'
                      : 'bg-emerald-600 border-emerald-600 text-white'
                    : isOverlay
                    ? 'bg-sky-500/20 border-sky-300/50 text-sky-100 hover:bg-sky-500/35'
                    : 'bg-sky-50 border-sky-200 text-sky-900 hover:bg-sky-100';

                return (
                  <button
                    key={item.key}
                    type="button"
                    data-testid={`pvp-pur-copy-btn-${item.stage.species.id}-${item.entry.league}`}
                    aria-pressed={isSelected}
                    onClick={() =>
                      void selectAndCopyOption(
                        item.key,
                        'pvp',
                        buildCustomFormattedNickname(item.text, namingConfig.maxLength),
                        item.text,
                        item
                      )
                    }
                    title={`Purified (+2): ${item.text} (${item.stage.species.name} Ultra League #${item.entry.rank} @${item.entry.targetCp}CP)`}
                    className={`w-full min-h-[44px] px-1.5 sm:px-2 py-1.5 rounded-lg border text-[11px] font-semibold flex flex-col items-stretch justify-center gap-0.5 text-left transition-colors ${btnClass}`}
                  >
                    <span className="flex items-center justify-between gap-1 min-w-0 w-full">
                      <span className="truncate flex items-center gap-1 min-w-0">
                        <span className="font-mono tabular-nums shrink-0">
                          {pvpNaming.ultraPrefix}
                          {purifiedSym}#{item.entry.rank}
                        </span>
                        <span className="truncate">{shortStageLabel(item.stage.species.name)}</span>
                        <span className="font-mono text-[9.5px] opacity-80 shrink-0">
                          @{item.entry.targetCp}CP
                        </span>
                      </span>
                      {isCopied || isSelected ? (
                        <Check className="w-3 h-3 shrink-0" aria-hidden="true" />
                      ) : (
                        <Copy className="hidden sm:block w-3 h-3 opacity-60 shrink-0" aria-hidden="true" />
                      )}
                    </span>
                    <span className="font-mono text-[9.5px] sm:text-[10.5px] tracking-tighter sm:tracking-normal opacity-90 truncate">
                      {item.text}
                    </span>
                  </button>
                );
              })}
            </div>
          )}
        </div>

        {/* Column 3: IVs (IVs Only + 👑 ML Highlight when >=42/45 (>93%) + Conditional XL/XXL Size) */}
        <div data-testid="pvp-ivs-column" className="flex flex-col gap-1.5 min-w-0">
          <span
            className={`text-[11px] font-semibold ${
              isMasterEligible
                ? isOverlay
                  ? 'text-amber-300'
                  : 'text-amber-700'
                : isOverlay
                ? 'text-slate-300'
                : 'text-slate-600'
            }`}
          >
            {isMasterEligible ? 'IVs · ML' : 'IVs'}
          </span>

          {/* Top Option: IVs Only (highlights with 👑 ML and logs Master League when ivTotal >= 42) */}
          <button
            type="button"
            data-testid="option-ivs-only-btn"
            aria-pressed={selectedOptionKey === 'ivs-only'}
            onClick={() =>
              void selectAndCopyOption('ivs-only', 'ivs-only', ivsOnlyNick, ivsOnlyNick.text)
            }
            title={
              isMasterEligible
                ? `Select, copy & log ${ivsOnlyNick.text} (Master League >93% IV · Lv50 ${masterPreview?.targetSpecies.name ?? input.speciesName})`
                : `Select & copy ${ivsOnlyNick.text} (IVs only, no sizing)`
            }
            className={`w-full min-h-[44px] px-1.5 sm:px-2 py-1.5 rounded-lg border text-[11px] font-semibold flex flex-col items-stretch justify-center gap-0.5 text-left transition-colors ${
              copiedKey === 'ivs-only' || selectedOptionKey === 'ivs-only'
                ? isOverlay
                  ? 'bg-emerald-600/40 border-emerald-400 text-emerald-50 ring-1 ring-emerald-400/50'
                  : 'bg-emerald-600 border-emerald-600 text-white'
                : isMasterEligible
                ? isOverlay
                  ? 'bg-amber-500/25 border-amber-400/80 text-amber-100 hover:bg-amber-500/40 ring-1 ring-amber-400/30'
                  : 'bg-amber-50 border-amber-400 text-amber-950 hover:bg-amber-100'
                : isOverlay
                ? 'bg-slate-800/85 border-slate-600/80 text-slate-100 hover:bg-slate-700/85'
                : 'bg-white border-slate-200 text-slate-800 hover:bg-slate-100'
            }`}
          >
            <span className="flex items-center justify-between gap-1 w-full">
              <span className="truncate flex items-center gap-1">
                <span>IVs Only</span>
                {isMasterEligible && (
                  <span
                    data-testid="master-league-badge"
                    className={`inline-flex items-center gap-0.5 text-[10px] font-bold ${
                      copiedKey === 'ivs-only' || selectedOptionKey === 'ivs-only'
                        ? 'text-white'
                        : isOverlay
                        ? 'text-amber-300'
                        : 'text-amber-700'
                    }`}
                  >
                    <Crown className="w-2.5 h-2.5 shrink-0" aria-hidden="true" />
                    ML {ivPercentRounded}%
                  </span>
                )}
              </span>
              {copiedKey === 'ivs-only' || selectedOptionKey === 'ivs-only' ? (
                <Check className="w-3 h-3 shrink-0" aria-hidden="true" />
              ) : (
                <Copy className="hidden sm:block w-3 h-3 opacity-60 shrink-0" aria-hidden="true" />
              )}
            </span>
            <span className="font-mono text-[9.5px] sm:text-[10.5px] tracking-tighter sm:tracking-normal opacity-90 truncate">
              {ivsOnlyNick.text || '—'}
            </span>
          </button>

          {/* Below IVs Only on Shadow when Purified qualifies for Master League (>93%) */}
          {isPurifiedMasterEligible && purifiedIvsOnlyNick && (
            <button
              type="button"
              data-testid="option-purified-ml-btn"
              aria-pressed={selectedOptionKey === 'ivs-only-purified'}
              onClick={() =>
                void selectAndCopyOption(
                  'ivs-only-purified',
                  'ivs-only',
                  purifiedIvsOnlyNick,
                  purifiedIvsOnlyNick.text
                )
              }
              title={`Purified Master League >93% (${purifiedIvs.ivAttack}/${purifiedIvs.ivDefense}/${purifiedIvs.ivHp} · Lv50 ${purifiedMasterPreview?.targetSpecies.name ?? input.speciesName})`}
              className={`w-full min-h-[44px] px-1.5 sm:px-2 py-1.5 rounded-lg border text-[11px] font-semibold flex flex-col items-stretch justify-center gap-0.5 text-left transition-colors ${
                copiedKey === 'ivs-only-purified' || selectedOptionKey === 'ivs-only-purified'
                  ? isOverlay
                    ? 'bg-emerald-600/40 border-emerald-400 text-emerald-50 ring-1 ring-emerald-400/50'
                    : 'bg-emerald-600 border-emerald-600 text-white'
                  : isOverlay
                  ? 'bg-sky-500/20 border-sky-300/60 text-sky-100 hover:bg-sky-500/35'
                  : 'bg-sky-50 border-sky-300 text-sky-900 hover:bg-sky-100'
              }`}
            >
              <span className="flex items-center justify-between gap-1 w-full">
                <span className="truncate flex items-center gap-1">
                  <span>Pur {purifiedIvPercentRounded}% · ML</span>
                </span>
                {copiedKey === 'ivs-only-purified' || selectedOptionKey === 'ivs-only-purified' ? (
                  <Check className="w-3 h-3 shrink-0" aria-hidden="true" />
                ) : (
                  <Copy className="hidden sm:block w-3 h-3 opacity-60 shrink-0" aria-hidden="true" />
                )}
              </span>
              <span className="font-mono text-[9.5px] sm:text-[10.5px] tracking-tighter sm:tracking-normal opacity-90 truncate">
                {purifiedIvsOnlyNick.text}
              </span>
            </button>
          )}

          {/* Below IVs Only: Optional "XL Size" ONLY when Pokémon is XL (never Normal or XS) */}
          {isXl && xlSizeNick && (
            <button
              type="button"
              data-testid="option-xl-size-btn"
              aria-pressed={selectedOptionKey === 'xl-size'}
              onClick={() =>
                void selectAndCopyOption('xl-size', 'xl-size', xlSizeNick, xlSizeNick.text)
              }
              title={`Show & prepend XL size info: ${xlSizeNick.text}`}
              className={`w-full min-h-[44px] px-1.5 sm:px-2 py-1.5 rounded-lg border text-[11px] font-semibold flex flex-col items-stretch justify-center gap-0.5 text-left transition-colors ${
                copiedKey === 'xl-size' || selectedOptionKey === 'xl-size'
                  ? isOverlay
                    ? 'bg-emerald-600/40 border-emerald-400 text-emerald-50 ring-1 ring-emerald-400/50'
                    : 'bg-emerald-600 border-emerald-600 text-white'
                  : isOverlay
                  ? 'bg-amber-500/20 border-amber-400/50 text-amber-100 hover:bg-amber-500/35'
                  : 'bg-amber-50 border-amber-200 text-amber-900 hover:bg-amber-100'
              }`}
            >
              <span className="flex items-center justify-between gap-1 w-full">
                <span className="truncate">XL Size</span>
                {copiedKey === 'xl-size' || selectedOptionKey === 'xl-size' ? (
                  <Check className="w-3 h-3 shrink-0" aria-hidden="true" />
                ) : (
                  <Copy className="hidden sm:block w-3 h-3 opacity-60 shrink-0" aria-hidden="true" />
                )}
              </span>
              <span className="font-mono text-[9.5px] sm:text-[10.5px] tracking-tighter sm:tracking-normal opacity-90 truncate">
                {xlSizeNick.text}
              </span>
            </button>
          )}

          {/* Below IVs Only on XXL / XXS: 1-tap return to default XXL/XXS Size + IV format */}
          {(isXxl || isXxs) && defaultSizeNick && (
            <button
              type="button"
              data-testid="option-default-size-btn"
              aria-pressed={selectedOptionKey === 'default'}
              onClick={() =>
                void selectAndCopyOption('default', 'default', null, defaultSizeNick.text)
              }
              title={`Select & copy ${defaultSizeNick.text} (${input.sizeClass} Showcase + IVs)`}
              className={`w-full min-h-[44px] px-1.5 sm:px-2 py-1.5 rounded-lg border text-[11px] font-semibold flex flex-col items-stretch justify-center gap-0.5 text-left transition-colors ${
                copiedKey === 'default' || selectedOptionKey === 'default'
                  ? isOverlay
                    ? 'bg-sky-600/35 border-sky-400 text-sky-50'
                    : 'bg-slate-900 border-slate-900 text-white'
                  : isOverlay
                  ? 'bg-slate-800/85 border-slate-600/80 text-slate-200 hover:bg-slate-700/85'
                  : 'bg-white border-slate-200 text-slate-700 hover:bg-slate-100'
              }`}
            >
              <span className="flex items-center justify-between gap-1 w-full">
                <span className="truncate">{input.sizeClass} Size</span>
                {copiedKey === 'default' || selectedOptionKey === 'default' ? (
                  <Check className="w-3 h-3 shrink-0" aria-hidden="true" />
                ) : (
                  <Copy className="hidden sm:block w-3 h-3 opacity-60 shrink-0" aria-hidden="true" />
                )}
              </span>
              <span className="font-mono text-[9.5px] sm:text-[10.5px] tracking-tighter sm:tracking-normal opacity-90 truncate">
                {defaultSizeNick.text}
              </span>
            </button>
          )}
        </div>
      </div>

      {/* Last Copied String Feedback */}
      {lastCopiedString && (
        <div
          data-testid="pvp-last-copied"
          className={`flex items-center justify-between gap-2 text-[11px] font-mono rounded-lg px-2.5 py-1.5 ${
            isOverlay
              ? 'bg-slate-950/60 text-emerald-300 border border-emerald-500/30'
              : 'bg-slate-900 text-white'
          }`}
        >
          <span className="truncate">
            Active &amp; Copied: <strong>{lastCopiedString}</strong> ({lastCopiedString.length}/
            {namingConfig.maxLength})
          </span>
          <span className="text-[10px] opacity-75 shrink-0">Locked</span>
        </div>
      )}

      {/* Expandable Stats & Move Combo Drawer */}
      {drawerOpen && matchedSpecies && evaluation && (
        <div
          data-testid="pvp-stats-drawer"
          className={`pt-2.5 border-t flex flex-col gap-2.5 ${
            isOverlay ? 'border-slate-700/70' : 'border-slate-200'
          }`}
        >
          <div className="flex flex-wrap items-center gap-1.5">
            {isXxl && (
              <button
                type="button"
                data-testid="pvp-toggle-xxl-combo"
                onClick={() => setIncludeXxlCombo((v) => !v)}
                className={`px-2.5 py-1 rounded-lg text-[11px] font-semibold border transition-colors ${
                  includeXxlCombo
                    ? isOverlay
                      ? 'bg-amber-500/30 border-amber-400 text-amber-100'
                      : 'bg-amber-500 border-amber-500 text-slate-950'
                    : isOverlay
                    ? 'bg-slate-800/80 border-slate-700 text-slate-300'
                    : 'bg-white border-slate-200 text-slate-600 hover:bg-slate-100'
                }`}
              >
                XXL Combo: {includeXxlCombo ? 'ON' : 'OFF'}
              </button>
            )}

            {isXxs && (
              <button
                type="button"
                data-testid="pvp-toggle-xxs-combo"
                onClick={() => setIncludeXxsCombo((v) => !v)}
                className={`px-2.5 py-1 rounded-lg text-[11px] font-semibold border transition-colors ${
                  includeXxsCombo
                    ? isOverlay
                      ? 'bg-amber-500/30 border-amber-400 text-amber-100'
                      : 'bg-amber-500 border-amber-500 text-slate-950'
                    : isOverlay
                    ? 'bg-slate-800/80 border-slate-700 text-slate-300'
                    : 'bg-white border-slate-200 text-slate-600 hover:bg-slate-100'
                }`}
              >
                XXS Combo: {includeXxsCombo ? 'ON' : 'OFF'}
              </button>
            )}

            {isMasterEligible && masterPreview && (
              <span
                className={`text-[11px] font-mono ${
                  isOverlay ? 'text-amber-300' : 'text-amber-800'
                }`}
              >
                ML Lv50 {masterPreview.targetSpecies.name}: CP {masterPreview.rankEntry.targetCp} (#
                {masterPreview.rankEntry.rank} · {masterPreview.rankEntry.statProductPct.toFixed(1)}%)
              </span>
            )}

            <label
              className={`ml-auto inline-flex items-center gap-1 text-[11px] font-medium ${
                isOverlay ? 'text-slate-300' : 'text-slate-600'
              }`}
            >
              <span>CP</span>
              <input
                type="number"
                min={10}
                max={6000}
                placeholder="Any"
                value={input.cp ?? ''}
                onChange={(e) => {
                  const val = e.target.value.trim();
                  const num = val === '' ? undefined : Number(val);
                  onUpdateInput({
                    ...input,
                    cp:
                      typeof num === 'number' && Number.isFinite(num) && num >= 10
                        ? num
                        : undefined,
                  });
                }}
                className={`w-16 px-1.5 py-0.5 rounded-md border font-mono text-[11px] tabular-nums ${
                  isOverlay
                    ? 'bg-slate-950/70 border-slate-700 text-white'
                    : 'bg-white border-slate-300 text-slate-900'
                }`}
              />
            </label>
          </div>

          {/* Per-Stage Reachable Great & Ultra Stats Table */}
          {(copyItems.length > 0 || purifiedCopyItems.length > 0) && (
            <div
              className={`overflow-x-auto rounded-lg border ${
                isOverlay ? 'border-slate-700/70' : 'border-slate-200 bg-white'
              }`}
            >
              <table className="w-full text-[11px] font-mono text-left">
                <thead
                  className={
                    isOverlay
                      ? 'bg-slate-950/60 text-slate-400'
                      : 'bg-slate-100/80 text-slate-500'
                  }
                >
                  <tr>
                    <th className="px-2 py-1.5 font-sans font-semibold">Stage</th>
                    <th className="px-1.5 py-1.5 font-sans font-semibold">Lg</th>
                    <th className="px-1.5 py-1.5 font-sans font-semibold">Rank</th>
                    <th className="px-1.5 py-1.5 font-sans font-semibold">CP / Lv</th>
                    <th className="px-1.5 py-1.5 font-sans font-semibold">Atk/Def/HP</th>
                    <th className="px-2 py-1.5 font-sans font-semibold text-right">String</th>
                  </tr>
                </thead>
                <tbody
                  className={
                    isOverlay
                      ? 'divide-y divide-slate-800/80'
                      : 'divide-y divide-slate-100'
                  }
                >
                  {[...copyItems, ...purifiedCopyItems].map((item) => (
                    <tr
                      key={`row-${item.key}`}
                      onClick={() =>
                        void selectAndCopyOption(
                          item.key,
                          'pvp',
                          buildCustomFormattedNickname(item.text, namingConfig.maxLength),
                          item.text,
                          item
                        )
                      }
                      className={`cursor-pointer transition-colors ${
                        selectedOptionKey === item.key
                          ? isOverlay
                            ? 'bg-emerald-950/40'
                            : 'bg-emerald-50/70'
                          : isOverlay
                          ? 'hover:bg-slate-800/60'
                          : 'hover:bg-blue-50/60'
                      }`}
                    >
                      <td
                        className={`px-2 py-1.5 font-sans font-semibold ${
                          isOverlay ? 'text-slate-100' : 'text-slate-900'
                        }`}
                      >
                        {formatPvpStageLabel(item.stage.species.name)}
                        {item.asPurified ? (
                          <span
                            className={`ml-1 text-[10px] font-mono ${
                              isOverlay ? 'text-sky-300' : 'text-sky-700'
                            }`}
                          >
                            Pur
                          </span>
                        ) : isShadow ? (
                          <span
                            className={`ml-1 text-[10px] font-mono ${
                              isOverlay ? 'text-purple-300' : 'text-purple-700'
                            }`}
                          >
                            Shd
                          </span>
                        ) : null}
                      </td>
                      <td
                        className={`px-1.5 py-1.5 font-bold ${
                          item.entry.league === 'G'
                            ? isOverlay
                              ? 'text-sky-400'
                              : 'text-blue-600'
                            : isOverlay
                            ? 'text-amber-400'
                            : 'text-amber-700'
                        }`}
                      >
                        {item.entry.league}
                      </td>
                      <td className="px-1.5 py-1.5 tabular-nums">
                        #{item.entry.rank}{' '}
                        <span className={isOverlay ? 'text-slate-400' : 'text-slate-500'}>
                          ({item.entry.statProductPct.toFixed(1)}%)
                        </span>
                      </td>
                      <td className="px-1.5 py-1.5 tabular-nums whitespace-nowrap">
                        {item.entry.targetCp} · L{item.entry.targetLevel.toFixed(1)}
                      </td>
                      <td
                        className={`px-1.5 py-1.5 tabular-nums whitespace-nowrap ${
                          isOverlay ? 'text-slate-300' : 'text-slate-600'
                        }`}
                      >
                        {Math.round(item.entry.effectiveAttack)}/
                        {Math.round(item.entry.effectiveDefense)}/{item.entry.effectiveHp}
                      </td>
                      <td className="px-2 py-1.5 text-right font-semibold whitespace-nowrap">
                        {copiedKey === item.key || selectedOptionKey === item.key ? (
                          <span className="text-emerald-500">{item.text} ✓</span>
                        ) : (
                          <span>{item.text}</span>
                        )}
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}

          {skippedSummary.length > 0 && (
            <p className={`text-[11px] ${isOverlay ? 'text-amber-300/90' : 'text-amber-700'}`}>
              Hidden above CP cap: {skippedSummary.join(' · ')}
            </p>
          )}
        </div>
      )}
    </div>
  );
}
