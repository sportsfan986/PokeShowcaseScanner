import React, { useEffect, useMemo, useState } from 'react';
import { Check, ChevronDown, ChevronUp, Copy, Swords } from 'lucide-react';
import { findSpeciesByName } from '../data/pokemonSpecies';
import type { NamingConfig, PokemonSpecies, ScanInput, ScoreBreakdown } from '../types/showcase';
import { evaluatePvpStages, formatPvpNickname } from '../utils/pvpRanking';
import { DEFAULT_PVP_NAMING_CONFIG } from '../utils/showcase';

interface PvpLeagueCardProps {
  input: ScanInput;
  score: ScoreBreakdown;
  speciesCatalog: PokemonSpecies[];
  namingConfig: NamingConfig;
  onUpdateInput: (next: ScanInput) => void;
  variant?: 'panel' | 'overlay';
}

function shortStageLabel(name: string): string {
  const base = name.split(' (')[0].trim();
  return base.length > 7 ? base.slice(0, 6) : base;
}

export function PvpLeagueCard({
  input,
  score,
  speciesCatalog,
  namingConfig,
  onUpdateInput,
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
  const [includeXxlCombo, setIncludeXxlCombo] = useState<boolean>(pvpNaming.defaultXxlCombo);
  const [copiedKey, setCopiedKey] = useState<string | null>(null);
  const [lastCopiedString, setLastCopiedString] = useState<string | null>(null);

  useEffect(() => {
    setIncludeXxlCombo(pvpNaming.defaultXxlCombo);
  }, [pvpNaming.defaultXxlCombo]);

  const matchedSpecies = useMemo(
    () => findSpeciesByName(input.speciesName, speciesCatalog),
    [input.speciesName, speciesCatalog]
  );

  const evaluation = useMemo(() => {
    if (!matchedSpecies) return null;
    return evaluatePvpStages(
      matchedSpecies,
      input.ivAttack,
      input.ivDefense,
      input.ivHp,
      speciesCatalog,
      input.cp
    );
  }, [
    matchedSpecies,
    input.ivAttack,
    input.ivDefense,
    input.ivHp,
    speciesCatalog,
    input.cp,
  ]);

  const dualMoved = Boolean(input.dualMoved);
  const legacyMove = Boolean(input.legacyMove);
  const isXxl = input.sizeClass === 'XXL';
  const xxlSymbol = namingConfig.symbols.XXL || 'X';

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
          xxlScore: includeXxlCombo && isXxl ? score.totalScore : null,
          xxlSymbol,
          scoreDigits: namingConfig.scoreDigits,
          maxLength: namingConfig.maxLength,
          greatPrefix: pvpNaming.greatPrefix,
          ultraPrefix: pvpNaming.ultraPrefix,
          dualMoveSymbol: pvpNaming.dualMoveSymbol,
          legacyMoveSymbol: pvpNaming.legacyMoveSymbol,
          rankDigits: pvpNaming.rankDigits,
        });
        return {
          key: `${stage.species.id}-${entry.league}`,
          stage,
          entry,
          text,
        };
      })
    );
  }, [
    evaluation,
    dualMoved,
    legacyMove,
    includeXxlCombo,
    isXxl,
    score.totalScore,
    xxlSymbol,
    namingConfig.scoreDigits,
    namingConfig.maxLength,
    pvpNaming,
  ]);

  const skippedSummary = useMemo(() => {
    if (!evaluation) return [];
    const notes: string[] = [];
    for (const stage of evaluation.stages) {
      for (const skipped of stage.skippedLeagues) {
        if (skipped.reason.includes('>1500') || skipped.reason.includes('>2500')) {
          notes.push(`${stage.species.name} ${skipped.league === 'G' ? 'Great' : 'Ultra'}: ${skipped.reason}`);
        }
      }
    }
    return notes;
  }, [evaluation]);

  async function handleCopyItem(key: string, text: string) {
    setCopiedKey(key);
    setLastCopiedString(text);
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
    window.setTimeout(() => {
      setCopiedKey((prev) => (prev === key ? null : prev));
    }, 1500);
  }

  if (!matchedSpecies || !evaluation) return null;

  const isOverlay = variant === 'overlay';

  return (
    <div
      data-testid="pvp-league-card"
      className={
        isOverlay
          ? 'rounded-xl bg-slate-900/75 backdrop-blur-md border border-slate-700/60 p-3 flex flex-col gap-2.5 text-white'
          : 'rounded-xl bg-slate-50/90 border border-slate-200 p-4 flex flex-col gap-3'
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
            PvP Great &amp; Ultra Copy
          </h3>
          {evaluation.inferredLevel !== null && (
            <span
              className={`text-[11px] font-mono tabular-nums shrink-0 ${
                isOverlay ? 'text-slate-400' : 'text-slate-500'
              }`}
            >
              · Lv {evaluation.inferredLevel.toFixed(1)}
            </span>
          )}
        </div>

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
      </div>

      {/* Compact 1-Tap Copy Strip (Concept B) */}
      {copyItems.length > 0 ? (
        <div className="flex flex-wrap gap-1.5" data-testid="pvp-copy-strip">
          {copyItems.map((item) => {
            const isCopied = copiedKey === item.key;
            const isGreat = item.entry.league === 'G';
            const btnClass = isCopied
              ? isOverlay
                ? 'bg-emerald-600/40 border-emerald-400 text-emerald-100'
                : 'bg-emerald-600 border-emerald-600 text-white'
              : isGreat
                ? isOverlay
                  ? 'bg-blue-600/25 border-blue-400/50 text-sky-100 hover:bg-blue-600/40'
                  : 'bg-blue-50 border-blue-200 text-blue-900 hover:bg-blue-100'
                : isOverlay
                  ? 'bg-amber-500/20 border-amber-400/50 text-amber-100 hover:bg-amber-500/35'
                  : 'bg-amber-50 border-amber-200 text-amber-900 hover:bg-amber-100';

            return (
              <button
                key={item.key}
                type="button"
                data-testid={`pvp-copy-btn-${item.stage.species.id}-${item.entry.league}`}
                onClick={() => handleCopyItem(item.key, item.text)}
                title={`Copy ${item.text} (${item.stage.species.name} ${item.entry.leagueName} #${item.entry.rank})`}
                className={`px-2.5 py-1.5 rounded-lg border text-xs font-semibold inline-flex items-center gap-1.5 transition-colors ${btnClass}`}
              >
                <span className="font-mono tabular-nums">
                  {item.entry.league === 'G' ? pvpNaming.greatPrefix : pvpNaming.ultraPrefix}#
                  {item.entry.rank}
                </span>
                <span>{shortStageLabel(item.stage.species.name)}</span>
                <span className="font-mono text-[10px] opacity-75 hidden sm:inline">
                  ({item.text})
                </span>
                {isCopied ? (
                  <Check className="w-3 h-3 shrink-0" aria-hidden="true" />
                ) : (
                  <Copy className="w-3 h-3 opacity-60 shrink-0" aria-hidden="true" />
                )}
              </button>
            );
          })}
        </div>
      ) : (
        <p className={`text-xs ${isOverlay ? 'text-slate-400' : 'text-slate-500'}`}>
          CP {input.cp} exceeds Great (1500) &amp; Ultra (2500) limits for all reachable stages.
        </p>
      )}

      {/* Last Copied PvP String Feedback */}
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
            Copied: <strong>{lastCopiedString}</strong> ({lastCopiedString.length}/
            {namingConfig.maxLength})
          </span>
          <span className="text-[10px] opacity-75 shrink-0">Ready to paste</span>
        </div>
      )}

      {/* Expandable Stats & Move Flags Drawer (Concept B) */}
      {drawerOpen && (
        <div
          data-testid="pvp-stats-drawer"
          className={`pt-2.5 border-t flex flex-col gap-2.5 ${
            isOverlay ? 'border-slate-700/70' : 'border-slate-200'
          }`}
        >
          {/* 1-Tap Flag Toggles + Optional CP Input */}
          <div className="flex flex-wrap items-center gap-1.5">
            <button
              type="button"
              data-testid="pvp-toggle-dual-move"
              onClick={() => onUpdateInput({ ...input, dualMoved: !dualMoved })}
              className={`px-2.5 py-1 rounded-lg text-[11px] font-semibold border transition-colors ${
                dualMoved
                  ? isOverlay
                    ? 'bg-emerald-500/25 border-emerald-400/70 text-emerald-200'
                    : 'bg-emerald-600 border-emerald-600 text-white'
                  : isOverlay
                    ? 'bg-slate-800/80 border-slate-700 text-slate-300'
                    : 'bg-white border-slate-200 text-slate-600 hover:bg-slate-100'
              }`}
            >
              2nd Move ({pvpNaming.dualMoveSymbol || '2'}): {dualMoved ? 'ON' : 'OFF'}
            </button>

            <button
              type="button"
              data-testid="pvp-toggle-legacy-move"
              onClick={() => onUpdateInput({ ...input, legacyMove: !legacyMove })}
              className={`px-2.5 py-1 rounded-lg text-[11px] font-semibold border transition-colors ${
                legacyMove
                  ? isOverlay
                    ? 'bg-sky-500/25 border-sky-400/70 text-sky-200'
                    : 'bg-blue-600 border-blue-600 text-white'
                  : isOverlay
                    ? 'bg-slate-800/80 border-slate-700 text-slate-300'
                    : 'bg-white border-slate-200 text-slate-600 hover:bg-slate-100'
              }`}
            >
              Legacy ({pvpNaming.legacyMoveSymbol || '+'}): {legacyMove ? 'ON' : 'OFF'}
            </button>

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
                    cp: typeof num === 'number' && Number.isFinite(num) && num >= 10 ? num : undefined,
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
          {copyItems.length > 0 && (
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
                  {copyItems.map((item) => (
                    <tr
                      key={`row-${item.key}`}
                      onClick={() => handleCopyItem(item.key, item.text)}
                      className={`cursor-pointer transition-colors ${
                        isOverlay ? 'hover:bg-slate-800/60' : 'hover:bg-blue-50/60'
                      }`}
                    >
                      <td
                        className={`px-2 py-1.5 font-sans font-semibold ${
                          isOverlay ? 'text-slate-100' : 'text-slate-900'
                        }`}
                      >
                        {item.stage.species.name}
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
                        {copiedKey === item.key ? (
                          <span className="text-emerald-500">Copied ✓</span>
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
