import bundledSeedJson from './speciesSeed.json';
import type {
  PokemonSpecies,
  SampleScanPreset,
  ScanInput,
  SpeciesDatabasePayload,
} from '../types/showcase';

export const BUNDLED_SPECIES_DB = bundledSeedJson as SpeciesDatabasePayload;

export const POKEMON_SPECIES: PokemonSpecies[] = BUNDLED_SPECIES_DB.species;

/**
 * Computes bounded Levenshtein edit distance for resilient local OCR species matching
 * (e.g. matching "Sn0rlax" -> "Snorlax" or "Drag0nite" -> "Dragonite").
 */
export function editDistance(a: string, b: string): number {
  if (a === b) return 0;
  if (!a.length) return b.length;
  if (!b.length) return a.length;

  const dp = Array.from({ length: a.length + 1 }, (_, i) => i);
  for (let j = 1; j <= b.length; j++) {
    let prev = dp[0];
    dp[0] = j;
    for (let i = 1; i <= a.length; i++) {
      const temp = dp[i];
      if (a[i - 1] === b[j - 1]) {
        dp[i] = prev;
      } else {
        dp[i] = 1 + Math.min(prev, dp[i], dp[i - 1]);
      }
      prev = temp;
    }
  }
  return dp[a.length];
}

export function findSpeciesByName(
  name: string,
  catalog: PokemonSpecies[] = POKEMON_SPECIES
): PokemonSpecies | undefined {
  const normalized = name.trim().toLowerCase();
  if (!normalized) return undefined;

  const exact = catalog.find((s) => s.name.toLowerCase() === normalized);
  if (exact) return exact;

  const prefix = catalog.find((s) => s.name.toLowerCase().startsWith(normalized));
  if (prefix) return prefix;

  // OCR fuzzy match for names >= 4 chars
  if (normalized.length >= 4) {
    const lettersOnlyTarget = normalized.replace(/[^a-z0-9]/g, '');
    let best: PokemonSpecies | undefined;
    let bestDist = Infinity;
    for (const sp of catalog) {
      if (sp.form) continue; // prefer base species unless form explicitly written
      const cand = sp.name.toLowerCase().replace(/[^a-z0-9]/g, '');
      if (Math.abs(cand.length - lettersOnlyTarget.length) > 2) continue;
      const dist = editDistance(lettersOnlyTarget, cand);
      if (dist < bestDist && dist <= 2) {
        bestDist = dist;
        best = sp;
      }
    }
    return best;
  }

  return undefined;
}

/**
 * Returns all distinct regional, size, or battle form variants sharing the same species/Dex number
 * (e.g. Vulpix -> [Vulpix, Vulpix (Alolan)], Pumpkaboo -> [Small, Average, Large, Super]).
 */
export function getFormVariantsForSpecies(
  speciesName: string,
  catalog: PokemonSpecies[] = POKEMON_SPECIES
): PokemonSpecies[] {
  const baseName = speciesName.split(' (')[0].trim().toLowerCase();
  if (!baseName) return [];

  const matched =
    catalog.find((s) => s.name.toLowerCase() === speciesName.trim().toLowerCase()) ??
    catalog.find((s) => s.name.split(' (')[0].trim().toLowerCase() === baseName);

  const siblings = catalog.filter((s) =>
    matched
      ? s.dexNumber === matched.dexNumber ||
        s.name.split(' (')[0].trim().toLowerCase() === baseName
      : s.name.split(' (')[0].trim().toLowerCase() === baseName
  );
  if (siblings.length <= 1) return siblings;

  // For Pumpkaboo (#710), Gourgeist (#711), and Zygarde (#718), drop the redundant bare alias
  // when explicit named size/percentage forms (Small/Average/Large/Super or 10%/50%/Complete) are present.
  const dex = matched?.dexNumber ?? siblings[0].dexNumber;
  if (
    (dex === 710 || dex === 711 || dex === 718) &&
    siblings.some((s) => s.name.includes('('))
  ) {
    const namedOnly = siblings.filter((s) => s.name.includes('('));
    if (dex === 710 || dex === 711) {
      const sizeOrder = ['small', 'average', 'large', 'super'];
      return [...namedOnly].sort((a, b) => {
        const fa = formatFormVariantLabel(a.name).toLowerCase();
        const fb = formatFormVariantLabel(b.name).toLowerCase();
        return sizeOrder.indexOf(fa) - sizeOrder.indexOf(fb);
      });
    }
    return namedOnly;
  }

  return siblings;
}

export function formatFormVariantLabel(speciesName: string): string {
  const match = /\(([^)]+)\)/.exec(speciesName);
  return match ? match[1].trim() : 'Base';
}

export const SAMPLE_SCAN_PRESETS: SampleScanPreset[] = [
  {
    id: 'sample-jigglypuff-xxl',
    label: 'XXL Jigglypuff',
    summary: '0.79 m · 8.01 kg · 3/1/6',
    input: {
      speciesName: 'Jigglypuff',
      baseHeight: 0.5,
      baseWeight: 5.5,
      xxlMaxRatio: 1.75,
      height: 0.79,
      weight: 8.01,
      sizeClass: 'XXL',
      ivAttack: 3,
      ivDefense: 1,
      ivHp: 6,
      cp: 512,
      comparisonMode: 'species',
    },
  },
  {
    id: 'sample-snorlax-xxl',
    label: 'XXL Snorlax',
    summary: '3.52 m · 948.4 kg · 14/15/13',
    input: {
      speciesName: 'Snorlax',
      baseHeight: 2.1,
      baseWeight: 460.0,
      xxlMaxRatio: 1.75,
      height: 3.52,
      weight: 948.4,
      sizeClass: 'XXL',
      ivAttack: 14,
      ivDefense: 15,
      ivHp: 13,
      cp: 2941,
      comparisonMode: 'species',
    },
  },
  {
    id: 'sample-dragonite-xxl',
    label: 'XXL Dragonite',
    summary: '3.74 m · 442.6 kg · 15/14/15',
    input: {
      speciesName: 'Dragonite',
      baseHeight: 2.2,
      baseWeight: 210.0,
      xxlMaxRatio: 1.75,
      height: 3.74,
      weight: 442.6,
      sizeClass: 'XXL',
      ivAttack: 15,
      ivDefense: 14,
      ivHp: 15,
      cp: 3612,
      comparisonMode: 'species',
    },
  },
  {
    id: 'sample-wailord-outlier',
    label: 'Outlier Wailord',
    summary: '30.8 m · 995 kg · 12/15/14',
    input: {
      speciesName: 'Wailord',
      baseHeight: 14.5,
      baseWeight: 398.0,
      xxlMaxRatio: 2.0,
      height: 30.8,
      weight: 995.0,
      sizeClass: 'XXL',
      ivAttack: 12,
      ivDefense: 15,
      ivHp: 14,
      cp: 2114,
      comparisonMode: 'species',
    },
  },
];

export const INITIAL_SEED_SCANS: ScanInput[] = [
  SAMPLE_SCAN_PRESETS[1].input,
  SAMPLE_SCAN_PRESETS[2].input,
  SAMPLE_SCAN_PRESETS[3].input,
  SAMPLE_SCAN_PRESETS[0].input,
  {
    speciesName: 'Exeggutor (Alolan)',
    baseHeight: 10.9,
    baseWeight: 415.6,
    xxlMaxRatio: 2.0,
    height: 19.4,
    weight: 912.5,
    sizeClass: 'XXL',
    ivAttack: 13,
    ivDefense: 14,
    ivHp: 15,
    cp: 2890,
    comparisonMode: 'species',
  },
];
