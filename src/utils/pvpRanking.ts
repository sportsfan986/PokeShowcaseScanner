import type {
  MoveDetectionResult,
  PokemonGender,
  PokemonSpecies,
  PvpEvaluation,
  PvpEvolutionStageResult,
  PvpLeague,
  PvpLeagueRank,
} from '../types/showcase';
import { codePointLength, sliceCodePoints } from './showcase';

export const MALE_ONLY_DEX_NUMBERS = new Set<number>([
  32, 33, 34, // Nidoran♂, Nidorino, Nidoking
  106, 107, 128, 236, 237, 313, 381,
  414, // Mothim (Burmy candy branch)
  475, // Gallade (Ralts candy branch)
  538, 539, 627, 628, 641, 642, 645,
  859, 860, 861,
  1014, 1015, 1016,
]);

export const FEMALE_ONLY_DEX_NUMBERS = new Set<number>([
  29, 30, 31, // Nidoran♀, Nidorina, Nidoqueen
  113, 115, 124, 238, 241, 242, 314, 380,
  413, // Wormadam (Burmy candy branch)
  416, // Vespiquen (Combee candy branch — Male Combee cannot evolve!)
  440,
  478, // Froslass (Snorunt candy branch)
  488, 548, 549, 629, 630, 669, 670, 671,
  758, // Salazzle (Salandit candy branch — Male Salandit cannot evolve!)
  761, 762, 763, 856, 857, 858, 868, 869, 905, 957, 958, 959, 1017,
]);

export function requiredGenderForSpecies(sp: PokemonSpecies): PokemonGender {
  if (MALE_ONLY_DEX_NUMBERS.has(sp.dexNumber)) return 'male';
  if (FEMALE_ONLY_DEX_NUMBERS.has(sp.dexNumber)) return 'female';
  const formUpper = (sp.form ?? '').trim().toUpperCase();
  if (formUpper === 'MALE') return 'male';
  if (formUpper === 'FEMALE') return 'female';
  const lower = sp.name.toLowerCase();
  if (lower.includes('♂') || lower.includes(' male') || lower.includes('(male)')) return 'male';
  if (lower.includes('♀') || lower.includes(' female') || lower.includes('(female)')) return 'female';
  return 'unknown';
}

export function isSpeciesGenderCompatible(
  sp: PokemonSpecies,
  observedGender: PokemonGender
): boolean {
  if (observedGender === 'unknown') return true;
  const req = requiredGenderForSpecies(sp);
  return req === 'unknown' || req === observedGender;
}

/**
 * Formats a compact UI label for PvP evolution stages, rendering Male/Female forms
 * with crisp gender glyphs (e.g. "Oinkologne (Female)" -> "Oinkologne ♀").
 */
export function formatPvpStageLabel(speciesName: string): string {
  const trimmed = speciesName.trim();
  if (!trimmed) return '';
  if (/\((?:male)\)/i.test(trimmed)) {
    return trimmed.replace(/\s*\(male\)\s*/i, ' ♂').trim();
  }
  if (/\((?:female)\)/i.test(trimmed)) {
    return trimmed.replace(/\s*\(female\)\s*/i, ' ♀').trim();
  }
  return trimmed;
}

/**
 * Official Pokémon GO CP Multipliers (CPM) for Levels 1.0 to 50.0 in 0.5-level increments.
 * Index `i` corresponds to `level = 1.0 + i * 0.5` (99 entries: index 0 = Lv 1.0, index 98 = Lv 50.0).
 */
export const CP_MULTIPLIERS: readonly number[] = [
  0.094, 0.1351374318, 0.16639787, 0.192650919, 0.21573247, 0.2365726613, 0.25572005,
  0.2735303812, 0.29024988, 0.3060573775, 0.3210876, 0.3354450362, 0.34921268, 0.3624577511,
  0.3752356, 0.387592416, 0.39956728, 0.4111935514, 0.4225, 0.4329264091, 0.44310755,
  0.4530599591, 0.4627984, 0.472336093, 0.48168495, 0.4908558003, 0.49985844, 0.508701765,
  0.51739395, 0.5259425113, 0.5343543, 0.5426357375, 0.5507927, 0.5588305862, 0.5667545,
  0.5745691333, 0.5822789, 0.5898879072, 0.5974, 0.6048236651, 0.6121573, 0.6194041216,
  0.6265671, 0.6336491432, 0.64065295, 0.6475809666, 0.65443563, 0.6612192524, 0.667934,
  0.6745818959, 0.6811649, 0.6876849038, 0.69414365, 0.70054287, 0.7068842, 0.7131691091,
  0.7193991, 0.7255756136, 0.7317, 0.7347410093, 0.7377695, 0.7407855938, 0.74378943,
  0.7467812109, 0.74976104, 0.7527290867, 0.7556855, 0.7586303683, 0.76156384, 0.7644860647,
  0.76739717, 0.7702972656, 0.7731865, 0.7760649616, 0.77893275, 0.7817900548, 0.784637,
  0.7874736075, 0.7903, 0.792803968, 0.79530001, 0.797800015, 0.8003, 0.802799995, 0.8053,
  0.8078, 0.81029999, 0.812799985, 0.81529999, 0.81779999, 0.82029999, 0.82279999,
  0.82529999, 0.82779999, 0.83029999, 0.83279999, 0.83529999, 0.83779999, 0.84029999,
];

export const GREAT_LEAGUE_CAP = 1500 as const;
export const ULTRA_LEAGUE_CAP = 2500 as const;
export const MASTER_LEAGUE_CAP = 10000 as const;

/**
 * Curated offline Elite / Legacy PvP Fast & Charged moves keyed by lowercase base species name.
 * Also augmented at runtime by `species.eliteMoves` when synced from PokeMiners Game Master.
 */
export const SPECIES_LEGACY_MOVES: Readonly<Record<string, readonly string[]>> = {
  venusaur: ['Frenzy Plant'],
  charizard: ['Blast Burn', 'Dragon Breath', 'Wing Attack', 'Ember', 'Flamethrower'],
  blastoise: ['Hydro Cannon'],
  butterfree: ['Bug Bite'],
  beedrill: ['Drill Run', 'Bug Bite'],
  pidgeot: ['Wing Attack', 'Gust', 'Air Cutter'],
  fearow: ['Twister'],
  pikachu: ['Surf', 'Present', 'Thunder', 'Quick Attack'],
  raichu: ['Thunder Shock'],
  sandslash: ['Night Slash', 'Shadow Claw'],
  clefable: ['Pound'],
  ninetales: ['Ember', 'Flamethrower', 'Fire Blast'],
  wigglytuff: ['Play Rough'],
  venomoth: ['Poison Fang', 'Bug Bite'],
  primeape: ['Karate Chop', 'Cross Chop', 'Rage Fist'],
  poliwrath: ['Counter', 'Mud Shot', 'Submission'],
  alakazam: ['Counter', 'Psychic', 'Dazzling Gleam'],
  machamp: ['Karate Chop', 'Payback', 'Stone Edge', 'Submission'],
  victreebel: ['Magical Leaf'],
  golem: ['Rollout', 'Mud Shot', 'Ancient Power'],
  rapidash: ['Wild Charge'],
  slowbro: ['Surf'],
  magneton: ['Thunder Shock', 'Discharge'],
  dewgong: ['Ice Shard', 'Icy Wind', 'Aqua Jet'],
  muk: ['Lick'],
  cloyster: ['Blizzard'],
  haunter: ['Lick', 'Shadow Ball'],
  gengar: ['Lick', 'Shadow Claw', 'Shadow Punch', 'Sludge Wave', 'Psychic', 'Dark Pulse'],
  hypno: ['Psyshock', 'Shadow Ball'],
  kingler: ['Mud Shot'],
  exeggutor: ['Confusion', 'Zen Headbutt'],
  marowak: ['Shadow Bone'],
  hitmonchan: ['Brick Break'],
  lickitung: ['Body Slam'],
  weezing: ['Acid'],
  rhydon: ['Megahorn'],
  seaking: ['Poison Jab', 'Icy Wind', 'Drill Run'],
  starmie: ['Quick Attack', 'Psybeam'],
  jynx: ['Ice Punch'],
  gyarados: ['Aqua Tail', 'Dragon Tail', 'Dragon Breath', 'Dragon Pulse', 'Twister'],
  lapras: ['Ice Shard', 'Ice Beam', 'Dragon Pulse'],
  vaporeon: ['Scald', 'Last Resort'],
  jolteon: ['Zap Cannon', 'Last Resort'],
  flareon: ['Superpower', 'Last Resort', 'Heat Wave'],
  omastar: ['Rock Throw', 'Rock Slide'],
  kabutops: ['Fury Cutter'],
  snorlax: ['Yawn'],
  articuno: ['Hurricane'],
  zapdos: ['Thunder Shock'],
  moltres: ['Sky Attack'],
  dragonite: ['Draco Meteor', 'Dragon Pulse'],
  mewtwo: ['Psystrike', 'Shadow Ball', 'Hyper Beam'],
  meganium: ['Frenzy Plant'],
  typhlosion: ['Blast Burn'],
  feraligatr: ['Hydro Cannon', 'Water Gun'],
  noctowl: ['Night Shade'],
  ampharos: ['Dragon Pulse'],
  politoed: ['Earthquake'],
  jumpluff: ['Acrobatics'],
  quagsire: ['Aqua Tail'],
  espeon: ['Shadow Ball', 'Last Resort'],
  umbreon: ['Last Resort', 'Psychic'],
  slowking: ['Surf'],
  steelix: ['Psychic Fangs'],
  scizor: ['Night Slash'],
  ursaring: ['High Horsepower'],
  piloswine: ['Ancient Power'],
  kingdra: ['Water Gun'],
  tyranitar: ['Smack Down'],
  lugia: ['Aeroblast'],
  'ho-oh': ['Sacred Fire', 'Earthquake'],
  sceptile: ['Frenzy Plant'],
  blaziken: ['Blast Burn', 'Stone Edge'],
  swampert: ['Hydro Cannon'],
  shiftry: ['Bullet Seed'],
  gardevoir: ['Synchronoise'],
  slaking: ['Body Slam'],
  breloom: ['Grass Knot'],
  hariyama: ['Force Palm'],
  delcatty: ['Charm'],
  sableye: ['Return'],
  aggron: ['Meteor Beam'],
  altaria: ['Moonblast'],
  flygon: ['Earth Power'],
  milotic: ['Surf'],
  walrein: ['Powder Snow', 'Icicle Spear'],
  salamence: ['Outrage'],
  metagross: ['Meteor Mash'],
  regirock: ['Earthquake'],
  regice: ['Thunder'],
  registeel: ['Zap Cannon'],
  latias: ['Mist Ball'],
  latios: ['Luster Purge'],
  kyogre: ['Origin Pulse'],
  groudon: ['Precipice Blades', 'Fire Punch'],
  rayquaza: ['Breaking Swipe', 'Hurricane', 'Dragon Ascent'],
  torterra: ['Frenzy Plant'],
  infernape: ['Blast Burn'],
  empoleon: ['Hydro Cannon'],
  staraptor: ['Gust'],
  luxray: ['Psychic Fangs'],
  roserade: ['Bullet Seed', 'Weather Ball'],
  garchomp: ['Earth Power'],
  lucario: ['Force Palm'],
  abomasnow: ['Weather Ball'],
  electivire: ['Flamethrower'],
  magmortar: ['Thunderbolt'],
  togekiss: ['Aura Sphere'],
  leafeon: ['Bullet Seed', 'Last Resort'],
  glaceon: ['Water Pulse', 'Last Resort'],
  mamoswine: ['Ancient Power'],
  porygon2: ['Tri Attack'],
  'porygon-z': ['Tri Attack'],
  gallade: ['Synchronoise'],
  dusknoir: ['Shadow Ball'],
  dialga: ['Roar of Time'],
  palkia: ['Spacial Rend'],
  heatran: ['Magma Storm'],
  giratina: ['Shadow Force'],
  cresselia: ['Grass Knot'],
  serperior: ['Frenzy Plant'],
  emboar: ['Blast Burn'],
  samurott: ['Hydro Cannon'],
  gigalith: ['Meteor Beam'],
  conkeldurr: ['Brutal Swing'],
  leavanny: ['Shadow Claw'],
  krookodile: ['Outrage'],
  cofagrigus: ['Shadow Claw'],
  chandelure: ['Poltergeist'],
  haxorus: ['Breaking Swipe'],
  hydreigon: ['Brutal Swing'],
  cobalion: ['Sacred Sword'],
  terrakion: ['Sacred Sword'],
  virizion: ['Sacred Sword'],
  reshiram: ['Fusion Flare'],
  zekrom: ['Fusion Bolt'],
  kyurem: ['Glaciate'],
  chesnaught: ['Frenzy Plant'],
  delphox: ['Blast Burn'],
  greninja: ['Hydro Cannon'],
  talonflame: ['Incinerate'],
  sylveon: ['Psyshock', 'Last Resort'],
  goodra: ['Thunder Punch'],
  noivern: ['Boomburst'],
  xerneas: ['Geomancy'],
  yveltal: ['Oblivion Wing'],
  decidueye: ['Frenzy Plant'],
  incineroar: ['Blast Burn'],
  primarina: ['Hydro Cannon'],
  vikavolt: ['Volt Switch'],
  bewear: ['Drain Punch'],
  tsareena: ['High Jump Kick'],
  kommo: ['Clanging Scales'],
  'kommo-o': ['Clanging Scales'],
  obstagoon: ['Obstruct'],
  annihilape: ['Rage Fist'],
  clodsire: ['Megahorn'],
  ursaluna: ['High Horsepower'],
  meowscarada: ['Frenzy Plant'],
  skeledirge: ['Blast Burn'],
  quaquaval: ['Hydro Cannon'],
  pawmot: ['Brick Break'],
  tinkaton: ['Gigaton Hammer'],
};

/**
 * Disjoint Pokémon GO Fast & Charged move regexes used to count distinct visible moves on screen
 * when auto-detecting whether a Pokémon is dual-moved (`2`) without a `NEW ATTACK` button.
 * Longer multi-word names are ordered before shorter prefixes with negative lookaheads where needed.
 */
const FAST_MOVE_PATTERN =
  /\b(?:INCINERATE|EXTRASENSORY|STEEL\s+WING|HIDDEN\s+POWER|MAGICAL\s+LEAF|VINE\s+WHIP|RAZOR\s+LEAF|BULLET\s+SEED|LEAFAGE|WING\s+ATTACK|DRAGON\s+BREATH|FIRE\s+SPIN|FIRE\s+FANG|EMBER|WATER\s+GUN|WATERFALL|BUBBLE(?!\s+BEAM)|WATER\s+SHURIKEN|MUD\s+SHOT|MUD[- ]SLAP|SAND\s+ATTACK|POWDER\s+SNOW|ICE\s+SHARD|FROST\s+BREATH|ICE\s+FANG|COUNTER|KARATE\s+CHOP|DOUBLE\s+KICK|FORCE\s+PALM|LOW\s+KICK|ROCK\s+SMASH|SHADOW\s+CLAW|HEX|LICK|ASTONISH|SNARL|BITE|SUCKER\s+PUNCH|FEINT\s+ATTACK|POISON\s+JAB|POISON\s+STING|ACID(?!\s+SPRAY)|ROCK\s+THROW|SMACK\s+DOWN|ROLLOUT|METAL\s+CLAW|BULLET\s+PUNCH|IRON\s+TAIL|METAL\s+SOUND|THUNDER\s+SHOCK|VOLT\s+SWITCH|SPARK|CHARGE\s+BEAM|THUNDER\s+FANG|CONFUSION|PSYCHO\s+CUT|ZEN\s+HEADBUTT|PSYWAVE|CHARM|FAIRY\s+WIND|GEOMANCY|DRAGON\s+TAIL|TACKLE|QUICK\s+ATTACK|SCRATCH|POUND|LOCK[- ]ON|TAKE\s+DOWN|YAWN|PRESENT|BUG\s+BITE|FURY\s+CUTTER|INFESTATION|STRUGGLE\s+BUG|AIR\s+SLASH|GUST|PECK)\b/gi;

const CHARGED_MOVE_PATTERN =
  /\b(?:BRAVE\s+BIRD|SACRED\s+FIRE|EARTHQUAKE|FIRE\s+BLAST|SOLAR\s+BEAM|FRENZY\s+PLANT|SLUDGE\s+BOMB|SLUDGE\s+WAVE|SLUDGE(?!\s+(?:BOMB|WAVE))|PETAL\s+BLIZZARD|SEED\s+BOMB|POWER\s+WHIP|LEAF\s+BLADE|LEAF\s+STORM|GRASS\s+KNOT|ENERGY\s+BALL|TRAILBLAZE|FLOWER\s+TRICK|SEED\s+FLARE|BLAST\s+BURN|FLAMETHROWER|OVERHEAT|FLAME\s+CHARGE|FLAME\s+WHEEL|HEAT\s+WAVE|MYSTICAL\s+FIRE|BLAZE\s+KICK|FUSION\s+FLARE|MAGMA\s+STORM|TORCH\s+SONG|V[- ]CREATE|HYDRO\s+CANNON|HYDRO\s+PUMP|SURF|SCALD|AQUA\s+TAIL|AQUA\s+JET|LIQUIDATION|MUDDY\s+WATER|ORIGIN\s+PULSE|WATER\s+PULSE|BUBBLE\s+BEAM|RAZOR\s+SHELL|CRABHAMMER|OCTAZOOKA|BRINE|CHILLING\s+WATER|ICE\s+BEAM|ICE\s+PUNCH|ICY\s+WIND|AVALANCHE|ICICLE\s+SPEAR|BLIZZARD|TRIPLE\s+AXEL|GLACIATE|AURORA\s+BEAM|FREEZE[- ]DRY|FREEZE\s+SHOCK|ICE\s+BURN|CROSS\s+CHOP|DYNAMIC\s+PUNCH|CLOSE\s+COMBAT|SUPERPOWER|AURA\s+SPHERE|BRICK\s+BREAK|SACRED\s+SWORD|DRAIN\s+PUNCH|POWER[- ]UP\s+PUNCH|FOCUS\s+BLAST|LOW\s+SWEEP|HIGH\s+JUMP\s+KICK|SUBMISSION|FLYING\s+PRESS|RAGE\s+FANG|RAGE\s+FIST|SHADOW\s+BALL|SHADOW\s+PUNCH|SHADOW\s+BONE|SHADOW\s+FORCE|SHADOW\s+SNEAK|POLTERGEIST|OMINOUS\s+WIND|NIGHT\s+SHADE|MOONGEIST\s+BEAM|SPIRIT\s+SHACKLE|FOUL\s+PLAY|CRUNCH|DARK\s+PULSE|NIGHT\s+SLASH|BRUTAL\s+SWING|PAYBACK|OBSTRUCT|THROAT\s+CHOP|DARKEST\s+LARIAT|POISON\s+FANG|ACID\s+SPRAY|GUNK\s+SHOT|CROSS\s+POISON|VENOSHOCK|EARTH\s+POWER|DRILL\s+RUN|BULLDOZE|SCORCHING\s+SANDS|HIGH\s+HORSEPOWER|SAND\s+TOMB|PRECIPICE\s+BLADES|MUD\s+BOMB|BONE\s+CLUB|DIG|SANDSEAR\s+STORM|ROCK\s+SLIDE|STONE\s+EDGE|ROCK\s+BLAST|ROCK\s+WRECKER|POWER\s+GEM|METEOR\s+BEAM|ANCIENT\s+POWER|ROCK\s+TOMB|IRON\s+HEAD|METEOR\s+MASH|FLASH\s+CANNON|HEAVY\s+SLAM|GYRO\s+BALL|MAGNET\s+BOMB|MIRROR\s+SHOT|DOOM\s+DESIRE|DOUBLE\s+IRON\s+BASH|SUNSTEEL\s+STRIKE|BEHEMOTH\s+BLADE|BEHEMOTH\s+BASH|GIGATON\s+HAMMER|WILD\s+CHARGE|THUNDERBOLT|DISCHARGE|ZAP\s+CANNON|THUNDER\s+PUNCH|FUSION\s+BOLT|THUNDER\s+CAGE|THUNDER(?!\s+(?:SHOCK|PUNCH|FANG|CAGE))|AURA\s+WHEEL|WILDBOLT\s+STORM|PARABOLIC\s+CHARGE|PSYCHIC\s+FANGS|PSYCHIC(?!\s+FANGS)|PSYSHOCK|PSYBEAM|FUTURE\s+SIGHT|PSYSTRIKE|SYNCHRONOISE|MIST\s+BALL|LUSTER\s+PURGE|PSYCHO\s+BOOST|MIRROR\s+COAT|PLAY\s+ROUGH|MOONBLAST|DAZZLING\s+GLEAM|DISARMING\s+VOICE|DRAINING\s+KISS|NATURE'?S\s+MADNESS|SPRINGTIDE\s+STORM|DRAGON\s+CLAW|OUTRAGE|DRACO\s+METEOR|BREAKING\s+SWIPE|DRAGON\s+PULSE|SPACIAL\s+REND|ROAR\s+OF\s+TIME|CLANGING\s+SCALES|DRAGON\s+ENERGY|TWISTER|BODY\s+SLAM|HYPER\s+BEAM|HYPER\s+FANG|RETURN|FRUSTRATION|LAST\s+RESORT|TRI\s+ATTACK|SWIFT|STOMP|HEADBUTT|GIGA\s+IMPACT|WEATHER\s+BALL|BOOMBURST|SKULL\s+BASH|TECHNO\s+BLAST|CRUSH\s+GRIP|X[- ]SCISSOR|MEGAHORN|SIGNAL\s+BEAM|BUG\s+BUZZ|LUNGE|SKY\s+ATTACK|HURRICANE|DRILL\s+PECK|AERIAL\s+ACE|ACROBATICS|FLY|OBLIVION\s+WING|AEROBLAST|DRAGON\s+ASCENT|AIR\s+CUTTER|FEATHER\s+DANCE|BLEAKWIND\s+STORM)\b/gi;

const FULL_FAST_MOVE_PATTERN = new RegExp(`^(?:${FAST_MOVE_PATTERN.source})$`, 'i');
const FULL_CHARGED_MOVE_PATTERN = new RegExp(`^(?:${CHARGED_MOVE_PATTERN.source})$`, 'i');

const POKEMON_TYPE_WORDS =
  '(?:NORMAL|FIRE|WATER|GRASS|ELECTRIC|ICE|FIGHTING|POISON|GROUND|FLYING|PSYCHIC|BUG|ROCK|GHOST|DRAGON|DARK|STEEL|FAIRY)';
const POKEMON_DUAL_TYPE_PATTERN = new RegExp(
  `\\b${POKEMON_TYPE_WORDS}\\s*/\\s*${POKEMON_TYPE_WORDS}\\b`,
  'gi'
);

function normalizeMoveOcrGlitches(text: string): string {
  return text.replace(
    /\b[l1|](ncinerate|ce\s+(?:beam|shard|punch|fang|burn)|cy\s+wind|cicle\s+spear|ron\s+(?:head|tail)|nfestation)\b/gi,
    (_m, stem: string) => `I${stem}`
  );
}

function formatMoveDisplayName(rawMove: string): string {
  return rawMove
    .replace(/\s+/g, ' ')
    .trim()
    .split(' ')
    .map((word) =>
      word
        .split('-')
        .map((seg) => (seg ? seg.charAt(0).toUpperCase() + seg.slice(1).toLowerCase() : seg))
        .join('-')
    )
    .join(' ');
}

function isFastMoveName(moveName: string): boolean {
  const clean = moveName.replace(/\s+/g, ' ').trim();
  return clean.length > 0 && FULL_FAST_MOVE_PATTERN.test(clean);
}

function isChargedMoveName(moveName: string): boolean {
  const clean = moveName.replace(/\s+/g, ' ').trim();
  return clean.length > 0 && FULL_CHARGED_MOVE_PATTERN.test(clean);
}

/**
 * Checks whether any detected move in `moves` is an Elite / Legacy move for `speciesName`.
 */
export function hasLegacyMoveForSpecies(
  speciesName: string,
  moves: readonly string[],
  eliteMoves?: readonly string[]
): boolean {
  if (moves.length === 0) return false;
  const baseKey = speciesName.split(' (')[0].trim().toLowerCase();
  const pool = new Set<string>();
  for (const m of eliteMoves ?? []) {
    const clean = m.replace(/\s+/g, ' ').trim().toLowerCase();
    if (clean) pool.add(clean);
  }
  for (const m of SPECIES_LEGACY_MOVES[baseKey] ?? []) {
    const clean = m.replace(/\s+/g, ' ').trim().toLowerCase();
    if (clean) pool.add(clean);
  }
  if (pool.size === 0) return false;
  return moves.some((m) => pool.has(m.replace(/\s+/g, ' ').trim().toLowerCase()));
}

/**
 * Normalizes a move list so Fast-only moves appear first, followed by Charged/other moves,
 * deduplicating case-insensitively while preserving original order within each group.
 */
export function normalizeMoveOrder(moves: readonly string[]): string[] {
  if (moves.length === 0) return [];
  const fastMoves: string[] = [];
  const chargedMoves: string[] = [];
  const seenFast = new Set<string>();
  const seenCharged = new Set<string>();
  for (const raw of moves) {
    const clean = raw.replace(/\s+/g, ' ').trim();
    if (!clean) continue;
    const key = clean.toLowerCase();
    const isFast = isFastMoveName(clean);
    const isCharged = isChargedMoveName(clean);
    if (isFast && !isCharged) {
      if (!seenFast.has(key)) {
        seenFast.add(key);
        fastMoves.push(clean);
      }
    } else if (!seenCharged.has(key)) {
      seenCharged.add(key);
      chargedMoves.push(clean);
    }
  }
  return [...fastMoves, ...chargedMoves];
}

/**
 * Determines whether a combined list of distinct move names proves the Pokémon has a 2nd Charged Move
 * (3+ total moves OR 2+ distinct Charged Moves).
 */
export function inferDualMovedFromMoves(moves: readonly string[]): boolean {
  const uniqueLower = new Set<string>();
  const chargedLower = new Set<string>();
  for (const raw of moves) {
    const clean = raw.replace(/\s+/g, ' ').trim();
    if (!clean) continue;
    const key = clean.toLowerCase();
    uniqueLower.add(key);
    if (isChargedMoveName(clean) && !isFastMoveName(clean)) {
      chargedLower.add(key);
    }
  }
  return uniqueLower.size >= 3 || chargedLower.size >= 2;
}

/**
 * Computes exact Pokémon GO CP for given base stats, IVs, and CPM.
 */
export function calculatePokemonCp(
  baseAttack: number,
  baseDefense: number,
  baseStamina: number,
  ivAttack: number,
  ivDefense: number,
  ivHp: number,
  cpm: number
): number {
  const atk = baseAttack + ivAttack;
  const def = baseDefense + ivDefense;
  const sta = baseStamina + ivHp;
  const raw = Math.floor((atk * Math.sqrt(def) * Math.sqrt(sta) * cpm * cpm) / 10);
  return Math.max(10, raw);
}

interface StatProductSnapshot {
  statProduct: number;
  targetCp: number;
  targetLevel: number;
  effectiveAttack: number;
  effectiveDefense: number;
  effectiveHp: number;
}

function computeBestUnderCapForSpread(
  baseAttack: number,
  baseDefense: number,
  baseStamina: number,
  ivAttack: number,
  ivDefense: number,
  ivHp: number,
  cpCap: number
): StatProductSnapshot {
  let chosenIdx = 0;
  let chosenCp = 10;

  for (let idx = CP_MULTIPLIERS.length - 1; idx >= 0; idx--) {
    const cp = calculatePokemonCp(
      baseAttack,
      baseDefense,
      baseStamina,
      ivAttack,
      ivDefense,
      ivHp,
      CP_MULTIPLIERS[idx]
    );
    if (cp <= cpCap) {
      chosenIdx = idx;
      chosenCp = cp;
      break;
    }
  }

  const cpm = CP_MULTIPLIERS[chosenIdx];
  const effectiveAttack = (baseAttack + ivAttack) * cpm;
  const effectiveDefense = (baseDefense + ivDefense) * cpm;
  const effectiveHp = Math.max(10, Math.floor((baseStamina + ivHp) * cpm));
  const statProduct = effectiveAttack * effectiveDefense * effectiveHp;

  return {
    statProduct,
    targetCp: chosenCp,
    targetLevel: 1 + chosenIdx * 0.5,
    effectiveAttack,
    effectiveDefense,
    effectiveHp,
  };
}

interface CachedLeagueTable {
  maxStatProduct: number;
  sortedDesc: Float64Array;
}

const leagueTableCache = new Map<string, CachedLeagueTable>();

function getLeagueTable(
  baseAttack: number,
  baseDefense: number,
  baseStamina: number,
  cpCap: number
): CachedLeagueTable {
  const cacheKey = `${baseAttack}:${baseDefense}:${baseStamina}:${cpCap}`;
  const cached = leagueTableCache.get(cacheKey);
  if (cached) return cached;

  const products = new Float64Array(4096);
  let cursor = 0;
  let maxSp = 0;

  for (let a = 0; a <= 15; a++) {
    const atk = baseAttack + a;
    for (let d = 0; d <= 15; d++) {
      const def = baseDefense + d;
      const sqrtDef = Math.sqrt(def);
      for (let h = 0; h <= 15; h++) {
        const sta = baseStamina + h;
        const sqrtSta = Math.sqrt(sta);

        let chosenIdx = 0;
        for (let idx = CP_MULTIPLIERS.length - 1; idx >= 0; idx--) {
          const cpm = CP_MULTIPLIERS[idx];
          const cp = Math.max(10, Math.floor((atk * sqrtDef * sqrtSta * cpm * cpm) / 10));
          if (cp <= cpCap) {
            chosenIdx = idx;
            break;
          }
        }
        const cpm = CP_MULTIPLIERS[chosenIdx];
        const effHp = Math.max(10, Math.floor(sta * cpm));
        const sp = atk * cpm * (def * cpm) * effHp;
        products[cursor++] = sp;
        if (sp > maxSp) maxSp = sp;
      }
    }
  }

  products.sort((x, y) => y - x);
  const entry: CachedLeagueTable = {
    maxStatProduct: maxSp,
    sortedDesc: products,
  };
  leagueTableCache.set(cacheKey, entry);
  return entry;
}

/**
 * Calculates exact PvP Stat Product Rank (#1–#4096), Stat Product %, Target CP, Level,
 * and effective Atk/Def/HP for a species in Great League (1500) or Ultra League (2500).
 */
export function calculatePvpLeagueRank(
  species: PokemonSpecies,
  ivAttack: number,
  ivDefense: number,
  ivHp: number,
  league: PvpLeague
): PvpLeagueRank | null {
  const baseAtk = species.baseAttack;
  const baseDef = species.baseDefense;
  const baseSta = species.baseStamina;
  if (!baseAtk || !baseDef || !baseSta) return null;

  const a = Math.max(0, Math.min(15, Math.round(ivAttack)));
  const d = Math.max(0, Math.min(15, Math.round(ivDefense)));
  const h = Math.max(0, Math.min(15, Math.round(ivHp)));
  const cpCap =
    league === 'G'
      ? GREAT_LEAGUE_CAP
      : league === 'U'
      ? ULTRA_LEAGUE_CAP
      : MASTER_LEAGUE_CAP;

  const snap = computeBestUnderCapForSpread(baseAtk, baseDef, baseSta, a, d, h, cpCap);
  const table = getLeagueTable(baseAtk, baseDef, baseSta, cpCap);

  // Binary search in descending sorted Float64Array for exact rank (1-indexed)
  let lo = 0;
  let hi = table.sortedDesc.length;
  const target = snap.statProduct + 1e-6;
  while (lo < hi) {
    const mid = (lo + hi) >>> 1;
    if (table.sortedDesc[mid] > target) {
      lo = mid + 1;
    } else {
      hi = mid;
    }
  }
  const rank = Math.min(4096, lo + 1);
  const statProductPct =
    table.maxStatProduct > 0 ? Number(((snap.statProduct / table.maxStatProduct) * 100).toFixed(2)) : 0;

  return {
    league,
    leagueName:
      league === 'G'
        ? 'Great League'
        : league === 'U'
        ? 'Ultra League'
        : 'Master League',
    cpCap,
    rank,
    statProduct: Math.round(snap.statProduct),
    statProductPct,
    targetCp: snap.targetCp,
    targetLevel: snap.targetLevel,
    effectiveAttack: Number(snap.effectiveAttack.toFixed(1)),
    effectiveDefense: Number(snap.effectiveDefense.toFixed(1)),
    effectiveHp: snap.effectiveHp,
  };
}

/**
 * Infers a Pokémon's current level (1.0..50.0) from observed CP + IVs.
 * Returns null if CP is missing, implausible, or does not match any valid level.
 */
export function inferPokemonLevelFromCp(
  species: PokemonSpecies,
  ivAttack: number,
  ivDefense: number,
  ivHp: number,
  observedCp?: number | null
): number | null {
  if (!observedCp || observedCp < 10) return null;
  const baseAtk = species.baseAttack;
  const baseDef = species.baseDefense;
  const baseSta = species.baseStamina;
  if (!baseAtk || !baseDef || !baseSta) return null;

  const a = Math.max(0, Math.min(15, Math.round(ivAttack)));
  const d = Math.max(0, Math.min(15, Math.round(ivDefense)));
  const h = Math.max(0, Math.min(15, Math.round(ivHp)));

  let exactIdx = -1;
  let closestIdx = -1;
  let closestDiff = Infinity;

  for (let idx = 0; idx < CP_MULTIPLIERS.length; idx++) {
    const cp = calculatePokemonCp(baseAtk, baseDef, baseSta, a, d, h, CP_MULTIPLIERS[idx]);
    if (cp === observedCp) {
      exactIdx = idx;
      break;
    }
    const diff = Math.abs(cp - observedCp);
    if (diff < closestDiff) {
      closestDiff = diff;
      closestIdx = idx;
    }
  }

  if (exactIdx !== -1) return 1 + exactIdx * 0.5;
  // Allow tiny tolerance (e.g., before exact Appraisal IVs are linked) only if CP is within 3% of a valid level
  if (closestIdx !== -1 && closestDiff <= Math.max(6, observedCp * 0.03)) {
    return 1 + closestIdx * 0.5;
  }
  return null;
}

function statTotal(sp: PokemonSpecies): number {
  return (sp.baseAttack ?? 0) + (sp.baseDefense ?? 0) + (sp.baseStamina ?? 0);
}

function isBurmyCloakCompatible(source: PokemonSpecies, cand: PokemonSpecies): boolean {
  if (source.dexNumber === 412 && cand.dexNumber === 413) {
    return (source.form ?? '').toUpperCase() === (cand.form ?? '').toUpperCase();
  }
  return true;
}

/**
 * Returns the scanned species plus all forward permanent evolutionary stages it can reach.
 * Respects regional form lineages (e.g. Alolan Vulpix -> Alolan Ninetales), Burmy cloaks,
 * and gender-branched/dimorphic evolutions (e.g. Lechonk -> Oinkologne ♂/♀, Ralts/Kirlia -> Gallade/Gardevoir,
 * Snorunt -> Froslass/Glalie, Male Combee/Salandit cannot evolve) and never evolves backwards.
 */
export function getReachableEvolutionStages(
  species: PokemonSpecies,
  catalog: PokemonSpecies[],
  gender: PokemonGender = 'unknown'
): PokemonSpecies[] {
  // Male Combee (#415) and Male Salandit (#757) cannot evolve in Pokémon GO
  if (gender === 'male' && (species.dexNumber === 415 || species.dexNumber === 757)) {
    return [species];
  }

  // Final/non-evolving Pokémon only evaluates itself
  if (species.evolveCandyCost == null && !species.freeTradeEvolve && !species.evolvesTo?.length) {
    return [species];
  }

  const regionalVariants = new Set(['ALOLA', 'GALARIAN', 'HISUIAN', 'PALDEA']);

  // 1. If Game Master explicit `evolvesTo` graph is populated, walk forward via BFS
  if (species.evolvesTo && species.evolvesTo.length > 0) {
    const visited = new Map<string, PokemonSpecies>();
    const queue: PokemonSpecies[] = [species];
    visited.set(species.id, species);

    while (queue.length > 0) {
      const cur = queue.shift()!;
      const curForm = (cur.form ?? '').toUpperCase();
      const curIsRegional = regionalVariants.has(curForm);
      for (const targetKey of cur.evolvesTo ?? []) {
        const lower = targetKey.toLowerCase();
        const directMatches = catalog.filter(
          (s) => s.id.toLowerCase() === lower || s.name.toLowerCase() === lower
        );
        const byPokemonId =
          directMatches.length > 0
            ? directMatches
            : catalog.filter((s) => s.pokemonId?.toLowerCase() === lower);
        const compatibleMatches = byPokemonId.filter((s) => {
          if (!isSpeciesGenderCompatible(s, gender)) return false;
          if (!isBurmyCloakCompatible(cur, s)) return false;
          const sForm = (s.form ?? '').toUpperCase();
          if (curIsRegional) {
            return sForm === curForm || (!sForm && s.dexNumber > cur.dexNumber && s.dexNumber >= 862);
          }
          if (regionalVariants.has(sForm)) return false;
          return true;
        });
        for (const match of compatibleMatches) {
          if (!visited.has(match.id)) {
            visited.set(match.id, match);
            queue.push(match);
          }
        }
      }
    }

    return [...visited.values()].sort((a, b) => statTotal(b) - statTotal(a));
  }

  // 2. Fallback using familyId + evolveCandyCost stage progression + regional form & gender alignment
  if (!species.familyId) return [species];

  const family = catalog.filter(
    (s) => s.familyId === species.familyId && s.baseAttack && s.baseDefense && s.baseStamina
  );
  if (family.length <= 1) return [species];

  const currentForm = species.form ?? '';
  const currentCost = species.evolveCandyCost ?? null;
  const currentStatSum = statTotal(species);

  const isRegional = regionalVariants.has(currentForm);

  // Filter family to compatible forms
  const formCompatible = family.filter((cand) => {
    if (cand.id === species.id) return true;
    const candForm = cand.form ?? '';
    if (isRegional) {
      // Regional forms evolve into same regional form OR cross-gen dedicated evolution (e.g., Obstagoon, Perrserker, Sirfetch'd, Sneasler, Overqwil, Clodsire)
      if (candForm === currentForm) return true;
      if (!candForm && cand.dexNumber > species.dexNumber && cand.dexNumber >= 862) return true;
      return false;
    }
    // Standard base form only evolves into non-regional forms (excluding regional variants of the same family)
    if (regionalVariants.has(candForm)) return false;
    return true;
  });

  // Separate forward stages from pre-evolutions or sibling stages
  const reachable: PokemonSpecies[] = [species];
  for (const cand of formCompatible) {
    if (cand.id === species.id) continue;
    // Skip alternate forms of the same Dex number (e.g. Pumpkaboo Small vs Super)
    if (cand.dexNumber === species.dexNumber) continue;
    if (!isSpeciesGenderCompatible(cand, gender)) continue;
    if (!isBurmyCloakCompatible(species, cand)) continue;

    const candCost = cand.evolveCandyCost ?? null;
    const candStatSum = statTotal(cand);

    // Never evolve backwards to an earlier pre-evolution stage:
    // If current is mid-stage (cost 100 or 50) and candidate is Stage 1 (cost 12 or 25), skip!
    if (currentCost !== null && candCost !== null) {
      if (candCost <= currentCost && candStatSum <= currentStatSum) continue;
      if (currentCost >= 50 && candCost <= 25) continue;
    }

    // Baby Pokémon (e.g. Pichu #172, Cleffa #173, Tyrogue #236, Togepi #175, Riolu #447, Munchlax #446)
    // always have LOWER stat total than their evolved forms even though their Dex # is higher!
    if (candStatSum < currentStatSum * 0.92 && candCost !== null) {
      continue;
    }

    // If current is already Stage 2 (e.g. Ivysaur cost 100), only final stages (cost == null) or higher stages qualify
    if (currentCost !== null && currentCost >= 100 && candCost !== null && !cand.freeTradeEvolve) {
      continue;
    }

    reachable.push(cand);
  }

  // Sort final / strongest evolutionary stages first, current base stage last
  return reachable.sort((a, b) => {
    const aFinal = a.evolveCandyCost == null ? 1 : 0;
    const bFinal = b.evolveCandyCost == null ? 1 : 0;
    if (aFinal !== bFinal) return bFinal - aFinal;
    return statTotal(b) - statTotal(a);
  });
}

/**
 * Returns true if a species has gender-branched evolutions or gender-distinct stat forms
 * (e.g. Lechonk/Oinkologne, Ralts/Kirlia, Snorunt, Burmy, Combee, Salandit, Indeedee, Basculin White-Striped/Basculegion).
 */
export function isGenderSensitivePvpSpecies(
  species: PokemonSpecies,
  catalog: PokemonSpecies[]
): boolean {
  if (species.dexNumber === 415 || species.dexNumber === 757) return true;
  if (
    catalog.some(
      (s) => s.dexNumber === species.dexNumber && requiredGenderForSpecies(s) !== 'unknown'
    )
  ) {
    return true;
  }
  const stages = getReachableEvolutionStages(species, catalog, 'unknown');
  return stages.some((s) => requiredGenderForSpecies(s) !== 'unknown');
}

/**
 * Evaluates Great League (1500 CP) and Ultra League (2500 CP) ranks & stats
 * for each reachable evolutionary stage that can stay at or below the CP cap.
 */
export function evaluatePvpStages(
  species: PokemonSpecies,
  ivAttack: number,
  ivDefense: number,
  ivHp: number,
  catalog: PokemonSpecies[],
  observedCp?: number | null,
  gender: PokemonGender = 'unknown'
): PvpEvaluation {
  const inferredLevel = inferPokemonLevelFromCp(species, ivAttack, ivDefense, ivHp, observedCp);
  const cpmNow =
    inferredLevel !== null
      ? CP_MULTIPLIERS[Math.max(0, Math.min(CP_MULTIPLIERS.length - 1, Math.round((inferredLevel - 1) * 2)))]
      : null;

  const reachableSpecies = getReachableEvolutionStages(species, catalog, gender);
  const maxCpm = CP_MULTIPLIERS[CP_MULTIPLIERS.length - 1];

  const stages: PvpEvolutionStageResult[] = [];

  for (const stageSp of reachableSpecies) {
    if (!stageSp.baseAttack || !stageSp.baseDefense || !stageSp.baseStamina) continue;

    const maxLv50Cp = calculatePokemonCp(
      stageSp.baseAttack,
      stageSp.baseDefense,
      stageSp.baseStamina,
      ivAttack,
      ivDefense,
      ivHp,
      maxCpm
    );

    const evolvedNowCp =
      cpmNow !== null
        ? calculatePokemonCp(
            stageSp.baseAttack,
            stageSp.baseDefense,
            stageSp.baseStamina,
            ivAttack,
            ivDefense,
            ivHp,
            cpmNow
          )
        : null;

    const leagues: PvpLeagueRank[] = [];
    const skippedLeagues: Array<{ league: PvpLeague; reason: string }> = [];

    // Great League (1500 CP)
    if (evolvedNowCp !== null && evolvedNowCp > GREAT_LEAGUE_CAP) {
      skippedLeagues.push({
        league: 'G',
        reason: `Evolves to CP ${evolvedNowCp} (>1500)`,
      });
    } else {
      const gl = calculatePvpLeagueRank(stageSp, ivAttack, ivDefense, ivHp, 'G');
      if (gl) leagues.push(gl);
    }

    // Ultra League (2500 CP) — only show stages whose Lv 50 Max CP > 1500 and current evolved CP <= 2500
    if (maxLv50Cp <= GREAT_LEAGUE_CAP) {
      skippedLeagues.push({
        league: 'U',
        reason: `Max CP ${maxLv50Cp} (below Ultra range)`,
      });
    } else if (evolvedNowCp !== null && evolvedNowCp > ULTRA_LEAGUE_CAP) {
      skippedLeagues.push({
        league: 'U',
        reason: `Evolves to CP ${evolvedNowCp} (>2500)`,
      });
    } else {
      const ul = calculatePvpLeagueRank(stageSp, ivAttack, ivDefense, ivHp, 'U');
      if (ul) leagues.push(ul);
    }

    if (leagues.length > 0 || skippedLeagues.length > 0) {
      stages.push({
        species: stageSp,
        evolvedNowCp,
        maxLv50Cp,
        leagues,
        skippedLeagues,
      });
    }
  }

  return {
    inferredLevel,
    cpUsed: inferredLevel !== null ? (observedCp ?? null) : null,
    stages,
  };
}

export interface PurifiedPvpEvaluation {
  purifiedIvs: { ivAttack: number; ivDefense: number; ivHp: number };
  purifiedLevel: number;
  purifiedCurrentCp: number | null;
  evaluation: PvpEvaluation;
}

/**
 * Computes Purified IVs (+2 to each stat, capped at 15) from a Shadow Pokémon's IVs.
 */
export function computePurifiedIvs(
  ivAttack: number,
  ivDefense: number,
  ivHp: number
): { ivAttack: number; ivDefense: number; ivHp: number } {
  const clampPlusTwo = (val: number) => Math.min(15, Math.max(0, Math.round(val)) + 2);
  return {
    ivAttack: clampPlusTwo(ivAttack),
    ivDefense: clampPlusTwo(ivDefense),
    ivHp: clampPlusTwo(ivHp),
  };
}

/**
 * Evaluates Great & Ultra League PvP ranks if a Shadow Pokémon were Purified
 * (+2/+2/+2 IVs capped at 15, and level raised to at least Lv 25.0).
 */
export function evaluatePurifiedPvpStages(
  species: PokemonSpecies,
  shadowIvAttack: number,
  shadowIvDefense: number,
  shadowIvHp: number,
  catalog: PokemonSpecies[],
  observedShadowCp?: number | null,
  gender: PokemonGender = 'unknown'
): PurifiedPvpEvaluation {
  const purifiedIvs = computePurifiedIvs(shadowIvAttack, shadowIvDefense, shadowIvHp);
  const shadowLevel = inferPokemonLevelFromCp(
    species,
    shadowIvAttack,
    shadowIvDefense,
    shadowIvHp,
    observedShadowCp
  );
  const purifiedLevel = Math.max(25.0, shadowLevel ?? 25.0);
  const cpmIdx = Math.max(
    0,
    Math.min(CP_MULTIPLIERS.length - 1, Math.round((purifiedLevel - 1) * 2))
  );
  const cpmPurified = CP_MULTIPLIERS[cpmIdx];
  const purifiedCurrentCp =
    species.baseAttack && species.baseDefense && species.baseStamina
      ? calculatePokemonCp(
          species.baseAttack,
          species.baseDefense,
          species.baseStamina,
          purifiedIvs.ivAttack,
          purifiedIvs.ivDefense,
          purifiedIvs.ivHp,
          cpmPurified
        )
      : null;

  const reachableSpecies = getReachableEvolutionStages(species, catalog, gender);
  const maxCpm = CP_MULTIPLIERS[CP_MULTIPLIERS.length - 1];
  const stages: PvpEvolutionStageResult[] = [];

  for (const stageSp of reachableSpecies) {
    if (!stageSp.baseAttack || !stageSp.baseDefense || !stageSp.baseStamina) continue;

    const maxLv50Cp = calculatePokemonCp(
      stageSp.baseAttack,
      stageSp.baseDefense,
      stageSp.baseStamina,
      purifiedIvs.ivAttack,
      purifiedIvs.ivDefense,
      purifiedIvs.ivHp,
      maxCpm
    );

    const evolvedNowCp = calculatePokemonCp(
      stageSp.baseAttack,
      stageSp.baseDefense,
      stageSp.baseStamina,
      purifiedIvs.ivAttack,
      purifiedIvs.ivDefense,
      purifiedIvs.ivHp,
      cpmPurified
    );

    const leagues: PvpLeagueRank[] = [];
    const skippedLeagues: Array<{ league: PvpLeague; reason: string }> = [];

    if (evolvedNowCp > GREAT_LEAGUE_CAP) {
      skippedLeagues.push({
        league: 'G',
        reason: `Purified Lv${purifiedLevel} CP ${evolvedNowCp} (>1500)`,
      });
    } else {
      const gl = calculatePvpLeagueRank(
        stageSp,
        purifiedIvs.ivAttack,
        purifiedIvs.ivDefense,
        purifiedIvs.ivHp,
        'G'
      );
      if (gl) leagues.push(gl);
    }

    if (maxLv50Cp <= GREAT_LEAGUE_CAP) {
      skippedLeagues.push({
        league: 'U',
        reason: `Max CP ${maxLv50Cp} (below Ultra range)`,
      });
    } else if (evolvedNowCp > ULTRA_LEAGUE_CAP) {
      skippedLeagues.push({
        league: 'U',
        reason: `Purified Lv${purifiedLevel} CP ${evolvedNowCp} (>2500)`,
      });
    } else {
      const ul = calculatePvpLeagueRank(
        stageSp,
        purifiedIvs.ivAttack,
        purifiedIvs.ivDefense,
        purifiedIvs.ivHp,
        'U'
      );
      if (ul) leagues.push(ul);
    }

    if (leagues.length > 0 || skippedLeagues.length > 0) {
      stages.push({
        species: stageSp,
        evolvedNowCp,
        maxLv50Cp,
        leagues,
        skippedLeagues,
      });
    }
  }

  return {
    purifiedIvs,
    purifiedLevel,
    purifiedCurrentCp,
    evaluation: {
      inferredLevel: purifiedLevel,
      cpUsed: purifiedCurrentCp,
      stages,
    },
  };
}

/**
 * Resolves the highest/final permanent evolutionary stage in `species`'s forward lineage
 * (or `species` itself if already final or non-evolving).
 */
export function resolveFinalEvolutionStage(
  species: PokemonSpecies,
  catalog: PokemonSpecies[],
  gender: PokemonGender = 'unknown'
): PokemonSpecies {
  const reachable = getReachableEvolutionStages(species, catalog, gender);
  return reachable[0] ?? species;
}

/**
 * Computes Level 50 Master League (CP cap 10000) evaluation on the resolved final evolution stage.
 */
export function calculateMasterLeagueCandidate(
  species: PokemonSpecies,
  ivAttack: number,
  ivDefense: number,
  ivHp: number,
  catalog: PokemonSpecies[],
  gender: PokemonGender = 'unknown'
): { targetSpecies: PokemonSpecies; rankEntry: PvpLeagueRank } | null {
  const targetSpecies = resolveFinalEvolutionStage(species, catalog, gender);
  const rankEntry = calculatePvpLeagueRank(targetSpecies, ivAttack, ivDefense, ivHp, 'M');
  if (!rankEntry) return null;
  return { targetSpecies, rankEntry };
}

/**
 * Formats a Pokémon GO PvP nickname (max 12 chars):
 * - Standard: `<G|U><Rank><NameFill>[2][+]` (e.g. `G10Bulbasa2+`, `U200Mimikyu`)
 * - XXL Combo: `<xxlSymbol><Score4><G|U><Rank><NameFill>[2][+]` (e.g. `X1080G10Bu2+`)
 */
export function formatPvpNickname(params: {
  speciesName: string;
  league: PvpLeague;
  rank: number;
  dualMoved?: boolean;
  legacyMove?: boolean;
  isShadow?: boolean;
  isPurified?: boolean;
  shadowPrefix?: string;
  purifiedPrefix?: string;
  xxlScore?: number | null;
  xxlSymbol?: string;
  scoreDigits?: number;
  maxLength?: number;
  greatPrefix?: string;
  ultraPrefix?: string;
  dualMoveSymbol?: string;
  legacyMoveSymbol?: string;
  rankDigits?: number;
}): string {
  const maxLen = Math.max(4, Math.min(20, params.maxLength ?? 12));
  const dualSym = params.dualMoveSymbol ?? '2';
  const legacySym = params.legacyMoveSymbol ?? '+';
  const suffix = `${params.dualMoved ? dualSym : ''}${params.legacyMove ? legacySym : ''}`;
  const withoutParens = params.speciesName.replace(/\s*\([^)]*\)\s*/g, ' ').trim();
  const cleanName = withoutParens
    .split(/[^A-Za-zÀ-ÖØ-öø-ÿ0-9]+/)
    .filter(Boolean)
    .map((part) => part.charAt(0).toUpperCase() + part.slice(1).toLowerCase())
    .join('');

  const scorePad = Math.max(0, Math.min(5, params.scoreDigits ?? 4));
  const xxlPrefix =
    typeof params.xxlScore === 'number' && params.xxlScore > 0
      ? `${params.xxlSymbol ?? 'X'}${String(Math.round(params.xxlScore)).padStart(scorePad, '0')}`
      : '';
  const leagueTag =
    params.league === 'G'
      ? (params.greatPrefix ?? 'G') || 'G'
      : params.league === 'U'
      ? (params.ultraPrefix ?? 'U') || 'U'
      : 'M';
  const statusPrefix = params.isPurified
    ? sliceCodePoints(params.purifiedPrefix ?? 'Ⓟ', 2)
    : params.isShadow
    ? sliceCodePoints(params.shadowPrefix ?? 'Ⓢ', 2)
    : '';
  const rankRaw = String(Math.max(1, Math.round(params.rank)));
  const rankPad = Math.max(0, Math.min(4, params.rankDigits ?? 0));
  const rankStr = rankPad > 0 ? rankRaw.padStart(rankPad, '0') : rankRaw;
  const leaguePrefix = `${xxlPrefix}${leagueTag}${statusPrefix}${rankStr}`;
  const availableForName = Math.max(
    0,
    maxLen - codePointLength(leaguePrefix) - codePointLength(suffix)
  );
  const nameFill = sliceCodePoints(cleanName, availableForName);

  return sliceCodePoints(`${leaguePrefix}${nameFill}${suffix}`, maxLen);
}

/**
 * Auto-detects Dual-Move (`2`) and Legacy/Elite Move (`+`) flags from Pokémon GO Summary OCR text.
 * - `NEW ATTACK` visible -> `hasSecondMove = false` (confirmed single-moved)
 * - No `NEW ATTACK` + moves section visible + (3+ distinct moves OR 2+ distinct charged moves) -> `hasSecondMove = true`
 * - Any move name matching `species.eliteMoves` or `SPECIES_LEGACY_MOVES` -> `hasLegacyMove = true`
 */
export function detectMovesFromOcrText(
  rawText: string,
  species?: PokemonSpecies
): MoveDetectionResult {
  const normalized = rawText.replace(/\r/g, '\n');
  const hasNewAttack = /\bNEW\s+ATTACK\b/i.test(normalized);
  const hasMoveTabs = /\b(?:GYMS\s*(?:[&8+]\s*)?RAIDS|TRAINER\s*BATTLES)\b/i.test(normalized);

  // Slice from POWER UP / GYMS & RAIDS / NEW ATTACK downward when present to avoid matching species/tag words.
  // If only TRAINER BATTLES appears (e.g. out-of-order right-column block), anchor from CANDY/STARDUST when earlier
  // so moves emitted before TRAINER BATTLES are preserved.
  const primaryZoneMatch = /\b(?:GYMS\s*(?:[&8+]\s*)?RAIDS|POWER\s+UP|NEW\s+ATTACK)\b/i.exec(normalized);
  let moveSlice = normalized;
  let hasResourceAnchor = false;
  let trainerMatch: RegExpExecArray | null = null;
  if (primaryZoneMatch) {
    moveSlice = normalized.slice(primaryZoneMatch.index);
  } else {
    trainerMatch = /\bTRAINER\s*BATTLES\b/i.exec(normalized);
    if (trainerMatch) {
      const resourceMatch = /\b(?:CANDY(?:\s+XL)?|STARDUST)\b/i.exec(normalized);
      if (resourceMatch && resourceMatch.index < trainerMatch.index) {
        hasResourceAnchor = true;
        moveSlice = normalized.slice(resourceMatch.index + resourceMatch[0].length);
      } else {
        moveSlice = normalized.slice(trainerMatch.index);
      }
    }
  }

  moveSlice = normalizeMoveOcrGlitches(moveSlice).replace(POKEMON_DUAL_TYPE_PATTERN, ' ');
  if (
    !hasMoveTabs &&
    !hasNewAttack &&
    !primaryZoneMatch &&
    !trainerMatch &&
    !hasResourceAnchor &&
    /\b(?:WEIGHT|HEIGHT)\b/i.test(moveSlice)
  ) {
    moveSlice = moveSlice.replace(/\bPSYCHIC\b/gi, ' ');
  }

  const detectedMovesMap = new Map<string, string>();
  const detectedChargedLower = new Set<string>();

  const recordMove = (rawMove: string, isCharged: boolean) => {
    const clean = rawMove.replace(/\s+/g, ' ').trim();
    if (!clean) return;
    const key = clean.toLowerCase();
    if (!detectedMovesMap.has(key)) {
      detectedMovesMap.set(key, formatMoveDisplayName(clean));
    }
    if (isCharged) {
      detectedChargedLower.add(key);
    }
  };

  // Span-overlap deduplication (longest match wins, elite tie-break) so substrings like HEADBUTT inside
  // "Zen Headbutt" or PECK inside "Drill Peck" are never double-counted as separate moves, AND elite/legacy
  // moves keep their true top-to-bottom screen order relative to normal moves.
  const spanCandidates: Array<{
    start: number;
    end: number;
    text: string;
    isCharged: boolean;
    isElite?: boolean;
  }> = [];
  for (const m of moveSlice.matchAll(FAST_MOVE_PATTERN)) {
    const start = m.index ?? 0;
    spanCandidates.push({ start, end: start + m[0].length, text: m[0], isCharged: false });
  }
  for (const m of moveSlice.matchAll(CHARGED_MOVE_PATTERN)) {
    const start = m.index ?? 0;
    spanCandidates.push({ start, end: start + m[0].length, text: m[0], isCharged: true });
  }

  // Include species-specific legacy/elite moves in the unified span resolution pass
  const baseKey = (species?.name ?? '').split(' (')[0].trim().toLowerCase();
  const eliteCandidates = new Set<string>([
    ...(species?.eliteMoves ?? []),
    ...(SPECIES_LEGACY_MOVES[baseKey] ?? []),
  ]);
  const eliteLowerSet = new Set<string>(
    [...eliteCandidates].map((m) => m.replace(/\s+/g, ' ').trim().toLowerCase())
  );

  for (const move of eliteCandidates) {
    const escaped = move
      .trim()
      .replace(/[.*+?^${}()|[\]\\]/g, '\\$&')
      .replace(/\s+/g, '\\s+');
    const pattern = new RegExp(`\\b${escaped}\\b`, 'gi');
    for (const m of moveSlice.matchAll(pattern)) {
      const start = m.index ?? 0;
      spanCandidates.push({
        start,
        end: start + m[0].length,
        text: move,
        isCharged: !isFastMoveName(move),
        isElite: true,
      });
    }
  }

  spanCandidates.sort(
    (a, b) =>
      b.end - b.start - (a.end - a.start) ||
      (a.isElite ? 0 : 1) - (b.isElite ? 0 : 1) ||
      a.start - b.start
  );

  const acceptedCandidates: typeof spanCandidates = [];
  for (const cand of spanCandidates) {
    if (acceptedCandidates.some((a) => cand.start < a.end && cand.end > a.start)) continue;
    acceptedCandidates.push(cand);
  }

  // Sort accepted spans by screen order (top-to-bottom / left-to-right), then partition Fast first / Charged after
  acceptedCandidates.sort((a, b) => a.start - b.start);

  const detectedLegacyMoves: string[] = [];
  const seenLegacy = new Set<string>();
  const orderedFast: string[] = [];
  const orderedCharged: string[] = [];

  for (const cand of acceptedCandidates) {
    const clean = cand.text.replace(/\s+/g, ' ').trim();
    if (!clean) continue;
    const key = clean.toLowerCase();
    const beforeSize = detectedMovesMap.size;
    recordMove(clean, cand.isCharged);
    if (detectedMovesMap.size > beforeSize) {
      const formatted = detectedMovesMap.get(key) ?? formatMoveDisplayName(clean);
      if (cand.isCharged) {
        orderedCharged.push(formatted);
      } else {
        orderedFast.push(formatted);
      }
    }
    if ((cand.isElite || eliteLowerSet.has(key)) && !seenLegacy.has(key)) {
      seenLegacy.add(key);
      detectedLegacyMoves.push(clean);
    }
  }

  const detectedMoveNames = [...orderedFast, ...orderedCharged];
  const movesSectionVisible =
    hasMoveTabs ||
    hasNewAttack ||
    detectedMoveNames.length >= 2 ||
    detectedChargedLower.size >= 2;

  let hasSecondMove: boolean | null = null;
  if (hasNewAttack) {
    hasSecondMove = false;
  } else if (
    movesSectionVisible &&
    (detectedMoveNames.length >= 3 || detectedChargedLower.size >= 2)
  ) {
    hasSecondMove = true;
  }

  return {
    movesSectionVisible,
    hasSecondMove,
    hasLegacyMove: detectedLegacyMoves.length > 0,
    detectedLegacyMoves,
    detectedMoveNames,
    moveOrderReliable: movesSectionVisible && orderedCharged.length >= 2,
  };
}
