export type SizeClass = 'XXS' | 'XS' | 'Normal' | 'XL' | 'XXL';

export type NamingOrder = 'symbol-score-name' | 'score-symbol-name' | 'name-symbol-score';

export type NameCaseMode = 'title' | 'upper' | 'lower';

export type ShowcaseComparisonMode = 'species' | 'baseline';

export interface PokemonSpecies {
  id: string; // e.g. "0143-snorlax" or "0710-pumpkaboo-super"
  dexNumber: number;
  pokemonId?: string;
  form?: string;
  name: string; // e.g. "Snorlax", "Exeggutor (Alolan)", "Pumpkaboo (Super)"
  types: string[];
  baseHeight: number; // Pokédex height in meters
  baseWeight: number; // Pokédex weight in kilograms
  heightStdDev?: number;
  weightStdDev?: number;
  baseAttack?: number;
  baseDefense?: number;
  baseStamina?: number;
  xxlThresholdRatio?: number; // Height ratio where XXL starts (typically 1.50)
  xxlMaxRatio?: number; // Game Master XXL ceiling multiplier k (typically 1.55, 1.75, or 2.00)
  xxsThresholdRatio?: number; // Default 0.5 unless overridden by species sizeSettings
  familyId?: string; // Game Master candy family ID (e.g. "FAMILY_WEEDLE")
  candyName?: string; // Display candy species name on Pokémon GO Summary (e.g. "Weedle")
  evolveCandyCost?: number | null; // Candy cost to evolve (12, 25, 50, 100, 200, 400), or null if final/non-evolving
  evolveCandyCostPurified?: number | null; // Purified evolution candy cost (e.g. 10, 22, 45, 90, 180, 360)
  freeTradeEvolve?: boolean; // True if traded individuals evolve for 0 candy
  evolvesTo?: string[]; // Permanent forward evolution species names/IDs from Game Master
  eliteMoves?: string[]; // Official Elite/Legacy Fast & Charged move names for this species
}

export type PvpLeague = 'G' | 'U';

export interface PvpLeagueRank {
  league: PvpLeague;
  leagueName: 'Great League' | 'Ultra League';
  cpCap: 1500 | 2500;
  rank: number; // 1..4096
  statProduct: number;
  statProductPct: number; // 0..100
  targetCp: number;
  targetLevel: number; // 1.0..50.0
  effectiveAttack: number;
  effectiveDefense: number;
  effectiveHp: number;
}

export interface PvpEvolutionStageResult {
  species: PokemonSpecies;
  evolvedNowCp: number | null; // CP at current scanned level, or null if current CP unknown
  maxLv50Cp: number;
  leagues: PvpLeagueRank[]; // Only eligible Great (<=1500) and Ultra (<=2500 & maxLv50Cp > 1500)
  skippedLeagues: Array<{
    league: PvpLeague;
    reason: string;
  }>;
}

export interface PvpEvaluation {
  inferredLevel: number | null;
  cpUsed: number | null;
  stages: PvpEvolutionStageResult[];
}

export interface MoveDetectionResult {
  movesSectionVisible: boolean;
  hasSecondMove: boolean | null; // true = 2 charged moves, false = NEW ATTACK visible, null = unknown/off-screen
  hasLegacyMove: boolean;
  detectedLegacyMoves: string[];
  detectedMoveNames: string[];
}

export interface SpeciesDatabaseMeta {
  version: string;
  lastSyncedAt: string;
  speciesCount: number;
  formsCount: number;
  sources: Array<{
    name: string;
    url: string;
    status: 'synced' | 'bundled' | 'fallback';
    recordCount: number;
  }>;
}

export interface SpeciesDatabasePayload {
  meta: SpeciesDatabaseMeta;
  species: PokemonSpecies[];
}

export interface ScanInput {
  speciesName: string;
  baseHeight: number;
  baseWeight: number;
  xxlMaxRatio?: number; // Species XXL ceiling factor k (1.55, 1.75, 2.00, etc.)
  height: number; // meters
  weight: number; // kg
  sizeClass: SizeClass;
  ivAttack: number; // 0-15
  ivDefense: number; // 0-15
  ivHp: number; // 0-15
  cp?: number;
  dualMoved?: boolean;
  legacyMove?: boolean;
  comparisonMode?: ShowcaseComparisonMode;
  baselineSpeciesName?: string;
  baselineHeight?: number;
  baselineWeight?: number;
  baselineXxlMaxRatio?: number;
}

export interface ScoreBreakdown {
  heightPoints: number;
  weightPoints: number;
  ivPoints: number;
  xxlBonus: number;
  totalScore: number;
  minScore: number; // Lower bound from ±0.005m / ±0.005kg display rounding
  maxScore: number; // Upper bound from ±0.005m / ±0.005kg display rounding
  heightRatio: number;
  weightRatio: number;
  ivTotal: number;
  ivPercent: number;
  effectiveBaseHeight: number;
  effectiveBaseWeight: number;
  effectiveXxlMaxRatio: number;
  tier: 'Outlier Giant' | 'Top-Tier Winner' | 'Strong Contender' | 'Solid Entry' | 'Below Average';
}

export interface PvpNamingConfig {
  greatPrefix: string; // Default "G"
  ultraPrefix: string; // Default "U"
  dualMoveSymbol: string; // Default "2"
  legacyMoveSymbol: string; // Default "+"
  rankDigits: 0 | 2 | 3; // Default 0 (unpadded e.g. G10Bulbasa2+); 3 -> G010Bulbas2+
  defaultXxlCombo: boolean; // Default false; true auto-enables X####G###Name2+ on XXL Pokémon
}

export interface NamingConfig {
  maxLength: number; // Pokémon GO default is 12
  scoreDigits: number; // 0-padded digits for XXL/XL, default 4 (e.g., 0895, 1080)
  xxsScoreDigits?: number; // 0-padded digits for XXS, default 3 (e.g., x085, x240)
  order: NamingOrder;
  separator: '' | ' ' | '·' | '-';
  lettersOnly: boolean; // strip spaces/punctuation from species name
  nameCase: NameCaseMode;
  appendHexIvs?: boolean; // Append 3-char uppercase hex IVs at end (e.g. 9/14/12 -> 9EC => X1077Pidg9EC)
  symbols: Record<SizeClass, string>;
  pvpNaming?: PvpNamingConfig;
}

export interface FormattedNickname {
  text: string;
  symbolPart: string;
  scorePart: string;
  namePart: string;
  ivPart: string;
  length: number;
  maxLength: number;
  isTruncated: boolean;
  slots: Array<{
    char: string;
    kind: 'symbol' | 'score' | 'name' | 'iv' | 'separator';
  }>;
}

export interface SavedScan extends ScanInput {
  id: string;
  createdAt: string;
  score: ScoreBreakdown;
  source: 'ocr' | 'manual' | 'sample';
  notes?: string;
}

export interface SampleScanPreset {
  id: string;
  label: string;
  summary: string;
  input: ScanInput;
}

export interface ScanValidationResult {
  valid: boolean;
  errors: Partial<Record<'speciesName' | 'height' | 'weight' | 'baseHeight' | 'baseWeight' | 'ivs', string>>;
}

export interface LocalScanResult {
  speciesName: string;
  matchedSpecies?: PokemonSpecies;
  height: number;
  weight: number;
  sizeClass: SizeClass;
  ivAttack: number;
  ivDefense: number;
  ivHp: number;
  ivVisible: boolean;
  cp?: number;
  moveDetection?: MoveDetectionResult;
  confidence: 'high' | 'medium' | 'low';
  rawOcrText: string;
  notes: string;
}

export interface PokeScaleAndroidBridge {
  isNativeApk: () => boolean;
  hasOverlayPermission: () => boolean;
  isOverlayRunning: () => boolean;
  openOverlaySettings: () => void;
  syncNamingConfig: (json: string) => void;
  startRealtimeOverlay: () => void;
  stopRealtimeOverlay: () => void;
  openGithubApkDownload?: () => void;
}

declare global {
  interface Window {
    PokeScaleAndroid?: PokeScaleAndroidBridge;
  }
}

