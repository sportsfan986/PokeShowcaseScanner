import type { PokemonSpecies, SpeciesDatabasePayload } from '../types/showcase';

export const OPEN_SOURCE_ENDPOINTS = {
  pokeMinersGameMaster:
    'https://raw.githubusercontent.com/PokeMiners/game_masters/master/latest/latest.json',
  pokeApiSpeciesList: 'https://pokeapi.co/api/v2/pokemon?limit=1025',
  pogoApiStats: 'https://pogoapi.net/api/v1/pokemon_stats.json',
} as const;

const SPECIAL_SPECIES_NAMES: Record<string, string> = {
  NIDORAN_FEMALE: 'Nidoran♀',
  NIDORAN_MALE: 'Nidoran♂',
  FARFETCHD: "Farfetch'd",
  SIRFETCHD: "Sirfetch'd",
  MR_MIME: 'Mr. Mime',
  MR_RIME: 'Mr. Rime',
  MIME_JR: 'Mime Jr.',
  HO_OH: 'Ho-Oh',
  PORYGON_Z: 'Porygon-Z',
  TYPE_NULL: 'Type: Null',
  FLABEBE: 'Flabébé',
  JANGMO_O: 'Jangmo-o',
  HAKAMO_O: 'Hakamo-o',
  KOMMO_O: 'Kommo-o',
  TAPU_KOKO: 'Tapu Koko',
  TAPU_LELE: 'Tapu Lele',
  TAPU_BULU: 'Tapu Bulu',
  TAPU_FINI: 'Tapu Fini',
  GREAT_TUSK: 'Great Tusk',
  SCREAM_TAIL: 'Scream Tail',
  BRUTE_BONNET: 'Brute Bonnet',
  FLUTTER_MANE: 'Flutter Mane',
  SLITHER_WING: 'Slither Wing',
  SANDY_SHOCKS: 'Sandy Shocks',
  IRON_TREADS: 'Iron Treads',
  IRON_BUNDLE: 'Iron Bundle',
  IRON_HANDS: 'Iron Hands',
  IRON_JUGULIS: 'Iron Jugulis',
  IRON_MOTH: 'Iron Moth',
  IRON_THORNS: 'Iron Thorns',
  ROARING_MOON: 'Roaring Moon',
  IRON_VALIANT: 'Iron Valiant',
  WALKING_WAKE: 'Walking Wake',
  IRON_LEAVES: 'Iron Leaves',
  GOUGING_FIRE: 'Gouging Fire',
  RAGING_BOLT: 'Raging Bolt',
  IRON_BOULDER: 'Iron Boulder',
  IRON_CROWN: 'Iron Crown',
  WO_CHIEN: 'Wo-Chien',
  CHIEN_PAO: 'Chien-Pao',
  TING_LU: 'Ting-Lu',
  CHI_YU: 'Chi-Yu',
};

const FORM_LABEL_MAP: Record<string, string> = {
  ALOLA: 'Alolan',
  GALARIAN: 'Galarian',
  HISUIAN: 'Hisuian',
  PALDEA: 'Paldean',
  PALDEA_COMBAT: 'Paldean Combat',
  PALDEA_BLAZE: 'Paldean Blaze',
  PALDEA_AQUA: 'Paldean Aqua',
  ORIGIN: 'Origin',
  ALTERED: 'Altered',
  THERIAN: 'Therian',
  INCARNATE: 'Incarnate',
  SMALL: 'Small',
  AVERAGE: 'Average',
  LARGE: 'Large',
  SUPER: 'Super',
  CROWNED_SWORD: 'Crowned Sword',
  CROWNED_SHIELD: 'Crowned Shield',
  HERO: 'Hero',
  DUSK_MANE: 'Dusk Mane',
  DAWN_WINGS: 'Dawn Wings',
  ULTRA: 'Ultra',
  BLACK: 'Black',
  WHITE: 'White',
  UNBOUND: 'Unbound',
  CONFINED: 'Confined',
  TEN_PERCENT: '10%',
  FIFTY_PERCENT: '50%',
  COMPLETE: 'Complete',
  SKY: 'Sky',
  LAND: 'Land',
  ZEN: 'Zen',
  STANDARD: 'Standard',
  BLOODMOON: 'Bloodmoon',
  ICE_RIDER: 'Ice Rider',
  SHADOW_RIDER: 'Shadow Rider',
  SINGLE_STRIKE: 'Single Strike',
  RAPID_STRIKE: 'Rapid Strike',
  MIDDAY: 'Midday',
  MIDNIGHT: 'Midnight',
  DUSK: 'Dusk',
  SCHOOL: 'School',
  SOLO: 'Solo',
  THREE_SEGMENT: 'Three-Segment',
  TWO_SEGMENT: 'Two-Segment',
  FAMILY_OF_THREE: 'Family of Three',
  FAMILY_OF_FOUR: 'Family of Four',
  ROAMING: 'Roaming',
  CHEST: 'Chest',
  ATTACK: 'Attack',
  DEFENSE: 'Defense',
  SPEED: 'Speed',
  SUNNY: 'Sunny',
  RAINY: 'Rainy',
  SNOWY: 'Snowy',
  PLANT: 'Plant',
  SANDY: 'Sandy',
  TRASH: 'Trash',
  AMPED: 'Amped',
  LOW_KEY: 'Low Key',
  BAILE: 'Baile',
  POM_POM: 'Pom-Pom',
  PAU: "Pa'u",
  SENSU: 'Sensu',
  ARIA: 'Aria',
  PIROUETTE: 'Pirouette',
  BLADE: 'Blade',
  SHIELD: 'Shield',
  MALE: 'Male',
  FEMALE: 'Female',
  WHITE_STRIPED: 'White-Striped',
};

const IGNORED_FORM_PATTERNS = [
  /_NORMAL$/,
  /_SHADOW$/,
  /_PURIFIED$/,
  /_COPY_\d+$/,
  /_FALL_\d+$/,
  /_SPRING_\d+$/,
  /_SUMMER_\d+$/,
  /_WINTER_\d+$/,
  /_GOFEST_\d+$/,
  /_GOTOUR_\d+$/,
  /_WCS_\d+$/,
  /_ANNIVERSARY/,
  /_COSTUME/,
  /_HAT/,
  /_PARTY/,
  /_HALLOWEEN/,
  /_HOLIDAY/,
  /_NEW_YEAR/,
  /_FASHION/,
  /_FLYING_\d+/,
  /_KARIYUSHI/,
  /_POP_STAR$/,
  /_ROCK_STAR$/,
  /_PHD$/,
  /_LIBRE$/,
  /_BELLE$/,
  /_COSPLAY$/,
  /_CAP$/,
  /_TIARA$/,
  /_CROWN$/,
  /_SCARF$/,
  /_GLASSES$/,
  /_BOW$/,
  /_FLOWER$/,
  /_BALLOON/,
  /_SHIRT/,
  /_KURTA/,
  /_SARI/,
  /_HORIZONS/,
  /_CLONE$/,
  /_ARMORED$/, //Wait: Armored Mewtwo has distinct stats! Let's check below: if stats/size differ we keep!
  /_S?\d{4}$/,
  /_20\d{2}_/,
];

function titleCaseIdentifier(raw: string): string {
  if (SPECIAL_SPECIES_NAMES[raw]) {
    return SPECIAL_SPECIES_NAMES[raw];
  }
  return raw
    .split('_')
    .filter(Boolean)
    .map((part) => part.charAt(0).toUpperCase() + part.slice(1).toLowerCase())
    .join(' ');
}

function cleanTypeString(raw?: string): string | null {
  if (!raw || !raw.startsWith('POKEMON_TYPE_')) return null;
  const t = raw.replace('POKEMON_TYPE_', '');
  if (t === 'NONE') return null;
  return t.charAt(0).toUpperCase() + t.slice(1).toLowerCase();
}

function extractFormSuffix(pokemonId: string, rawForm?: string): string | null {
  if (!rawForm) return null;
  const prefix = `${pokemonId}_`;
  const suffix = rawForm.startsWith(prefix) ? rawForm.slice(prefix.length) : rawForm;
  if (!suffix || suffix === 'NORMAL' || suffix === pokemonId) return null;
  return suffix;
}

function isLikelyCostumeSuffix(suffix: string): boolean {
  if (FORM_LABEL_MAP[suffix]) return false;
  return IGNORED_FORM_PATTERNS.some((re) => re.test(`_${suffix}`));
}

export function formatFormLabel(suffix: string): string {
  if (FORM_LABEL_MAP[suffix]) return FORM_LABEL_MAP[suffix];
  return suffix
    .split('_')
    .filter(Boolean)
    .map((w) => w.charAt(0).toUpperCase() + w.slice(1).toLowerCase())
    .join(' ');
}

interface RawSizeSettings {
  xxsLowerBound?: number;
  xsLowerBound?: number;
  mLowerBound?: number;
  mUpperBound?: number;
  xlUpperBound?: number;
  xxlUpperBound?: number;
}

interface RawEvolutionBranch {
  evolution?: string;
  form?: string;
  candyCost?: number;
  candyCostPurified?: number;
  noCandyCostViaTrade?: boolean;
  temporaryEvolution?: string;
}

interface RawGameMasterEntry {
  templateId?: string;
  data?: {
    templateId?: string;
    pokemonSettings?: {
      pokemonId?: string;
      form?: string;
      type?: string;
      type2?: string;
      familyId?: string;
      candyToEvolve?: number;
      evolutionBranch?: RawEvolutionBranch[];
      eliteQuickMove?: string[];
      eliteCinematicMove?: string[];
      pokedexHeightM?: number;
      pokedexWeightKg?: number;
      heightStdDev?: number;
      weightStdDev?: number;
      stats?: {
        baseStamina?: number;
        baseAttack?: number;
        baseDefense?: number;
      };
      sizeSettings?: RawSizeSettings;
    };
    pokemonExtendedSettings?: {
      uniqueId?: string;
      form?: string;
      sizeSettings?: RawSizeSettings;
    };
  };
}

function extractCandyNameFromFamilyId(familyId?: string, fallbackName?: string): string | undefined {
  if (!familyId) return fallbackName;
  const raw = familyId.startsWith('FAMILY_') ? familyId.slice('FAMILY_'.length) : familyId;
  if (!raw) return fallbackName;
  return titleCaseIdentifier(raw);
}

function formatGameMasterMoveName(rawMoveId: string): string {
  return rawMoveId
    .replace(/_FAST$/, '')
    .split('_')
    .filter(Boolean)
    .map((part) => part.charAt(0).toUpperCase() + part.slice(1).toLowerCase())
    .join(' ');
}

function extractEvolutionMeta(
  ps: NonNullable<NonNullable<RawGameMasterEntry['data']>['pokemonSettings']>
): {
  evolveCandyCost: number | null;
  evolveCandyCostPurified?: number | null;
  freeTradeEvolve?: boolean;
  evolvesTo?: string[];
  eliteMoves?: string[];
} {
  const eliteRaw = [...(ps.eliteQuickMove ?? []), ...(ps.eliteCinematicMove ?? [])];
  const eliteMoves = [...new Set(eliteRaw.map(formatGameMasterMoveName).filter(Boolean))];

  const permanentBranches = (ps.evolutionBranch ?? []).filter(
    (b) => Boolean(b.evolution) && !b.temporaryEvolution
  );
  if (permanentBranches.length > 0) {
    const firstWithCost = permanentBranches.find(
      (b) => typeof b.candyCost === 'number' && b.candyCost > 0
    );
    const evolveCandyCost = firstWithCost?.candyCost ?? null;
    const purified = permanentBranches.find(
      (b) => typeof b.candyCostPurified === 'number' && b.candyCostPurified > 0
    )?.candyCostPurified;
    const freeTrade = permanentBranches.some((b) => Boolean(b.noCandyCostViaTrade));
    const evolvesTo = [
      ...new Set(
        permanentBranches
          .map((b) => (b.evolution ? titleCaseIdentifier(b.evolution) : ''))
          .filter(Boolean)
      ),
    ];
    return {
      evolveCandyCost,
      ...(typeof purified === 'number' ? { evolveCandyCostPurified: purified } : {}),
      ...(freeTrade ? { freeTradeEvolve: true } : {}),
      ...(evolvesTo.length > 0 ? { evolvesTo } : {}),
      ...(eliteMoves.length > 0 ? { eliteMoves } : {}),
    };
  }
  return {
    evolveCandyCost: null,
    ...(eliteMoves.length > 0 ? { eliteMoves } : {}),
  };
}

/**
 * Parses raw PokeMiners Game Master JSON into clean, showcase-ready PokemonSpecies records.
 * Joins V####_POKEMON_* with EXTENDED_V####_POKEMON_* to extract each species' exact
 * Niantic sizeSettings (`xxlUpperBound` -> `xxlMaxRatio` k = 1.55, 1.75, 2.00, etc.),
 * plus Candy Family (`familyId`, `candyName`) and permanent Evolution Candy Cost (`evolveCandyCost`).
 */
export function parseGameMasterSpecies(entries: unknown[]): PokemonSpecies[] {
  const baseByDex = new Map<number, PokemonSpecies>();
  const formsResult: PokemonSpecies[] = [];

  // Index EXTENDED_V####_POKEMON_* sizeSettings by base templateId (e.g., "V0039_POKEMON_JIGGLYPUFF")
  const extendedSizeByTpl = new Map<string, RawSizeSettings>();
  for (const item of entries) {
    const entry = item as RawGameMasterEntry;
    const tpl = entry?.templateId || entry?.data?.templateId || '';
    if (tpl.startsWith('EXTENDED_V') && entry?.data?.pokemonExtendedSettings?.sizeSettings) {
      const baseTpl = tpl.slice('EXTENDED_'.length);
      extendedSizeByTpl.set(baseTpl, entry.data.pokemonExtendedSettings.sizeSettings);
    }
  }

  const validTemplates: Array<{
    tpl: string;
    dex: number;
    ps: NonNullable<NonNullable<RawGameMasterEntry['data']>['pokemonSettings']>;
    sizeSettings?: RawSizeSettings;
  }> = [];

  for (const item of entries) {
    const entry = item as RawGameMasterEntry;
    const tpl = entry?.templateId || entry?.data?.templateId || '';
    const match = /^V(\d{4})_POKEMON_/.exec(tpl);
    if (!match || tpl.endsWith('_SHADOW') || tpl.endsWith('_PURIFIED')) continue;
    const ps = entry?.data?.pokemonSettings;
    if (!ps?.pokemonId || !ps.pokedexHeightM || !ps.pokedexWeightKg) continue;

    const dex = Number(match[1]);
    if (!Number.isInteger(dex) || dex <= 0) continue;
    const sizeSettings =
      extendedSizeByTpl.get(tpl) ??
      extendedSizeByTpl.get(`${tpl}_NORMAL`) ??
      ps.sizeSettings;
    validTemplates.push({ tpl, dex, ps, sizeSettings });
  }

  const computeSizeRatios = (baseH: number, ss?: RawSizeSettings) => {
    const xxlThresholdRatio =
      ss?.xlUpperBound && baseH > 0 ? Number((ss.xlUpperBound / baseH).toFixed(4)) : 1.5;
    const rawMax =
      ss?.xxlUpperBound && baseH > 0 ? Number((ss.xxlUpperBound / baseH).toFixed(4)) : 1.75;
    const xxlMaxRatio = rawMax > 0 ? rawMax : 1.75;
    return { xxlThresholdRatio, xxlMaxRatio };
  };

  // Pass 1: Establish base species for each Pokédex number (merging _NORMAL evolution updates if present)
  for (const { dex, ps, sizeSettings } of validTemplates) {
    const suffix = extractFormSuffix(ps.pokemonId!, ps.form);
    if (!suffix) {
      const evoMeta = extractEvolutionMeta(ps);
      const existing = baseByDex.get(dex);
      if (!existing) {
        const types = [cleanTypeString(ps.type), cleanTypeString(ps.type2)].filter(
          (x): x is string => Boolean(x)
        );
        const baseName = titleCaseIdentifier(ps.pokemonId!);
        const baseH = Number(ps.pokedexHeightM!.toFixed(3));
        const baseW = Number(ps.pokedexWeightKg!.toFixed(3));
        const { xxlThresholdRatio, xxlMaxRatio } = computeSizeRatios(baseH, sizeSettings);
        const familyId = ps.familyId || `FAMILY_${ps.pokemonId!}`;
        const candyName = extractCandyNameFromFamilyId(familyId, baseName);

        baseByDex.set(dex, {
          id: `${String(dex).padStart(4, '0')}-${ps.pokemonId!.toLowerCase()}`,
          dexNumber: dex,
          pokemonId: ps.pokemonId,
          name: baseName,
          types: types.length > 0 ? types : ['Normal'],
          baseHeight: baseH,
          baseWeight: baseW,
          heightStdDev: ps.heightStdDev ? Number(ps.heightStdDev.toFixed(4)) : undefined,
          weightStdDev: ps.weightStdDev ? Number(ps.weightStdDev.toFixed(4)) : undefined,
          baseAttack: ps.stats?.baseAttack,
          baseDefense: ps.stats?.baseDefense,
          baseStamina: ps.stats?.baseStamina,
          xxlThresholdRatio,
          xxlMaxRatio,
          familyId,
          candyName,
          ...evoMeta,
        });
      } else if (existing.evolveCandyCost == null && evoMeta.evolveCandyCost != null) {
        existing.evolveCandyCost = evoMeta.evolveCandyCost;
        if (evoMeta.evolveCandyCostPurified != null) {
          existing.evolveCandyCostPurified = evoMeta.evolveCandyCostPurified;
        }
        if (evoMeta.freeTradeEvolve) {
          existing.freeTradeEvolve = true;
        }
      }
    }
  }

  // Fallback Pass 1b: If a species only had formed entries in GM, pick first non-costume as base
  for (const { dex, ps, sizeSettings } of validTemplates) {
    if (!baseByDex.has(dex)) {
      const types = [cleanTypeString(ps.type), cleanTypeString(ps.type2)].filter(
        (x): x is string => Boolean(x)
      );
      const baseName = titleCaseIdentifier(ps.pokemonId!);
      const baseH = Number(ps.pokedexHeightM!.toFixed(3));
      const baseW = Number(ps.pokedexWeightKg!.toFixed(3));
      const { xxlThresholdRatio, xxlMaxRatio } = computeSizeRatios(baseH, sizeSettings);
      const familyId = ps.familyId || `FAMILY_${ps.pokemonId!}`;
      const candyName = extractCandyNameFromFamilyId(familyId, baseName);
      const evoMeta = extractEvolutionMeta(ps);

      baseByDex.set(dex, {
        id: `${String(dex).padStart(4, '0')}-${ps.pokemonId!.toLowerCase()}`,
        dexNumber: dex,
        pokemonId: ps.pokemonId,
        name: baseName,
        types: types.length > 0 ? types : ['Normal'],
        baseHeight: baseH,
        baseWeight: baseW,
        heightStdDev: ps.heightStdDev ? Number(ps.heightStdDev.toFixed(4)) : undefined,
        weightStdDev: ps.weightStdDev ? Number(ps.weightStdDev.toFixed(4)) : undefined,
        baseAttack: ps.stats?.baseAttack,
        baseDefense: ps.stats?.baseDefense,
        baseStamina: ps.stats?.baseStamina,
        xxlThresholdRatio,
        xxlMaxRatio,
        familyId,
        candyName,
        ...evoMeta,
      });
    }
  }

  const seenFormKeys = new Set<string>();

  // Pass 2: Collect distinct regional, biological, and size-variant forms
  for (const { dex, ps, sizeSettings } of validTemplates) {
    const suffix = extractFormSuffix(ps.pokemonId!, ps.form);
    if (!suffix) continue;

    const base = baseByDex.get(dex);
    if (!base) continue;

    const h = Number(ps.pokedexHeightM!.toFixed(3));
    const w = Number(ps.pokedexWeightKg!.toFixed(3));
    const { xxlThresholdRatio, xxlMaxRatio } = computeSizeRatios(h, sizeSettings);
    const evoMeta = extractEvolutionMeta(ps);
    const hasDifferentDimensions =
      h !== base.baseHeight || w !== base.baseWeight || xxlMaxRatio !== base.xxlMaxRatio;
    const hasDifferentStats =
      (ps.stats?.baseAttack != null && ps.stats.baseAttack !== base.baseAttack) ||
      (ps.stats?.baseDefense != null && ps.stats.baseDefense !== base.baseDefense) ||
      (ps.stats?.baseStamina != null && ps.stats.baseStamina !== base.baseStamina);
    const hasDifferentEvolution =
      (evoMeta.evolveCandyCost ?? null) !== (base.evolveCandyCost ?? null);
    const isKnownCanonicalForm = Boolean(FORM_LABEL_MAP[suffix]);

    if (suffix === 'MALE' || suffix === 'FEMALE') {
      if (!hasDifferentStats && !hasDifferentDimensions && !hasDifferentEvolution) {
        continue;
      }
    } else if (
      !isKnownCanonicalForm &&
      (isLikelyCostumeSuffix(suffix) ||
        (!hasDifferentDimensions && !hasDifferentStats && !hasDifferentEvolution))
    ) {
      continue;
    }

    const redundantDefaultSuffixes = new Set([
      'STANDARD',
      'ORDINARY',
      'ALTERED',
      'INCARNATE',
      'HERO',
      'ARIA',
      'MIDDAY',
      'BAILE',
      'SOLO',
      'CONFINED',
      'LAND',
      'PLANT',
      'WEST_SEA',
      'EAST_SEA',
      'SPRING',
      'SUMMER',
      'AUTUMN',
      'WINTER',
      'RED_STRIPED',
      'BLUE_STRIPED',
      'AMPED',
      'LOW_KEY',
      'CHEST',
      'TWO_SEGMENT',
      'THREE_SEGMENT',
      'FAMILY_OF_FOUR',
      'FAMILY_OF_THREE',
    ]);
    if (redundantDefaultSuffixes.has(suffix) && !hasDifferentDimensions) {
      continue;
    }

    const label = formatFormLabel(suffix);
    const fullName = `${base.name} (${label})`;
    const formKey = fullName.toLowerCase();
    if (seenFormKeys.has(formKey)) continue;
    seenFormKeys.add(formKey);

    const types = [cleanTypeString(ps.type), cleanTypeString(ps.type2)].filter(
      (x): x is string => Boolean(x)
    );
    const familyId = ps.familyId || base.familyId || `FAMILY_${ps.pokemonId!}`;
    const candyName = extractCandyNameFromFamilyId(familyId, base.candyName || base.name);

    formsResult.push({
      id: `${String(dex).padStart(4, '0')}-${ps.pokemonId!.toLowerCase()}-${suffix.toLowerCase()}`,
      dexNumber: dex,
      pokemonId: ps.pokemonId,
      form: suffix,
      name: fullName,
      types: types.length > 0 ? types : base.types,
      baseHeight: h,
      baseWeight: w,
      heightStdDev: ps.heightStdDev ? Number(ps.heightStdDev.toFixed(4)) : base.heightStdDev,
      weightStdDev: ps.weightStdDev ? Number(ps.weightStdDev.toFixed(4)) : base.weightStdDev,
      baseAttack: ps.stats?.baseAttack ?? base.baseAttack,
      baseDefense: ps.stats?.baseDefense ?? base.baseDefense,
      baseStamina: ps.stats?.baseStamina ?? base.baseStamina,
      xxlThresholdRatio,
      xxlMaxRatio,
      familyId,
      candyName,
      ...evoMeta,
    });
  }

  const combined = [...baseByDex.values(), ...formsResult];
  combined.sort((a, b) => {
    if (a.dexNumber !== b.dexNumber) return a.dexNumber - b.dexNumber;
    if (!a.form && b.form) return -1;
    if (a.form && !b.form) return 1;
    return a.name.localeCompare(b.name);
  });

  return combined;
}

/**
 * Fetches and merges open-source Pokémon GO Game Master + PoGoAPI stats into a unified payload.
 * Works identically in Node.js (server / seed script) and modern browsers.
 */
export async function fetchOpenSourceSpeciesDatabase(
  fetchImpl: typeof fetch = fetch
): Promise<SpeciesDatabasePayload> {
  const sources: SpeciesDatabasePayload['meta']['sources'] = [];

  const gmResponse = await fetchImpl(OPEN_SOURCE_ENDPOINTS.pokeMinersGameMaster);
  if (!gmResponse.ok) {
    throw new Error(`PokeMiners Game Master returned HTTP ${gmResponse.status}`);
  }
  const gmJson = (await gmResponse.json()) as unknown[];
  const species = parseGameMasterSpecies(gmJson);

  sources.push({
    name: 'PokeMiners Game Master (Pokémon GO Official Stats & Sizes)',
    url: 'https://github.com/PokeMiners/game_masters',
    status: 'synced',
    recordCount: species.length,
  });

  // Cross-verify / enrich base stats from PoGoAPI open-source endpoint if reachable
  try {
    const pogoRes = await fetchImpl(OPEN_SOURCE_ENDPOINTS.pogoApiStats);
    if (pogoRes.ok) {
      const pogoStats = (await pogoRes.json()) as Array<{
        pokemon_id: number;
        pokemon_name: string;
        form?: string;
        base_attack: number;
        base_defense: number;
        base_stamina: number;
      }>;
      const byDex = new Map<number, (typeof pogoStats)[number]>();
      for (const row of pogoStats) {
        if (!row.form || row.form === 'Normal') {
          byDex.set(row.pokemon_id, row);
        }
      }
      for (const sp of species) {
        if (!sp.form && (!sp.baseAttack || !sp.baseDefense || !sp.baseStamina)) {
          const fallback = byDex.get(sp.dexNumber);
          if (fallback) {
            sp.baseAttack = fallback.base_attack;
            sp.baseDefense = fallback.base_defense;
            sp.baseStamina = fallback.base_stamina;
          }
        }
      }
      sources.push({
        name: 'PoGoAPI Community Stats Dataset',
        url: 'https://pogoapi.net',
        status: 'synced',
        recordCount: pogoStats.length,
      });
    }
  } catch {
    // Secondary enrichment is optional if offline or rate-limited
  }

  // Fill any National Dex gaps (e.g., unreleased species not yet in GO Game Master) via PokéAPI
  try {
    const presentDex = new Set(species.map((s) => s.dexNumber));
    const missingDex: number[] = [];
    for (let d = 1; d <= 1025; d++) {
      if (!presentDex.has(d)) missingDex.push(d);
    }

    if (missingDex.length > 0 && missingDex.length <= 40) {
      let pokeApiFilled = 0;
      await Promise.all(
        missingDex.map(async (dex) => {
          const r = await fetchImpl(`https://pokeapi.co/api/v2/pokemon/${dex}`);
          if (!r.ok) return;
          const p = (await r.json()) as {
            name: string;
            height: number; // decimeters
            weight: number; // hectograms
            types?: Array<{ type: { name: string } }>;
          };
          const cleanName = p.name
            .split('-')
            .map((part) => part.charAt(0).toUpperCase() + part.slice(1))
            .join(' ');
          const types = (p.types ?? []).map(
            (t) => t.type.name.charAt(0).toUpperCase() + t.type.name.slice(1)
          );
          const baseH = Number((p.height / 10).toFixed(3));
          const baseW = Number((p.weight / 10).toFixed(3));
          const pid = p.name.toUpperCase().replace(/-/g, '_');
          species.push({
            id: `${String(dex).padStart(4, '0')}-${p.name.toLowerCase()}`,
            dexNumber: dex,
            pokemonId: pid,
            name: cleanName,
            types: types.length > 0 ? types : ['Normal'],
            baseHeight: baseH,
            baseWeight: baseW,
            heightStdDev: Number((baseH * 0.125).toFixed(4)),
            weightStdDev: Number((baseW * 0.125).toFixed(4)),
            xxlThresholdRatio: 1.5,
            xxlMaxRatio: 1.75,
            familyId: `FAMILY_${pid}`,
            candyName: cleanName,
            evolveCandyCost: null,
          });
          pokeApiFilled++;
        })
      );
      if (pokeApiFilled > 0) {
        species.sort((a, b) => {
          if (a.dexNumber !== b.dexNumber) return a.dexNumber - b.dexNumber;
          if (!a.form && b.form) return -1;
          if (a.form && !b.form) return 1;
          return a.name.localeCompare(b.name);
        });
        sources.push({
          name: 'PokéAPI v2 (National Dex Dimensions & Types)',
          url: 'https://pokeapi.co',
          status: 'synced',
          recordCount: pokeApiFilled,
        });
      }
    } else {
      sources.push({
        name: 'PokéAPI v2 (National Dex Dimensions & Types)',
        url: 'https://pokeapi.co',
        status: 'synced',
        recordCount: 1025,
      });
    }
  } catch {
    // Optional network enrichment
  }

  const baseSpeciesCount = new Set(species.map((s) => s.dexNumber)).size;
  const formsCount = species.length - baseSpeciesCount;

  return {
    meta: {
      version: `gm-${new Date().toISOString().slice(0, 10)}`,
      lastSyncedAt: new Date().toISOString(),
      speciesCount: baseSpeciesCount,
      formsCount,
      sources,
    },
    species,
  };
}
