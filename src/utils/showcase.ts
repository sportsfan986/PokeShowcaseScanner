import type {
  FormattedNickname,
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
  rankDigits: 0,
  defaultXxlCombo: false,
};

export const DEFAULT_NAMING_CONFIG: NamingConfig = {
  maxLength: POKEMON_GO_MAX_NAME_LENGTH,
  scoreDigits: 4,
  order: 'symbol-score-name',
  separator: '',
  lettersOnly: true,
  nameCase: 'title',
  appendHexIvs: true,
  symbols: {
    XXL: 'X',
    XL: '',
    Normal: '',
    XS: '',
    XXS: '',
  },
  pvpNaming: { ...DEFAULT_PVP_NAMING_CONFIG },
};

export const XXL_SYMBOL_PRESETS = ['X', '♛', '★', '▲', 'Ω', 'XXL'] as const;

export const SIZE_CLASSES: SizeClass[] = ['XXS', 'XS', 'Normal', 'XL', 'XXL'];

/**
 * Formats 0–15 Attack/Defense/HP IVs into a compact uppercase hexadecimal suffix
 * (e.g. 9/14/12 -> "9EC", 3/2/7 -> "327"), or "4*" when 15/15/15 (100% hundo).
 */
export function formatIvHexSuffix(
  ivAttack: number,
  ivDefense: number,
  ivHp: number
): string {
  const clampIv = (val: number) =>
    Math.min(15, Math.max(0, Math.round(Number.isFinite(val) ? val : 0)));
  const atk = clampIv(ivAttack);
  const def = clampIv(ivDefense);
  const hp = clampIv(ivHp);
  if (atk === 15 && def === 15 && hp === 15) {
    return '4*';
  }
  const toHexDigit = (val: number) => val.toString(16).toUpperCase();
  return `${toHexDigit(atk)}${toHexDigit(def)}${toHexDigit(hp)}`;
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

/**
 * Generates a pasteable Pokémon GO rename string adhering strictly to maxLength (default 12).
 * Default format: X####NameHEX when linked IVs are supplied (e.g. X1077Pidg9EC), or X####Name otherwise.
 */
export function formatShowcaseNickname(
  speciesName: string,
  sizeClass: SizeClass,
  totalScore: number,
  config: NamingConfig = DEFAULT_NAMING_CONFIG,
  ivs?: { ivAttack: number; ivDefense: number; ivHp: number } | null
): FormattedNickname {
  const maxLength = Math.max(
    4,
    Math.min(20, Math.round(config.maxLength || POKEMON_GO_MAX_NAME_LENGTH))
  );
  const symbolPart = (config.symbols[sizeClass] ?? '').slice(0, maxLength);
  const clampedScore = Math.max(
    0,
    Math.min(99999, Math.round(Number.isFinite(totalScore) ? totalScore : 0))
  );
  const scorePart =
    config.scoreDigits > 0
      ? String(clampedScore).padStart(config.scoreDigits, '0')
      : String(clampedScore);

  const ivPart =
    config.appendHexIvs !== false && ivs
      ? formatIvHexSuffix(ivs.ivAttack, ivs.ivDefense, ivs.ivHp)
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

  const nonNameSegments = buildOrderedSegments('').length;
  const fixedNonNameLen =
    symbolPart.length +
    scorePart.length +
    ivPart.length +
    (nonNameSegments > 1 ? sep.length * (nonNameSegments - 1) : 0);

  const extraSepForName = nonNameSegments > 0 && fullNormalizedName.length > 0 ? sep.length : 0;
  const availableForName = Math.max(0, maxLength - fixedNonNameLen - extraSepForName);
  const namePart = fullNormalizedName.slice(0, availableForName);
  const isTruncated = fullNormalizedName.length > namePart.length;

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
    for (const ch of seg.text) {
      if (slots.length < maxLength) {
        slots.push({ char: ch, kind: seg.kind });
        text += ch;
      }
    }
  });

  return {
    text,
    symbolPart,
    scorePart,
    namePart,
    ivPart,
    length: text.length,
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
      }
    );
    return [
      nick.text,
      scan.speciesName,
      scan.sizeClass,
      scan.score.totalScore,
      scan.height.toFixed(2),
      scan.weight.toFixed(2),
      `${scan.ivAttack}/${scan.ivDefense}/${scan.ivHp}`,
      `${scan.score.ivPercent}%`,
      scan.score.tier,
    ]
      .map(escapeCsv)
      .join(',');
  });

  return [headers.join(','), ...rows].join('\n');
}
