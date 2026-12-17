import React from 'react';
import { RotateCcw, Swords } from 'lucide-react';
import type {
  CircledIvColorMode,
  IvEncodingFormat,
  NamingConfig,
  NamingOrder,
  PvpLeague,
  PvpNamingConfig,
  SizeClass,
} from '../types/showcase';
import {
  DEFAULT_NAMING_CONFIG,
  DEFAULT_PVP_NAMING_CONFIG,
  PERFECT_IV_SYMBOL_PRESETS,
  POKEMON_GO_MAX_NAME_LENGTH,
  SHADOW_PURIFIED_PREFIX_PRESETS,
  XXL_SYMBOL_PRESETS,
  XXS_SYMBOL_PRESETS,
  formatIvSuffix,
  formatShowcaseNickname,
  sliceCodePoints,
} from '../utils/showcase';
import { formatPvpNickname } from '../utils/pvpRanking';

interface NamingConfigPanelProps {
  config: NamingConfig;
  onChange: (next: NamingConfig) => void;
}

const PREVIEW_SAMPLES: Array<{
  species: string;
  size: SizeClass;
  score: number;
  ivs: { ivAttack: number; ivDefense: number; ivHp: number };
  note: string;
}> = [
  {
    species: 'Pidgey',
    size: 'XXL',
    score: 1077,
    ivs: { ivAttack: 9, ivDefense: 14, ivHp: 12 },
    note: 'Appraised XXL + Hex IVs (9/14/12 → 9EC)',
  },
  {
    species: 'Weedle',
    size: 'XXL',
    score: 1055,
    ivs: { ivAttack: 3, ivDefense: 2, ivHp: 7 },
    note: 'Candy + Evolve 12 match (3/2/7 → 327)',
  },
  {
    species: 'Snorlax',
    size: 'XXL',
    score: 1064,
    ivs: { ivAttack: 14, ivDefense: 12, ivHp: 15 },
    note: 'Typical XXL (14/12/15 → ECF)',
  },
  {
    species: 'Dragonite',
    size: 'XXL',
    score: 1085,
    ivs: { ivAttack: 15, ivDefense: 15, ivHp: 13 },
    note: 'Long name truncation (15/15/13 → FFD)',
  },
  {
    species: 'Pikachu',
    size: 'XXL',
    score: 895,
    ivs: { ivAttack: 10, ivDefense: 11, ivHp: 12 },
    note: 'Zero-padded < 1,000 (10/11/12 → ABC)',
  },
  {
    species: 'Mr. Mime',
    size: 'XXL',
    score: 1012,
    ivs: { ivAttack: 12, ivDefense: 15, ivHp: 15 },
    note: 'Punctuation handling (12/15/15 → CFF)',
  },
  {
    species: 'Pidgey',
    size: 'XXS',
    score: 85,
    ivs: { ivAttack: 9, ivDefense: 14, ivHp: 12 },
    note: 'XXS < 100 zero-padded to 3 digits (9/14/12 → 9EC)',
  },
  {
    species: 'Jigglypuff',
    size: 'XXS',
    score: 242,
    ivs: { ivAttack: 3, ivDefense: 1, ivHp: 6 },
    note: 'XXS 3-digit prefix saves 1 name char vs 4-digit XXL',
  },
  {
    species: 'Eevee',
    size: 'Normal',
    score: 512,
    ivs: { ivAttack: 15, ivDefense: 15, ivHp: 15 },
    note: 'Normal omits sizing — IVs only (15/15/15 → 4*)',
  },
];

const PVP_PREVIEW_SAMPLES: Array<{
  species: string;
  league: PvpLeague;
  rank: number;
  dualMoved: boolean;
  legacyMove: boolean;
  isShadow?: boolean;
  isPurified?: boolean;
  xxlScore?: number;
  xxsScore?: number;
  note: string;
}> = [
  {
    species: 'Bulbasaur',
    league: 'G',
    rank: 10,
    dualMoved: true,
    legacyMove: true,
    note: 'Great #10 · 2nd Move + Legacy',
  },
  {
    species: 'Pikachu',
    league: 'G',
    rank: 24,
    dualMoved: false,
    legacyMove: false,
    isShadow: true,
    note: 'Shadow Great #24 · Shadow prefix',
  },
  {
    species: 'Pikachu',
    league: 'G',
    rank: 24,
    dualMoved: false,
    legacyMove: false,
    isPurified: true,
    note: 'Purified Great #24 · Purified prefix',
  },
  {
    species: 'Bulbasaur',
    league: 'G',
    rank: 10,
    dualMoved: true,
    legacyMove: true,
    xxlScore: 1080,
    note: 'XXL (1080) + Great #10 Combo · 2nd + Legacy',
  },
  {
    species: 'Bulbasaur',
    league: 'G',
    rank: 10,
    dualMoved: true,
    legacyMove: true,
    xxsScore: 240,
    note: 'XXS (240) + Great #10 Combo · 2nd + Legacy',
  },
  {
    species: 'Mimikyu',
    league: 'U',
    rank: 200,
    dualMoved: false,
    legacyMove: false,
    note: 'Ultra #200 · Single move, non-legacy',
  },
  {
    species: 'Venusaur',
    league: 'G',
    rank: 1,
    dualMoved: true,
    legacyMove: true,
    note: 'Great Rank #1 · Frenzy Plant + 2nd Move',
  },
  {
    species: 'Swampert',
    league: 'U',
    rank: 5,
    dualMoved: true,
    legacyMove: true,
    note: 'Ultra Rank #5 · Hydro Cannon + 2nd Move',
  },
];

export function NamingConfigPanel({ config, onChange }: NamingConfigPanelProps) {
  const pvpNaming: PvpNamingConfig = {
    ...DEFAULT_PVP_NAMING_CONFIG,
    ...(config.pvpNaming ?? {}),
  };

  function updatePvpNaming(patch: Partial<PvpNamingConfig>) {
    onChange({
      ...config,
      pvpNaming: {
        ...pvpNaming,
        ...patch,
      },
    });
  }

  function updateSymbol(size: SizeClass, value: string) {
    onChange({
      ...config,
      symbols: {
        ...config.symbols,
        [size]: sliceCodePoints(value, 3),
      },
    });
  }

  const activeIvFormat: IvEncodingFormat = config.ivFormat ?? 'hex';
  const activeCircledStyle: CircledIvColorMode = config.circledIvStyle ?? '15-black-rest-white';
  const activePerfectSymbol = config.perfectIvSymbol ?? '4*';
  const ivSuffixOpts = {
    ivFormat: activeIvFormat,
    circledIvStyle: activeCircledStyle,
    perfectIvSymbol: activePerfectSymbol,
  };

  const xxlSymExample = config.symbols.XXL ?? 'X';
  const xxsSymExample = config.symbols.XXS ?? 'x';
  const xxsDigits = config.xxsScoreDigits ?? 3;
  const hexExample = config.appendHexIvs !== false ? formatIvSuffix(9, 14, 12, ivSuffixOpts) : '';
  const nameExample = config.appendHexIvs !== false ? 'Pidg' : 'Pidgey';
  const orderOptions: Array<{ value: NamingOrder; label: string; example: string }> = [
    {
      value: 'symbol-score-name',
      label: 'Symbol · Score · Name',
      example: `${xxlSymExample}1077${nameExample}${hexExample} / ${xxsSymExample}085Pidge${hexExample}`,
    },
    {
      value: 'score-symbol-name',
      label: 'Score · Symbol · Name',
      example: `1077${xxlSymExample}${nameExample}${hexExample} / 085${xxsSymExample}Pidge${hexExample}`,
    },
    {
      value: 'name-symbol-score',
      label: 'Name · Symbol · Score',
      example: `${nameExample}${xxlSymExample}1077${hexExample} / Pidge${xxsSymExample}085${hexExample}`,
    },
  ];

  const separatorOptions: Array<{ value: NamingConfig['separator']; label: string }> = [
    { value: '', label: 'None' },
    { value: ' ', label: 'Space' },
    { value: '·', label: 'Dot ·' },
    { value: '-', label: 'Hyphen -' },
  ];

  return (
    <div className="grid grid-cols-1 lg:grid-cols-12 gap-6 items-start">
      {/* Left: Configuration Controls */}
      <section
        aria-label="Naming Convention Settings"
        className="lg:col-span-7 bg-white border border-slate-200 rounded-2xl p-6 flex flex-col gap-6"
      >
        <div className="flex items-start justify-between gap-4">
          <div>
            <h2 className="text-lg font-bold text-slate-900">Rename String Convention</h2>
            <p className="text-sm text-slate-500 mt-0.5">
              Customize symbols, zero-padding, order, and abbreviation rules. Changes update your
              entire Showcase Box automatically.
            </p>
          </div>
          <button
            type="button"
            onClick={() => onChange(DEFAULT_NAMING_CONFIG)}
            className="inline-flex items-center gap-1.5 px-3 py-2 text-xs font-semibold text-slate-700 bg-white border border-slate-300 rounded-lg hover:bg-slate-50 transition-colors whitespace-nowrap shrink-0"
          >
            <RotateCcw className="w-3.5 h-3.5" aria-hidden="true" />
            Reset to Default
          </button>
        </div>

        {/* XXL & XXS Prefix Symbols */}
        <div className="flex flex-col gap-4">
          {/* XXL Prefix Symbol */}
          <div className="flex flex-col sm:flex-row sm:items-end justify-between gap-3">
            <div className="flex-1">
              <label
                htmlFor="xxl-symbol-input"
                className="block text-xs font-semibold text-slate-700 mb-1.5"
              >
                XXL Prefix Symbol
              </label>
              <input
                id="xxl-symbol-input"
                data-testid="xxl-symbol-input"
                type="text"
                maxLength={3}
                value={config.symbols.XXL}
                onChange={(e) => updateSymbol('XXL', e.target.value)}
                placeholder="Default: X"
                className="w-full sm:w-44 h-11 px-3.5 text-base font-mono font-bold text-slate-900 bg-white border border-slate-300 rounded-xl focus:outline-none focus:ring-2 focus:ring-blue-600/20 focus:border-blue-600"
              />
            </div>

            <div className="flex flex-wrap items-center gap-1.5">
              <span className="text-xs text-slate-500 mr-1">XXL presets:</span>
              {XXL_SYMBOL_PRESETS.map((sym) => {
                const active = config.symbols.XXL === sym;
                return (
                  <button
                    key={sym}
                    type="button"
                    onClick={() => updateSymbol('XXL', sym)}
                    aria-label={`Set XXL symbol to ${sym}`}
                    className={`min-w-[38px] h-9 px-2.5 rounded-lg font-mono text-sm font-semibold border transition-colors ${
                      active
                        ? 'bg-slate-900 text-white border-slate-900'
                        : 'bg-white text-slate-700 border-slate-200 hover:border-slate-300 hover:bg-slate-50'
                    }`}
                  >
                    {sym}
                  </button>
                );
              })}
              <button
                type="button"
                onClick={() => updateSymbol('XXL', '')}
                aria-label="Clear XXL symbol"
                className={`h-9 px-2.5 rounded-lg text-xs font-semibold border transition-colors ${
                  config.symbols.XXL === ''
                    ? 'bg-slate-900 text-white border-slate-900'
                    : 'bg-white text-slate-600 border-slate-200 hover:border-slate-300 hover:bg-slate-50'
                }`}
              >
                None
              </button>
            </div>
          </div>

          {/* XXS Prefix Symbol */}
          <div className="flex flex-col sm:flex-row sm:items-end justify-between gap-3 pt-1">
            <div className="flex-1">
              <label
                htmlFor="xxs-symbol-input"
                className="block text-xs font-semibold text-slate-700 mb-1.5"
              >
                XXS Prefix Symbol
              </label>
              <input
                id="xxs-symbol-input"
                data-testid="xxs-symbol-input"
                type="text"
                maxLength={3}
                value={config.symbols.XXS}
                onChange={(e) => updateSymbol('XXS', e.target.value)}
                placeholder="Default: x"
                className="w-full sm:w-44 h-11 px-3.5 text-base font-mono font-bold text-slate-900 bg-white border border-slate-300 rounded-xl focus:outline-none focus:ring-2 focus:ring-blue-600/20 focus:border-blue-600"
              />
            </div>

            <div className="flex flex-wrap items-center gap-1.5">
              <span className="text-xs text-slate-500 mr-1">XXS presets:</span>
              {XXS_SYMBOL_PRESETS.map((sym) => {
                const active = config.symbols.XXS === sym;
                return (
                  <button
                    key={sym}
                    type="button"
                    onClick={() => updateSymbol('XXS', sym)}
                    aria-label={`Set XXS symbol to ${sym}`}
                    className={`min-w-[38px] h-9 px-2.5 rounded-lg font-mono text-sm font-semibold border transition-colors ${
                      active
                        ? 'bg-slate-900 text-white border-slate-900'
                        : 'bg-white text-slate-700 border-slate-200 hover:border-slate-300 hover:bg-slate-50'
                    }`}
                  >
                    {sym}
                  </button>
                );
              })}
              <button
                type="button"
                onClick={() => updateSymbol('XXS', '')}
                aria-label="Clear XXS symbol"
                className={`h-9 px-2.5 rounded-lg text-xs font-semibold border transition-colors ${
                  config.symbols.XXS === ''
                    ? 'bg-slate-900 text-white border-slate-900'
                    : 'bg-white text-slate-600 border-slate-200 hover:border-slate-300 hover:bg-slate-50'
                }`}
              >
                None
              </button>
            </div>
          </div>

          {/* Optional XL Prefix & Character Limit */}
          <div className="grid grid-cols-1 sm:grid-cols-2 gap-4 pt-1">
            <div>
              <label
                htmlFor="symbol-XL"
                className="block text-xs font-medium text-slate-600 mb-1"
              >
                Optional XL Prefix (used when XL Size button is tapped)
              </label>
              <input
                id="symbol-XL"
                type="text"
                maxLength={3}
                value={config.symbols.XL}
                onChange={(e) => updateSymbol('XL', e.target.value)}
                placeholder="None (score only)"
                className="w-full sm:w-44 h-10 px-3 text-sm font-mono text-slate-900 bg-white border border-slate-300 rounded-lg focus:outline-none focus:border-blue-600"
              />
            </div>

            <div>
              <div className="flex items-baseline justify-between mb-1">
                <label htmlFor="max-length-input" className="text-xs font-semibold text-slate-700">
                  Character Limit
                </label>
                <span className="text-xs font-mono text-slate-500 tabular-nums">
                  Pokémon GO max: {POKEMON_GO_MAX_NAME_LENGTH}
                </span>
              </div>
              <div className="flex items-center gap-2">
                <input
                  id="max-length-input"
                  type="number"
                  min={6}
                  max={16}
                  value={config.maxLength}
                  onChange={(e) =>
                    onChange({
                      ...config,
                      maxLength: Math.min(16, Math.max(6, Number(e.target.value) || 12)),
                    })
                  }
                  className="w-24 h-10 px-3 text-sm font-mono font-semibold tabular-nums text-slate-900 bg-white border border-slate-300 rounded-lg focus:outline-none focus:border-blue-600"
                />
                {config.maxLength !== POKEMON_GO_MAX_NAME_LENGTH && (
                  <button
                    type="button"
                    onClick={() => onChange({ ...config, maxLength: POKEMON_GO_MAX_NAME_LENGTH })}
                    className="text-xs font-semibold text-blue-600 hover:text-blue-700"
                  >
                    Restore 12
                  </button>
                )}
              </div>
            </div>
          </div>
        </div>

        <hr className="border-slate-200/80" />

        {/* Score Zero-Padding: XXL (default 4 digits) vs XXS (default 3 digits) */}
        <div className="grid grid-cols-1 sm:grid-cols-2 gap-5">
          <div>
            <span className="block text-xs font-semibold text-slate-700 mb-1.5">
              XXL / XL Score Zero-Padding
            </span>
            <div
              role="group"
              aria-label="XXL score zero padding digits"
              className="grid grid-cols-4 gap-1 p-1 bg-slate-100 rounded-xl h-11"
            >
              {[
                { digits: 0, label: 'None' },
                { digits: 3, label: '3 (###)' },
                { digits: 4, label: '4 (####)' },
                { digits: 5, label: '5' },
              ].map((opt) => (
                <button
                  key={opt.digits}
                  type="button"
                  aria-pressed={config.scoreDigits === opt.digits}
                  onClick={() => onChange({ ...config, scoreDigits: opt.digits })}
                  className={`rounded-lg text-xs font-semibold transition-colors whitespace-nowrap ${
                    config.scoreDigits === opt.digits
                      ? 'bg-white text-slate-900 shadow-xs'
                      : 'text-slate-600 hover:text-slate-900'
                  }`}
                >
                  {opt.label}
                </button>
              ))}
            </div>
            <p className="text-xs text-slate-500 mt-1.5">
              4 digits pads 895 to <span className="font-mono">0895</span> so A–Z sorting ranks XXL
              scores up to 1,178+ accurately.
            </p>
          </div>

          <div>
            <span className="block text-xs font-semibold text-slate-700 mb-1.5">
              XXS Score Zero-Padding
            </span>
            <div
              role="group"
              data-testid="xxs-score-digits-group"
              aria-label="XXS score zero padding digits"
              className="grid grid-cols-4 gap-1 p-1 bg-slate-100 rounded-xl h-11"
            >
              {[
                { digits: 0, label: 'None' },
                { digits: 2, label: '2 (##)' },
                { digits: 3, label: '3 (###)' },
                { digits: 4, label: '4 (####)' },
              ].map((opt) => (
                <button
                  key={opt.digits}
                  type="button"
                  aria-pressed={xxsDigits === opt.digits}
                  onClick={() => onChange({ ...config, xxsScoreDigits: opt.digits })}
                  className={`rounded-lg text-xs font-semibold transition-colors whitespace-nowrap ${
                    xxsDigits === opt.digits
                      ? 'bg-white text-slate-900 shadow-xs'
                      : 'text-slate-600 hover:text-slate-900'
                  }`}
                >
                  {opt.label}
                </button>
              ))}
            </div>
            <p className="text-xs text-slate-500 mt-1.5">
              3 digits pads 85 to <span className="font-mono">{xxsSymExample}085</span>, saving 1
              character for the Pokémon name vs 4 digits.
            </p>
          </div>
        </div>

        {/* Segment Order */}
        <div>
          <span className="block text-xs font-semibold text-slate-700 mb-1.5">Token Order</span>
          <div className="grid grid-cols-1 sm:grid-cols-3 gap-2.5">
            {orderOptions.map((opt) => {
              const active = config.order === opt.value;
              return (
                <button
                  key={opt.value}
                  type="button"
                  aria-pressed={active}
                  onClick={() => onChange({ ...config, order: opt.value })}
                  className={`p-3 rounded-xl border text-left transition-colors ${
                    active
                      ? 'border-blue-600 bg-blue-50/60 text-slate-900'
                      : 'border-slate-200 bg-white text-slate-700 hover:border-slate-300'
                  }`}
                >
                  <span className="block text-xs font-semibold">{opt.label}</span>
                  <span className="block text-xs font-mono text-slate-500 mt-1">{opt.example}</span>
                </button>
              );
            })}
          </div>
        </div>

        {/* Separator & Name Formatting */}
        <div className="grid grid-cols-1 sm:grid-cols-2 gap-5">
          <div>
            <span className="block text-xs font-semibold text-slate-700 mb-1.5">
              Token Separator
            </span>
            <div className="grid grid-cols-4 gap-1 p-1 bg-slate-100 rounded-xl h-11">
              {separatorOptions.map((opt) => (
                <button
                  key={opt.label}
                  type="button"
                  aria-pressed={config.separator === opt.value}
                  onClick={() => onChange({ ...config, separator: opt.value })}
                  className={`rounded-lg text-xs font-semibold transition-colors whitespace-nowrap ${
                    config.separator === opt.value
                      ? 'bg-white text-slate-900 shadow-xs'
                      : 'text-slate-600 hover:text-slate-900'
                  }`}
                >
                  {opt.label}
                </button>
              ))}
            </div>
          </div>

          <div>
            <span className="block text-xs font-semibold text-slate-700 mb-1.5">
              Species Name Style
            </span>
            <div className="grid grid-cols-3 gap-1 p-1 bg-slate-100 rounded-xl h-11">
              {(
                [
                  { value: 'title', label: 'Capitalized' },
                  { value: 'upper', label: 'UPPER' },
                  { value: 'lower', label: 'lower' },
                ] as const
              ).map((opt) => (
                <button
                  key={opt.value}
                  type="button"
                  aria-pressed={config.nameCase === opt.value}
                  onClick={() => onChange({ ...config, nameCase: opt.value })}
                  className={`rounded-lg text-xs font-semibold transition-colors whitespace-nowrap ${
                    config.nameCase === opt.value
                      ? 'bg-white text-slate-900 shadow-xs'
                      : 'text-slate-600 hover:text-slate-900'
                  }`}
                >
                  {opt.label}
                </button>
              ))}
            </div>
          </div>
        </div>

        <div className="flex flex-col gap-3.5 pt-1">
          <label className="flex items-start gap-3 cursor-pointer select-none">
            <input
              type="checkbox"
              checked={config.appendHexIvs !== false}
              onChange={(e) => onChange({ ...config, appendHexIvs: e.target.checked })}
              className="mt-0.5 w-4 h-4 rounded border-slate-300 text-blue-600 focus:ring-blue-600"
            />
            <span className="text-sm text-slate-700">
              <strong className="font-semibold text-slate-900">
                Append IVs / Perfect symbol at end
              </strong>{' '}
              — adds 3-stat IVs (<span className="font-mono text-xs text-slate-600">HEX 0–F</span>{' '}
              or <span className="font-mono text-xs text-slate-600">Circled ⑬⑭⓯</span>) and your
              100% Perfect mark when IVs are linked (e.g.{' '}
              <span className="font-mono text-xs text-slate-600">
                9/14/12 → {formatShowcaseNickname('Pidgey', 'XXL', 1077, config, { ivAttack: 9, ivDefense: 14, ivHp: 12 }).text} · 15/15/15 →{' '}
                {formatShowcaseNickname('Pidgey', 'XXL', 1178, config, { ivAttack: 15, ivDefense: 15, ivHp: 15 }).text}
              </span>
              )
            </span>
          </label>

          {config.appendHexIvs !== false && (
            <div
              data-testid="iv-format-settings-card"
              className="rounded-xl border border-slate-200 bg-slate-50/75 p-4 flex flex-col gap-4"
            >
              {/* IV Encoding Format: HEX (Default) vs Circled (⑬⑭⓯) */}
              <div>
                <span className="block text-xs font-semibold text-slate-700 mb-1.5">
                  IV Number Encoding (Default: HEX)
                </span>
                <div
                  role="group"
                  aria-label="IV number encoding format"
                  className="grid grid-cols-1 sm:grid-cols-2 gap-2"
                >
                  {(
                    [
                      {
                        value: 'hex',
                        title: 'HEX (0–F · Default)',
                        sample: `9/14/12 → 9EC · 13/14/15 → DEF`,
                      },
                      {
                        value: 'circled',
                        title: 'Circled Numbers (⑬⑭⓯)',
                        sample: `13/14/15 → ${formatIvSuffix(13, 14, 15, {
                          ivFormat: 'circled',
                          circledIvStyle: activeCircledStyle,
                          perfectIvSymbol: activePerfectSymbol,
                        })}`,
                      },
                    ] as const
                  ).map((opt) => {
                    const active = activeIvFormat === opt.value;
                    return (
                      <button
                        key={opt.value}
                        type="button"
                        data-testid={`iv-format-${opt.value}`}
                        aria-pressed={active}
                        onClick={() => onChange({ ...config, ivFormat: opt.value })}
                        className={`p-3 rounded-xl border text-left transition-colors ${
                          active
                            ? 'border-blue-600 bg-white text-slate-900 shadow-xs'
                            : 'border-slate-200 bg-white/70 text-slate-700 hover:border-slate-300'
                        }`}
                      >
                        <span className="block text-xs font-semibold">{opt.title}</span>
                        <span className="block text-xs font-mono text-slate-500 mt-1">
                          {opt.sample}
                        </span>
                      </button>
                    );
                  })}
                </div>
              </div>

              {/* Circled IV Shade Style: 15 Black vs All Black vs All White */}
              {activeIvFormat === 'circled' && (
                <div>
                  <span className="block text-xs font-semibold text-slate-700 mb-1.5">
                    Circled IV Style (15 Black vs 0–14 White, All Black, or All White)
                  </span>
                  <div
                    role="group"
                    aria-label="Circled IV shade style"
                    className="grid grid-cols-1 sm:grid-cols-3 gap-2"
                  >
                    {(
                      [
                        {
                          value: '15-black-rest-white',
                          label: '15 Black · Others White',
                          sample: '13/15/15 → ⑬⓯⓯',
                        },
                        {
                          value: 'all-black',
                          label: 'All Black',
                          sample: '13/15/15 → ⓭⓯⓯',
                        },
                        {
                          value: 'all-white',
                          label: 'All White',
                          sample: '13/15/15 → ⑬⑮⑮',
                        },
                      ] as const
                    ).map((opt) => {
                      const active = activeCircledStyle === opt.value;
                      return (
                        <button
                          key={opt.value}
                          type="button"
                          data-testid={`circled-style-${opt.value}`}
                          aria-pressed={active}
                          onClick={() => onChange({ ...config, circledIvStyle: opt.value })}
                          className={`p-2.5 rounded-xl border text-left transition-colors ${
                            active
                              ? 'border-blue-600 bg-white text-slate-900 shadow-xs'
                              : 'border-slate-200 bg-white/70 text-slate-700 hover:border-slate-300'
                          }`}
                        >
                          <span className="block text-xs font-semibold">{opt.label}</span>
                          <span className="block text-xs font-mono mt-0.5 text-slate-600">
                            {opt.sample}
                          </span>
                        </button>
                      );
                    })}
                  </div>
                </div>
              )}

              {/* Custom Perfect 100% (15/15/15) Symbol */}
              <div className="flex flex-col sm:flex-row sm:items-end justify-between gap-3">
                <div className="flex-1">
                  <label
                    htmlFor="perfect-iv-symbol-input"
                    className="block text-xs font-semibold text-slate-700 mb-1.5"
                  >
                    Perfect 100% (15/15/15) Symbol
                  </label>
                  <input
                    id="perfect-iv-symbol-input"
                    data-testid="perfect-iv-symbol-input"
                    type="text"
                    maxLength={6}
                    value={activePerfectSymbol}
                    onChange={(e) =>
                      onChange({
                        ...config,
                        perfectIvSymbol: sliceCodePoints(e.target.value, 4),
                      })
                    }
                    placeholder="None (use 3 IVs)"
                    className="w-full sm:w-44 h-10 px-3 text-sm font-mono font-bold text-slate-900 bg-white border border-slate-300 rounded-xl focus:outline-none focus:ring-2 focus:ring-blue-600/20 focus:border-blue-600"
                  />
                </div>

                <div className="flex flex-wrap items-center gap-1.5">
                  <span className="text-xs text-slate-500 mr-1">100% presets:</span>
                  {PERFECT_IV_SYMBOL_PRESETS.map((sym) => {
                    const active = activePerfectSymbol === sym;
                    return (
                      <button
                        key={sym}
                        type="button"
                        onClick={() => onChange({ ...config, perfectIvSymbol: sym })}
                        aria-label={`Set Perfect IV symbol to ${sym}`}
                        className={`min-w-[38px] h-9 px-2.5 rounded-lg font-mono text-sm font-semibold border transition-colors ${
                          active
                            ? 'bg-slate-900 text-white border-slate-900'
                            : 'bg-white text-slate-700 border-slate-200 hover:border-slate-300 hover:bg-slate-50'
                        }`}
                      >
                        {sym}
                      </button>
                    );
                  })}
                  <button
                    type="button"
                    onClick={() => onChange({ ...config, perfectIvSymbol: '' })}
                    aria-label="Encode 15/15/15 using regular 3-stat IVs"
                    className={`h-9 px-2.5 rounded-lg text-xs font-semibold border transition-colors ${
                      activePerfectSymbol === ''
                        ? 'bg-slate-900 text-white border-slate-900'
                        : 'bg-white text-slate-600 border-slate-200 hover:border-slate-300 hover:bg-slate-50'
                    }`}
                  >
                    Use IVs ({formatIvSuffix(15, 15, 15, { ...ivSuffixOpts, perfectIvSymbol: '' })})
                  </button>
                </div>
              </div>
            </div>
          )}

          <label className="flex items-center gap-3 cursor-pointer select-none">
            <input
              type="checkbox"
              checked={config.lettersOnly}
              onChange={(e) => onChange({ ...config, lettersOnly: e.target.checked })}
              className="w-4 h-4 rounded border-slate-300 text-blue-600 focus:ring-blue-600"
            />
            <span className="text-sm text-slate-700">
              Letters only — strip spaces, hyphens, and punctuation (e.g.{' '}
              <span className="font-mono text-xs text-slate-500">Mr. Mime → MrMime</span>)
            </span>
          </label>
        </div>

        <hr className="border-slate-200/80" />

        {/* PvP IV Naming Convention Section (Great & Ultra League) */}
        <div className="flex flex-col gap-4" data-testid="pvp-naming-convention-settings">
          <div className="flex items-start gap-2.5">
            <Swords className="w-4 h-4 text-blue-600 mt-1 shrink-0" aria-hidden="true" />
            <div>
              <h3 className="text-sm font-bold text-slate-900">
                PvP IV Naming Convention (Great &amp; Ultra)
              </h3>
              <p className="text-xs text-slate-500 mt-0.5">
                Controls 1-tap PvP copy strings across the web scanner, overlay, and Android APK:{' '}
                <code className="font-mono text-slate-700">
                  {pvpNaming.greatPrefix}#Name{pvpNaming.dualMoveSymbol}
                  {pvpNaming.legacyMoveSymbol}
                </code>{' '}
                and XXL combo{' '}
                <code className="font-mono text-slate-700">
                  {config.symbols.XXL || 'X'}####{pvpNaming.greatPrefix}#Name
                  {pvpNaming.dualMoveSymbol}
                  {pvpNaming.legacyMoveSymbol}
                </code>
                .
              </p>
            </div>
          </div>

          <div className="grid grid-cols-2 sm:grid-cols-4 gap-3">
            <div>
              <label
                htmlFor="pvp-great-prefix"
                className="block text-xs font-semibold text-slate-700 mb-1"
              >
                Great Prefix
              </label>
              <input
                id="pvp-great-prefix"
                type="text"
                maxLength={2}
                value={pvpNaming.greatPrefix}
                onChange={(e) => updatePvpNaming({ greatPrefix: e.target.value.slice(0, 2) })}
                placeholder="G"
                className="w-full h-10 px-3 text-sm font-mono font-bold text-slate-900 bg-white border border-slate-300 rounded-lg focus:outline-none focus:border-blue-600"
              />
            </div>

            <div>
              <label
                htmlFor="pvp-ultra-prefix"
                className="block text-xs font-semibold text-slate-700 mb-1"
              >
                Ultra Prefix
              </label>
              <input
                id="pvp-ultra-prefix"
                type="text"
                maxLength={2}
                value={pvpNaming.ultraPrefix}
                onChange={(e) => updatePvpNaming({ ultraPrefix: e.target.value.slice(0, 2) })}
                placeholder="U"
                className="w-full h-10 px-3 text-sm font-mono font-bold text-slate-900 bg-white border border-slate-300 rounded-lg focus:outline-none focus:border-blue-600"
              />
            </div>

            <div>
              <label
                htmlFor="pvp-dual-symbol"
                className="block text-xs font-semibold text-slate-700 mb-1"
              >
                2nd Move Tag
              </label>
              <input
                id="pvp-dual-symbol"
                type="text"
                maxLength={2}
                value={pvpNaming.dualMoveSymbol}
                onChange={(e) => updatePvpNaming({ dualMoveSymbol: e.target.value.slice(0, 2) })}
                placeholder="2"
                className="w-full h-10 px-3 text-sm font-mono font-bold text-slate-900 bg-white border border-slate-300 rounded-lg focus:outline-none focus:border-blue-600"
              />
            </div>

            <div>
              <label
                htmlFor="pvp-legacy-symbol"
                className="block text-xs font-semibold text-slate-700 mb-1"
              >
                Legacy Tag
              </label>
              <input
                id="pvp-legacy-symbol"
                type="text"
                maxLength={2}
                value={pvpNaming.legacyMoveSymbol}
                onChange={(e) => updatePvpNaming({ legacyMoveSymbol: e.target.value.slice(0, 2) })}
                placeholder="+"
                className="w-full h-10 px-3 text-sm font-mono font-bold text-slate-900 bg-white border border-slate-300 rounded-lg focus:outline-none focus:border-blue-600"
              />
            </div>
          </div>

          {/* Shadow & Purified Name Prefix Presets + Custom Inputs */}
          <div className="rounded-xl bg-slate-50/80 border border-slate-200/80 p-3 flex flex-col gap-3">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <span className="text-xs font-semibold text-slate-700">
                Shadow &amp; Purified Prefix
              </span>
              <div
                role="group"
                aria-label="Shadow and Purified prefix presets"
                className="flex flex-wrap items-center gap-1.5"
              >
                {SHADOW_PURIFIED_PREFIX_PRESETS.map((preset) => {
                  const isActive =
                    (pvpNaming.shadowPrefix ?? 'Ⓢ') === preset.shadow &&
                    (pvpNaming.purifiedPrefix ?? 'Ⓟ') === preset.purified;
                  return (
                    <button
                      key={preset.id}
                      type="button"
                      data-testid={`pvp-status-preset-${preset.id}`}
                      aria-pressed={isActive}
                      onClick={() =>
                        updatePvpNaming({
                          shadowPrefix: preset.shadow,
                          purifiedPrefix: preset.purified,
                        })
                      }
                      className={`px-2.5 py-1 rounded-lg text-xs font-mono font-semibold border transition-colors ${
                        isActive
                          ? 'bg-slate-900 border-slate-900 text-white'
                          : 'bg-white border-slate-300 text-slate-700 hover:bg-slate-100'
                      }`}
                    >
                      {preset.label}
                    </button>
                  );
                })}
              </div>
            </div>

            <div className="grid grid-cols-2 gap-3">
              <div>
                <label
                  htmlFor="pvp-shadow-prefix"
                  className="block text-xs font-semibold text-slate-700 mb-1"
                >
                  Shadow Prefix
                </label>
                <input
                  id="pvp-shadow-prefix"
                  type="text"
                  maxLength={4}
                  value={pvpNaming.shadowPrefix ?? 'Ⓢ'}
                  onChange={(e) =>
                    updatePvpNaming({ shadowPrefix: sliceCodePoints(e.target.value, 2) })
                  }
                  placeholder="Off"
                  className="w-full h-10 px-3 text-sm font-mono font-bold text-slate-900 bg-white border border-slate-300 rounded-lg focus:outline-none focus:border-blue-600"
                />
              </div>

              <div>
                <label
                  htmlFor="pvp-purified-prefix"
                  className="block text-xs font-semibold text-slate-700 mb-1"
                >
                  Purified Prefix
                </label>
                <input
                  id="pvp-purified-prefix"
                  type="text"
                  maxLength={4}
                  value={pvpNaming.purifiedPrefix ?? 'Ⓟ'}
                  onChange={(e) =>
                    updatePvpNaming({ purifiedPrefix: sliceCodePoints(e.target.value, 2) })
                  }
                  placeholder="Off"
                  className="w-full h-10 px-3 text-sm font-mono font-bold text-slate-900 bg-white border border-slate-300 rounded-lg focus:outline-none focus:border-blue-600"
                />
              </div>
            </div>
          </div>

          <div className="grid grid-cols-1 sm:grid-cols-2 gap-4 items-start">
            <div>
              <span className="block text-xs font-semibold text-slate-700 mb-1.5">
                PvP Rank Zero-Padding
              </span>
              <div
                role="group"
                aria-label="PvP rank zero padding digits"
                className="grid grid-cols-3 gap-1 p-1 bg-slate-100 rounded-xl h-10"
              >
                {(
                  [
                    { digits: 0, label: 'None (G10)' },
                    { digits: 2, label: '2 (G01)' },
                    { digits: 3, label: '3 (G010)' },
                  ] as const
                ).map((opt) => (
                  <button
                    key={opt.digits}
                    type="button"
                    aria-pressed={pvpNaming.rankDigits === opt.digits}
                    onClick={() => updatePvpNaming({ rankDigits: opt.digits })}
                    className={`rounded-lg text-xs font-semibold transition-colors whitespace-nowrap ${
                      pvpNaming.rankDigits === opt.digits
                        ? 'bg-white text-slate-900 shadow-xs'
                        : 'text-slate-600 hover:text-slate-900'
                    }`}
                  >
                    {opt.label}
                  </button>
                ))}
              </div>
            </div>

            <div className="flex flex-col gap-2.5 pt-2">
              <label className="flex items-start gap-2.5 cursor-pointer select-none">
                <input
                  type="checkbox"
                  checked={pvpNaming.defaultXxlCombo}
                  onChange={(e) => updatePvpNaming({ defaultXxlCombo: e.target.checked })}
                  className="mt-0.5 w-4 h-4 rounded border-slate-300 text-blue-600 focus:ring-blue-600"
                />
                <span className="text-xs text-slate-700 leading-relaxed">
                  <strong className="font-semibold text-slate-900">
                    Default XXL + PvP Combo on XXL scans
                  </strong>{' '}
                  — automatically prefixes <span className="font-mono">X####</span> ahead of PvP
                  rank strings.
                </span>
              </label>

              <label className="flex items-start gap-2.5 cursor-pointer select-none">
                <input
                  type="checkbox"
                  checked={pvpNaming.defaultXxsCombo ?? true}
                  onChange={(e) => updatePvpNaming({ defaultXxsCombo: e.target.checked })}
                  className="mt-0.5 w-4 h-4 rounded border-slate-300 text-blue-600 focus:ring-blue-600"
                />
                <span className="text-xs text-slate-700 leading-relaxed">
                  <strong className="font-semibold text-slate-900">
                    Default XXS + PvP Combo on XXS scans
                  </strong>{' '}
                  — automatically prefixes <span className="font-mono">x###</span> ahead of PvP
                  rank strings.
                </span>
              </label>
            </div>
          </div>
        </div>
      </section>

      {/* Right: Live Preview Matrix */}
      <aside
        aria-label="Live Rename Format Preview"
        className="lg:col-span-5 bg-white border border-slate-200 rounded-2xl p-6 flex flex-col gap-5"
      >
        <div>
          <h3 className="text-base font-bold text-slate-900">Live Format Preview</h3>
          <p className="text-xs text-slate-500 mt-0.5">
            Verifies Showcase XXL strings and PvP IV Great/Ultra strings within your{' '}
            {config.maxLength}-character budget.
          </p>
        </div>

        <div className="flex flex-col gap-2">
          <h4 className="text-xs font-bold uppercase tracking-wider text-blue-700 flex items-center gap-1.5">
            <Swords className="w-3.5 h-3.5" aria-hidden="true" />
            PvP IV Strings (Great &amp; Ultra)
          </h4>
          <div className="divide-y divide-slate-100 rounded-xl border border-blue-100 bg-blue-50/30 px-3">
            {PVP_PREVIEW_SAMPLES.map((sample) => {
              const formatted = formatPvpNickname({
                speciesName: sample.species,
                league: sample.league,
                rank: sample.rank,
                dualMoved: sample.dualMoved,
                legacyMove: sample.legacyMove,
                isShadow: Boolean(sample.isShadow),
                isPurified: Boolean(sample.isPurified),
                shadowPrefix: pvpNaming.shadowPrefix,
                purifiedPrefix: pvpNaming.purifiedPrefix,
                xxlScore: sample.xxlScore ?? sample.xxsScore ?? null,
                xxlSymbol: sample.xxsScore
                  ? config.symbols.XXS || 'x'
                  : config.symbols.XXL || 'X',
                scoreDigits: sample.xxsScore
                  ? config.xxsScoreDigits ?? 3
                  : config.scoreDigits,
                maxLength: config.maxLength,
                greatPrefix: pvpNaming.greatPrefix,
                ultraPrefix: pvpNaming.ultraPrefix,
                dualMoveSymbol: pvpNaming.dualMoveSymbol,
                legacyMoveSymbol: pvpNaming.legacyMoveSymbol,
                rankDigits: pvpNaming.rankDigits,
              });
              const statusTag = sample.isShadow
                ? '-shd'
                : sample.isPurified
                ? '-pur'
                : '';
              const sizeTag = sample.xxlScore ? 'xxl' : sample.xxsScore ? 'xxs' : 'std';
              return (
                <div
                  key={`${sample.species}-${sample.league}-${sample.rank}-${sizeTag}${statusTag}`}
                  className="py-2.5 flex items-center justify-between gap-3"
                >
                  <div className="min-w-0">
                    <p className="text-xs font-semibold text-slate-900 truncate">
                      {sample.species}{' '}
                      <span className="font-normal text-slate-500">
                        · {sample.league === 'G' ? 'Great' : 'Ultra'} #{sample.rank}
                      </span>
                    </p>
                    <p className="text-[11px] text-slate-500">{sample.note}</p>
                  </div>
                  <div className="text-right shrink-0">
                    <code
                      data-testid={`pvp-preview-${sample.species.toLowerCase()}-${sample.league}-${sizeTag}${statusTag}`}
                      className="block font-mono text-sm font-bold text-blue-900"
                    >
                      {formatted}
                    </code>
                    <span className="block font-mono text-[11px] text-slate-400 tabular-nums">
                      {formatted.length}/{config.maxLength} chars
                    </span>
                  </div>
                </div>
              );
            })}
          </div>
        </div>

        <div className="flex flex-col gap-2">
          <h4 className="text-xs font-bold uppercase tracking-wider text-slate-500">
            Showcase Score Strings
          </h4>
          <div className="divide-y divide-slate-100">
            {PREVIEW_SAMPLES.map((sample) => {
              const formatted = formatShowcaseNickname(
                sample.species,
                sample.size,
                sample.score,
                config,
                sample.ivs
              );
              const slug = sample.species.toLowerCase().replace(/[^a-z]/g, '');
              const testId =
                sample.size === 'XXL'
                  ? `preview-${slug}`
                  : `preview-${slug}-${sample.size.toLowerCase()}-${sample.score}`;
              return (
                <div
                  key={`${sample.species}-${sample.size}-${sample.score}`}
                  className="py-3 flex items-center justify-between gap-3"
                >
                  <div className="min-w-0">
                    <p className="text-sm font-semibold text-slate-900 truncate">
                      {sample.species}{' '}
                      <span className="text-xs font-normal text-slate-500">
                        · {sample.size} · {sample.score.toLocaleString()}
                      </span>
                    </p>
                    <p className="text-xs text-slate-500">
                      {sample.note.replace(
                        /\((\d+\/\d+\/\d+)\s*→\s*[^)]+\)/,
                        config.appendHexIvs !== false
                          ? `($1 → ${formatIvSuffix(
                              sample.ivs.ivAttack,
                              sample.ivs.ivDefense,
                              sample.ivs.ivHp,
                              ivSuffixOpts
                            )})`
                          : '($1 · IV suffix off)'
                      )}
                    </p>
                  </div>

                  <div className="text-right shrink-0">
                    <code
                      data-testid={testId}
                      className="block font-mono text-sm font-bold text-slate-900"
                    >
                      {formatted.text}
                    </code>
                    <span className="block font-mono text-[11px] text-slate-400 tabular-nums">
                      {formatted.length}/{formatted.maxLength} chars
                    </span>
                  </div>
                </div>
              );
            })}
          </div>
        </div>
      </aside>
    </div>
  );
}
