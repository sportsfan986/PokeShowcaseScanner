import type {
  CircledIvColorMode,
  FormattedNickname,
  IvEncodingFormat,
  NamingConfig,
  PvpNamingConfig,
  SavedScan,
  ScanInput,
  ScanValidationResult,
  ScoreBreakdown,
  SizeClass,
} from '../types/showcase';

export const POKEMON_GO_MAX_NAME_LENGTH = 12;

export const DEFAULT_PVP_NAMING_CONFIG: PvpNamingConfig = {
  greatPrefix: 'G',
  ultraPrefix: 'U',
  dualMoveSymbol: '2',
  legacyMoveSymbol: '+',
  shadowPrefix: 'Ⓢ',
  purifiedPrefix: 'Ⓟ',
  rankDigits: 0,
  defaultXxlCombo: true,
  defaultXxsCombo: true,
};

export const SHADOW_PURIFIED_PREFIX_PRESETS = [
  { id: 'circled', label: 'Ⓢ / Ⓟ', shadow: 'Ⓢ', purified: 'Ⓟ' },
  { id: 'dots', label: '● / ○', shadow: '●', purified: '○' },
  { id: 'letters', label: 'S / P', shadow: 'S', purified: 'P' },
  { id: 'off', label: 'Off', shadow: '', purified: '' },
] as const;

export const DEFAULT_NAMING_CONFIG: NamingConfig = {
  maxLength: POKEMON_GO_MAX_NAME_LENGTH,
  scoreDigits: 4,
  xxsScoreDigits: 3,
  order: 'symbol-score-name',
  separator: '',
  lettersOnly: true,
  nameCase: 'title',
  appendHexIvs: true,
  ivFormat: 'hex',
  circledIvStyle: '15-black-rest-white',
  perfectIvSymbol: '4*',
  symbols: {
    XXL: 'X',
    XL: '',
    Normal: '',
    XS: '',
    XXS: 'x',
  },
  pvpNaming: { ...DEFAULT_PVP_NAMING_CONFIG },
};

export const XXL_SYMBOL_PRESETS = ['X', '⇑', '⇈', '▲', 'XXL'] as const;
export const XXS_SYMBOL_PRESETS = ['x', '⇓', '⇊', '▽', '▾', 's', 'xxs'] as const;
export const PERFECT_IV_SYMBOL_PRESETS = ['4*', '¹⁰⁰', '100', '★', '✪'] as const;

export function sanitizePerfectIvSymbol(symbol: string | undefined): string {
  if (symbol === undefined) return '4*';
  const migrated = symbol.replace(/💯/gu, '¹⁰⁰');
  return sliceCodePoints(migrated, 4);
}

export const WHITE_CIRCLED_IVS = [
  '⓪',
  '①',
  '②',
  '③',
  '④',
  '⑤',
  '⑥',
  '⑦',
  '⑧',
  '⑨',
  '⑩',
  '⑪',
  '⑫',
  '⑬',
  '⑭',
  '⑮',
] as const;

export const BLACK_CIRCLED_IVS = [
  '⓿',
  '❶',
  '❷',
  '❸',
  '❹',
  '❺',
  '❻',
  '❼',
  '❽',
  '❾',
  '❿',
  '⓫',
  '⓬',
  '⓭',
  '⓮',
  '⓯',
] as const;

export const SIZE_CLASSES: SizeClass[] = ['XXS', 'XS', 'Normal', 'XL', 'XXL'];

export function codePointLength(value: string): number {
  return Array.from(value).length;
}

export function sliceCodePoints(value: string, maxCodePoints: number): string {
  return Array.from(value)
    .slice(0, Math.max(0, maxCodePoints))
    .join('');
}

export interface IvSuffixOptions {
  ivFormat?: IvEncodingFormat;
  circledIvStyle?: CircledIvColorMode;
  perfectIvSymbol?: string;
}

/**
 * Formats 0–15 Attack/Defense/HP IVs into either uppercase hexadecimal (0–F) or single-char
 * Unicode circled numbers (⓪–⑮ / ⓿–⓯), using a customizable Perfect (15/15/15) symbol
 * (defaults to "4*"; pass "" to encode 15/15/15 as regular 3-stat IVs like FFF or ⓯⓯⓯).
 */
export function formatIvSuffix(
  ivAttack: number,
  ivDefense: number,
  ivHp: number,
  options?: IvSuffixOptions
): string {
  const clampIv = (val: number) =>
    Math.min(15, Math.max(0, Math.round(Number.isFinite(val) ? val : 0)));
  const atk = clampIv(ivAttack);
  const def = clampIv(ivDefense);
  const hp = clampIv(ivHp);

  const perfectSymbol = sanitizePerfectIvSymbol(options?.perfectIvSymbol);
  if (atk === 15 && def === 15 && hp === 15 && perfectSymbol.length > 0) {
    return perfectSymbol;
  }

  if (options?.ivFormat === 'circled') {
    const style: CircledIvColorMode = options.circledIvStyle ?? '15-black-rest-white';
    const encodeCircled = (val: number): string => {
      if (style === 'all-black') return BLACK_CIRCLED_IVS[val];
      if (style === 'all-white') return WHITE_CIRCLED_IVS[val];
      return val === 15 ? BLACK_CIRCLED_IVS[15] : WHITE_CIRCLED_IVS[val];
    };
    return `${encodeCircled(atk)}${encodeCircled(def)}${encodeCircled(hp)}`;
  }

  const toHexDigit = (val: number) => val.toString(16).toUpperCase();
  return `${toHexDigit(atk)}${toHexDigit(def)}${toHexDigit(hp)}`;
}

/**
 * Formats 0–15 Attack/Defense/HP IVs into a compact uppercase hexadecimal suffix
 * (e.g. 9/14/12 -> "9EC", 3/2/7 -> "327"), or "4*" when 15/15/15 (100% hundo).
 */
export function formatIvHexSuffix(
  ivAttack: number,
  ivDefense: number,
  ivHp: number
): string {
  return formatIvSuffix(ivAttack, ivDefense, ivHp);
}

/**
 * Validates scanner inputs without silently substituting fallback values.
 */
export function validateScanInput(input: Partial<ScanInput>): ScanValidationResult {
  const errors: ScanValidationResult['errors'] = {};

  if (!input.speciesName || !input.speciesName.trim()) {
    errors.speciesName = 'Enter or select a Pokémon species.';
  }

  if (typeof input.height !== 'number' || !Number.isFinite(input.height) || input.height <= 0) {
    errors.height = 'Height must be greater than 0 m.';
  }

  if (typeof input.weight !== 'number' || !Number.isFinite(input.weight) || ! (input.weight > 0)) {
    errors.weight = 'Weight must be greater than 0 kg.';
  }

  if (
    typeof input.baseHeight !== 'number' ||
    !Number.isFinite(input.baseHeight) ||
    input.baseHeight <= 0
  ) {
    errors.baseHeight = 'Pokédex base height must be greater than 0 m.';
  }

  if (
    typeof input.baseWeight !== 'number' ||
    !Number.isFinite(input.baseWeight) ||
    input.baseWeight <= 0
  ) {
    errors.baseWeight = 'Pokédex base weight must be greater than 0 kg.';
  }

  const ivs = [input.ivAttack, input.ivDefense, input.ivHp];
  const ivInvalid = ivs.some(
    (v) => typeof v !== 'number' || !Number.isInteger(v) || v < 0 || v > 15
  );
  if (ivInvalid) {
    errors.ivs = 'Each IV stat must be an integer between 0 and 15.';
  }

  return {
    valid: Object.keys(errors).length === 0,
    errors,
  };
}

/**
 * Infers Pokémon GO size tag from height ratio relative to Pokédex base height.
 */
export function inferSizeClassFromRatio(
  heightRatio: number,
  xxlThreshold = 1.5
): SizeClass {
  if (!Number.isFinite(heightRatio) || heightRatio <= 0) return 'Normal';
  const effectiveXxl = xxlThreshold > 1.0 ? xxlThreshold : 1.5;
  if (heightRatio >= effectiveXxl) return 'XXL';
  if (heightRatio >= 1.25) return 'XL';
  if (heightRatio <= 0.5) return 'XXS';
  if (heightRatio <= 0.75) return 'XS';
  return 'Normal';
}

/**
 * Calculates Pokémon GO PokéStop Showcase score using the species-specific
 * Game Master XXL ceiling multiplier `k` (`xxlUpperBound / pokedexHeightM`, typically 1.55, 1.75, or 2.00)
 * and corresponding weight ceiling `k + 0.5` (2.05, 2.25, or 2.50):
 *
 *   Score = round( 800 * (h / baseH) / k + 150 * (w / baseW) / (k + 0.5) + 50 * (IVSum / 45) + B_XXL )
 *
 * Also computes minScore / maxScore accounting for Pokémon GO's ±0.005 m / ±0.005 kg display rounding.
 */
export function calculateShowcaseScore(input: ScanInput): ScoreBreakdown {
  const useBaseline =
    input.comparisonMode === 'baseline' &&
    typeof input.baselineHeight === 'number' &&
    input.baselineHeight > 0 &&
    typeof input.baselineWeight === 'number' &&
    input.baselineWeight > 0;

  const effectiveBaseHeight = useBaseline
    ? input.baselineHeight!
    : input.baseHeight > 0 && Number.isFinite(input.baseHeight)
    ? input.baseHeight
    : 1;

  const effectiveBaseWeight = useBaseline
    ? input.baselineWeight!
    : input.baseWeight > 0 && Number.isFinite(input.baseWeight)
    ? input.baseWeight
    : 1;

  const rawK = useBaseline ? input.baselineXxlMaxRatio : input.xxlMaxRatio;
  const effectiveXxlMaxRatio =
    typeof rawK === 'number' && Number.isFinite(rawK) && rawK > 0 ? rawK : 1.75;
  const weightMaxMultiplier = effectiveXxlMaxRatio + 0.5;

  const safeH = Math.max(0, Number.isFinite(input.height) ? input.height : 0);
  const safeW = Math.max(0, Number.isFinite(input.weight) ? input.weight : 0);

  const atk = Math.min(
    15,
    Math.max(0, Math.round(Number.isFinite(input.ivAttack) ? input.ivAttack : 0))
  );
  const def = Math.min(
    15,
    Math.max(0, Math.round(Number.isFinite(input.ivDefense) ? input.ivDefense : 0))
  );
  const hp = Math.min(
    15,
    Math.max(0, Math.round(Number.isFinite(input.ivHp) ? input.ivHp : 0))
  );

  const heightRatio = safeH / effectiveBaseHeight;
  const weightRatio = safeW / effectiveBaseWeight;

  const exactHeightPoints = (800 * heightRatio) / effectiveXxlMaxRatio;
  const exactWeightPoints = (150 * weightRatio) / weightMaxMultiplier;
  const ivTotal = atk + def + hp;
  const exactIvPoints = 50 * (ivTotal / 45);
  const xxlBonus = input.sizeClass === 'XXL' ? 178 : 0;

  const totalScore = Math.max(
    0,
    Math.round(exactHeightPoints + exactWeightPoints + exactIvPoints + xxlBonus)
  );

  const minH = safeH > 0 ? Math.max(0, safeH - 0.005) : 0;
  const maxH = safeH > 0 ? safeH + 0.005 : 0;
  const minW = safeW > 0 ? Math.max(0, safeW - 0.005) : 0;
  const maxW = safeW > 0 ? safeW + 0.005 : 0;

  const minScore = Math.max(
    0,
    Math.round(
      (800 * (minH / effectiveBaseHeight)) / effectiveXxlMaxRatio +
        (150 * (minW / effectiveBaseWeight)) / weightMaxMultiplier +
        exactIvPoints +
        xxlBonus
    )
  );
  const maxScore = Math.max(
    0,
    Math.round(
      (800 * (maxH / effectiveBaseHeight)) / effectiveXxlMaxRatio +
        (150 * (maxW / effectiveBaseWeight)) / weightMaxMultiplier +
        exactIvPoints +
        xxlBonus
    )
  );

  const heightPoints = Math.round(exactHeightPoints);
  const weightPoints = Math.round(exactWeightPoints);
  const ivPoints = Math.round(exactIvPoints);
  const ivPercent = Math.round((ivTotal / 45) * 100);

  let tier: ScoreBreakdown['tier'] = 'Below Average';
  if (totalScore >= 1180) {
    tier = 'Outlier Giant';
  } else if (totalScore >= 1075) {
    tier = 'Top-Tier Winner';
  } else if (totalScore >= 975) {
    tier = 'Strong Contender';
  } else if (totalScore >= 850) {
    tier = 'Solid Entry';
  }

  return {
    heightPoints,
    weightPoints,
    ivPoints,
    xxlBonus,
    totalScore,
    minScore,
    maxScore,
    heightRatio: Number(heightRatio.toFixed(2)),
    weightRatio: Number(weightRatio.toFixed(2)),
    ivTotal,
    ivPercent,
    effectiveBaseHeight,
    effectiveBaseWeight,
    effectiveXxlMaxRatio,
    tier,
  };
}

/**
 * Formats species name into clean letters starting with a capital letter.
 * Strips parenthetical form tags only after extracting primary letters or preserves PascalCase words.
 */
export function normalizeSpeciesForNickname(
  speciesName: string,
  lettersOnly: boolean,
  caseMode: NamingConfig['nameCase']
): string {
  const trimmed = speciesName.trim();
  if (!trimmed) return '';

  // Prefer base species name before parenthetical form so "Pumpkaboo (Super)" -> "Pumpkaboo" instead of cutting form words awkwardly,
  // unless base name is shorter than remaining space
  const withoutParens = trimmed.replace(/\s*\([^)]*\)\s*/g, ' ').trim() || trimmed;

  let cleaned: string;
  if (lettersOnly) {
    const parts = withoutParens.split(/[^A-Za-zÀ-ÖØ-öø-ÿ]+/).filter(Boolean);
    cleaned = parts
      .map((part) => part.charAt(0).toUpperCase() + part.slice(1).toLowerCase())
      .join('');
  } else {
    cleaned = withoutParens.replace(/\s+/g, '');
    if (cleaned.length > 0) {
      cleaned = cleaned.charAt(0).toUpperCase() + cleaned.slice(1);
    }
  }

  if (caseMode === 'upper') {
    return cleaned.toUpperCase();
  }
  if (caseMode === 'lower') {
    return cleaned.toLowerCase();
  }
  return cleaned.length > 0 ? cleaned.charAt(0).toUpperCase() + cleaned.slice(1) : '';
}

export interface NicknameFormatOptions {
  /** When true on an XL Pokémon, prepends size symbol/score even though XL omits sizing by default. Ignored for Normal and XS. */
  forceIncludeSize?: boolean;
  /** When true, strips all sizing symbol and showcase score segments even for XXL/XXS. */
  ivsOnly?: boolean;
  /** Appends configured dual-move symbol (default "2") after IVs without an extra separator. */
  dualMoved?: boolean;
  /** Appends configured legacy/elite move symbol (default "+") after IVs/dual-move symbol. */
  legacyMove?: boolean;
  /** Prepends configured Shadow prefix before the species name (ignored if isPurified is true). */
  isShadow?: boolean;
  /** Prepends configured Purified prefix before the species name. */
  isPurified?: boolean;
}

/**
 * Returns true ONLY when sizing information (symbol + showcase score) should be prepended:
 * - Always true for XXL and XXS (unless ivsOnly is requested)
 * - Optionally true for XL when forceIncludeXlSize is true
 * - NEVER true for Normal or XS
 */
export function shouldPrependSizeInfo(
  sizeClass: SizeClass | string,
  forceIncludeXlSize = false
): boolean {
  if (sizeClass === 'XXL' || sizeClass === 'XXS') return true;
  if (sizeClass === 'XL' && forceIncludeXlSize) return true;
  return false;
}

/**
 * Returns true when a Showcase score (pts) may be displayed in the UI:
 * - NEVER show showcase score for Normal or XS
 * - Show by default for XXL and XXS
 * - Show for XL only when includeXlScore is enabled/selected
 */
export function shouldShowShowcaseScore(
  sizeClass: SizeClass | string,
  includeXlScore = false
): boolean {
  if (sizeClass === 'Normal' || sizeClass === 'XS') return false;
  if (sizeClass === 'XXL' || sizeClass === 'XXS') return true;
  if (sizeClass === 'XL') return Boolean(includeXlScore);
  return false;
}

/**
 * Wraps an arbitrary pre-formatted rename string (such as a PvP rank string) into a FormattedNickname
 * so the 12-character slot ruler and copy controls render it seamlessly.
 */
export function buildCustomFormattedNickname(
  rawText: string,
  maxLength: number = POKEMON_GO_MAX_NAME_LENGTH
): FormattedNickname {
  const safeMax = Math.max(4, Math.min(20, Math.round(maxLength || POKEMON_GO_MAX_NAME_LENGTH)));
  const text = sliceCodePoints(rawText, safeMax);
  const slots: FormattedNickname['slots'] = Array.from(text).map((char, idx) => {
    const isDigit = char >= '0' && char <= '9';
    const isPlus = char === '+' || char === '*';
    const kind: FormattedNickname['slots'][number]['kind'] =
      (idx === 0 &&
        (char === 'G' ||
          char === 'U' ||
          char === 'X' ||
          char === 'x' ||
          char === 's' ||
          char === '⇑' ||
          char === '⇈' ||
          char === '▲' ||
          char === '⇓' ||
          char === '⇊' ||
          char === '▽' ||
          char === '▾')) ||
      char === 'Ⓢ' ||
      char === 'Ⓟ' ||
      char === '●' ||
      char === '○'
        ? 'symbol'
        : isPlus
        ? 'iv'
        : isDigit
        ? 'score'
        : 'name';
    return { char, kind };
  });
  return {
    text,
    symbolPart: '',
    scorePart: '',
    namePart: text,
    ivPart: '',
    length: slots.length,
    maxLength: safeMax,
    isTruncated: codePointLength(rawText) > safeMax,
    slots,
  };
}

/**
 * Generates a pasteable Pokémon GO rename string adhering strictly to maxLength (default 12).
 * Only prepends sizing info (X#### / ####) when sizeClass is XXL or XXS (or XL with options.forceIncludeSize).
 * For Normal, XS, default XL, or options.ivsOnly, outputs Name + IV suffix (HEX/Circled or Perfect symbol) with no sizing prefix.
 */
export function formatShowcaseNickname(
  speciesName: string,
  sizeClass: SizeClass,
  totalScore: number,
  config: NamingConfig = DEFAULT_NAMING_CONFIG,
  ivs?: { ivAttack: number; ivDefense: number; ivHp: number } | null,
  options?: NicknameFormatOptions
): FormattedNickname {
  const maxLength = Math.max(
    4,
    Math.min(20, Math.round(config.maxLength || POKEMON_GO_MAX_NAME_LENGTH))
  );
  const includeSize =
    !options?.ivsOnly && shouldPrependSizeInfo(sizeClass, Boolean(options?.forceIncludeSize));

  const symbolPart = includeSize
    ? sliceCodePoints(config.symbols[sizeClass] ?? '', maxLength)
    : '';
  const clampedScore = Math.max(
    0,
    Math.min(99999, Math.round(Number.isFinite(totalScore) ? totalScore : 0))
  );
  const targetDigits =
    sizeClass === 'XXS'
      ? Math.max(0, Math.min(5, Math.round(config.xxsScoreDigits ?? 3)))
      : Math.max(0, Math.min(5, Math.round(config.scoreDigits ?? 4)));
  const scorePart = includeSize
    ? targetDigits > 0
      ? String(clampedScore).padStart(targetDigits, '0')
      : String(clampedScore)
    : '';

  const ivPart =
    config.appendHexIvs !== false && ivs
      ? formatIvSuffix(ivs.ivAttack, ivs.ivDefense, ivs.ivHp, {
          ivFormat: config.ivFormat,
          circledIvStyle: config.circledIvStyle,
          perfectIvSymbol: config.perfectIvSymbol,
        })
      : '';

  const sep = config.separator ?? '';
  const fullNormalizedName = normalizeSpeciesForNickname(
    speciesName,
    config.lettersOnly,
    config.nameCase
  );

  const buildOrderedSegments = (nameCandidate: string) => {
    const raw: Array<{ text: string; kind: 'symbol' | 'score' | 'name' | 'iv' }> =
      config.order === 'symbol-score-name'
        ? [
            { text: symbolPart, kind: 'symbol' },
            { text: scorePart, kind: 'score' },
            { text: nameCandidate, kind: 'name' },
            { text: ivPart, kind: 'iv' },
          ]
        : config.order === 'score-symbol-name'
        ? [
            { text: scorePart, kind: 'score' },
            { text: symbolPart, kind: 'symbol' },
            { text: nameCandidate, kind: 'name' },
            { text: ivPart, kind: 'iv' },
          ]
        : [
            { text: nameCandidate, kind: 'name' },
            { text: symbolPart, kind: 'symbol' },
            { text: scorePart, kind: 'score' },
            { text: ivPart, kind: 'iv' },
          ];
    return raw.filter((seg) => seg.text.length > 0);
  };

  const pvpCfg = { ...DEFAULT_PVP_NAMING_CONFIG, ...(config.pvpNaming ?? {}) };
  const statusPrefix = options?.isPurified
    ? sliceCodePoints(pvpCfg.purifiedPrefix ?? 'Ⓟ', 2)
    : options?.isShadow
    ? sliceCodePoints(pvpCfg.shadowPrefix ?? 'Ⓢ', 2)
    : '';
  const moveSuffix = `${options?.dualMoved ? (pvpCfg.dualMoveSymbol ?? '2') : ''}${
    options?.legacyMove ? (pvpCfg.legacyMoveSymbol ?? '+') : ''
  }`;

  const nonNameSegments = buildOrderedSegments('').length;
  const sepCodeLen = codePointLength(sep);
  const fullNameCodeLen = codePointLength(fullNormalizedName);
  const fixedNonNameLen =
    codePointLength(symbolPart) +
    codePointLength(scorePart) +
    codePointLength(statusPrefix) +
    codePointLength(ivPart) +
    codePointLength(moveSuffix) +
    (nonNameSegments > 1 ? sepCodeLen * (nonNameSegments - 1) : 0);

  const extraSepForName =
    nonNameSegments > 0 && (fullNameCodeLen > 0 || statusPrefix.length > 0) ? sepCodeLen : 0;
  const availableForName = Math.max(0, maxLength - fixedNonNameLen - extraSepForName);
  const namePart = sliceCodePoints(fullNormalizedName, availableForName);
  const isTruncated = fullNameCodeLen > codePointLength(namePart);

  const finalSegments = buildOrderedSegments(namePart);
  const slots: FormattedNickname['slots'] = [];
  let text = '';

  finalSegments.forEach((seg, idx) => {
    if (idx > 0 && sep.length > 0) {
      for (const ch of sep) {
        if (slots.length < maxLength) {
          slots.push({ char: ch, kind: 'separator' });
          text += ch;
        }
      }
    }
    if (seg.kind === 'name' && statusPrefix.length > 0) {
      for (const ch of statusPrefix) {
        if (slots.length < maxLength) {
          slots.push({ char: ch, kind: 'symbol' });
          text += ch;
        }
      }
    }
    for (const ch of seg.text) {
      if (slots.length < maxLength) {
        slots.push({ char: ch, kind: seg.kind });
        text += ch;
      }
    }
  });

  if (moveSuffix.length > 0) {
    for (const ch of moveSuffix) {
      if (slots.length < maxLength) {
        slots.push({ char: ch, kind: 'iv' });
        text += ch;
      }
    }
  }

  return {
    text,
    symbolPart,
    scorePart,
    namePart,
    ivPart,
    length: slots.length,
    maxLength,
    isTruncated,
    slots,
  };
}

/**
 * Exports saved showcase scans + live formatted paste strings to CSV.
 */
export function buildShowcaseCsv(scans: SavedScan[], config: NamingConfig): string {
  const headers = [
    'Paste String',
    'Species',
    'Size',
    'Showcase Score',
    'Height (m)',
    'Weight (kg)',
    'IVs (A/D/H)',
    'IV %',
    'Tier',
  ];

  const escapeCsv = (value: string | number) => {
    const str = String(value);
    if (str.includes(',') || str.includes('"') || str.includes('\n')) {
      return `"${str.replace(/"/g, '""')}"`;
    }
    return str;
  };

  const rows = scans.map((scan) => {
    const nick = formatShowcaseNickname(
      scan.speciesName,
      scan.sizeClass,
      scan.score.totalScore,
      config,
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
    return [
      nick.text,
      scan.speciesName,
      scan.sizeClass,
      shouldShowShowcaseScore(scan.sizeClass, scan.sizeClass === 'XL') ? scan.score.totalScore : '—',
      scan.height.toFixed(2),
      scan.weight.toFixed(2),
      `${scan.ivAttack}/${scan.ivDefense}/${scan.ivHp}`,
      `${scan.score.ivPercent}%`,
      shouldShowShowcaseScore(scan.sizeClass, scan.sizeClass === 'XL') ? scan.score.tier : '—',
    ]
      .map(escapeCsv)
      .join(',');
  });

  return [headers.join(','), ...rows].join('\n');
}
