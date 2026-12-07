import React, { useEffect, useState } from 'react';
import { Award, BookmarkPlus, Check, Copy, Sliders, Trophy } from 'lucide-react';
import type {
  FormattedNickname,
  NamingConfig,
  PokemonSpecies,
  PvpCandidateRecord,
  ScanInput,
  ScoreBreakdown,
} from '../types/showcase';
import { shouldShowShowcaseScore } from '../utils/showcase';
import { PvpLeagueCard, type SelectedNamingOptionMode } from './PvpLeagueCard';

interface ScoreReadoutCardProps {
  input: ScanInput;
  score: ScoreBreakdown;
  nickname: FormattedNickname;
  namingConfig: NamingConfig;
  speciesCatalog: PokemonSpecies[];
  isValid: boolean;
  ivKnown?: boolean;
  selectedOverride?: FormattedNickname | null;
  selectedMode?: SelectedNamingOptionMode;
  onSelectOverride?: (
    override: FormattedNickname | null,
    mode: SelectedNamingOptionMode
  ) => void;
  onLogPvpCandidate?: (candidate: PvpCandidateRecord) => void;
  onUpdateInput: (next: ScanInput) => void;
  onSaveToBox: () => void;
  onOpenFormatConfig: () => void;
}

export function ScoreReadoutCard({
  input,
  score,
  nickname,
  namingConfig,
  speciesCatalog,
  isValid,
  ivKnown = true,
  selectedOverride = null,
  selectedMode = 'default',
  onSelectOverride,
  onLogPvpCandidate,
  onUpdateInput,
  onSaveToBox,
  onOpenFormatConfig,
}: ScoreReadoutCardProps) {
  const [copied, setCopied] = useState(false);
  const [justSaved, setJustSaved] = useState(false);

  const displayedNickname = selectedOverride ?? nickname;
  const showShowcaseScore = shouldShowShowcaseScore(
    input.sizeClass,
    selectedMode === 'xl-size'
  );

  useEffect(() => {
    setCopied(false);
    setJustSaved(false);
  }, [displayedNickname.text, score.totalScore, input.sizeClass]);

  async function handleCopy() {
    if (!displayedNickname.text) return;
    try {
      await navigator.clipboard.writeText(displayedNickname.text);
    } catch {
      const textarea = document.createElement('textarea');
      textarea.value = displayedNickname.text;
      textarea.style.position = 'fixed';
      textarea.style.opacity = '0';
      document.body.appendChild(textarea);
      textarea.select();
      document.execCommand('copy');
      document.body.removeChild(textarea);
    }
    setCopied(true);
    window.setTimeout(() => setCopied(false), 2000);
  }

  function handleSave() {
    onSaveToBox();
    if (isValid) {
      setJustSaved(true);
      window.setTimeout(() => setJustSaved(false), 1800);
    }
  }

  const totalForBar = Math.max(score.totalScore, 1);
  const heightPct = (score.heightPoints / totalForBar) * 100;
  const weightPct = (score.weightPoints / totalForBar) * 100;
  const ivPct = (score.ivPoints / totalForBar) * 100;
  const xxlPct = (score.xxlBonus / totalForBar) * 100;

  const emptySlotsCount = Math.max(
    0,
    displayedNickname.maxLength - displayedNickname.slots.length
  );

  const tierTone =
    score.tier === 'Outlier Giant'
      ? 'text-amber-700'
      : score.tier === 'Top-Tier Winner'
      ? 'text-blue-700'
      : score.tier === 'Strong Contender'
      ? 'text-emerald-700'
      : 'text-slate-600';

  const spectrumPct = Math.min(100, Math.max(0, (score.totalScore / 1400) * 100));
  const typicalStartPct = (900 / 1400) * 100;
  const typicalWidthPct = (200 / 1400) * 100;
  const maxStdPct = (1178 / 1400) * 100;

  const patternSummary = (() => {
    const isXxsActive = input.sizeClass === 'XXS';
    const sym = isXxsActive
      ? namingConfig.symbols.XXS ?? 'x'
      : namingConfig.symbols.XXL ?? 'X';
    const padCount = isXxsActive
      ? namingConfig.xxsScoreDigits ?? 3
      : namingConfig.scoreDigits;
    const digits = padCount > 0 ? '#'.repeat(padCount) : '#';
    const hexTag =
      namingConfig.appendHexIvs !== false
        ? namingConfig.ivFormat === 'circled'
          ? '①②③'
          : 'HEX'
        : '';
    const parts =
      namingConfig.order === 'symbol-score-name'
        ? [sym, digits, 'Name', hexTag]
        : namingConfig.order === 'score-symbol-name'
        ? [digits, sym, 'Name', hexTag]
        : ['Name', sym, digits, hexTag];
    return parts.filter(Boolean).join(namingConfig.separator);
  })();
  const xxsQuickTag = (() => {
    const sym = namingConfig.symbols.XXS ?? 'x';
    const padCount = namingConfig.xxsScoreDigits ?? 3;
    const digits = padCount > 0 ? '#'.repeat(padCount) : '#';
    return `${sym}${digits}`;
  })();

  return (
    <aside
      aria-label="Showcase Score and Pasteable Nickname"
      className="flex-1 bg-white border border-slate-200 rounded-2xl p-4 sm:p-6 flex flex-col justify-between gap-5 sm:gap-6"
    >
      {/* Top: Focal Showcase Score (shown ONLY for XXL, XXS, or XL when XL Size is selected; NEVER for Normal or XS) */}
      <div className="flex flex-col gap-5">
        {showShowcaseScore ? (
          <>
            <div className="flex items-start justify-between gap-4">
              <div>
                <p className="text-xs font-semibold text-slate-500">
                  Estimated Showcase Score
                </p>
                <div className="flex items-baseline gap-3 mt-1">
                  <span
                    data-testid="showcase-total-score"
                    className="text-5xl font-mono font-bold tracking-tight text-slate-900 tabular-nums"
                  >
                    {score.totalScore.toLocaleString()}
                  </span>
                  <span className="text-sm font-medium text-slate-500">pts</span>
                </div>
                {score.minScore !== score.maxScore && (
                  <p
                    data-testid="showcase-score-range"
                    className="text-xs font-mono text-slate-500 tabular-nums mt-1.5"
                  >
                    Rounding range: {score.minScore.toLocaleString()}–
                    {score.maxScore.toLocaleString()} pts · XXL cap{' '}
                    {score.effectiveXxlMaxRatio.toFixed(2)}×
                  </p>
                )}
              </div>

              <div className={`flex items-center gap-1.5 text-xs font-semibold ${tierTone} pt-1`}>
                {score.totalScore >= 1075 ? (
                  <Trophy className="w-4 h-4 shrink-0" aria-hidden="true" />
                ) : (
                  <Award className="w-4 h-4 shrink-0" aria-hidden="true" />
                )}
                <span>{score.tier}</span>
              </div>
            </div>

            {/* Clean metadata line (zero pills) */}
            <div
              data-testid="score-readout-meta"
              className="flex flex-wrap items-center gap-x-2.5 gap-y-1 text-xs text-slate-600"
            >
              {input.isLucky && (
                <>
                  <span className="font-semibold text-amber-700">Lucky</span>
                  <span aria-hidden="true" className="text-slate-300">
                    ·
                  </span>
                </>
              )}
              {input.isShadow && (
                <>
                  <span className="font-semibold text-purple-700">Shadow</span>
                  <span aria-hidden="true" className="text-slate-300">
                    ·
                  </span>
                </>
              )}
              {!input.isShadow && input.isPurified && (
                <>
                  <span className="font-semibold text-sky-700">Purified</span>
                  <span aria-hidden="true" className="text-slate-300">
                    ·
                  </span>
                </>
              )}
              <span className="font-semibold text-slate-900">
                {input.speciesName.trim() || 'Unnamed Pokémon'}
              </span>
              <span aria-hidden="true" className="text-slate-300">
                ·
              </span>
              <span className={input.sizeClass === 'XXL' ? 'font-semibold text-amber-700' : ''}>
                {input.sizeClass}
              </span>
              <span aria-hidden="true" className="text-slate-300">
                ·
              </span>
              <span className="font-mono tabular-nums">{score.heightRatio.toFixed(2)}× height</span>
              <span aria-hidden="true" className="text-slate-300">
                ·
              </span>
              <span className="font-mono tabular-nums">
                {score.ivPercent}% IV ({score.ivTotal}/45)
              </span>
            </div>

            {/* Stacked Contribution Bar */}
            <div className="flex flex-col gap-2.5">
              <div
                aria-label="Score contribution breakdown bar"
                className="w-full h-2.5 rounded-full bg-slate-100 overflow-hidden flex"
              >
                <div
                  className="h-full bg-blue-600 transition-all duration-200"
                  style={{ width: `${heightPct}%` }}
                />
                <div
                  className="h-full bg-sky-400 transition-all duration-200"
                  style={{ width: `${weightPct}%` }}
                />
                <div
                  className="h-full bg-emerald-500 transition-all duration-200"
                  style={{ width: `${ivPct}%` }}
                />
                {score.xxlBonus > 0 && (
                  <div
                    className="h-full bg-amber-500 transition-all duration-200"
                    style={{ width: `${xxlPct}%` }}
                  />
                )}
              </div>

              <div className="grid grid-cols-4 gap-2 pt-1">
                <div>
                  <span className="block text-[11px] font-medium text-slate-500">Height</span>
                  <span className="block text-sm font-mono font-semibold text-slate-900 tabular-nums">
                    {score.heightPoints}
                  </span>
                </div>
                <div>
                  <span className="block text-[11px] font-medium text-slate-500">Weight</span>
                  <span className="block text-sm font-mono font-semibold text-slate-900 tabular-nums">
                    {score.weightPoints}
                  </span>
                </div>
                <div>
                  <span className="block text-[11px] font-medium text-slate-500">IVs</span>
                  <span className="block text-sm font-mono font-semibold text-slate-900 tabular-nums">
                    {score.ivPoints}
                  </span>
                </div>
                <div>
                  <span className="block text-[11px] font-medium text-slate-500">XXL Bonus</span>
                  <span
                    className={`block text-sm font-mono font-semibold tabular-nums ${
                      score.xxlBonus > 0 ? 'text-amber-700' : 'text-slate-400'
                    }`}
                  >
                    +{score.xxlBonus}
                  </span>
                </div>
              </div>
            </div>

            {/* Showcase Benchmark Spectrum */}
            <div className="pt-2 flex flex-col gap-1.5">
              <div className="flex items-center justify-between text-[11px] text-slate-500">
                <span>Showcase Benchmark</span>
                <span className="font-mono tabular-nums">
                  Typical XXL: 900–1,100 · Std Cap: 1,178
                </span>
              </div>
              <div className="relative h-2 rounded-full bg-slate-100">
                <div
                  aria-hidden="true"
                  className="absolute top-0 bottom-0 bg-amber-200/80 rounded-full"
                  style={{ left: `${typicalStartPct}%`, width: `${typicalWidthPct}%` }}
                />
                <span
                  aria-hidden="true"
                  className="absolute -top-0.5 -bottom-0.5 w-0.5 bg-slate-400"
                  style={{ left: `${maxStdPct}%` }}
                />
                <span
                  aria-hidden="true"
                  className="absolute top-1/2 -translate-y-1/2 -translate-x-1/2 w-3.5 h-3.5 rounded-full bg-slate-900 border-2 border-white shadow-xs transition-all duration-150"
                  style={{ left: `${spectrumPct}%` }}
                />
              </div>
              <div className="flex items-center justify-between text-[10px] font-mono text-slate-400 tabular-nums">
                <span>0</span>
                <span>500</span>
                <span>1,000</span>
                <span>1,400+</span>
              </div>
            </div>
          </>
        ) : (
          <div data-testid="non-showcase-iv-summary" className="flex flex-col gap-2">
            <p className="text-xs font-semibold text-slate-500">
              {input.sizeClass === 'XL'
                ? 'XL Size · Sizing Omitted by Default'
                : `${input.sizeClass} Size · IV & League Appraisal`}
            </p>
            <div className="flex items-baseline gap-3">
              <span className="text-4xl font-mono font-bold tracking-tight text-slate-900 tabular-nums">
                {score.ivPercent}% IV
              </span>
              <span className="text-sm font-mono font-semibold text-slate-500 tabular-nums">
                ({input.ivAttack}/{input.ivDefense}/{input.ivHp})
              </span>
            </div>
            <div
              data-testid="score-readout-meta"
              className="flex flex-wrap items-center gap-x-2.5 gap-y-1 text-xs text-slate-600"
            >
              {input.isLucky && (
                <>
                  <span className="font-semibold text-amber-700">Lucky</span>
                  <span aria-hidden="true" className="text-slate-300">
                    ·
                  </span>
                </>
              )}
              {input.isShadow && (
                <>
                  <span className="font-semibold text-purple-700">Shadow</span>
                  <span aria-hidden="true" className="text-slate-300">
                    ·
                  </span>
                </>
              )}
              {!input.isShadow && input.isPurified && (
                <>
                  <span className="font-semibold text-sky-700">Purified</span>
                  <span aria-hidden="true" className="text-slate-300">
                    ·
                  </span>
                </>
              )}
              <span className="font-semibold text-slate-900">
                {input.speciesName.trim() || 'Unnamed Pokémon'}
              </span>
              <span aria-hidden="true" className="text-slate-300">
                ·
              </span>
              <span>{input.sizeClass}</span>
              <span aria-hidden="true" className="text-slate-300">
                ·
              </span>
              <span className="font-mono tabular-nums">
                {input.height.toFixed(2)} m · {input.weight.toFixed(2)} kg
              </span>
            </div>
            <p className="text-xs text-slate-500 leading-relaxed">
              {input.sizeClass === 'XL'
                ? 'Sizing is only prepended automatically for XXL & XXS. Select "XL Size" below IVs Only if you want to show and include XL size score.'
                : `Showcase score and size prefixes are hidden for ${input.sizeClass} Pokémon.`}
            </p>
          </div>
        )}
      </div>

      <hr className="border-slate-200/80" />

      {/* Middle: Pasteable Rename String & 12-Character Ruler */}
      <div className="flex flex-col gap-4">
        <div className="flex items-baseline justify-between gap-2">
          <h3 className="text-sm font-bold text-slate-900">Pasteable Rename String</h3>
          <span
            data-testid="nickname-length-indicator"
            className="text-xs font-mono text-slate-500 tabular-nums"
          >
            {displayedNickname.length} / {displayedNickname.maxLength} chars
          </span>
        </div>

        <div className="rounded-xl bg-slate-900 text-white px-4 py-4 flex items-center justify-between gap-3">
          <code
            data-testid="pasteable-nickname"
            className="text-2xl sm:text-[26px] font-mono font-bold tracking-wider select-all truncate"
          >
            {displayedNickname.text || '—'}
          </code>
          <button
            type="button"
            onClick={handleCopy}
            aria-label={`Copy ${displayedNickname.text}`}
            className="p-2 min-h-[40px] min-w-[40px] rounded-lg bg-slate-800 hover:bg-slate-700 text-slate-100 transition-colors flex items-center justify-center shrink-0"
          >
            {copied ? (
              <Check className="w-4 h-4 text-emerald-400" aria-hidden="true" />
            ) : (
              <Copy className="w-4 h-4" aria-hidden="true" />
            )}
          </button>
        </div>

        {/* Exact 12-Slot Character Budget Ruler */}
        <div className="flex flex-col gap-1.5">
          <div
            aria-label="Character slot breakdown"
            className="grid gap-1"
            style={{
              gridTemplateColumns: `repeat(${displayedNickname.maxLength}, minmax(0, 1fr))`,
            }}
          >
            {displayedNickname.slots.map((slot, idx) => {
              const slotStyle =
                slot.kind === 'symbol'
                  ? 'bg-amber-50 border-amber-300 text-amber-900'
                  : slot.kind === 'score'
                  ? 'bg-blue-50 border-blue-200 text-blue-900'
                  : slot.kind === 'iv'
                  ? 'bg-emerald-50 border-emerald-300 text-emerald-900'
                  : slot.kind === 'separator'
                  ? 'bg-slate-100 border-slate-200 text-slate-500'
                  : 'bg-slate-50 border-slate-200 text-slate-900';
              return (
                <div
                  key={idx}
                  className={`h-8 rounded-md border flex items-center justify-center font-mono text-xs font-semibold ${slotStyle}`}
                >
                  {slot.char}
                </div>
              );
            })}
            {Array.from({ length: emptySlotsCount }).map((_, idx) => (
              <div
                key={`empty-${idx}`}
                className="h-8 rounded-md border border-dashed border-slate-200 bg-white"
              />
            ))}
          </div>

          <div className="flex items-center justify-between text-[11px] text-slate-500">
            <span>
              {selectedMode === 'pvp'
                ? `PvP League Format (${displayedNickname.length} chars)`
                : `Symbol (${Array.from(displayedNickname.symbolPart).length}) · Score (${Array.from(displayedNickname.scorePart).length}) · Name (${Array.from(displayedNickname.namePart).length})${
                    displayedNickname.ivPart.length > 0
                      ? ` · ${
                          input.ivAttack === 15 &&
                          input.ivDefense === 15 &&
                          input.ivHp === 15 &&
                          (namingConfig.perfectIvSymbol ?? '4*').length > 0
                            ? `${displayedNickname.ivPart} IVs`
                            : namingConfig.ivFormat === 'circled'
                            ? 'Circled IVs'
                            : 'Hex IVs'
                        } (${Array.from(displayedNickname.ivPart).length})`
                      : ''
                  }`}
            </span>
            {displayedNickname.isTruncated && (
              <span className="text-slate-600 font-medium">
                Abbreviated to fit {displayedNickname.maxLength}-char limit
              </span>
            )}
          </div>
        </div>

        {/* Primary & Secondary Actions */}
        <div className="flex flex-col sm:flex-row gap-2.5 pt-1">
          <button
            type="button"
            onClick={handleCopy}
            className={`flex-1 min-h-[46px] px-4 py-2.5 rounded-xl text-sm font-semibold inline-flex items-center justify-center gap-2 transition-colors whitespace-nowrap ${
              copied
                ? 'bg-emerald-600 hover:bg-emerald-700 text-white'
                : 'bg-blue-600 hover:bg-blue-700 text-white'
            }`}
          >
            {copied ? (
              <>
                <Check className="w-4 h-4" aria-hidden="true" />
                Copied to Clipboard
              </>
            ) : (
              <>
                <Copy className="w-4 h-4" aria-hidden="true" />
                Copy Rename String
              </>
            )}
          </button>

          <button
            type="button"
            onClick={handleSave}
            className={`min-h-[46px] px-4 py-2.5 rounded-xl text-sm font-semibold border inline-flex items-center justify-center gap-2 transition-colors whitespace-nowrap shrink-0 ${
              justSaved
                ? 'bg-emerald-50 border-emerald-300 text-emerald-800'
                : 'bg-white border-slate-300 text-slate-800 hover:bg-slate-50'
            }`}
          >
            {justSaved ? (
              <>
                <Check className="w-4 h-4 text-emerald-600" aria-hidden="true" />
                Saved to Box
              </>
            ) : (
              <>
                <BookmarkPlus className="w-4 h-4" aria-hidden="true" />
                Save to Box
              </>
            )}
          </button>
        </div>

        {/* Two-Column Great & Ultra League + IVs Only / Conditional XL Size Options */}
        <PvpLeagueCard
          input={input}
          score={score}
          speciesCatalog={speciesCatalog}
          namingConfig={namingConfig}
          ivKnown={ivKnown}
          onSelectNicknameOverride={onSelectOverride}
          onLogPvpCandidate={onLogPvpCandidate}
          onUpdateInput={onUpdateInput}
          variant="panel"
        />
      </div>

      {/* Bottom Format Summary Link */}
      <div className="pt-3 border-t border-slate-100 flex items-center justify-between gap-3 text-xs text-slate-500">
        <span className="truncate">
          Convention:{' '}
          <strong className="font-mono text-slate-700">{patternSummary}</strong>
          {input.sizeClass !== 'XXS' && (
            <>
              {' '}
              · XXS <strong className="font-mono text-slate-700">{xxsQuickTag}</strong>
            </>
          )}{' '}
          · PvP{' '}
          <strong className="font-mono text-blue-700">
            {namingConfig.pvpNaming?.greatPrefix || 'G'}#Name
            {namingConfig.pvpNaming?.dualMoveSymbol ?? '2'}
            {namingConfig.pvpNaming?.legacyMoveSymbol ?? '+'}
          </strong>
        </span>
        <button
          type="button"
          onClick={onOpenFormatConfig}
          className="inline-flex items-center gap-1.5 font-semibold text-blue-600 hover:text-blue-700 whitespace-nowrap shrink-0"
        >
          <Sliders className="w-3.5 h-3.5" aria-hidden="true" />
          Customize Format
        </button>
      </div>
    </aside>
  );
}
