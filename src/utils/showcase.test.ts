import test from 'node:test';
import assert from 'node:assert/strict';
import {
  POKEMON_SPECIES,
  findSpeciesByName,
  formatFormVariantLabel,
  getFormVariantsForSpecies,
} from '../data/pokemonSpecies';
import type { LocalScanResult, NamingConfig, SavedScan, ScanInput } from '../types/showcase';
import {
  analyzeAppraisalBarsFromImageData,
  analyzeGenderIconFromImageData,
  classifyPowerUpStardustCandy,
  extractPowerUpCostFromText,
  parsePokemonScreenshotText,
} from './localScanner';
import { parseGameMasterSpecies } from './openSourceSync';
import {
  INITIAL_LINKED_SCAN_STATE,
  applyScannedFrameToLinker,
  applyScannedFrameToScrollQueue,
  cpsMatchForSecondaryLink,
  type ScrollQueueEntry,
} from './scanLinker';
import {
  BLACK_CIRCLED_IVS,
  DEFAULT_NAMING_CONFIG,
  DEFAULT_PVP_NAMING_CONFIG,
  PERFECT_IV_SYMBOL_PRESETS,
  SHADOW_PURIFIED_PREFIX_PRESETS,
  WHITE_CIRCLED_IVS,
  XXL_SYMBOL_PRESETS,
  XXS_SYMBOL_PRESETS,
  buildCustomFormattedNickname,
  buildShowcaseCsv,
  calculateShowcaseScore,
  codePointLength,
  formatIvHexSuffix,
  formatIvSuffix,
  formatShowcaseNickname,
  inferSizeClassFromRatio,
  sanitizePerfectIvSymbol,
  shouldPrependSizeInfo,
  shouldShowShowcaseScore,
  validateScanInput,
} from './showcase';
import { mergeNamingConfigLww } from './googleDriveSync';
import {
  buildDirectLatestApkUrl,
  buildReleasesPageUrl,
  compareSemverStrings,
  evaluateGithubReleaseJson,
  isTrustedGithubDownloadUrl,
  normalizeGithubRepoSlug,
  parseReleaseTagMetadata,
} from './githubReleaseUpdater';
import {
  GREAT_LEAGUE_CAP,
  MASTER_LEAGUE_CAP,
  SPECIES_LEGACY_MOVES,
  ULTRA_LEAGUE_CAP,
  calculateMasterLeagueCandidate,
  calculatePokemonCp,
  calculatePvpLeagueRank,
  computePurifiedIvs,
  detectMovesFromOcrText,
  evaluatePurifiedPvpStages,
  evaluatePvpStages,
  formatPvpNickname,
  formatPvpStageLabel,
  getReachableEvolutionStages,
  hasLegacyMoveForSpecies,
  inferDualMovedFromMoves,
  isGenderSensitivePvpSpecies,
  resolveFinalEvolutionStage,
} from './pvpRanking';
import {
  TOMBSTONE_TTL_MS,
  buildPvpCandidateFromTap,
  buildPvpCandidateId,
  buildPvpExportPayload,
  buildSilphScopeCsv,
  buildSilphScopeWebExport,
  isMasterLeagueEligibleIv,
  markCandidatesSentToSilphScope,
  mergePvpCandidateLists,
  parseImportedPvpCsv,
  pruneSentPvpCandidates,
  softDeletePvpCandidate,
  upsertPvpCandidate,
} from './pvpCandidates';

test('bundled open-source species database contains all 1,025 National Dex species plus regional/size forms', () => {
  assert.ok(POKEMON_SPECIES.length >= 1100);
  const distinctDex = new Set(POKEMON_SPECIES.map((s) => s.dexNumber));
  assert.equal(distinctDex.size, 1025);

  const alolanExeggutor = findSpeciesByName('Exeggutor (Alolan)');
  assert.ok(alolanExeggutor);
  assert.equal(alolanExeggutor.baseHeight, 10.9);
  assert.equal(alolanExeggutor.baseWeight, 415.6);
  assert.equal(alolanExeggutor.xxlMaxRatio, 2);

  const superPumpkaboo = findSpeciesByName('Pumpkaboo (Super)');
  assert.ok(superPumpkaboo);
  assert.equal(superPumpkaboo.baseHeight, 0.8);
  assert.equal(superPumpkaboo.baseWeight, 15);

  const jigglypuff = findSpeciesByName('Jigglypuff');
  assert.ok(jigglypuff);
  assert.equal(jigglypuff.baseHeight, 0.5);
  assert.equal(jigglypuff.baseWeight, 5.5);
  assert.equal(jigglypuff.xxlMaxRatio, 1.75);

  const oddish = findSpeciesByName('Oddish');
  assert.ok(oddish);
  assert.equal(oddish.xxlMaxRatio, 1.55);

  const wailord = findSpeciesByName('Wailord');
  assert.ok(wailord);
  assert.equal(wailord.xxlMaxRatio, 2);
});

test('parseGameMasterSpecies deduplicates event costumes, retains regional forms, and extracts EXTENDED sizeSettings', () => {
  const sampleGm = [
    {
      templateId: 'V0039_POKEMON_JIGGLYPUFF',
      data: {
        pokemonSettings: {
          pokemonId: 'JIGGLYPUFF',
          type: 'POKEMON_TYPE_NORMAL',
          type2: 'POKEMON_TYPE_FAIRY',
          pokedexHeightM: 0.5,
          pokedexWeightKg: 5.5,
        },
      },
    },
    {
      templateId: 'EXTENDED_V0039_POKEMON_JIGGLYPUFF',
      data: {
        pokemonExtendedSettings: {
          uniqueId: 'JIGGLYPUFF',
          sizeSettings: {
            xxsLowerBound: 0.245,
            xsLowerBound: 0.25,
            mLowerBound: 0.375,
            xlLowerBound: 0.625,
            xxlLowerBound: 0.75,
            xxlUpperBound: 0.875,
          },
        },
      },
    },
    {
      templateId: 'V0025_POKEMON_PIKACHU',
      data: {
        pokemonSettings: {
          pokemonId: 'PIKACHU',
          type: 'POKEMON_TYPE_ELECTRIC',
          pokedexHeightM: 0.4,
          pokedexWeightKg: 6.0,
        },
      },
    },
    {
      templateId: 'V0025_POKEMON_PIKACHU_GOFEST_2026',
      data: {
        pokemonSettings: {
          pokemonId: 'PIKACHU',
          form: 'PIKACHU_GOFEST_2026',
          type: 'POKEMON_TYPE_ELECTRIC',
          pokedexHeightM: 0.4,
          pokedexWeightKg: 6.0,
        },
      },
    },
    {
      templateId: 'V0026_POKEMON_RAICHU',
      data: {
        pokemonSettings: {
          pokemonId: 'RAICHU',
          type: 'POKEMON_TYPE_ELECTRIC',
          pokedexHeightM: 0.8,
          pokedexWeightKg: 30.0,
        },
      },
    },
    {
      templateId: 'V0026_POKEMON_RAICHU_ALOLA',
      data: {
        pokemonSettings: {
          pokemonId: 'RAICHU',
          form: 'RAICHU_ALOLA',
          type: 'POKEMON_TYPE_ELECTRIC',
          type2: 'POKEMON_TYPE_PSYCHIC',
          pokedexHeightM: 0.7,
          pokedexWeightKg: 21.0,
        },
      },
    },
  ];

  const parsed = parseGameMasterSpecies(sampleGm);
  assert.equal(parsed.length, 4);
  assert.deepEqual(
    parsed.map((p) => p.name),
    ['Pikachu', 'Raichu', 'Raichu (Alolan)', 'Jigglypuff']
  );
  const parsedJiggly = parsed.find((p) => p.name === 'Jigglypuff');
  assert.equal(parsedJiggly?.xxlMaxRatio, 1.75);
  assert.equal(parsedJiggly?.xxlThresholdRatio, 1.5);
});

test('calculateShowcaseScore matches CalcyIV (1008) on XXL 0.79m 8.01kg 3-1-6 Jigglypuff', () => {
  const jigglyResult = calculateShowcaseScore({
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
  });

  assert.equal(jigglyResult.totalScore, 1008);
  assert.equal(jigglyResult.minScore, 1004);
  assert.equal(jigglyResult.maxScore, 1013);
  assert.equal(jigglyResult.xxlBonus, 178);

  const nick = formatShowcaseNickname(
    'Jigglypuff',
    'XXL',
    jigglyResult.totalScore,
    DEFAULT_NAMING_CONFIG
  );
  assert.equal(nick.text, 'X1008Jigglyp');
  assert.equal(nick.length, 12);
});

test('calculateShowcaseScore matches exact theoretical max standard XXL (1178) across 1.55x, 1.75x, and 2.00x classes and baseline mode', () => {
  const snorlax175 = calculateShowcaseScore({
    speciesName: 'Snorlax',
    baseHeight: 2.1,
    baseWeight: 460,
    xxlMaxRatio: 1.75,
    height: 2.1 * 1.75,
    weight: 460 * 2.25,
    sizeClass: 'XXL',
    ivAttack: 15,
    ivDefense: 15,
    ivHp: 15,
  });
  assert.equal(snorlax175.heightPoints, 800);
  assert.equal(snorlax175.weightPoints, 150);
  assert.equal(snorlax175.ivPoints, 50);
  assert.equal(snorlax175.xxlBonus, 178);
  assert.equal(snorlax175.totalScore, 1178);

  const wailord200 = calculateShowcaseScore({
    speciesName: 'Wailord',
    baseHeight: 14.5,
    baseWeight: 398,
    xxlMaxRatio: 2.0,
    height: 29.0,
    weight: 995.0,
    sizeClass: 'XXL',
    ivAttack: 15,
    ivDefense: 15,
    ivHp: 15,
  });
  assert.equal(wailord200.totalScore, 1178);

  const oddish155 = calculateShowcaseScore({
    speciesName: 'Oddish',
    baseHeight: 0.5,
    baseWeight: 5.4,
    xxlMaxRatio: 1.55,
    height: 0.5 * 1.55,
    weight: 5.4 * 2.05,
    sizeClass: 'XXL',
    ivAttack: 15,
    ivDefense: 15,
    ivHp: 15,
  });
  assert.equal(oddish155.totalScore, 1178);

  // Category Baseline Mode (comparing Wailord against a smaller category reference baseline)
  const baselineResult = calculateShowcaseScore({
    speciesName: 'Wailord',
    baseHeight: 14.5,
    baseWeight: 398,
    xxlMaxRatio: 2.0,
    height: 18.0,
    weight: 500,
    sizeClass: 'XXL',
    ivAttack: 15,
    ivDefense: 15,
    ivHp: 15,
    comparisonMode: 'baseline',
    baselineSpeciesName: 'Lapras',
    baselineHeight: 2.5,
    baselineWeight: 220,
    baselineXxlMaxRatio: 1.75,
  });
  assert.ok(baselineResult.totalScore > 3000);
});

test('formatShowcaseNickname enforces default X####Name and strips parenthetical form labels cleanly', () => {
  const snorlax = formatShowcaseNickname('Snorlax', 'XXL', 1064, DEFAULT_NAMING_CONFIG);
  assert.equal(snorlax.text, 'X1064Snorlax');
  assert.equal(snorlax.length, 12);

  const pumpkabooSuper = formatShowcaseNickname(
    'Pumpkaboo (Super)',
    'XXL',
    1022,
    DEFAULT_NAMING_CONFIG
  );
  assert.equal(pumpkabooSuper.text, 'X1022Pumpkab');
  assert.equal(pumpkabooSuper.length, 12);

  const customConfig: NamingConfig = {
    ...DEFAULT_NAMING_CONFIG,
    symbols: {
      ...DEFAULT_NAMING_CONFIG.symbols,
      XXL: '♛',
    },
  };
  const mrMime = formatShowcaseNickname('Mr. Mime', 'XXL', 1012, customConfig);
  assert.equal(mrMime.text, '♛1012MrMime');
});

test('parsePokemonScreenshotText extracts species, height, weight, XXL badge, and CP from OCR text', () => {
  const rawOcr = `
    CP 3842
    Garchomp
    212.8 kg   3.46 m  XXL
    WEIGHT     HEIGHT
  `;
  const parsed = parsePokemonScreenshotText(rawOcr, POKEMON_SPECIES, {
    detected: true,
    ivAttack: 15,
    ivDefense: 14,
    ivHp: 15,
  });

  assert.equal(parsed.speciesName, 'Garchomp');
  assert.equal(parsed.cp, 3842);
  assert.equal(parsed.height, 3.46);
  assert.equal(parsed.weight, 212.8);
  assert.equal(parsed.sizeClass, 'XXL');
  assert.equal(parsed.ivAttack, 15);
  assert.equal(parsed.ivDefense, 14);
  assert.equal(parsed.ivHp, 15);
  assert.equal(parsed.confidence, 'high');
});

test('analyzeAppraisalBarsFromImageData accurately measures 0-15 IV bars from synthetic RGBA pixel buffer', () => {
  const width = 300;
  const height = 400;
  const buf = new Uint8ClampedArray(width * height * 4);
  buf.fill(255); // white card background

  const drawBar = (yTop: number, ivVal: number) => {
    const left = 50;
    const barW = 180; // 12px per IV point
    const fillW = Math.round((ivVal / 15) * barW);
    for (let y = yTop; y < yTop + 10; y++) {
      for (let x = left; x < left + barW; x++) {
        const idx = (y * width + x) * 4;
        if (x - left < fillW) {
          if (ivVal === 15) {
            buf[idx] = 226;
            buf[idx + 1] = 85;
            buf[idx + 2] = 107;
          } else {
            buf[idx] = 238;
            buf[idx + 1] = 146;
            buf[idx + 2] = 25;
          }
        } else {
          buf[idx] = 220;
          buf[idx + 1] = 226;
          buf[idx + 2] = 234;
        }
        buf[idx + 3] = 255;
      }
    }
  };

  drawBar(220, 14);
  drawBar(260, 15);
  drawBar(300, 10);

  const res = analyzeAppraisalBarsFromImageData(buf, width, height);
  assert.equal(res.detected, true);
  assert.equal(res.ivAttack, 14);
  assert.equal(res.ivDefense, 15);
  assert.equal(res.ivHp, 10);
});

test('validateScanInput and inferSizeClassFromRatio enforce domain bounds', () => {
  const bad = validateScanInput({
    speciesName: '',
    height: 0,
    weight: -5,
    baseHeight: 2.1,
    baseWeight: 460,
    ivAttack: 16,
    ivDefense: 10,
    ivHp: 10,
  });
  assert.equal(bad.valid, false);
  assert.equal(inferSizeClassFromRatio(1.65), 'XXL');
});

test('2-step scanLinker auto-links Summary (height + weight + XXL) and Appraisal (IVs + height) in either order and rejects mismatched heights', () => {

  const initialInput = {
    speciesName: 'Snorlax',
    baseHeight: 2.1,
    baseWeight: 460,
    xxlMaxRatio: 1.75,
    height: 3.6,
    weight: 950,
    sizeClass: 'XXL' as const,
    ivAttack: 10,
    ivDefense: 10,
    ivHp: 10,
  };

  // Step 1: Summary screen (Jigglypuff 0.79m, 8.01kg, XXL, no IV bars)
  const summaryOcr = parsePokemonScreenshotText(
    'CP 418\nJigglypuff\n8.01 kg   .79 m  XXL\nWEIGHT   HEIGHT',
    POKEMON_SPECIES,
    { detected: false, ivAttack: 10, ivDefense: 10, ivHp: 10 }
  );
  assert.equal(summaryOcr.height, 0.79);
  assert.equal(summaryOcr.weight, 8.01);
  assert.equal(summaryOcr.ivVisible, false);

  const step1 = applyScannedFrameToLinker(
    INITIAL_LINKED_SCAN_STATE,
    initialInput,
    summaryOcr,
    POKEMON_SPECIES,
    { now: 1000 }
  );
  assert.equal(step1.completedFullPokemon, false);
  assert.equal(step1.nextLinkState.statusKind, 'awaiting-appraisal');
  assert.equal(step1.nextInput.speciesName, 'Jigglypuff');
  assert.equal(step1.nextInput.height, 0.79);
  assert.equal(step1.nextInput.weight, 8.01);

  // Step 2: Appraisal screen (Weight occluded by Team Leader, Height 0.79m visible + 3/1/6 IV bars)
  const appraisalOcr = parsePokemonScreenshotText(
    'CP 418\nJigglypuff\n0.79 m  XXL\nHEIGHT',
    POKEMON_SPECIES,
    { detected: true, ivAttack: 3, ivDefense: 1, ivHp: 6 }
  );
  assert.equal(appraisalOcr.weight, 0);
  assert.equal(appraisalOcr.height, 0.79);
  assert.equal(appraisalOcr.ivVisible, true);

  const step2 = applyScannedFrameToLinker(
    step1.nextLinkState,
    step1.nextInput,
    appraisalOcr,
    POKEMON_SPECIES,
    { now: 5000 }
  );
  assert.equal(step2.completedFullPokemon, true);
  assert.equal(step2.nextLinkState.isLinked, true);
  assert.equal(step2.nextLinkState.linkedHeightM, 0.79);
  assert.equal(step2.nextInput.weight, 8.01);
  assert.equal(step2.nextInput.ivAttack, 3);
  assert.equal(step2.nextInput.ivDefense, 1);
  assert.equal(step2.nextInput.ivHp, 6);
  assert.equal(calculateShowcaseScore(step2.nextInput).totalScore, 1008);

  // Reverse order: Appraisal scanned first -> Summary scanned second
  const rev1 = applyScannedFrameToLinker(
    INITIAL_LINKED_SCAN_STATE,
    initialInput,
    appraisalOcr,
    POKEMON_SPECIES,
    { now: 10000 }
  );
  assert.equal(rev1.completedFullPokemon, false);
  assert.equal(rev1.nextLinkState.statusKind, 'awaiting-summary');

  const rev2 = applyScannedFrameToLinker(
    rev1.nextLinkState,
    rev1.nextInput,
    summaryOcr,
    POKEMON_SPECIES,
    { now: 14000 }
  );
  assert.equal(rev2.completedFullPokemon, true);
  assert.equal(rev2.nextLinkState.isLinked, true);
  assert.equal(calculateShowcaseScore(rev2.nextInput).totalScore, 1008);

  // Height mismatch safety: Summary for 0.79m Jigglypuff followed by Appraisal for 3.46m Garchomp must NOT link
  const mismatchedAppraisal = parsePokemonScreenshotText(
    'CP 3842\nGarchomp\n3.46 m XXL\nHEIGHT',
    POKEMON_SPECIES,
    { detected: true, ivAttack: 15, ivDefense: 14, ivHp: 15 }
  );
  const mismatch = applyScannedFrameToLinker(
    step1.nextLinkState,
    step1.nextInput,
    mismatchedAppraisal,
    POKEMON_SPECIES,
    { now: 6000 }
  );
  assert.equal(mismatch.completedFullPokemon, false);
  assert.equal(mismatch.nextLinkState.isLinked, false);
  assert.equal(mismatch.nextLinkState.statusKind, 'awaiting-summary');
});

test('applyScannedFrameToScrollQueue tracks scrolling across multiple Pokémon, deduplicates dwell frames, and upgrades IVs in-place when appraised', () => {

  let linkState = INITIAL_LINKED_SCAN_STATE;
  let curInput: ScanInput = {
    speciesName: 'Snorlax',
    baseHeight: 2.1,
    baseWeight: 460,
    xxlMaxRatio: 1.75,
    height: 3.6,
    weight: 950,
    sizeClass: 'XXL',
    ivAttack: 10,
    ivDefense: 10,
    ivHp: 10,
  };
  let queue: ScrollQueueEntry[] = [];

  // 1. Scroll onto Jigglypuff Summary -> added immediately as #1 (estimated IVs)
  const jigglySummary = parsePokemonScreenshotText(
    'CP 418\nJigglypuff\n8.01 kg   0.79 m  XXL\nWEIGHT   HEIGHT',
    POKEMON_SPECIES,
    { detected: false, ivAttack: 10, ivDefense: 10, ivHp: 10 }
  );
  const r1 = applyScannedFrameToScrollQueue(linkState, curInput, queue, jigglySummary, POKEMON_SPECIES, {
    now: 1000,
  });
  linkState = r1.nextLinkState;
  curInput = r1.nextInput;
  queue = r1.nextQueue;
  assert.equal(queue.length, 1);
  assert.equal(queue[0].ivStatus, 'estimated');

  // 1b. Duplicate dwell frame on Jigglypuff Summary -> must NOT duplicate #1
  const r1Dup = applyScannedFrameToScrollQueue(
    linkState,
    curInput,
    queue,
    jigglySummary,
    POKEMON_SPECIES,
    { now: 1800 }
  );
  assert.equal(r1Dup.nextQueue.length, 1);

  // 2. Tap Appraise on Jigglypuff (3/1/6 IVs + 0.79m) -> upgrades #1 in-place to 'linked' (1008 pts)
  const jigglyAppraisal = parsePokemonScreenshotText(
    'CP 418\nJigglypuff\n0.79 m  XXL\nHEIGHT',
    POKEMON_SPECIES,
    { detected: true, ivAttack: 3, ivDefense: 1, ivHp: 6 }
  );
  const r2 = applyScannedFrameToScrollQueue(
    linkState,
    curInput,
    queue,
    jigglyAppraisal,
    POKEMON_SPECIES,
    { now: 3000 }
  );
  linkState = r2.nextLinkState;
  curInput = r2.nextInput;
  queue = r2.nextQueue;
  assert.equal(queue.length, 1);
  assert.equal(queue[0].ivStatus, 'linked');
  assert.equal(queue[0].score.totalScore, 1008);

  // 3. Swipe right to Snorlax Summary WITHOUT appraising -> appended as #2 (estimated IVs)
  const snorlaxSummary = parsePokemonScreenshotText(
    'CP 2941\nSnorlax\n920.5 kg   3.44 m  XXL\nWEIGHT   HEIGHT',
    POKEMON_SPECIES,
    { detected: false, ivAttack: 10, ivDefense: 10, ivHp: 10 }
  );
  const r3 = applyScannedFrameToScrollQueue(
    linkState,
    curInput,
    queue,
    snorlaxSummary,
    POKEMON_SPECIES,
    { now: 5000 }
  );
  linkState = r3.nextLinkState;
  curInput = r3.nextInput;
  queue = r3.nextQueue;
  assert.equal(queue.length, 2);
  assert.equal(queue[1].input.speciesName, 'Snorlax');
  assert.equal(queue[1].ivStatus, 'estimated');

  // 4. Swipe right to Wailord Summary + Appraisal -> #2 Snorlax stays preserved and #3 Wailord links!
  const wailordSummary = parsePokemonScreenshotText(
    'CP 1988\nWailord\n884.2 kg   26.80 m  XXL\nWEIGHT   HEIGHT',
    POKEMON_SPECIES,
    { detected: false, ivAttack: 10, ivDefense: 10, ivHp: 10 }
  );
  const r4 = applyScannedFrameToScrollQueue(
    linkState,
    curInput,
    queue,
    wailordSummary,
    POKEMON_SPECIES,
    { now: 7000 }
  );
  linkState = r4.nextLinkState;
  curInput = r4.nextInput;
  queue = r4.nextQueue;
  assert.equal(queue.length, 3);
  assert.equal(queue[2].ivStatus, 'estimated');

  const wailordAppraisal = parsePokemonScreenshotText(
    'CP 1988\nWailord\n26.80 m  XXL\nHEIGHT',
    POKEMON_SPECIES,
    { detected: true, ivAttack: 15, ivDefense: 14, ivHp: 15 }
  );
  const r5 = applyScannedFrameToScrollQueue(
    linkState,
    curInput,
    queue,
    wailordAppraisal,
    POKEMON_SPECIES,
    { now: 8500 }
  );
  queue = r5.nextQueue;
  assert.equal(queue.length, 3);
  assert.equal(queue[0].score.totalScore, 1008);
  assert.equal(queue[1].input.speciesName, 'Snorlax');
  assert.equal(queue[2].input.speciesName, 'Wailord');
  assert.equal(queue[2].ivStatus, 'linked');
});

test('buildZipArchive produces valid PKZIP v2.0 archive and native Android Kotlin overlay + auto-paste files satisfy Android 14 contracts', async () => {
  const fs = await import('node:fs');
  const path = await import('node:path');
  const zlib = await import('node:zlib');
  const { buildZipArchive, crc32Buffer } = await import('./zipBuilder');

  const sampleText = 'PokeScale Real-Time Android APK Test Payload '.repeat(25);
  const zip = buildZipArchive([
    { path: 'android/README.txt', content: sampleText },
    { path: 'tiny.txt', content: 'abc' },
  ]);

  // Verify Local File Header signature PK\x03\x04
  assert.equal(zip.readUInt32LE(0), 0x04034b50);
  const method = zip.readUInt16LE(8);
  assert.equal(method, 8); // DEFLATE on compressible text
  const expectedCrc = crc32Buffer(Buffer.from(sampleText, 'utf8'));
  assert.equal(zip.readUInt32LE(14), expectedCrc);
  const compressedSize = zip.readUInt32LE(18);
  const uncompressedSize = zip.readUInt32LE(22);
  const nameLen = zip.readUInt16LE(26);
  const compressedPayload = zip.subarray(30 + nameLen, 30 + nameLen + compressedSize);
  const inflated = zlib.inflateRawSync(compressedPayload).toString('utf8');
  assert.equal(inflated.length, uncompressedSize);
  assert.equal(inflated, sampleText);

  // Verify End of Central Directory signature PK\x05\x06 at tail
  const eocdOffset = zip.length - 22;
  assert.equal(zip.readUInt32LE(eocdOffset), 0x06054b50);
  assert.equal(zip.readUInt16LE(eocdOffset + 8), 2);

  // Verify required native Android Kotlin project & GitHub Actions workflow files exist and enforce clean ToS-safe permissions
  const root = process.cwd();
  const manifest = fs.readFileSync(
    path.join(root, 'android/app/src/main/AndroidManifest.xml'),
    'utf8'
  );
  assert.ok(manifest.includes('android.permission.SYSTEM_ALERT_WINDOW'));
  assert.ok(manifest.includes('android.permission.FOREGROUND_SERVICE_MEDIA_PROJECTION'));
  assert.ok(!manifest.includes('com.nianticlabs.pokemongo'));
  assert.ok(!manifest.includes('android.permission.BIND_ACCESSIBILITY_SERVICE'));
  assert.ok(!manifest.includes('AccessibilityService'));
  assert.ok(!manifest.includes('PokeScalePasteAccessibilityService'));
  assert.ok(!manifest.includes('android.permission.REQUEST_INSTALL_PACKAGES'));
  assert.ok(!manifest.includes('androidx.core.content.FileProvider'));
  assert.ok(!fs.existsSync(path.join(root, 'android/app/src/main/res/xml/file_paths.xml')));
  assert.ok(
    !fs.existsSync(
      path.join(root, 'android/app/src/main/res/xml/accessibility_service_config.xml')
    )
  );
  assert.ok(
    !fs.existsSync(
      path.join(
        root,
        'android/app/src/main/java/app/pokescale/scanner/paste/PokeScalePasteAccessibilityService.kt'
      )
    )
  );

  const githubUpdaterKt = fs.readFileSync(
    path.join(
      root,
      'android/app/src/github/java/app/pokescale/scanner/update/GithubApkUpdater.kt'
    ),
    'utf8'
  );
  assert.ok(githubUpdaterKt.includes('buildDirectLatestApkUrl'));
  assert.ok(githubUpdaterKt.includes('openDirectApkDownload'));
  assert.ok(githubUpdaterKt.includes('checkLatestRelease'));
  assert.ok(!githubUpdaterKt.includes('downloadReleaseApk'));
  assert.ok(!githubUpdaterKt.includes('launchPackageInstaller'));

  const githubHooksKt = fs.readFileSync(
    path.join(
      root,
      'android/app/src/github/java/app/pokescale/scanner/platform/DistributionHooks.kt'
    ),
    'utf8'
  );
  const playHooksKt = fs.readFileSync(
    path.join(
      root,
      'android/app/src/play/java/app/pokescale/scanner/platform/DistributionHooks.kt'
    ),
    'utf8'
  );
  const proUnlockStoreKt = fs.readFileSync(
    path.join(
      root,
      'android/app/src/main/java/app/pokescale/scanner/billing/ProUnlockStore.kt'
    ),
    'utf8'
  );

  const overlayKt = fs.readFileSync(
    path.join(
      root,
      'android/app/src/main/java/app/pokescale/scanner/overlay/PokeScaleOverlayService.kt'
    ),
    'utf8'
  );
  assert.ok(overlayKt.includes('FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION'));
  assert.ok(overlayKt.includes('registerCallback'));
  assert.ok(overlayKt.includes('TYPE_APPLICATION_OVERLAY'));
  assert.ok(overlayKt.includes('ClipboardManager'));
  assert.ok(overlayKt.includes('copyActiveNicknameWithFeedback'));
  assert.ok(overlayKt.includes('text = "Copy"'));
  assert.ok(!overlayKt.includes('PokeScalePasteAccessibilityService'));
  assert.ok(!overlayKt.includes('AutoPaste'));

  assert.ok(overlayKt.includes('onCapturedContentResize'));
  assert.ok(overlayKt.includes('onCapturedContentVisibilityChanged'));
  assert.ok(!overlayKt.includes('maskHud'));

  const mainActivityKt = fs.readFileSync(
    path.join(root, 'android/app/src/main/java/app/pokescale/scanner/MainActivity.kt'),
    'utf8'
  );
  assert.ok(mainActivityKt.includes('SwitchCompat'));
  assert.ok(!mainActivityKt.includes('launchPokemonGoIfInstalled'));
  assert.ok(!mainActivityKt.includes('Open Pokémon GO'));
  assert.ok(mainActivityKt.includes('Start Real-Time Floating Scanner'));
  assert.ok(!mainActivityKt.includes('Accessibility'));
  assert.ok(!mainActivityKt.includes('AutoPaste'));
  assert.ok(!mainActivityKt.includes('Auto-Paste'));

  const showcaseKt = fs.readFileSync(
    path.join(
      root,
      'android/app/src/main/java/app/pokescale/scanner/engine/ShowcaseEngine.kt'
    ),
    'utf8'
  );
  assert.ok(!showcaseKt.includes('uppercaseChar() +'));
  assert.ok(showcaseKt.includes('candyXlPhraseRegex'));
  assert.ok(!showcaseKt.includes('hasAutoPastedUniqueName'));
  assert.ok(!showcaseKt.includes('markUniqueNameAutoPasted'));
  assert.ok(!showcaseKt.includes('isAutoPasteEnabled'));
  assert.ok(!showcaseKt.includes('setAutoPasteEnabled'));
  assert.ok(showcaseKt.includes('summaryWholeMeterHeightRegex'));
  assert.ok(showcaseKt.includes('didResetForNewWeight'));
  assert.ok(showcaseKt.includes('canLinkByWeight'));

  const appGradle = fs.readFileSync(
    path.join(root, 'android/app/build.gradle.kts'),
    'utf8'
  );
  assert.ok(!appGradle.includes('tasks.named("preBuild")'));
  assert.ok(appGradle.includes('tasks.matching { it.name == "preBuild" }'));
  assert.ok(appGradle.includes('signingConfigs'));
  assert.ok(appGradle.includes('checkReleaseBuilds = false'));
  assert.ok(appGradle.includes('versionCode = autoVersionCode'));
  assert.ok(appGradle.includes('versionName = "1.4.1"'));
  assert.ok(appGradle.includes('compileSdk = 36'));
  assert.ok(appGradle.includes('targetSdk = 36'));
  assert.ok(appGradle.includes('create("github")'));
  assert.ok(appGradle.includes('create("play")'));
  assert.ok(appGradle.includes('isMinifyEnabled = true'));
  assert.ok(appGradle.includes('isShrinkResources = true'));
  assert.ok(appGradle.includes('debugSymbolLevel = "SYMBOL_TABLE"'));
  assert.ok(appGradle.includes('"githubImplementation"("com.google.mlkit:text-recognition:16.0.1")'));
  assert.ok(appGradle.includes('"playImplementation"("com.google.android.gms:play-services-mlkit-text-recognition:19.0.1")'));
  assert.ok(appGradle.includes('com.google.android.gms:play-services-auth:21.2.0'));
  assert.ok(!appGradle.includes('play-services-ads'));
  assert.ok(!appGradle.includes('billingclient'));
  assert.ok(!appGradle.includes('user-messaging-platform'));
  assert.ok(appGradle.includes('resValue("string", "default_github_repo"'));
  assert.ok(appGradle.includes('236324788978-uhd0gdang6li7j6533lefo2kb0li6ncm.apps.googleusercontent.com'));
  assert.ok(appGradle.includes('enableV2Signing = true'));
  assert.ok(appGradle.includes('enableV3Signing = true'));
  assert.ok(!appGradle.includes('signingConfigs.getByName("debug")'));
  assert.ok(showcaseKt.includes('formatIvHexSuffix'));
  assert.ok(showcaseKt.includes('return "4*"'));
  assert.ok(showcaseKt.includes('getFormVariants'));
  assert.ok(showcaseKt.includes('cycleFormOverride'));
  assert.ok(showcaseKt.includes('inferMoveTypesFromText'));
  assert.ok(showcaseKt.includes('rankBestCandidateInCandyFamily'));
  assert.ok(showcaseKt.includes('isSpeciesPlausibleForSummaryScreen'));
  assert.ok(showcaseKt.includes('isNidoranCandyToken'));
  assert.ok(showcaseKt.includes('filterFamilyByGender'));
  assert.ok(showcaseKt.includes('maleOnlyDexNumbers'));
  assert.ok(showcaseKt.includes('femaleOnlyDexNumbers'));
  assert.ok(showcaseKt.includes('megaEnergyLineRegex'));
  assert.ok(showcaseKt.includes('activeMegaSpeciesHint'));
  assert.ok(showcaseKt.includes('cand.xxlMaxRatio * 1.06'));
  assert.ok(showcaseKt.includes('caughtBannerSpeciesRegex'));
  assert.ok(showcaseKt.includes('fun classifyPowerUpStardustCandy'));
  assert.ok(showcaseKt.includes('fun isPokeScaleHudNoiseLine'));
  assert.ok(overlayKt.includes('btnFormOverride'));
  assert.ok(overlayKt.includes('cycleFormOverride'));
  assert.ok(overlayKt.includes('newlyClosedIvBars'));
  assert.ok(overlayKt.includes('detectGenderIcon'));
  // Floating overlay service NEVER renders AdMob views or UMP consent over Pokémon GO
  assert.ok(!overlayKt.includes('AdView'));
  assert.ok(!overlayKt.includes('MobileAds'));
  assert.ok(!overlayKt.includes('UserMessagingPlatform'));
  assert.ok(mainActivityKt.includes('refreshManualFormOverrideChips'));
  assert.ok(mainActivityKt.includes('switchAppendHexIvs'));
  assert.ok(mainActivityKt.includes('DistributionHooks.buildDistributionSettingsCard'));
  assert.ok(mainActivityKt.includes('DistributionHooks.attachBottomBannerIfEligible'));
  assert.ok(mainActivityKt.includes('DistributionHooks.buildMainPageSupportCard'));
  assert.ok(mainActivityKt.includes('1. View & Scan the Basics'));
  assert.ok(mainActivityKt.includes('https://pokescale-app.pages.dev/privacy'));
  assert.ok(mainActivityKt.includes('silphscopepvp.com'));
  assert.ok(mainActivityKt.includes('Independent unofficial companion utility'));
  assert.ok(!mainActivityKt.includes('performDownloadAndInstallUpdate'));
  assert.ok(!mainActivityKt.includes('shouldRunStartupAutoCheck'));
  assert.ok(mainActivityKt.includes('tabBtnSettings'));
  assert.ok(mainActivityKt.includes('AutoCompleteTextView'));
  assert.ok(mainActivityKt.includes('recalculateManualWhatIf'));
  assert.ok(!mainActivityKt.includes('prefs = prefs'));
  assert.ok(mainActivityKt.includes('config = prefs'));

  assert.ok(githubHooksKt.includes('GithubApkUpdater.checkLatestRelease'));
  assert.ok(githubHooksKt.includes('GithubApkUpdater.openDirectApkDownload'));
  assert.ok(githubHooksKt.includes('GithubApkUpdater.buildDirectLatestApkUrl'));
  assert.ok(githubHooksKt.includes('buildMainPageSupportCard'));
  assert.ok(!githubHooksKt.includes('AdView'));
  assert.ok(!githubHooksKt.includes('BillingClient'));
  assert.ok(!githubHooksKt.includes('UserMessagingPlatform'));
  assert.ok(!playHooksKt.includes('BillingClient'));
  assert.ok(playHooksKt.includes('buildMainPageSupportCard'));
  assert.ok(!playHooksKt.includes('AdView'));
  assert.ok(!playHooksKt.includes('MobileAds'));
  assert.ok(!playHooksKt.includes('UserMessagingPlatform'));
  assert.ok(playHooksKt.includes('PokeScale (Google Play Edition)'));
  assert.ok(!playHooksKt.includes('"remove_ads_pro"'));
  assert.ok(proUnlockStoreKt.includes('KEY_AD_FREE_UNLOCKED = "pro_ad_free_unlocked"'));

  // Verify every named argument passed to ShowcaseEngine.formatShowcaseNickname(...) across all .kt files
  const declaredFormatNickParams = new Set([
    'speciesName',
    'sizeClass',
    'totalScore',
    'config',
    'ivAttack',
    'ivDefense',
    'ivHp',
    'includeHexIvs',
    'forceIncludeSize',
    'ivsOnly',
    'dualMoved',
    'legacyMove',
    'isShadow',
    'isPurified',
  ]);
  for (const ktSource of [mainActivityKt, showcaseKt, overlayKt, githubUpdaterKt, githubHooksKt, playHooksKt]) {
    for (const callMatch of ktSource.matchAll(/ShowcaseEngine\.formatShowcaseNickname\(([\s\S]*?)\)/g)) {
      const body = callMatch[1];
      for (const namedArg of body.matchAll(/^\s*([A-Za-z_][A-Za-z0-9_]*)\s*=/gm)) {
        assert.ok(
          declaredFormatNickParams.has(namedArg[1]),
          `Unknown Kotlin named argument "${namedArg[1]}" in ShowcaseEngine.formatShowcaseNickname(...)`
        );
      }
    }
  }

  const workflow = fs.readFileSync(
    path.join(root, '.github/workflows/build-android-apk.yml'),
    'utf8'
  );
  assert.ok(workflow.includes('assembleGithubRelease'));
  assert.ok(workflow.includes('bundlePlayRelease'));
  assert.ok(workflow.includes('contents: write'));
  assert.ok(workflow.includes('github.repository_owner'));
  assert.ok(!workflow.includes('github.repository_id'));
  assert.ok(workflow.includes('POKE_VERSION_CODE'));
  assert.ok(workflow.includes('POKE_GITHUB_REPO'));
  assert.ok(workflow.includes('apksigner'));
  assert.ok(workflow.includes('SIGNING_SEED'));
  assert.ok(workflow.includes('PokeScale.apk'));
  assert.ok(workflow.includes('PokeScale-PlayStore-AAB'));
  assert.ok(workflow.includes('v1.4.1'));
  assert.ok(workflow.includes('actions/setup-java@v5'));
  assert.ok(workflow.includes('platforms;android-36'));
  assert.ok(workflow.includes('speciesSeed.json'));
  assert.ok(workflow.includes('mapping.txt'));
  assert.ok(workflow.includes('PokeScale-PlayStore-mapping-v1.4.1-b'));

  const playManifestXml = fs.readFileSync(
    path.join(root, 'android/app/src/play/AndroidManifest.xml'),
    'utf8'
  );
  assert.ok(playManifestXml.includes('com.google.mlkit.vision.DEPENDENCIES'));
  assert.ok(playManifestXml.includes('android:value="ocr"'));

  const proguardRules = fs.readFileSync(
    path.join(root, 'android/app/proguard-rules.pro'),
    'utf8'
  );
  assert.ok(proguardRules.includes('SourceFile,LineNumberTable'));
  assert.ok(proguardRules.includes('MainActivity$PokeScaleJsBridge'));

  const barScannerKt = fs.readFileSync(
    path.join(
      root,
      'android/app/src/main/java/app/pokescale/scanner/engine/AppraisalBarScanner.kt'
    ),
    'utf8'
  );
  assert.ok(barScannerKt.includes('0.525'));
  assert.ok(barScannerKt.includes('coerceIn(1, 14)'));
  assert.ok(barScannerKt.includes('(r - g) >= 48'));
  assert.ok(barScannerKt.includes('fun detectGenderIcon'));
  assert.ok(barScannerKt.includes('enum class PokemonGender'));
  assert.ok(showcaseKt.includes('TALLEST|SHORTEST'));
  assert.ok(showcaseKt.includes('pendingAppraisal'));
  assert.ok(!showcaseKt.includes('baseH * 1.55'));

  // PvP Great & Ultra League Concept 2 semi-transparent HUD + PvpRankingEngine + PvP Naming Convention Kotlin contracts
  const pvpEngineKt = fs.readFileSync(
    path.join(
      root,
      'android/app/src/main/java/app/pokescale/scanner/engine/PvpRankingEngine.kt'
    ),
    'utf8'
  );
  assert.ok(pvpEngineKt.includes('GREAT_LEAGUE_CAP = 1500'));
  assert.ok(pvpEngineKt.includes('ULTRA_LEAGUE_CAP = 2500'));
  assert.ok(pvpEngineKt.includes('fun evaluatePvpStages'));
  assert.ok(pvpEngineKt.includes('fun formatPvpNickname'));
  assert.ok(pvpEngineKt.includes('fun detectMovesFromOcrText'));
  assert.ok(showcaseKt.includes('baseAttack'));
  assert.ok(showcaseKt.includes('baseDefense'));
  assert.ok(showcaseKt.includes('baseStamina'));
  assert.ok(showcaseKt.includes('PvpRankingEngine.detectMovesFromOcrText'));
  assert.ok(showcaseKt.includes('pvpGreatPrefix'));
  assert.ok(showcaseKt.includes('pvpDefaultXxlCombo'));
  assert.ok(mainActivityKt.includes('buildPvpNamingCard'));
  assert.ok(mainActivityKt.includes('tvPvpNamingPreview'));
  assert.ok(mainActivityKt.includes('manualThreeColRow'));
  assert.ok(mainActivityKt.includes('manualGreatCol'));
  assert.ok(mainActivityKt.includes('manualUltraCol'));
  assert.ok(mainActivityKt.includes('manualIvCol'));
  assert.ok(!mainActivityKt.includes('manualTwoColRow'));
  assert.ok(overlayKt.includes('Color.argb(alpha, 13, 19, 33)'));
  assert.ok(overlayKt.includes('btnStatsToggle'));
  assert.ok(overlayKt.includes('pvpDrawerContainer'));
  assert.ok(overlayKt.includes('pvpThreeColumnRow'));
  assert.ok(overlayKt.includes('pvpGreatColumn'));
  assert.ok(overlayKt.includes('pvpUltraColumn'));
  assert.ok(overlayKt.includes('pvpIvColumn'));
  assert.ok(!overlayKt.includes('pvpTwoColumnRow'));
  assert.ok(overlayKt.includes('SelectedHudOption'));
  assert.ok(overlayKt.includes('selectManualOptionAndCopy'));
  assert.ok(overlayKt.includes('lastAutoCopiedDefaultNickname'));
  assert.ok(!overlayKt.includes('pvpStripScroll'));
  assert.ok(showcaseKt.includes('fun shouldPrependSizeInfo'));
  assert.ok(showcaseKt.includes('fun shouldShowShowcaseScore'));
  assert.ok(showcaseKt.includes('xxsScoreDigits'));
  assert.ok(showcaseKt.includes('fun digitsFor'));
  assert.ok(mainActivityKt.includes('etXxlPrefix'));
  assert.ok(mainActivityKt.includes('etXxsPrefix'));
  assert.ok(mainActivityKt.includes('xxsDigitsChipViews'));
  assert.ok(overlayKt.includes('refreshPvpConceptBViews'));
  assert.ok(overlayKt.includes('PvpRankingEngine'));

  // PvP Candidate Store, Google Drive (drive.file) Sync, Shadow/Purified/Lucky, ML >93%, and SilphScope Export Kotlin contracts
  const pvpStoreKt = fs.readFileSync(
    path.join(root, 'android/app/src/main/java/app/pokescale/scanner/pvp/PvpCandidateStore.kt'),
    'utf8'
  );
  const driveSyncKt = fs.readFileSync(
    path.join(root, 'android/app/src/main/java/app/pokescale/scanner/sync/GoogleDrivePvpSync.kt'),
    'utf8'
  );
  assert.ok(pvpEngineKt.includes('MASTER_LEAGUE_CAP = 10000'));
  assert.ok(pvpEngineKt.includes('fun calculateMasterLeagueCandidate'));
  assert.ok(pvpEngineKt.includes('detectedMoveNames'));
  assert.ok(pvpStoreKt.includes('SCHEMA_VERSION = "pokescale_pvp_v1"'));
  assert.ok(pvpStoreKt.includes('MASTER_LEAGUE_IV_TOTAL_MIN = 42'));
  assert.ok(pvpStoreKt.includes('silphscope://ivlab?p='));
  assert.ok(pvpStoreKt.includes('EXTRA_POKESCALE_PVP_JSON = "pokescale_pvp_json"'));
  assert.ok(pvpStoreKt.includes('https://silphscopepvp.com/?view=ivlab#import='));
  assert.ok(pvpStoreKt.includes('com.silphscopepvp.app'));
  assert.ok(pvpStoreKt.includes('parseImportedPvpCsv'));
  assert.ok(driveSyncKt.includes('https://www.googleapis.com/auth/drive.file'));
  assert.ok(driveSyncKt.includes('PokeScale_PvP_Scans_v1.json'));
  assert.ok(driveSyncKt.includes('Identity.getAuthorizationClient'));
  assert.ok(driveSyncKt.includes('AuthorizationRequest.builder()'));
  assert.ok(driveSyncKt.includes('com.googleusercontent.apps.$prefix:/oauth2redirect'));
  assert.ok(driveSyncKt.includes('drive/v3/about?fields=user(emailAddress,displayName)'));
  assert.ok(driveSyncKt.includes('namingConfig'));
  assert.ok(driveSyncKt.includes('namingConfigUpdatedAtMs'));
  assert.ok(showcaseKt.includes('fun serializeNamingPreferencesToJsonObject'));
  assert.ok(showcaseKt.includes('fun loadNamingPreferencesUpdatedAtMs'));
  assert.ok(
    driveSyncKt.includes('236324788978-uhd0gdang6li7j6533lefo2kb0li6ncm.apps.googleusercontent.com')
  );
  const webDriveSyncTs = fs.readFileSync(
    path.join(root, 'src/utils/googleDriveSync.ts'),
    'utf8'
  );
  assert.ok(
    webDriveSyncTs.includes(
      '236324788978-l7u676kn9nnmf8jvi27jfcfo2b23vpq7.apps.googleusercontent.com'
    )
  );
  assert.ok(
    webDriveSyncTs.includes('drive/v3/about?fields=user(emailAddress,displayName)')
  );
  assert.ok(!webDriveSyncTs.includes('GOCSPX-'));
  assert.ok(!driveSyncKt.includes('GOCSPX-'));
  assert.ok(manifest.includes('com.silphscopepvp.app'));
  assert.ok(manifest.includes('oauth2redirect'));
  assert.ok(
    manifest.includes(
      'com.googleusercontent.apps.236324788978-uhd0gdang6li7j6533lefo2kb0li6ncm'
    )
  );
  assert.ok(overlayKt.includes('btnToggleShadow'));
  assert.ok(overlayKt.includes('btnTogglePurified'));
  assert.ok(overlayKt.includes('btnToggleLucky'));
  assert.ok(overlayKt.includes('PvpCandidateStore.upsert'));
  assert.ok(mainActivityKt.includes('tabBtnPvpScans'));
  assert.ok(mainActivityKt.includes('StartIntentSenderForResult'));
  assert.ok(mainActivityKt.includes('startNativeDriveAuthorization'));
  assert.ok(mainActivityKt.includes('openCsvImportDialog'));
  assert.ok(mainActivityKt.includes('makeSubtleLinkText'));
  assert.ok(mainActivityKt.includes('https://silphscopepvp.com/?view=ivlab'));

  const appTsx = fs.readFileSync(path.join(root, 'src/App.tsx'), 'utf8');
  const pvpPanelTsx = fs.readFileSync(
    path.join(root, 'src/components/PvpScansPanel.tsx'),
    'utf8'
  );
  assert.ok(appTsx.includes('pvp-header-silphscope-link'));
  assert.ok(appTsx.includes('https://silphscopepvp.com'));
  assert.ok(pvpPanelTsx.includes('silphscope-companion-link'));
  assert.ok(pvpPanelTsx.includes('silphscope-ivlab-link'));
  assert.ok(pvpPanelTsx.includes('pvp-banner-silphscope-link'));
  assert.ok(pvpPanelTsx.includes('pvp-empty-silphscope-link'));
  assert.ok(pvpPanelTsx.includes('https://silphscopepvp.com/?view=ivlab'));
});

test('parsePokemonScreenshotText handles CP thousands commas, adjacent 0.79mXXL badge, CANDY XL exclusion, and evolved species over base CANDY', () => {
  const mukScreen = `
    CP 2,415
    Muk
    48.20 kg   1.92mXXL
    WEIGHT     HEIGHT
    GRIMER CANDY   GRIMER CANDY XL
  `;
  const parsedMuk = parsePokemonScreenshotText(mukScreen, POKEMON_SPECIES);
  assert.equal(parsedMuk.speciesName, 'Muk');
  assert.equal(parsedMuk.cp, 2415);
  assert.equal(parsedMuk.height, 1.92);
  assert.equal(parsedMuk.weight, 48.2);
  assert.equal(parsedMuk.sizeClass, 'XXL');

  // Normal-sized Pokémon with "CANDY XL" on screen must NOT be misclassified as XL
  const normalPika = `
    CP 612
    Pikachu
    6.0 kg   0.40 m
    WEIGHT   HEIGHT
    PIKACHU CANDY   CANDY XL
  `;
  const parsedPika = parsePokemonScreenshotText(normalPika, POKEMON_SPECIES);
  assert.equal(parsedPika.speciesName, 'Pikachu');
  assert.equal(parsedPika.sizeClass, 'Normal');
});

test('Appraisal masks out right-side clipped partial height (0.46m -> 46m) and links via Weight + CP to produce 1116 pts (X1116Rowlet)', () => {
  const baseInput: ScanInput = {
    speciesName: 'Snorlax',
    baseHeight: 2.1,
    baseWeight: 460,
    xxlMaxRatio: 1.75,
    height: 3.6,
    weight: 950,
    sizeClass: 'XXL',
    ivAttack: 10,
    ivDefense: 10,
    ivHp: 10,
  };

  // Step 1: Summary screen from phone screenshot (CP881 Rowlet, 2.05kg, 0.46m XXL -> 1103 pts Est IVs)
  const rowletSummary = parsePokemonScreenshotText(
    `CP881
     Rowlet
     134 / 134 HP
     2.05kg   XXL 0.46m
     WEIGHT   GRASS / FLYING   HEIGHT
     8,459,979 STARDUST   3,662 ROWLET CANDY   906 ROWLET CANDY XL`,
    POKEMON_SPECIES,
    { detected: false, ivAttack: 10, ivDefense: 10, ivHp: 10 }
  );
  assert.equal(rowletSummary.speciesName, 'Rowlet');
  assert.equal(rowletSummary.cp, 881);
  assert.equal(rowletSummary.weight, 2.05);
  assert.equal(rowletSummary.height, 0.46);
  assert.equal(rowletSummary.sizeClass, 'XXL');

  const s1 = applyScannedFrameToLinker(
    INITIAL_LINKED_SCAN_STATE,
    baseInput,
    rowletSummary,
    POKEMON_SPECIES,
    { now: 1000 }
  );
  assert.equal(calculateShowcaseScore(s1.nextInput).totalScore, 1103);

  // Transition: Spark Appraisal intro dialogue clips "0.46m" -> "46m" and "HEIGHT" -> "GHT"
  const sparkIntro = parsePokemonScreenshotText(
    `CP881
     Rowlet
     2.05kg   XXL 46m
     WEIGHT   GRASS / FL   GHT
     Hey, Trainer! You want me to check out your Rowlet? It's massive!`,
    POKEMON_SPECIES,
    { detected: false, ivAttack: 10, ivDefense: 10, ivHp: 10 }
  );
  assert.equal(sparkIntro.height, 0); // Clipped "46m" MUST be masked out!
  assert.equal(sparkIntro.weight, 2.05);
  assert.equal(sparkIntro.cp, 881);

  const sIntro = applyScannedFrameToLinker(
    s1.nextLinkState,
    s1.nextInput,
    sparkIntro,
    POKEMON_SPECIES,
    { now: 2000 }
  );
  assert.equal(sIntro.nextInput.height, 0.46); // Preserves 0.46m!
  assert.equal(calculateShowcaseScore(sIntro.nextInput).totalScore, 1103);

  // Step 2: Appraisal IV bars (12/15/15) while Spark still clips "46m", with 2.05kg & CP881 visible
  const sparkIvBars = parsePokemonScreenshotText(
    `CP881
     Rowlet
     2.05kg   XXL 46m
     WEIGHT   GHT
     ATTACK
     DEFENSE
     HP`,
    POKEMON_SPECIES,
    { detected: true, ivAttack: 12, ivDefense: 15, ivHp: 15 }
  );
  assert.equal(sparkIvBars.height, 0); // Masked out!
  assert.equal(sparkIvBars.weight, 2.05);
  assert.equal(sparkIvBars.cp, 881);

  const s2 = applyScannedFrameToLinker(
    sIntro.nextLinkState,
    sIntro.nextInput,
    sparkIvBars,
    POKEMON_SPECIES,
    { now: 3500 }
  );
  assert.equal(s2.completedFullPokemon, true);
  assert.equal(s2.nextInput.height, 0.46);
  assert.equal(s2.nextInput.weight, 2.05);
  assert.equal(s2.nextInput.ivAttack, 12);
  assert.equal(s2.nextInput.ivDefense, 15);
  assert.equal(s2.nextInput.ivHp, 15);

  const linkedScore = calculateShowcaseScore(s2.nextInput);
  assert.equal(linkedScore.totalScore, 1116);
  const linkedNick = formatShowcaseNickname(
    s2.nextInput.speciesName,
    s2.nextInput.sizeClass,
    linkedScore.totalScore,
    DEFAULT_NAMING_CONFIG
  );
  assert.equal(linkedNick.text, 'X1116Rowlet');
});

test('Taller Pokémon: ignores sprite-occluded CP mismatches, resolves whole-meter tall regional forms, and resets cached scans immediately on new weight', () => {
  const baseInput: ScanInput = {
    speciesName: 'Snorlax',
    baseHeight: 2.1,
    baseWeight: 460,
    xxlMaxRatio: 1.75,
    height: 3.6,
    weight: 950,
    sizeClass: 'XXL',
    ivAttack: 10,
    ivDefense: 10,
    ivHp: 10,
  };

  // 1. Tall Pokémon Summary: Alolan Exeggutor ("Exeggutor" on screen, 18m whole-meter height, 720.4kg)
  //    Sprite neck blocks top CP arc ("CP 84" partial read instead of "CP 2984")
  const tallSummary = parsePokemonScreenshotText(
    `CP 84
     Exeggutor
     720.4kg   XXL 18m
     WEIGHT   GRASS / DRAGON   HEIGHT
     GYMS & RAIDS   TRAINER BATTLES`,
    POKEMON_SPECIES,
    { detected: false, ivAttack: 10, ivDefense: 10, ivHp: 10 }
  );
  assert.equal(tallSummary.speciesName, 'Exeggutor (Alolan)');
  assert.equal(tallSummary.height, 18);
  assert.equal(tallSummary.weight, 720.4);
  assert.equal(tallSummary.sizeClass, 'XXL');

  const step1 = applyScannedFrameToLinker(
    INITIAL_LINKED_SCAN_STATE,
    baseInput,
    tallSummary,
    POKEMON_SPECIES,
    { now: 1000 }
  );
  assert.equal(step1.nextInput.speciesName, 'Exeggutor (Alolan)');
  assert.equal(step1.nextInput.height, 18);
  assert.equal(step1.nextInput.weight, 720.4);

  // 2. Tall Pokémon Appraisal: camera shifts so CP reads "CP 2984" (differs from "CP 84"!),
  //    Spark clips right-side "18m" -> "8m" and "HEIGHT" -> "GHT", while 720.4kg & 15/14/15 IVs are read.
  const tallAppraisal = parsePokemonScreenshotText(
    `CP 2984
     Exeggutor
     720.4kg   XXL 8m
     WEIGHT   GHT
     ATTACK
     DEFENSE
     HP`,
    POKEMON_SPECIES,
    { detected: true, ivAttack: 15, ivDefense: 14, ivHp: 15 }
  );
  assert.equal(tallAppraisal.height, 0); // Clipped "8m" masked out on Appraisal!
  assert.equal(tallAppraisal.weight, 720.4);

  const step2 = applyScannedFrameToLinker(
    step1.nextLinkState,
    step1.nextInput,
    tallAppraisal,
    POKEMON_SPECIES,
    { now: 2500 }
  );
  // Must link cleanly via 720.4kg weight even though CP differed (84 vs 2984)!
  assert.equal(step2.completedFullPokemon, true);
  assert.equal(step2.nextLinkState.isLinked, true);
  assert.equal(step2.nextInput.height, 18);
  assert.equal(step2.nextInput.weight, 720.4);
  assert.equal(step2.nextInput.ivAttack, 15);
  assert.equal(step2.nextInput.ivDefense, 14);
  assert.equal(step2.nextInput.ivHp, 15);

  // 3. Swipe to next tall Pokémon (Onix, 318.5kg): mid-swipe frame sees new weight BEFORE height settles.
  //    Must immediately discard ALL cached previous scan state (no stale 18m height or 15/14/15 IVs)!
  const midSwipeNewWeight = parsePokemonScreenshotText(
    `Onix
     318.5kg
     WEIGHT`,
    POKEMON_SPECIES,
    { detected: false, ivAttack: 10, ivDefense: 10, ivHp: 10 }
  );
  const resetFrame = applyScannedFrameToLinker(
    step2.nextLinkState,
    step2.nextInput,
    midSwipeNewWeight,
    POKEMON_SPECIES,
    { now: 4000 }
  );
  assert.equal(resetFrame.didResetForNewWeight, true);
  assert.equal(resetFrame.nextLinkState.summaryStep, null);
  assert.equal(resetFrame.nextLinkState.appraisalStep, null);
  assert.equal(resetFrame.nextLinkState.isLinked, false);
  assert.equal(resetFrame.nextInput.height, 0);
  assert.equal(resetFrame.nextInput.weight, 318.5);
  assert.equal(resetFrame.nextInput.ivAttack, 10);
  assert.equal(resetFrame.nextInput.ivDefense, 10);
  assert.equal(resetFrame.nextInput.ivHp, 10);

  // 4. Settled Onix Summary frame (15.42m, 318.5kg, XXL) gets a 100% fresh scan!
  const onixSummary = parsePokemonScreenshotText(
    `CP 112
     Onix
     318.5kg   15.42m XXL
     WEIGHT   ROCK / GROUND   HEIGHT
     GYMS & RAIDS   TRAINER BATTLES`,
    POKEMON_SPECIES,
    { detected: false, ivAttack: 10, ivDefense: 10, ivHp: 10 }
  );
  const freshOnix = applyScannedFrameToLinker(
    resetFrame.nextLinkState,
    resetFrame.nextInput,
    onixSummary,
    POKEMON_SPECIES,
    { now: 4500 }
  );
  assert.equal(freshOnix.nextInput.speciesName, 'Onix');
  assert.equal(freshOnix.nextInput.height, 15.42);
  assert.equal(freshOnix.nextInput.weight, 318.5);
  assert.equal(freshOnix.nextInput.ivAttack, 10);
  assert.equal(freshOnix.nextLinkState.statusKind, 'awaiting-appraisal');
});

test('Real phone pixel IV bar regression: reads 12/15/15 on Toxicroak screenshot (1080p & 768p) and 15/15/13 on Alolan Exeggutor without Team Leader color bleed', async () => {
  const fs = await import('node:fs');
  const path = await import('node:path');
  const zlib = await import('node:zlib');

  const decodePng = (
    filePath: string
  ): { width: number; height: number; rgba: Uint8ClampedArray } => {
    const buf = fs.readFileSync(filePath);
    let pos = 8;
    let width = 0;
    let height = 0;
    let colorType = 0;
    const idats: Buffer[] = [];
    while (pos < buf.length) {
      const len = buf.readUInt32BE(pos);
      const type = buf.toString('ascii', pos + 4, pos + 8);
      const chunk = buf.subarray(pos + 8, pos + 8 + len);
      if (type === 'IHDR') {
        width = chunk.readUInt32BE(0);
        height = chunk.readUInt32BE(4);
        colorType = chunk[9];
      } else if (type === 'IDAT') {
        idats.push(chunk);
      } else if (type === 'IEND') {
        break;
      }
      pos += 12 + len;
    }
    const raw = zlib.inflateSync(Buffer.concat(idats));
    const bpp = colorType === 6 ? 4 : 3;
    const stride = width * bpp;
    const rgba = new Uint8ClampedArray(width * height * 4);
    let inOff = 0;
    const prevRow = new Uint8Array(stride);
    const curRow = new Uint8Array(stride);
    const paeth = (a: number, b: number, c: number) => {
      const p = a + b - c;
      const pa = Math.abs(p - a);
      const pb = Math.abs(p - b);
      const pc = Math.abs(p - c);
      return pa <= pb && pa <= pc ? a : pb <= pc ? b : c;
    };
    for (let y = 0; y < height; y++) {
      const filter = raw[inOff++];
      for (let i = 0; i < stride; i++) {
        const x = raw[inOff++];
        const a = i >= bpp ? curRow[i - bpp] : 0;
        const b = prevRow[i];
        const c = i >= bpp ? prevRow[i - bpp] : 0;
        const recon =
          filter === 1
            ? a
            : filter === 2
            ? b
            : filter === 3
            ? (a + b) >> 1
            : filter === 4
            ? paeth(a, b, c)
            : 0;
        curRow[i] = (x + recon) & 0xff;
      }
      prevRow.set(curRow);
      for (let x = 0; x < width; x++) {
        const o = (y * width + x) * 4;
        rgba[o] = curRow[x * bpp];
        rgba[o + 1] = curRow[x * bpp + 1];
        rgba[o + 2] = curRow[x * bpp + 2];
        rgba[o + 3] = 255;
      }
    }
    return { width, height, rgba };
  };

  const resizeBilinear = (
    src: { width: number; height: number; rgba: Uint8ClampedArray },
    dstW: number,
    dstH: number
  ) => {
    const dst = new Uint8ClampedArray(dstW * dstH * 4);
    for (let y = 0; y < dstH; y++) {
      const sy = (y + 0.5) * (src.height / dstH) - 0.5;
      const y0 = Math.max(0, Math.floor(sy));
      const y1 = Math.min(src.height - 1, y0 + 1);
      const wy = sy - y0;
      for (let x = 0; x < dstW; x++) {
        const sx = (x + 0.5) * (src.width / dstW) - 0.5;
        const x0 = Math.max(0, Math.floor(sx));
        const x1 = Math.min(src.width - 1, x0 + 1);
        const wx = sx - x0;
        const o = (y * dstW + x) * 4;
        for (let c = 0; c < 3; c++) {
          const v00 = src.rgba[(y0 * src.width + x0) * 4 + c];
          const v01 = src.rgba[(y0 * src.width + x1) * 4 + c];
          const v10 = src.rgba[(y1 * src.width + x0) * 4 + c];
          const v11 = src.rgba[(y1 * src.width + x1) * 4 + c];
          dst[o + c] = Math.round(
            (v00 * (1 - wx) + v01 * wx) * (1 - wy) + (v10 * (1 - wx) + v11 * wx) * wy
          );
        }
        dst[o + 3] = 255;
      }
    }
    return { width: dstW, height: dstH, rgba: dst };
  };

  const toxPath = path.join(
    process.cwd(),
    'public/assets/aistudio/Screenshot_20261204-204056_4fc62bb8.png'
  );
  const tox1080 = decodePng(toxPath);
  const tox1080Res = analyzeAppraisalBarsFromImageData(tox1080.rgba, tox1080.width, tox1080.height);
  assert.deepEqual(tox1080Res, { detected: true, ivAttack: 12, ivDefense: 15, ivHp: 15 });

  // Verify downscaled 768x1664 MediaProjection resolution matches 12/15/15 identically
  const tox768 = resizeBilinear(tox1080, 768, 1664);
  const tox768Res = analyzeAppraisalBarsFromImageData(tox768.rgba, tox768.width, tox768.height);
  assert.deepEqual(tox768Res, { detected: true, ivAttack: 12, ivDefense: 15, ivHp: 15 });

  // Construct Alolan Exeggutor 15/15/13 on real 1080x2342 card with Spark's bright orange hoodie at x >= 554
  const exeggRgba = new Uint8ClampedArray(tox1080.rgba);
  for (let dy = 0; dy < 24; dy++) {
    for (let x = 120; x <= 510; x++) {
      const src = ((1902 + dy) * 1080 + x) * 4;
      const dst = ((1803 + dy) * 1080 + x) * 4;
      exeggRgba[dst] = tox1080.rgba[src];
      exeggRgba[dst + 1] = tox1080.rgba[src + 1];
      exeggRgba[dst + 2] = tox1080.rgba[src + 2];
    }
    for (let x = 128; x <= 502; x++) {
      const dst = ((2002 + Math.min(dy, 20)) * 1080 + x) * 4;
      if ((x >= 250 && x <= 253) || (x >= 375 && x <= 378)) {
        exeggRgba[dst] = 255;
        exeggRgba[dst + 1] = 255;
        exeggRgba[dst + 2] = 255;
      } else if (x <= 452) {
        exeggRgba[dst] = 242;
        exeggRgba[dst + 1] = 166;
        exeggRgba[dst + 2] = 75;
      } else {
        exeggRgba[dst] = 226;
        exeggRgba[dst + 1] = 226;
        exeggRgba[dst + 2] = 224;
      }
    }
    for (let x = 554; x <= 900; x++) {
      const dst = ((2002 + Math.min(dy, 20)) * 1080 + x) * 4;
      exeggRgba[dst] = 242;
      exeggRgba[dst + 1] = 166;
      exeggRgba[dst + 2] = 75;
    }
  }
  const exegg1080Res = analyzeAppraisalBarsFromImageData(exeggRgba, 1080, 2342);
  assert.deepEqual(exegg1080Res, { detected: true, ivAttack: 15, ivDefense: 15, ivHp: 13 });

  const exegg768 = resizeBilinear({ width: 1080, height: 2342, rgba: exeggRgba }, 768, 1664);
  const exegg768Res = analyzeAppraisalBarsFromImageData(exegg768.rgba, exegg768.width, exegg768.height);
  assert.deepEqual(exegg768Res, { detected: true, ivAttack: 15, ivDefense: 15, ivHp: 13 });

  // Verify Alolan Exeggutor (20.13m, 718.69kg, XXL, 15/15/13) scores 1068 pts (X1068Exeggut), not 1070
  const exeggSummary = parsePokemonScreenshotText(
    `CP 2  2
     Exeggutor
     718.69kg   XXL 20.13m
     WEIGHT   GRASS / DRAGON   HEIGHT
     POWER UP`,
    POKEMON_SPECIES
  );
  assert.equal(exeggSummary.speciesName, 'Exeggutor (Alolan)');
  const exeggStep1 = applyScannedFrameToLinker(
    INITIAL_LINKED_SCAN_STATE,
    {
      speciesName: 'Snorlax',
      baseHeight: 2.1,
      baseWeight: 460,
      xxlMaxRatio: 1.75,
      height: 3.6,
      weight: 950,
      sizeClass: 'XXL',
      ivAttack: 10,
      ivDefense: 10,
      ivHp: 10,
    },
    exeggSummary,
    POKEMON_SPECIES,
    { now: 1000 }
  );
  const exeggAppraisal = parsePokemonScreenshotText(
    `CP 2  2
     Exeggutor
     718.69kg   XXL m
     WEIGHT   GRASS / DRA
     Attack
     Defense
     HP
     This Exeggutor was caught on 12/1/2026 around Denver, Colorado, United States.`,
    POKEMON_SPECIES,
    exegg1080Res
  );
  const exeggStep2 = applyScannedFrameToLinker(
    exeggStep1.nextLinkState,
    exeggStep1.nextInput,
    exeggAppraisal,
    POKEMON_SPECIES,
    { now: 2000 }
  );
  assert.equal(exeggStep2.completedFullPokemon, true);
  assert.equal(exeggStep2.nextInput.ivHp, 13);
  assert.equal(calculateShowcaseScore(exeggStep2.nextInput).totalScore, 1068);
});

test('Toxicroak TALLEST record label + Appraisal-first swipe never fabricates a second score and links via 57.43kg weight to 1105 pts (X1105Toxicro)', () => {
  const initialInput: ScanInput = {
    speciesName: 'Snorlax',
    baseHeight: 2.1,
    baseWeight: 460,
    xxlMaxRatio: 1.75,
    height: 3.6,
    weight: 950,
    sizeClass: 'XXL',
    ivAttack: 10,
    ivDefense: 10,
    ivHp: 10,
  };

  // 1. Trainer swipes onto Toxicroak while Appraisal is open (57.43kg, 12/15/15 IV bars, height occluded)
  const toxAppraisal = parsePokemonScreenshotText(
    `Toxicroak
     LUCKY POKÉMON
     57.43kg   XXL 98m
     WEIGHT
     Attack
     Defense
     HP
     caught on 9/15/2024 around United States.`,
    POKEMON_SPECIES,
    { detected: true, ivAttack: 12, ivDefense: 15, ivHp: 15 }
  );
  assert.equal(toxAppraisal.speciesName, 'Toxicroak');
  assert.equal(toxAppraisal.height, 0); // Clipped "98m" masked on Appraisal!
  assert.equal(toxAppraisal.weight, 57.43);

  let queue: ScrollQueueEntry[] = [];
  const appFirst = applyScannedFrameToScrollQueue(
    INITIAL_LINKED_SCAN_STATE,
    initialInput,
    queue,
    toxAppraisal,
    POKEMON_SPECIES,
    { now: 1000 }
  );
  // Must NOT fabricate a fake height or add a bogus 945-pt Normal Toxicroak entry!
  assert.equal(appFirst.nextInput.height, 0);
  assert.equal(appFirst.nextQueue.length, 0);
  assert.equal(appFirst.nextLinkState.statusKind, 'awaiting-summary');

  // 2. Trainer closes Appraisal onto Toxicroak Summary (with gold "TALLEST" record label instead of "HEIGHT"!)
  const toxSummary = parsePokemonScreenshotText(
    `Toxicroak
     LUCKY POKÉMON
     78 / 78 HP
     57.43kg   XXL 1.98m
     WEIGHT   POISON / FIGHTING   TALLEST
     1,790 CROAGUNK CANDY   252 CROAGUNK CANDY XL`,
    POKEMON_SPECIES,
    { detected: false, ivAttack: 10, ivDefense: 10, ivHp: 10 }
  );
  assert.equal(toxSummary.speciesName, 'Toxicroak');
  assert.equal(toxSummary.height, 1.98); // "TALLEST" recognized as intact height label!
  assert.equal(toxSummary.weight, 57.43);
  assert.equal(toxSummary.sizeClass, 'XXL');

  const linkedAfterClose = applyScannedFrameToScrollQueue(
    appFirst.nextLinkState,
    appFirst.nextInput,
    appFirst.nextQueue,
    toxSummary,
    POKEMON_SPECIES,
    { now: 9000 }
  );
  queue = linkedAfterClose.nextQueue;
  assert.equal(linkedAfterClose.completedFullPokemon, true);
  assert.equal(linkedAfterClose.nextLinkState.isLinked, true);
  assert.equal(queue.length, 1);
  assert.equal(queue[0].ivStatus, 'linked');
  assert.equal(queue[0].score.totalScore, 1105);
  const nick = formatShowcaseNickname(
    queue[0].input.speciesName,
    queue[0].input.sizeClass,
    queue[0].score.totalScore,
    DEFAULT_NAMING_CONFIG
  );
  assert.equal(nick.text, 'X1105Toxicro');
});

test('Custom-named Pokémon disambiguation via CANDY family + EVOLVE cost + types + Mega Energy stripping (Weedle X1055Weed327, Kakuna, Beedrill, Alolan Vulpix, Vaporeon)', () => {
  // 1. Exact regression for Screenshot_20261204-212601.png:
  //    Custom-named "X1055Weed327", WEEDLE CANDY, BEEDRILL MEGA ENERGY, EVOLVE 12, BUG / POISON, 0.5m XXL, 4.89kg
  //    Previously matched "Beedrill" (451 pts) because of "BEEDRILL MEGA ENERGY". Must resolve to "Weedle" (1055 pts -> X1055Weed327)!
  const weedleCustomOcr = parsePokemonScreenshotText(
    `CP35
     X1055Weed327
     32 / 32 HP
     ShowcaseXXL
     4.89kg   XXL 0.5m
     WEIGHT   BUG / POISON   HEIGHT
     8,459,979 STARDUST   6,113 WEEDLE CANDY
     782 WEEDLE CANDY XL   5,990 BEEDRILL MEGA ENERGY
     POWER UP   400   1
     EVOLVE   12
     GYMS & RAIDS   TRAINER BATTLES
     Poison Sting`,
    POKEMON_SPECIES,
    { detected: false, ivAttack: 10, ivDefense: 10, ivHp: 10 }
  );
  assert.equal(weedleCustomOcr.speciesName, 'Weedle');
  assert.equal(weedleCustomOcr.height, 0.5);
  assert.equal(weedleCustomOcr.weight, 4.89);
  assert.equal(weedleCustomOcr.sizeClass, 'XXL');

  const weedleScore = calculateShowcaseScore({
    speciesName: 'Weedle',
    baseHeight: weedleCustomOcr.matchedSpecies!.baseHeight,
    baseWeight: weedleCustomOcr.matchedSpecies!.baseWeight,
    xxlMaxRatio: weedleCustomOcr.matchedSpecies!.xxlMaxRatio,
    height: 0.5,
    weight: 4.89,
    sizeClass: 'XXL',
    ivAttack: 3,
    ivDefense: 2,
    ivHp: 7,
  });
  assert.equal(weedleScore.totalScore, 1055);
  const weedleNick = formatShowcaseNickname(
    'Weedle',
    'XXL',
    weedleScore.totalScore,
    DEFAULT_NAMING_CONFIG,
    { ivAttack: 3, ivDefense: 2, ivHp: 7 }
  );
  assert.equal(weedleNick.text, 'X1055Weed327');
  assert.equal(weedleNick.ivPart, '327');
  assert.equal(weedleNick.length, 12);

  // 2. Custom-named middle evolution Kakuna ("MyCocoon", WEEDLE CANDY, BEEDRILL MEGA ENERGY, EVOLVE 50)
  const kakunaCustom = parsePokemonScreenshotText(
    `CP 182
     MyCocoon
     4.89kg   XXL 0.98m
     WEIGHT   BUG / POISON   HEIGHT
     6,113 WEEDLE CANDY   5,990 BEEDRILL MEGA ENERGY
     POWER UP   1,300   2
     EVOLVE   50
     GYMS & RAIDS   TRAINER BATTLES`,
    POKEMON_SPECIES
  );
  assert.equal(kakunaCustom.speciesName, 'Kakuna');

  // 3. Custom-named final evolution Beedrill ("Stinger99", WEEDLE CANDY, BEEDRILL MEGA ENERGY, POWER UP + MEGA EVOLVE, no standalone EVOLVE)
  const beedrillCustom = parsePokemonScreenshotText(
    `CP 1,845
     Stinger99
     46.5kg   XXL 1.62m
     WEIGHT   BUG / POISON   HEIGHT
     6,113 WEEDLE CANDY   5,990 BEEDRILL MEGA ENERGY
     POWER UP   4,000   4
     MEGA EVOLVE   20
     GYMS & RAIDS   TRAINER BATTLES`,
    POKEMON_SPECIES
  );
  assert.equal(beedrillCustom.speciesName, 'Beedrill');

  // 4. Custom-named regional form Vulpix (Alolan) ("Snowy99", VULPIX CANDY, EVOLVE 50, ICE single-type)
  const alolanVulpixCustom = parsePokemonScreenshotText(
    `CP 412
     Snowy99
     15.4kg   XXL 0.96m
     WEIGHT   ICE   HEIGHT
     1,240 VULPIX CANDY
     POWER UP   2,500   2
     EVOLVE   50
     GYMS & RAIDS`,
    POKEMON_SPECIES
  );
  assert.equal(alolanVulpixCustom.speciesName, 'Vulpix (Alolan)');

  // 5. Custom-named split final evolution Vaporeon ("HydroKing", EEVEE CANDY, WATER type, no EVOLVE button)
  const vaporeonCustom = parsePokemonScreenshotText(
    `CP 2,614
     HydroKing
     48.0kg   XXL 1.65m
     WEIGHT   WATER   HEIGHT
     4,100 EEVEE CANDY
     POWER UP   5,000   4
     GYMS & RAIDS   TRAINER BATTLES`,
    POKEMON_SPECIES
  );
  assert.equal(vaporeonCustom.speciesName, 'Vaporeon');
});

test('Hex IV nickname formatting & custom-named Pidgey Appraisal caught-banner link produce exact X1077Pidg9EC', () => {
  assert.equal(formatIvHexSuffix(9, 14, 12), '9EC');
  assert.equal(formatIvHexSuffix(3, 2, 7), '327');
  assert.equal(formatIvHexSuffix(15, 15, 15), '4*');
  assert.equal(formatIvHexSuffix(14, 15, 15), 'EFF');
  assert.equal(formatIvHexSuffix(0, 10, 15), '0AF');

  // Step 1 Summary on custom-named Pidgey (0.49m, 3.05kg, XXL, PIDGEY CANDY + PIDGEOT MEGA ENERGY + EVOLVE 12)
  const pidgeySummary = parsePokemonScreenshotText(
    `CP503
     X1077Pidg9EC
     93 / 93 HP
     ShowcaseXXL
     3.05kg   XXL 0.49m
     WEIGHT   NORMAL / FLYING   HEIGHT
     8,459,979 STARDUST   4,210 PIDGEY CANDY
     890 PIDGEY CANDY XL   2,400 PIDGEOT MEGA ENERGY
     POWER UP   2,500   2
     EVOLVE   12
     GYMS & RAIDS   TRAINER BATTLES`,
    POKEMON_SPECIES
  );
  assert.equal(pidgeySummary.speciesName, 'Pidgey');

  // Step 2 Appraisal from Screenshot_20261204-212833.png ("This Pidgey was caught on 11/17/2025...", IVs 9/14/12, 3.05kg)
  const pidgeyAppraisal = parsePokemonScreenshotText(
    `CP503
     X1077Pidg9EC
     93 / 93 HP
     ShowcaseXXL
     3.05kg   XXL m
     WEIGHT   NORMAL / FL
     Attack
     Defense
     HP
     This Pidgey was caught on 11/17/2025 around Denver, Colorado, United States.`,
    POKEMON_SPECIES,
    { detected: true, ivAttack: 9, ivDefense: 14, ivHp: 12 }
  );
  assert.equal(pidgeyAppraisal.speciesName, 'Pidgey');
  assert.equal(pidgeyAppraisal.height, 0); // Masked on Appraisal!
  assert.equal(pidgeyAppraisal.weight, 3.05);

  const s1 = applyScannedFrameToLinker(
    INITIAL_LINKED_SCAN_STATE,
    {
      speciesName: 'Snorlax',
      baseHeight: 2.1,
      baseWeight: 460,
      xxlMaxRatio: 1.75,
      height: 3.6,
      weight: 950,
      sizeClass: 'XXL',
      ivAttack: 10,
      ivDefense: 10,
      ivHp: 10,
    },
    pidgeySummary,
    POKEMON_SPECIES,
    { now: 1000 }
  );
  // Unlinked Step 1 omits hex IVs so fake "AAA" is never pasted
  const unlinkedNick = formatShowcaseNickname(
    s1.nextInput.speciesName,
    s1.nextInput.sizeClass,
    calculateShowcaseScore(s1.nextInput).totalScore,
    DEFAULT_NAMING_CONFIG,
    null
  );
  assert.equal(unlinkedNick.text, 'X1071Pidgey');

  // Linked Step 2 produces 1077 pts and appends 9EC -> X1077Pidg9EC!
  const s2 = applyScannedFrameToLinker(
    s1.nextLinkState,
    s1.nextInput,
    pidgeyAppraisal,
    POKEMON_SPECIES,
    { now: 2500 }
  );
  assert.equal(s2.completedFullPokemon, true);
  const linkedScore = calculateShowcaseScore(s2.nextInput);
  assert.equal(linkedScore.totalScore, 1077);
  const linkedNick = formatShowcaseNickname(
    s2.nextInput.speciesName,
    s2.nextInput.sizeClass,
    linkedScore.totalScore,
    DEFAULT_NAMING_CONFIG,
    {
      ivAttack: s2.nextInput.ivAttack,
      ivDefense: s2.nextInput.ivDefense,
      ivHp: s2.nextInput.ivHp,
    }
  );
  assert.equal(linkedNick.text, 'X1077Pidg9EC');
  assert.equal(linkedNick.length, 12);
  assert.equal(linkedNick.ivPart, '9EC');

  // Turning off appendHexIvs restores X1077Pidgey
  const withoutHex = formatShowcaseNickname(
    'Pidgey',
    'XXL',
    1077,
    { ...DEFAULT_NAMING_CONFIG, appendHexIvs: false },
    { ivAttack: 9, ivDefense: 14, ivHp: 12 }
  );
  assert.equal(withoutHex.text, 'X1077Pidgey');
});

test('Custom-named Mega-capable Pidgeot (Screenshot_20261205-060844.png) ignores 2-line MEGA EVOLVE 100 button and scores 1068 Summary / 1084 Linked (X1084PidgEFF), never Pidgeotto 1375', () => {
  // Exact OCR from Screenshot_20261205-060844.png:
  // Pink button wraps "MEGA" above "EVOLVE" + "100", followed by "Mega Evolve your Pokémon for bonus Candy and boosted CP"
  const pidgeotSummaryFull = parsePokemonScreenshotText(
    `CP 2,341
     X1084PidgEFF
     167 / 167 HP
     ShowcaseXXL
     61.79kg   XXL 2.47m
     WEIGHT   NORMAL / FLYING   TALLEST
     8,218,269 STARDUST   8,008 PIDGEY CANDY
     1,236 PIDGEY CANDY XL   1,090 PIDGEOT MEGA ENERGY
     POWER UP   11,000
     MEGA
     EVOLVE   100
     Mega Evolve your Pokémon for bonus Candy and boosted CP`,
    POKEMON_SPECIES,
    { detected: false, ivAttack: 10, ivDefense: 10, ivHp: 10 }
  );
  assert.equal(pidgeotSummaryFull.speciesName, 'Pidgeot');
  assert.equal(pidgeotSummaryFull.height, 2.47);
  assert.equal(pidgeotSummaryFull.weight, 61.79);
  assert.equal(pidgeotSummaryFull.sizeClass, 'XXL');

  // Also verify when bottom description text is cropped/scrolled off-screen so only 2-line "MEGA\nEVOLVE 100" is visible
  const pidgeotSummaryCropped = parsePokemonScreenshotText(
    `X1084PidgEFF
     167 / 167 HP
     ShowcaseXXL
     61.79kg   XXL 2.47m
     WEIGHT   NORMAL / FLYING   TALLEST
     8,008 PIDGEY CANDY   1,090 PIDGEOT MEGA ENERGY
     POWER UP   11,000
     MEGA
     EVOLVE   100`,
    POKEMON_SPECIES,
    { detected: false, ivAttack: 10, ivDefense: 10, ivHp: 10 }
  );
  assert.equal(pidgeotSummaryCropped.speciesName, 'Pidgeot');

  // Step 1 Summary (Est IVs 10/10/10) must score 1,068 pts (X1068Pidgeot), never 1,375 pts (Pidgeotto)
  const step1 = applyScannedFrameToLinker(
    INITIAL_LINKED_SCAN_STATE,
    {
      speciesName: 'Snorlax',
      baseHeight: 2.1,
      baseWeight: 460,
      xxlMaxRatio: 1.75,
      height: 3.6,
      weight: 950,
      sizeClass: 'XXL',
      ivAttack: 10,
      ivDefense: 10,
      ivHp: 10,
    },
    pidgeotSummaryFull,
    POKEMON_SPECIES,
    { now: 1000 }
  );
  const step1Score = calculateShowcaseScore(step1.nextInput);
  assert.equal(step1Score.totalScore, 1068);
  const step1Nick = formatShowcaseNickname(
    step1.nextInput.speciesName,
    step1.nextInput.sizeClass,
    step1Score.totalScore,
    DEFAULT_NAMING_CONFIG,
    null
  );
  assert.equal(step1Nick.text, 'X1068Pidgeot');

  // Step 2 Appraisal (14/15/15 IVs -> EFF) links via 61.79kg weight to produce exact 1,084 pts (X1084PidgEFF)!
  const pidgeotAppraisal = parsePokemonScreenshotText(
    `X1084PidgEFF
     167 / 167 HP
     ShowcaseXXL
     61.79kg   XXL m
     WEIGHT   NORMAL / FL
     Attack
     Defense
     HP
     This Pidgeot was caught on 11/23/2024 around Denver, Colorado, United States.`,
    POKEMON_SPECIES,
    { detected: true, ivAttack: 14, ivDefense: 15, ivHp: 15 }
  );
  const step2 = applyScannedFrameToLinker(
    step1.nextLinkState,
    step1.nextInput,
    pidgeotAppraisal,
    POKEMON_SPECIES,
    { now: 2500 }
  );
  assert.equal(step2.completedFullPokemon, true);
  assert.equal(step2.nextInput.speciesName, 'Pidgeot');
  const linkedScore = calculateShowcaseScore(step2.nextInput);
  assert.equal(linkedScore.totalScore, 1084);
  const linkedNick = formatShowcaseNickname(
    step2.nextInput.speciesName,
    step2.nextInput.sizeClass,
    linkedScore.totalScore,
    DEFAULT_NAMING_CONFIG,
    {
      ivAttack: step2.nextInput.ivAttack,
      ivDefense: step2.nextInput.ivDefense,
      ivHp: step2.nextInput.ivHp,
    }
  );
  assert.equal(linkedNick.text, 'X1084PidgEFF');
  assert.equal(linkedNick.length, 12);
});

test('15/15/15 (100%) IVs append 4* instead of FFF and re-scanning X1178Pidge4* resolves Pidgeot cleanly', () => {
  const hundoPidgeotNick = formatShowcaseNickname(
    'Pidgeot',
    'XXL',
    1178,
    DEFAULT_NAMING_CONFIG,
    { ivAttack: 15, ivDefense: 15, ivHp: 15 }
  );
  assert.equal(hundoPidgeotNick.ivPart, '4*');
  assert.equal(hundoPidgeotNick.namePart, 'Pidge'); // 2-char 4* leaves 5 chars for species!
  assert.equal(hundoPidgeotNick.text, 'X1178Pidge4*');
  assert.equal(hundoPidgeotNick.length, 12);

  const hundoEeveeNick = formatShowcaseNickname(
    'Eevee',
    'Normal',
    512,
    DEFAULT_NAMING_CONFIG,
    { ivAttack: 15, ivDefense: 15, ivHp: 15 }
  );
  // Normal size never prepends showcase score/sizing by default -> Eevee4*
  assert.equal(hundoEeveeNick.text, 'Eevee4*');

  // Re-scanning a Pokémon already renamed with 4* at the end still strips 4* and resolves Pidgeot
  const rescannedHundoPidgeot = parsePokemonScreenshotText(
    `CP 2,407
     X1178Pidge4*
     169 / 169 HP
     68.10kg   XXL 2.62m
     WEIGHT   NORMAL / FLYING   TALLEST
     8,008 PIDGEY CANDY   1,090 PIDGEOT MEGA ENERGY
     POWER UP   15,000
     MEGA
     EVOLVE   100`,
    POKEMON_SPECIES
  );
  assert.equal(rescannedHundoPidgeot.speciesName, 'Pidgeot');
});

test('Multi-signal regional & size form auto-detection differentiates same-size regionals, move fallbacks, regional evolutions, and Pumpkaboo sizes', () => {
  // 1. Default-named Vulpix (identical 0.6m / 9.9kg base stats): ICE vs FIRE center type
  const defaultAlolanVulpix = parsePokemonScreenshotText(
    `CP 480
     Vulpix
     64 / 64 HP
     14.8kg   XXL 0.92m
     WEIGHT   ICE   HEIGHT
     650 VULPIX CANDY
     POWER UP   3,000   3
     EVOLVE   50
     GYMS & RAIDS   TRAINER BATTLES`,
    POKEMON_SPECIES
  );
  assert.equal(defaultAlolanVulpix.speciesName, 'Vulpix (Alolan)');

  const defaultKantoVulpix = parsePokemonScreenshotText(
    `CP 480
     Vulpix
     64 / 64 HP
     14.8kg   XXL 0.92m
     WEIGHT   FIRE   HEIGHT
     650 VULPIX CANDY
     POWER UP   3,000   3
     EVOLVE   50
     GYMS & RAIDS   TRAINER BATTLES`,
    POKEMON_SPECIES
  );
  assert.equal(defaultKantoVulpix.speciesName, 'Vulpix');

  // 2. Fallback to STAB Move Types when OCR misses the small center Type text
  const moveFallbackAlolanVulpix = parsePokemonScreenshotText(
    `CP 480
     Vulpix
     64 / 64 HP
     14.8kg   XXL 0.92m
     WEIGHT      HEIGHT
     650 VULPIX CANDY
     POWER UP   3,000   3
     EVOLVE   50
     GYMS & RAIDS   TRAINER BATTLES
     Powder Snow   10
     Weather Ball   55`,
    POKEMON_SPECIES
  );
  assert.equal(moveFallbackAlolanVulpix.speciesName, 'Vulpix (Alolan)');

  // 3. OCR pipe/I separator on dual-type regional ("POISON | GROUND" -> Wooper (Paldean))
  const paldeanWooper = parsePokemonScreenshotText(
    `CP 310
     Wooper
     78 / 78 HP
     13.2kg   XXL 0.66m
     WEIGHT   POISON | GROUND   HEIGHT
     900 WOOPER CANDY
     POWER UP   2,500   2
     EVOLVE   50`,
    POKEMON_SPECIES
  );
  assert.equal(paldeanWooper.speciesName, 'Wooper (Paldean)');

  // 4. Regional Evolution Candy Cost separator: Galarian Farfetch'd has EVOLVE 50, Kanto Farfetch'd has none
  const galarianFarfetchd = parsePokemonScreenshotText(
    `CP 912
     Farfetch'd
     95 / 95 HP
     48.0kg   XXL 1.28m
     WEIGHT      HEIGHT
     320 FARFETCH'D CANDY
     POWER UP   4,000   4
     EVOLVE   50
     GYMS & RAIDS   TRAINER BATTLES`,
    POKEMON_SPECIES
  );
  assert.equal(galarianFarfetchd.speciesName, "Farfetch'd (Galarian)");

  // 5. Pumpkaboo (#710) exact Pokémon GO badge-to-form mapping (XXL -> Super, XL -> Large, XS -> Small, unbadged -> Average)
  const superPumpkaboo = parsePokemonScreenshotText(
    `CP 795
     Pumpkaboo
     94 / 94 HP
     14.8kg   XXL 0.78m
     WEIGHT   GHOST / GRASS   TALLEST
     1,200 PUMPKABOO CANDY
     POWER UP   4,000   4
     EVOLVE   200`,
    POKEMON_SPECIES
  );
  assert.equal(superPumpkaboo.speciesName, 'Pumpkaboo (Super)');

  const largePumpkaboo = parsePokemonScreenshotText(
    `CP 690
     Pumpkaboo
     84 / 84 HP
     7.5kg   XL 0.50m
     WEIGHT   GHOST / GRASS   HEIGHT
     1,200 PUMPKABOO CANDY
     EVOLVE   200`,
    POKEMON_SPECIES
  );
  assert.equal(largePumpkaboo.speciesName, 'Pumpkaboo (Large)');

  const smallPumpkaboo = parsePokemonScreenshotText(
    `CP 540
     Pumpkaboo
     70 / 70 HP
     3.4kg   XS 0.30m
     WEIGHT   GHOST / GRASS   HEIGHT
     1,200 PUMPKABOO CANDY
     EVOLVE   200`,
    POKEMON_SPECIES
  );
  assert.equal(smallPumpkaboo.speciesName, 'Pumpkaboo (Small)');

  // 6. Form Override variant helper lists
  assert.deepEqual(
    getFormVariantsForSpecies('Vulpix', POKEMON_SPECIES).map((s) => formatFormVariantLabel(s.name)),
    ['Base', 'Alolan']
  );
  assert.deepEqual(
    getFormVariantsForSpecies('Meowth (Galarian)', POKEMON_SPECIES).map((s) =>
      formatFormVariantLabel(s.name)
    ),
    ['Base', 'Alolan', 'Galarian']
  );
  assert.deepEqual(
    getFormVariantsForSpecies('Pumpkaboo', POKEMON_SPECIES).map((s) =>
      formatFormVariantLabel(s.name)
    ),
    ['Small', 'Average', 'Large', 'Super']
  );
});

test('githubReleaseUpdater normalizes repo inputs, enforces HTTPS GitHub download hosts, and compares versionCode / semver accurately', () => {
  assert.equal(normalizeGithubRepoSlug('sportsfan986/pokescale'), 'sportsfan986/pokescale');
  assert.equal(
    normalizeGithubRepoSlug('https://github.com/sportsfan986/pokescale/releases/latest'),
    'sportsfan986/pokescale'
  );
  assert.equal(
    normalizeGithubRepoSlug('git@github.com:sportsfan986/pokescale.git'),
    'sportsfan986/pokescale'
  );
  assert.equal(normalizeGithubRepoSlug(''), '');
  assert.equal(normalizeGithubRepoSlug('not-a-valid-slug'), '');
  assert.equal(
    buildDirectLatestApkUrl('https://github.com/sportsfan986/pokescale'),
    'https://github.com/sportsfan986/pokescale/releases/latest/download/PokeScale.apk'
  );
  assert.equal(
    buildReleasesPageUrl('sportsfan986/pokescale'),
    'https://github.com/sportsfan986/pokescale/releases/latest'
  );
  assert.equal(buildDirectLatestApkUrl('invalid'), '');

  assert.equal(
    isTrustedGithubDownloadUrl(
      'https://github.com/sportsfan986/pokescale/releases/download/v1.2.8-b179650000/PokeScale.apk'
    ),
    true
  );
  assert.equal(
    isTrustedGithubDownloadUrl(
      'https://objects.githubusercontent.com/github-production-release-asset/PokeScale.apk'
    ),
    true
  );
  assert.equal(
    isTrustedGithubDownloadUrl('http://github.com/sportsfan986/pokescale/PokeScale.apk'),
    false
  );
  assert.equal(isTrustedGithubDownloadUrl('https://evil-example.com/PokeScale.apk'), false);

  const meta = parseReleaseTagMetadata('v1.2.8-b179650000', 'PokeScale Android v1.2.8');
  assert.equal(meta.versionName, '1.2.8');
  assert.equal(meta.versionCode, 179650000);

  assert.equal(compareSemverStrings('1.2.9', '1.2.8'), 1);
  assert.equal(compareSemverStrings('1.2.8', '1.2.8'), 0);
  assert.equal(compareSemverStrings('1.2.7', '1.2.8'), -1);

  const sampleReleasePayload = {
    tag_name: 'v1.2.8-b179650000',
    name: 'PokeScale Android v1.2.8 (Build 179650000)',
    body: 'Added in-app GitHub auto-update check and 1-tap APK installer.',
    html_url: 'https://github.com/sportsfan986/pokescale/releases/tag/v1.2.8-b179650000',
    published_at: '2026-12-05T13:30:00Z',
    assets: [
      {
        name: 'PokeScale-v1.2.8-b179650000.apk',
        browser_download_url:
          'https://github.com/sportsfan986/pokescale/releases/download/v1.2.8-b179650000/PokeScale-v1.2.8-b179650000.apk',
        size: 8421376,
      },
      {
        name: 'PokeScale.apk',
        browser_download_url:
          'https://github.com/sportsfan986/pokescale/releases/download/v1.2.8-b179650000/PokeScale.apk',
        size: 8421376,
      },
    ],
  };

  // Update detected when remote versionCode is newer even on same semver
  const newerBuildCheck = evaluateGithubReleaseJson(
    'sportsfan986/pokescale',
    sampleReleasePayload,
    '1.2.8',
    179640000
  );
  assert.equal(newerBuildCheck.isUpdateAvailable, true);
  assert.equal(newerBuildCheck.apkFileName, 'PokeScale.apk');
  assert.equal(newerBuildCheck.remoteVersionCode, 179650000);

  // Up-to-date when installed versionCode matches remote versionCode
  const upToDateCheck = evaluateGithubReleaseJson(
    'sportsfan986/pokescale',
    sampleReleasePayload,
    '1.2.8',
    179650000
  );
  assert.equal(upToDateCheck.isUpdateAvailable, false);

  // Semver fallback when installedVersionCode is omitted (e.g. web release checker)
  const semverNewerCheck = evaluateGithubReleaseJson(
    'sportsfan986/pokescale',
    sampleReleasePayload,
    '1.2.7'
  );
  assert.equal(semverNewerCheck.isUpdateAvailable, true);
});

test('Evolved Pokémon keeping a pre-evolution nickname (Screenshot_20261205-124047 ↑↑Rattata Alolan Raticate) resolves true species & clears Close Appraisal to X1080RatiB71', () => {
  const alolanRaticateSummaryText = `CP891
↑↑Rattata
108 / 108 HP
ShowcaseXXL
42.17kg   DARK / NORMAL   XXL 1.18m
HEAVIEST                  TALLEST
8,188,219   7,045         789
STARDUST    RATTATA CANDY  RATTATA CANDY XL
POWER UP    2,500   2
GYMS & RAIDS   TRAINER BATTLES
Bite
Crunch
NEW ATTACK  10,000  25`;

  const parsedSummary = parsePokemonScreenshotText(alolanRaticateSummaryText, POKEMON_SPECIES);
  assert.equal(parsedSummary.speciesName, 'Raticate (Alolan)');
  assert.equal(parsedSummary.height, 1.18);
  assert.equal(parsedSummary.weight, 42.17);
  assert.equal(parsedSummary.sizeClass, 'XXL');

  // Simulate Appraisal-first -> Close Appraisal flow (user saw "Close Appraisal · IVs 11/7/1")
  const alolanRaticateAppraisalText = `CP891
↑↑Rattata
42.17kg
HEAVIEST
Attack
Defense
HP
This Raticate was caught on 10/31/2025.`;
  const parsedAppraisal = parsePokemonScreenshotText(
    alolanRaticateAppraisalText,
    POKEMON_SPECIES,
    { detected: true, ivAttack: 11, ivDefense: 7, ivHp: 1 }
  );
  assert.equal(parsedAppraisal.speciesName, 'Raticate (Alolan)');
  assert.equal(parsedAppraisal.ivVisible, true);

  const seedInput: ScanInput = {
    speciesName: 'Jigglypuff',
    baseHeight: 0.5,
    baseWeight: 5.5,
    xxlMaxRatio: 1.75,
    height: 0.79,
    weight: 8.01,
    sizeClass: 'XXL',
    ivAttack: 10,
    ivDefense: 10,
    ivHp: 10,
  };

  const step1 = applyScannedFrameToLinker(
    INITIAL_LINKED_SCAN_STATE,
    seedInput,
    parsedAppraisal,
    POKEMON_SPECIES,
    { now: 1000 }
  );
  assert.equal(step1.nextLinkState.statusKind, 'awaiting-summary');

  // Closing Appraisal must immediately link Height (1.18m) + IVs (11/7/1) -> 1080 pts (X1080RatiB71)
  const step2 = applyScannedFrameToLinker(
    step1.nextLinkState,
    step1.nextInput,
    parsedSummary,
    POKEMON_SPECIES,
    { now: 2000 }
  );
  assert.equal(step2.nextLinkState.statusKind, 'linked');
  assert.equal(step2.nextInput.speciesName, 'Raticate (Alolan)');
  assert.equal(step2.nextInput.height, 1.18);
  assert.equal(step2.nextInput.weight, 42.17);
  assert.equal(step2.nextInput.ivAttack, 11);
  assert.equal(step2.nextInput.ivDefense, 7);
  assert.equal(step2.nextInput.ivHp, 1);

  const score = calculateShowcaseScore(step2.nextInput);
  assert.equal(score.totalScore, 1080);
  const nick = formatShowcaseNickname(
    step2.nextInput.speciesName,
    step2.nextInput.sizeClass,
    score.totalScore,
    DEFAULT_NAMING_CONFIG,
    { ivAttack: 11, ivDefense: 7, ivHp: 1 }
  );
  assert.equal(nick.text, 'X1080RatiB71');

  // Reverse check: unevolved Alolan Rattata nicknamed "Raticate" with EVOLVE 25 + 0.48m/5.8kg resolves Rattata (Alolan)
  const unevolvedNamedRaticate = parsePokemonScreenshotText(
    `CP 312
     Raticate
     60 / 60 HP
     5.80kg   DARK / NORMAL   XXL 0.48m
     WEIGHT                   HEIGHT
     7,045 RATTATA CANDY
     POWER UP   1,000   1
     EVOLVE   25
     GYMS & RAIDS   TRAINER BATTLES`,
    POKEMON_SPECIES
  );
  assert.equal(unevolvedNamedRaticate.speciesName, 'Rattata (Alolan)');
  assert.equal(unevolvedNamedRaticate.height, 0.48);

  // Cross-species nickname check: Snorlax nicknamed "Pikachu" with SNORLAX CANDY resolves Snorlax
  const snorlaxNamedPikachu = parsePokemonScreenshotText(
    `CP 2,941
     Pikachu
     215 / 215 HP
     920.50kg   NORMAL   XXL 3.44m
     WEIGHT              HEIGHT
     450 SNORLAX CANDY
     POWER UP   5,000   4
     GYMS & RAIDS   TRAINER BATTLES`,
    POKEMON_SPECIES
  );
  assert.equal(snorlaxNamedPikachu.speciesName, 'Snorlax');
  assert.equal(snorlaxNamedPikachu.height, 3.44);
});

test('gender-branching candy species detection accurately separates Nidoking/Nidoqueen, Combee/Vespiquen, Salandit/Salazzle, Wormadam/Mothim, Gardevoir/Gallade, and Glalie/Froslass', () => {
  // 1. Exact user Nidoking screenshot: previously mis-nicknamed "X0961Nidoque", OCR drops ♂ -> "NIDORAN CANDY",
  //    pixel gender detector reads Male (♂) -> must resolve Nidoking (911 pts, X0911Nidokin), NOT Nidoqueen!
  const nidokingTextDroppedSymbol = `CP1213
X0961Nidoque
111 / 111 HP
ShowcaseXXL
103.15kg   POISON / GROUND   XXL 2.1m
WEIGHT                       TALLEST
8,188,219   3,668          448
STARDUST    NIDORAN CANDY  NIDORAN CANDY XL
POWER UP    2,200   2
GYMS & RAIDS   TRAINER BATTLES
Poison Jab
Earthquake`;

  const parsedNidoking = parsePokemonScreenshotText(
    nidokingTextDroppedSymbol,
    POKEMON_SPECIES,
    undefined,
    'male'
  );
  assert.equal(parsedNidoking.speciesName, 'Nidoking');
  assert.equal(parsedNidoking.height, 2.1);
  assert.equal(parsedNidoking.weight, 103.15);
  assert.equal(parsedNidoking.sizeClass, 'XXL');
  const nidokingScore = calculateShowcaseScore({
    speciesName: parsedNidoking.speciesName,
    baseHeight: parsedNidoking.matchedSpecies!.baseHeight,
    baseWeight: parsedNidoking.matchedSpecies!.baseWeight,
    xxlMaxRatio: parsedNidoking.matchedSpecies!.xxlMaxRatio,
    height: parsedNidoking.height,
    weight: parsedNidoking.weight,
    sizeClass: parsedNidoking.sizeClass,
    ivAttack: 10,
    ivDefense: 10,
    ivHp: 10,
  });
  assert.equal(nidokingScore.totalScore, 911);

  // 1b. NIDORAN♂ CANDY text fallback (even when pixel gender is unknown) -> Nidoking
  const nidokingTextWithSymbol = nidokingTextDroppedSymbol.replace(
    'NIDORAN CANDY',
    'NIDORAN♂ CANDY'
  );
  assert.equal(
    parsePokemonScreenshotText(nidokingTextWithSymbol, POKEMON_SPECIES, undefined, 'unknown')
      .speciesName,
    'Nidoking'
  );

  // 1c. OCR-garbled NIDORANO CANDY + pixel male -> Nidoking
  const nidokingGarbledCandy = nidokingTextDroppedSymbol.replace(
    'NIDORAN CANDY',
    'NIDORANO CANDY'
  );
  assert.equal(
    parsePokemonScreenshotText(nidokingGarbledCandy, POKEMON_SPECIES, undefined, 'male')
      .speciesName,
    'Nidoking'
  );

  // 1d. Female Nidoqueen with dropped ♀ in NIDORAN CANDY + pixel female -> Nidoqueen
  assert.equal(
    parsePokemonScreenshotText(nidokingTextDroppedSymbol, POKEMON_SPECIES, undefined, 'female')
      .speciesName,
    'Nidoqueen'
  );

  // 2. Male Combee has NO EVOLVE button in Pokémon GO — gender must prevent misidentifying as Vespiquen!
  const maleCombeeText = `CP 315
X0988Comb
55 / 55 HP
8.40kg   BUG / FLYING   XXL 0.49m
WEIGHT                  TALLEST
1,200   COMBEE CANDY
POWER UP   1,600   2
GYMS & RAIDS   TRAINER BATTLES`;
  assert.equal(
    parsePokemonScreenshotText(maleCombeeText, POKEMON_SPECIES, undefined, 'male').speciesName,
    'Combee'
  );

  // Female Vespiquen (no EVOLVE button, 1.95m XXL) -> Vespiquen
  const femaleVespiquenText = `CP 1450
X1022Vesp
120 / 120 HP
62.00kg   BUG / FLYING   XXL 1.95m
WEIGHT                   TALLEST
1,200   COMBEE CANDY
POWER UP   2,500   2
GYMS & RAIDS   TRAINER BATTLES`;
  assert.equal(
    parsePokemonScreenshotText(femaleVespiquenText, POKEMON_SPECIES, undefined, 'female')
      .speciesName,
    'Vespiquen'
  );

  // 3. Male Salandit has NO EVOLVE button — gender must prevent misidentifying as Salazzle!
  const maleSalanditText = `CP 612
X0950Sala
74 / 74 HP
7.50kg   POISON / FIRE   XXL 0.96m
WEIGHT                   TALLEST
420   SALANDIT CANDY
POWER UP   1,900   2
GYMS & RAIDS   TRAINER BATTLES`;
  assert.equal(
    parsePokemonScreenshotText(maleSalanditText, POKEMON_SPECIES, undefined, 'male').speciesName,
    'Salandit'
  );

  // 4. Burmy family: Male evolved -> Mothim; Female evolved -> Wormadam
  const maleMothimText = `CP 1120
X1010Moth
104 / 104 HP
38.00kg   BUG / FLYING   XXL 1.48m
WEIGHT                   TALLEST
850   BURMY CANDY
POWER UP   2,500   2
GYMS & RAIDS   TRAINER BATTLES`;
  assert.equal(
    parsePokemonScreenshotText(maleMothimText, POKEMON_SPECIES, undefined, 'male').speciesName,
    'Mothim'
  );

  const femaleWormadamText = `CP 980
X0995Worm
96 / 96 HP
10.50kg   BUG / GRASS   XXL 0.82m
WEIGHT                  TALLEST
850   BURMY CANDY
POWER UP   2,500   2
GYMS & RAIDS   TRAINER BATTLES`;
  assert.equal(
    parsePokemonScreenshotText(femaleWormadamText, POKEMON_SPECIES, undefined, 'female')
      .speciesName,
    'Wormadam'
  );

  // 5. Ralts family: Female cannot be Gallade (even if typing OCR dropped Fairy); Male Psychic/Fighting -> Gallade
  const femaleGardevoirNoTypeText = `CP 2410
X1050Gard
138 / 138 HP
81.00kg   XXL 2.48m
WEIGHT    TALLEST
900   RALTS CANDY
POWER UP   3,500   3
GYMS & RAIDS   TRAINER BATTLES`;
  assert.equal(
    parsePokemonScreenshotText(femaleGardevoirNoTypeText, POKEMON_SPECIES, undefined, 'female')
      .speciesName,
    'Gardevoir'
  );

  const maleGalladeText = `CP 2410
X1050Gall
138 / 138 HP
85.00kg   PSYCHIC / FIGHTING   XXL 2.48m
WEIGHT                         TALLEST
900   RALTS CANDY
POWER UP   3,500   3
GYMS & RAIDS   TRAINER BATTLES`;
  assert.equal(
    parsePokemonScreenshotText(maleGalladeText, POKEMON_SPECIES, undefined, 'male').speciesName,
    'Gallade'
  );

  // 6. Snorunt family: Male cannot be Froslass -> resolves Glalie
  const maleGlalieText = `CP 1580
X1012Glal
140 / 140 HP
390.00kg   ICE   XXL 2.38m
WEIGHT           TALLEST
650   SNORUNT CANDY
POWER UP   2,500   2
GYMS & RAIDS   TRAINER BATTLES`;
  assert.equal(
    parsePokemonScreenshotText(maleGlalieText, POKEMON_SPECIES, undefined, 'male').speciesName,
    'Glalie'
  );
});

test('analyzeGenderIconFromImageData accurately detects ♂ Male and ♀ Female icons on real Pokémon GO screenshots', async () => {
  const fs = await import('node:fs');
  const path = await import('node:path');
  const zlib = await import('node:zlib');

  const decodePngRgba = (
    filePath: string
  ): { width: number; height: number; data: Uint8ClampedArray } => {
    const buf = fs.readFileSync(filePath);
    let pos = 8;
    let width = 0;
    let height = 0;
    let colorType = 6;
    const idatChunks: Buffer[] = [];
    while (pos < buf.length) {
      const length = buf.readUInt32BE(pos);
      const type = buf.subarray(pos + 4, pos + 8).toString('ascii');
      const chunk = buf.subarray(pos + 8, pos + 8 + length);
      pos += 12 + length;
      if (type === 'IHDR') {
        width = chunk.readUInt32BE(0);
        height = chunk.readUInt32BE(4);
        colorType = chunk[9];
      } else if (type === 'IDAT') {
        idatChunks.push(chunk);
      } else if (type === 'IEND') {
        break;
      }
    }
    const raw = zlib.inflateSync(Buffer.concat(idatChunks));
    const bpp = colorType === 6 ? 4 : 3;
    const stride = width * bpp;
    const recon = new Uint8Array(height * stride);
    for (let y = 0; y < height; y++) {
      const ft = raw[y * (stride + 1)];
      const rowOff = y * (stride + 1) + 1;
      const dst = y * stride;
      const prev = (y - 1) * stride;
      for (let i = 0; i < stride; i++) {
        const a = i >= bpp ? recon[dst + i - bpp] : 0;
        const b = y > 0 ? recon[prev + i] : 0;
        const c = y > 0 && i >= bpp ? recon[prev + i - bpp] : 0;
        let v = raw[rowOff + i];
        if (ft === 1) v = (v + a) & 255;
        else if (ft === 2) v = (v + b) & 255;
        else if (ft === 3) v = (v + ((a + b) >> 1)) & 255;
        else if (ft === 4) {
          const p = a + b - c;
          const pa = Math.abs(p - a);
          const pb = Math.abs(p - b);
          const pc = Math.abs(p - c);
          const pr = pa <= pb && pa <= pc ? a : pb <= pc ? b : c;
          v = (v + pr) & 255;
        }
        recon[dst + i] = v;
      }
    }
    const rgba = new Uint8ClampedArray(width * height * 4);
    for (let p = 0; p < width * height; p++) {
      rgba[p * 4] = recon[p * bpp];
      rgba[p * 4 + 1] = recon[p * bpp + 1];
      rgba[p * 4 + 2] = recon[p * bpp + 2];
      rgba[p * 4 + 3] = bpp === 4 ? recon[p * bpp + 3] : 255;
    }
    return { width, height, data: rgba };
  };

  const fixtures: Array<[string, 'male' | 'female']> = [
    ['public/assets/aistudio/Screenshot_20261205-131331_40b8795b.png', 'male'], // Nidoking ♂
    ['public/assets/aistudio/Screenshot_20261205-060844_32205c5d.png', 'female'], // Pidgeot ♀
    ['public/assets/aistudio/Screenshot_20261205-124047_2928a99e.png', 'male'], // Alolan Raticate ♂
    ['public/assets/aistudio/Screenshot_20261204-204056_4fc62bb8.png', 'female'], // Lucky card ♀
  ];

  for (const [relPath, expected] of fixtures) {
    const absPath = path.join(process.cwd(), relPath);
    if (!fs.existsSync(absPath)) continue;
    const img = decodePngRgba(absPath);
    const detected = analyzeGenderIconFromImageData(img.data, img.width, img.height);
    assert.equal(detected, expected, `Expected ${expected} for ${relPath}, got ${detected}`);
  }
});

test('Offline PvP ranking computes Great & Ultra League ranks only, filters unreachable stages above CP cap, formats 12-char nicknames, and detects 2nd/Legacy moves', () => {
  const bulbasaur = findSpeciesByName('Bulbasaur')!;
  const venusaur = findSpeciesByName('Venusaur')!;
  assert.ok(bulbasaur && venusaur);

  // 1. Venusaur 0/14/11 is Rank 1 in Great League (1500 CP)
  const venGlRank1 = calculatePvpLeagueRank(venusaur, 0, 14, 11, 'G');
  assert.ok(venGlRank1);
  assert.equal(venGlRank1.league, 'G');
  assert.equal(venGlRank1.cpCap, GREAT_LEAGUE_CAP);
  assert.equal(venGlRank1.rank, 1);
  assert.equal(venGlRank1.statProductPct, 100);
  assert.ok(venGlRank1.targetCp <= 1500);

  // 2. Ultra League (2500 CP) rank works cleanly and never emits Little/Master
  const venUl = calculatePvpLeagueRank(venusaur, 0, 15, 14, 'U');
  assert.ok(venUl);
  assert.equal(venUl.league, 'U');
  assert.equal(venUl.cpCap, ULTRA_LEAGUE_CAP);
  assert.ok(venUl.rank >= 1 && venUl.rank <= 4096);
  assert.ok(venUl.targetCp <= 2500);

  // 3. Per-evolution reachability: Low-level Bulbasaur (Lv 12) can reach Venusaur GL & UL, Ivysaur GL & UL, Bulbasaur GL only
  const lv12Cp = calculatePokemonCp(
    bulbasaur.baseAttack!,
    bulbasaur.baseDefense!,
    bulbasaur.baseStamina!,
    0,
    14,
    11,
    0.4627984 // Lv 12.0 CPM
  );
  const lowEval = evaluatePvpStages(bulbasaur, 0, 14, 11, POKEMON_SPECIES, lv12Cp);
  assert.equal(lowEval.inferredLevel, 12);
  const stageNamesLow = lowEval.stages.map((s) => s.species.name);
  assert.ok(stageNamesLow.includes('Venusaur'));
  assert.ok(stageNamesLow.includes('Ivysaur'));
  assert.ok(stageNamesLow.includes('Bulbasaur'));

  const venStageLow = lowEval.stages.find((s) => s.species.name === 'Venusaur')!;
  assert.deepEqual(
    venStageLow.leagues.map((l) => l.league),
    ['G', 'U']
  );

  // Bulbasaur Lv 50 Max CP <= 1500 -> Ultra League must be skipped!
  const bulbStageLow = lowEval.stages.find((s) => s.species.name === 'Bulbasaur')!;
  assert.deepEqual(
    bulbStageLow.leagues.map((l) => l.league),
    ['G']
  );

  // 4. High-level Bulbasaur (Lv 26) evolves into Venusaur > 1500 CP -> Venusaur GL hidden, UL still shown!
  const lv26Cp = calculatePokemonCp(
    bulbasaur.baseAttack!,
    bulbasaur.baseDefense!,
    bulbasaur.baseStamina!,
    0,
    14,
    11,
    0.6811649 // Lv 26.0 CPM
  );
  const highEval = evaluatePvpStages(bulbasaur, 0, 14, 11, POKEMON_SPECIES, lv26Cp);
  const venStageHigh = highEval.stages.find((s) => s.species.name === 'Venusaur')!;
  assert.ok((venStageHigh.evolvedNowCp ?? 0) > 1500);
  assert.deepEqual(
    venStageHigh.leagues.map((l) => l.league),
    ['U']
  );
  assert.ok(venStageHigh.skippedLeagues.some((s) => s.league === 'G'));

  // 5. Nickname formatting matches exact 12-char Pokémon GO convention
  assert.equal(
    formatPvpNickname({
      speciesName: 'Mimikyu',
      league: 'U',
      rank: 200,
      dualMoved: false,
      legacyMove: false,
    }),
    'U200Mimikyu'
  );
  assert.equal(
    formatPvpNickname({
      speciesName: 'Bulbasaur',
      league: 'G',
      rank: 10,
      dualMoved: true,
      legacyMove: true,
    }),
    'G10Bulbasa2+'
  );
  assert.equal(
    formatPvpNickname({
      speciesName: 'Bulbasaur',
      league: 'G',
      rank: 10,
      dualMoved: true,
      legacyMove: true,
      xxlScore: 1080,
    }),
    'X1080G10Bu2+'
  );
  // Custom PvP naming convention overrides (prefix, rank padding, move symbols)
  assert.equal(
    formatPvpNickname({
      speciesName: 'Bulbasaur',
      league: 'G',
      rank: 10,
      dualMoved: true,
      legacyMove: true,
      greatPrefix: 'GL',
      dualMoveSymbol: '②',
      legacyMoveSymbol: '†',
      rankDigits: 3,
    }),
    'GL010Bulba②†'
  );

  // 6. OCR auto-detection of 2nd move ("NEW ATTACK" absent + 3 moves) & Legacy/Elite move ("Frenzy Plant")
  const singleMovedOcr = detectMovesFromOcrText(
    `POWER UP 2,500
     GYMS & RAIDS   TRAINER BATTLES
     Vine Whip 7
     Sludge Bomb 80
     NEW ATTACK 10,000 25`,
    venusaur
  );
  assert.equal(singleMovedOcr.movesSectionVisible, true);
  assert.equal(singleMovedOcr.hasSecondMove, false);
  assert.equal(singleMovedOcr.hasLegacyMove, false);

  const dualLegacyOcr = detectMovesFromOcrText(
    `POWER UP 4,000
     GYMS & RAIDS   TRAINER BATTLES
     Vine Whip 7
     Frenzy Plant 100
     Sludge Bomb 80`,
    venusaur
  );
  assert.equal(dualLegacyOcr.movesSectionVisible, true);
  assert.equal(dualLegacyOcr.hasSecondMove, true);
  assert.equal(dualLegacyOcr.hasLegacyMove, true);
  assert.ok(dualLegacyOcr.detectedLegacyMoves.includes('Frenzy Plant'));
});

test('Sizing prepend & showcase score visibility rules: XXL/XXS prepend by default, IVs Only strips sizing, XL has optional forceIncludeSize, and Normal/XS never show showcase score', () => {
  // 1. shouldPrependSizeInfo
  assert.equal(shouldPrependSizeInfo('XXL'), true);
  assert.equal(shouldPrependSizeInfo('XXS'), true);
  assert.equal(shouldPrependSizeInfo('XL'), false);
  assert.equal(shouldPrependSizeInfo('XL', true), true);
  assert.equal(shouldPrependSizeInfo('Normal'), false);
  assert.equal(shouldPrependSizeInfo('Normal', true), false);
  assert.equal(shouldPrependSizeInfo('XS'), false);
  assert.equal(shouldPrependSizeInfo('XS', true), false);

  // 2. shouldShowShowcaseScore (NEVER true for Normal or XS, even if includeXlScore is true)
  assert.equal(shouldShowShowcaseScore('XXL'), true);
  assert.equal(shouldShowShowcaseScore('XXS'), true);
  assert.equal(shouldShowShowcaseScore('XL'), false);
  assert.equal(shouldShowShowcaseScore('XL', true), true);
  assert.equal(shouldShowShowcaseScore('Normal'), false);
  assert.equal(shouldShowShowcaseScore('Normal', true), false);
  assert.equal(shouldShowShowcaseScore('XS'), false);
  assert.equal(shouldShowShowcaseScore('XS', true), false);

  // 3. XXL & XXS prepend sizing by default, while ivsOnly strips sizing completely
  const xxlBulbDefault = formatShowcaseNickname(
    'Bulbasaur',
    'XXL',
    1080,
    DEFAULT_NAMING_CONFIG,
    { ivAttack: 0, ivDefense: 14, ivHp: 11 }
  );
  assert.equal(xxlBulbDefault.text, 'X1080Bulb0EB');

  const xxlBulbIvsOnly = formatShowcaseNickname(
    'Bulbasaur',
    'XXL',
    1080,
    DEFAULT_NAMING_CONFIG,
    { ivAttack: 0, ivDefense: 14, ivHp: 11 },
    { ivsOnly: true }
  );
  assert.equal(xxlBulbIvsOnly.symbolPart, '');
  assert.equal(xxlBulbIvsOnly.scorePart, '');
  assert.equal(xxlBulbIvsOnly.text, 'Bulbasaur0EB');

  const xxsPidgeyDefault = formatShowcaseNickname(
    'Pidgey',
    'XXS',
    312,
    DEFAULT_NAMING_CONFIG,
    { ivAttack: 9, ivDefense: 14, ivHp: 12 }
  );
  assert.equal(xxsPidgeyDefault.symbolPart, 'x');
  assert.equal(xxsPidgeyDefault.scorePart, '312');
  assert.equal(xxsPidgeyDefault.text, 'x312Pidge9EC');

  const xxsPidgeySub100 = formatShowcaseNickname(
    'Pidgey',
    'XXS',
    85,
    DEFAULT_NAMING_CONFIG,
    { ivAttack: 9, ivDefense: 14, ivHp: 12 }
  );
  assert.equal(xxsPidgeySub100.symbolPart, 'x');
  assert.equal(xxsPidgeySub100.scorePart, '085');
  assert.equal(xxsPidgeySub100.text, 'x085Pidge9EC');
  assert.equal(xxsPidgeySub100.slots[0]?.kind, 'symbol');

  // Custom XXS prefix ('s', 'xxs', or '' None) and custom xxsScoreDigits options
  const customPrefixConfig: NamingConfig = {
    ...DEFAULT_NAMING_CONFIG,
    symbols: { ...DEFAULT_NAMING_CONFIG.symbols, XXL: '★', XXS: 's' },
  };
  assert.equal(
    formatShowcaseNickname('Pidgey', 'XXS', 85, customPrefixConfig, {
      ivAttack: 9,
      ivDefense: 14,
      ivHp: 12,
    }).text,
    's085Pidge9EC'
  );
  assert.equal(
    formatShowcaseNickname('Pidgey', 'XXL', 1077, customPrefixConfig, {
      ivAttack: 9,
      ivDefense: 14,
      ivHp: 12,
    }).text,
    '★1077Pidg9EC'
  );

  const multiCharXxsConfig: NamingConfig = {
    ...DEFAULT_NAMING_CONFIG,
    symbols: { ...DEFAULT_NAMING_CONFIG.symbols, XXS: 'xxs' },
    xxsScoreDigits: 3,
  };
  assert.equal(
    formatShowcaseNickname('Pidgey', 'XXS', 85, multiCharXxsConfig, {
      ivAttack: 9,
      ivDefense: 14,
      ivHp: 12,
    }).text,
    'xxs085Pid9EC'
  );

  const noPrefixFourDigitXxsConfig: NamingConfig = {
    ...DEFAULT_NAMING_CONFIG,
    symbols: { ...DEFAULT_NAMING_CONFIG.symbols, XXS: '' },
    xxsScoreDigits: 4,
  };
  assert.equal(
    formatShowcaseNickname('Pidgey', 'XXS', 85, noPrefixFourDigitXxsConfig, {
      ivAttack: 9,
      ivDefense: 14,
      ivHp: 12,
    }).text,
    '0085Pidge9EC'
  );

  // Re-scanning an already nicknamed XXS Pokémon (e.g. x085Pidge9EC or xxs085Pid9EC) recovers species cleanly
  const rescannedXxs = parsePokemonScreenshotText(
    'CP 210\nx085Pidge9EC\n0.72 kg\nWEIGHT\nNORMAL / FLYING\n0.14 m XXS\nHEIGHT\nPIDGEY CANDY',
    POKEMON_SPECIES
  );
  assert.equal(rescannedXxs.speciesName, 'Pidgey');
  assert.equal(rescannedXxs.sizeClass, 'XXS');

  // 4. XL omits sizing by default, but prepends sizing when forceIncludeSize is enabled
  const xlPidgeyDefault = formatShowcaseNickname(
    'Pidgey',
    'XL',
    912,
    DEFAULT_NAMING_CONFIG,
    { ivAttack: 9, ivDefense: 14, ivHp: 12 }
  );
  assert.equal(xlPidgeyDefault.text, 'Pidgey9EC');

  const xlPidgeyWithSize = formatShowcaseNickname(
    'Pidgey',
    'XL',
    912,
    DEFAULT_NAMING_CONFIG,
    { ivAttack: 9, ivDefense: 14, ivHp: 12 },
    { forceIncludeSize: true }
  );
  assert.equal(xlPidgeyWithSize.text, '0912Pidge9EC');

  // 5. Normal & XS never prepend sizing even if forceIncludeSize is passed
  const normalBulb = formatShowcaseNickname(
    'Bulbasaur',
    'Normal',
    640,
    DEFAULT_NAMING_CONFIG,
    { ivAttack: 0, ivDefense: 14, ivHp: 11 },
    { forceIncludeSize: true }
  );
  assert.equal(normalBulb.text, 'Bulbasaur0EB');

  const xsBulb = formatShowcaseNickname(
    'Bulbasaur',
    'XS',
    410,
    DEFAULT_NAMING_CONFIG,
    { ivAttack: 0, ivDefense: 14, ivHp: 11 },
    { forceIncludeSize: true }
  );
  assert.equal(xsBulb.text, 'Bulbasaur0EB');

  // 6. Custom override nickname helper formats 12-char ruler cleanly
  const customOverride = buildCustomFormattedNickname('G10Bulbasa2+', 12);
  assert.equal(customOverride.text, 'G10Bulbasa2+');
  assert.equal(customOverride.length, 12);
  assert.equal(customOverride.maxLength, 12);

  // 7. CSV export hides score & tier for Normal and XS while preserving XXL/XL/XXS
  const csv = buildShowcaseCsv(
    [
      {
        id: '1',
        createdAt: '2026-12-05T00:00:00Z',
        source: 'manual',
        speciesName: 'Bulbasaur',
        baseHeight: 0.7,
        baseWeight: 6.9,
        xxlMaxRatio: 1.75,
        height: 1.18,
        weight: 13.8,
        sizeClass: 'XXL',
        ivAttack: 0,
        ivDefense: 14,
        ivHp: 11,
        score: calculateShowcaseScore({
          speciesName: 'Bulbasaur',
          baseHeight: 0.7,
          baseWeight: 6.9,
          xxlMaxRatio: 1.75,
          height: 1.18,
          weight: 13.8,
          sizeClass: 'XXL',
          ivAttack: 0,
          ivDefense: 14,
          ivHp: 11,
        }),
      },
      {
        id: '2',
        createdAt: '2026-12-05T00:00:01Z',
        source: 'manual',
        speciesName: 'Bulbasaur',
        baseHeight: 0.7,
        baseWeight: 6.9,
        xxlMaxRatio: 1.75,
        height: 0.7,
        weight: 6.9,
        sizeClass: 'Normal',
        ivAttack: 0,
        ivDefense: 14,
        ivHp: 11,
        score: calculateShowcaseScore({
          speciesName: 'Bulbasaur',
          baseHeight: 0.7,
          baseWeight: 6.9,
          xxlMaxRatio: 1.75,
          height: 0.7,
          weight: 6.9,
          sizeClass: 'Normal',
          ivAttack: 0,
          ivDefense: 14,
          ivHp: 11,
        }),
      },
    ],
    DEFAULT_NAMING_CONFIG
  );
  const csvLines = csv.trim().split('\n');
  assert.equal(csvLines.length, 3);
  assert.match(csvLines[1], /^X\d{4}Bulb0EB,Bulbasaur,XXL,\d+,/);
  assert.ok(!csvLines[1].includes(',—,'));
  assert.ok(csvLines[2].startsWith('Bulbasaur0EB,Bulbasaur,Normal,—,'));
  assert.ok(csvLines[2].endsWith(',—'));
});

test('PvP Candidate Logger enforces strict tap-to-log, >93% Master League on IVs Only, no Little Cup, and exact upsert dedupe keys', () => {
  const bulbasaur = findSpeciesByName('Bulbasaur')!;
  const venusaur = findSpeciesByName('Venusaur')!;
  assert.equal(resolveFinalEvolutionStage(bulbasaur, POKEMON_SPECIES).name, 'Venusaur');

  // >93% IV threshold (42/45 = 93.3% eligible, 41/45 = 91.1% ineligible)
  assert.equal(isMasterLeagueEligibleIv(14, 14, 14), true);
  assert.equal(isMasterLeagueEligibleIv(15, 14, 14), true);
  assert.equal(isMasterLeagueEligibleIv(15, 15, 15), true);
  assert.equal(isMasterLeagueEligibleIv(14, 14, 13), false);
  assert.equal(isMasterLeagueEligibleIv(0, 14, 15), false);

  // Clicking IVs Only at <= 93% NEVER creates a PvP candidate record
  const lowIvInput: ScanInput = {
    speciesName: 'Bulbasaur',
    baseHeight: bulbasaur.baseHeight,
    baseWeight: bulbasaur.baseWeight,
    xxlMaxRatio: bulbasaur.xxlMaxRatio,
    height: 0.7,
    weight: 6.9,
    sizeClass: 'Normal',
    ivAttack: 0,
    ivDefense: 14,
    ivHp: 11,
    cp: 420,
  };
  assert.equal(
    buildPvpCandidateFromTap({
      tap: { kind: 'ivs-only', nickname: 'Bulbasaur0EB' },
      input: lowIvInput,
      scannedSpeciesObj: bulbasaur,
      catalog: POKEMON_SPECIES,
      namingConfig: DEFAULT_NAMING_CONFIG,
      nowMs: 1000,
    }),
    null
  );

  // Clicking IVs Only at >= 42/45 logs Master League ('M', 10000 CP, Lv50 final evolution)
  const mlInput: ScanInput = {
    ...lowIvInput,
    ivAttack: 15,
    ivDefense: 14,
    ivHp: 14,
    cp: 612,
    isShadow: true,
    detectedMoves: ['Vine Whip', 'Frustration'],
  };
  const mlCheck = calculateMasterLeagueCandidate(bulbasaur, 15, 14, 14, POKEMON_SPECIES);
  assert.ok(mlCheck);
  assert.equal(mlCheck.targetSpecies.name, 'Venusaur');
  assert.equal(mlCheck.rankEntry.cpCap, MASTER_LEAGUE_CAP);
  assert.equal(mlCheck.rankEntry.targetLevel, 50);

  const mlRecord = buildPvpCandidateFromTap({
    tap: { kind: 'ivs-only', nickname: 'BulbasaurFEE' },
    input: mlInput,
    scannedSpeciesObj: bulbasaur,
    catalog: POKEMON_SPECIES,
    namingConfig: DEFAULT_NAMING_CONFIG,
    sourceDevice: 'web',
    nowMs: 2000,
  });
  assert.ok(mlRecord);
  assert.equal(mlRecord.league, 'M');
  assert.equal(mlRecord.cpCap, 10000);
  assert.equal(mlRecord.targetSpecies, venusaur.name);
  assert.equal(mlRecord.targetLevel, 50);
  assert.equal(mlRecord.isShadow, true);
  assert.equal(
    mlRecord.id,
    buildPvpCandidateId({
      scannedSpecies: 'Bulbasaur',
      currentCp: 612,
      atkIv: 15,
      defIv: 14,
      staIv: 14,
      targetSpecies: 'Venusaur',
      league: 'M',
    })
  );

  // GL & UL evaluation never includes Little Cup (500), and tapping both keeps distinct entries;
  // re-tapping after toggling flags updates existing record in place.
  const evalGlUl = evaluatePvpStages(bulbasaur, 0, 14, 11, POKEMON_SPECIES, 420);
  const venuStage = evalGlUl.stages.find((s) => s.species.name === 'Venusaur')!;
  const glEntry = venuStage.leagues.find((l) => l.league === 'G')!;
  const ulEntry = venuStage.leagues.find((l) => l.league === 'U')!;
  assert.ok(glEntry && ulEntry);
  assert.ok(venuStage.leagues.every((l) => l.cpCap === GREAT_LEAGUE_CAP || l.cpCap === ULTRA_LEAGUE_CAP));

  const recGl1 = buildPvpCandidateFromTap({
    tap: {
      kind: 'pvp-league',
      stage: venuStage,
      rankEntry: glEntry,
      nickname: 'G10Venusaur',
    },
    input: lowIvInput,
    scannedSpeciesObj: bulbasaur,
    catalog: POKEMON_SPECIES,
    namingConfig: DEFAULT_NAMING_CONFIG,
    nowMs: 3000,
  })!;
  const recGl2 = buildPvpCandidateFromTap({
    tap: {
      kind: 'pvp-league',
      stage: venuStage,
      rankEntry: glEntry,
      nickname: 'G10Venusa2+',
    },
    input: { ...lowIvInput, dualMoved: true, legacyMove: true, isPurified: true, isShadow: true },
    scannedSpeciesObj: bulbasaur,
    catalog: POKEMON_SPECIES,
    namingConfig: DEFAULT_NAMING_CONFIG,
    nowMs: 5000,
  })!;
  const recUl = buildPvpCandidateFromTap({
    tap: {
      kind: 'pvp-league',
      stage: venuStage,
      rankEntry: ulEntry,
      nickname: 'U15Venusaur',
    },
    input: lowIvInput,
    scannedSpeciesObj: bulbasaur,
    catalog: POKEMON_SPECIES,
    namingConfig: DEFAULT_NAMING_CONFIG,
    nowMs: 4000,
  })!;

  let list = upsertPvpCandidate([], recGl1);
  list = upsertPvpCandidate(list, recUl);
  list = upsertPvpCandidate(list, recGl2);
  assert.equal(list.length, 2); // GL updated in place + UL preserved
  const updatedGl = list.find((item) => item.league === 'G')!;
  assert.equal(updatedGl.loggedAtMs, 3000);
  assert.equal(updatedGl.updatedAtMs, 5000);
  assert.equal(updatedGl.pvpNickname, 'G10Venusa2+');
  assert.equal(updatedGl.dualMoved, true);
  assert.equal(updatedGl.legacyMove, true);
  assert.equal(updatedGl.isPurified, true);
  assert.equal(updatedGl.isShadow, false); // Shadow & Purified mutually exclusive
});

test('LWW two-way merge handles soft delete tombstones, 30-day expiry, sent pruning, and PokéGenie/Calcy CSV import', () => {
  const baseTime = 1_760_000_000_000;
  const gible = findSpeciesByName('Gible')!;
  const garchompEval = evaluatePvpStages(gible, 15, 15, 14, POKEMON_SPECIES, 600);
  const glStage = garchompEval.stages.find((s) => s.leagues.some((l) => l.league === 'G'))!;
  const glRank = glStage.leagues.find((l) => l.league === 'G')!;

  const localRec = buildPvpCandidateFromTap({
    tap: { kind: 'pvp-league', stage: glStage, rankEntry: glRank, nickname: 'G120Garcho' },
    input: {
      speciesName: 'Gible',
      baseHeight: gible.baseHeight,
      baseWeight: gible.baseWeight,
      xxlMaxRatio: gible.xxlMaxRatio,
      height: 0.7,
      weight: 20.5,
      sizeClass: 'Normal',
      ivAttack: 15,
      ivDefense: 15,
      ivHp: 14,
      cp: 600,
    },
    scannedSpeciesObj: gible,
    catalog: POKEMON_SPECIES,
    namingConfig: DEFAULT_NAMING_CONFIG,
    nowMs: baseTime,
  })!;

  // Soft delete on device A at baseTime + 5000 beats stale remote record at baseTime
  const localDeleted = softDeletePvpCandidate([localRec], localRec.id, baseTime + 5000);
  const mergedKeepingDelete = mergePvpCandidateLists(localDeleted, [localRec], baseTime + 6000);
  assert.equal(mergedKeepingDelete.length, 1);
  assert.equal(mergedKeepingDelete[0].deletedAtMs, baseTime + 5000);

  // Tombstones older than 30 days expire cleanly on merge
  const expiredMerged = mergePvpCandidateLists(
    localDeleted,
    [],
    baseTime + 5000 + TOMBSTONE_TTL_MS + 1000
  );
  assert.equal(expiredMerged.length, 0);

  // Mark sent + prune sent
  const sentMarked = markCandidatesSentToSilphScope([localRec], [localRec.id], baseTime + 2000);
  assert.equal(sentMarked[0].sentToSilphScopeAtMs, baseTime + 2000);
  const pruned = pruneSentPvpCandidates(sentMarked, baseTime + 3000);
  assert.equal(pruned[0].deletedAtMs, baseTime + 3000);

  // Export payload schema & CSV injection neutralization
  const exportPayload = buildPvpExportPayload([localRec]);
  assert.equal(exportPayload.schema, 'pokescale_pvp_v1');
  assert.equal(exportPayload.candidates.length, 1);

  const webLinkSmall = buildSilphScopeWebExport([localRec]);
  assert.equal(webLinkSmall.fitsInUrl, true);
  assert.ok(webLinkSmall.url.startsWith('https://silphscopepvp.com/?view=ivlab#import='));

  const mediumBatch = Array.from({ length: 25 }, (_, i) => ({
    ...localRec,
    id: `${localRec.id}_${i}`,
  }));
  const webLinkMedium = buildSilphScopeWebExport(mediumBatch);
  assert.equal(webLinkMedium.fitsInUrl, true);

  const hugeBatch = Array.from({ length: 100 }, (_, i) => ({
    ...localRec,
    id: `${localRec.id}_${i}`,
  }));
  const webLinkLarge = buildSilphScopeWebExport(hugeBatch);
  assert.equal(webLinkLarge.fitsInUrl, false);

  const formulaInjectionRec = { ...localRec, scannedSpecies: '=cmd|calc', pvpNickname: '+ALERT' };
  const safeCsv = buildSilphScopeCsv([formulaInjectionRec]);
  assert.ok(safeCsv.includes("'=cmd|calc"));
  assert.ok(safeCsv.includes("'+ALERT"));

  // PokéGenie CSV import skips Little Cup (500 CP) rows and imports GL/UL/94%+ ML
  const pokegenieCsv = [
    'Name,Form,CP,Atk IV,Def IV,Sta IV,Shadow/Purified,Lucky,PvP,Fast Move,Charged Move 1,Charged Move 2',
    'Bronzor,,498,0,15,14,,No,(L) #1,Confusion,Psyshock,',
    'Azumarill,,1495,0,15,15,,Yes,(G) #1,Bubble,Play Rough,Ice Beam',
    'Dialga,,3990,15,15,14,Shadow,No,(M) #2,Dragon Breath,Iron Head,Draco Meteor',
    'Caterpie,,100,1,2,3,,No,,Tackle,Struggle,',
  ].join('\n');

  const imported = parseImportedPvpCsv(pokegenieCsv, POKEMON_SPECIES, DEFAULT_NAMING_CONFIG, 'pvp-marked', baseTime);
  assert.equal(imported.skippedLittleCup, 1);
  assert.equal(imported.skippedFilteredOut, 1);
  assert.ok(imported.candidates.some((c) => c.scannedSpecies === 'Azumarill' && c.league === 'G' && c.isLucky && c.dualMoved));
  assert.ok(imported.candidates.some((c) => c.scannedSpecies === 'Dialga' && c.league === 'M' && c.isShadow));
});

test('Shadow, Purified, and Lucky OCR detection ignores Shadow Claw/Ball moves and enforces Shadow/Purified mutual exclusion', () => {
  const shadowMewtwo = parsePokemonScreenshotText(
    `CP 2,387
     Mewtwo
     154 / 154 HP
     122.00 kg   2.00 m
     WEIGHT   PSYCHIC   HEIGHT
     PURIFY   20,000   20
     PSYCHO CUT   FRUSTRATION`,
    POKEMON_SPECIES
  );
  assert.equal(shadowMewtwo.isShadow, true);
  assert.equal(shadowMewtwo.isPurified, false);
  assert.equal(shadowMewtwo.isLucky, false);

  const nonShadowGengar = parsePokemonScreenshotText(
    `CP 1,499
     Gengar
     105 / 105 HP
     40.50 kg   1.50 m
     WEIGHT   GHOST / POISON   HEIGHT
     SHADOW CLAW   SHADOW BALL`,
    POKEMON_SPECIES
  );
  assert.equal(nonShadowGengar.isShadow, false);
  assert.equal(nonShadowGengar.isPurified, false);

  const purifiedLuckySableye = parsePokemonScreenshotText(
    `CP 1,492
     Sableye
     LUCKY POKÉMON
     11.00 kg   0.50 m
     WEIGHT   DARK / GHOST   HEIGHT
     SHADOW CLAW   FOUL PLAY   RETURN`,
    POKEMON_SPECIES
  );
  assert.equal(purifiedLuckySableye.isPurified, true);
  assert.equal(purifiedLuckySableye.isShadow, false);
  assert.equal(purifiedLuckySableye.isLucky, true);
});

test('XXL/XXS arrow & unshaded/small triangle presets, superscript ¹⁰⁰ Perfect IV symbol (no 💯 emoji), and Circled IV shade modes respect 12-code-point budget', () => {
  // 1. XXL presets keep bold solid upward triangle ▲ (U+25B2) alongside ⇑ (U+21D1) and ⇈ (U+21C8);
  //    XXS uses unshaded downward triangle ▽ (U+25BD) and small downward triangle ▾ (U+25BE) instead of bold ▼
  assert.ok(XXL_SYMBOL_PRESETS.includes('\u21D1')); // ⇑
  assert.ok(XXL_SYMBOL_PRESETS.includes('\u21C8')); // ⇈
  assert.ok(XXL_SYMBOL_PRESETS.includes('▲'));
  assert.ok(!(XXL_SYMBOL_PRESETS as readonly string[]).includes('♛'));
  assert.ok(!(XXL_SYMBOL_PRESETS as readonly string[]).includes('★'));
  assert.ok(!(XXL_SYMBOL_PRESETS as readonly string[]).includes('Ω'));

  assert.ok(XXS_SYMBOL_PRESETS.includes('\u21D3')); // ⇓
  assert.ok(XXS_SYMBOL_PRESETS.includes('\u21CA')); // ⇊
  assert.ok(XXS_SYMBOL_PRESETS.includes('\u25BD')); // ▽ unshaded downward triangle
  assert.ok(XXS_SYMBOL_PRESETS.includes('\u25BE')); // ▾ small downward triangle
  assert.ok(!(XXS_SYMBOL_PRESETS as readonly string[]).includes('▼'));
  assert.ok(!(XXS_SYMBOL_PRESETS as readonly string[]).includes('μ'));

  // 💯 emoji is invalid in Pokémon GO nickname inputs — replaced with superscript ¹⁰⁰
  assert.ok(PERFECT_IV_SYMBOL_PRESETS.includes('4*'));
  assert.ok(PERFECT_IV_SYMBOL_PRESETS.includes('¹⁰⁰'));
  assert.ok(PERFECT_IV_SYMBOL_PRESETS.includes('100'));
  assert.ok(!(PERFECT_IV_SYMBOL_PRESETS as readonly string[]).includes('💯'));
  assert.equal(sanitizePerfectIvSymbol('💯'), '¹⁰⁰');

  // 2. Default config keeps HEX + 4* intact
  assert.equal(DEFAULT_NAMING_CONFIG.ivFormat, 'hex');
  assert.equal(DEFAULT_NAMING_CONFIG.perfectIvSymbol, '4*');
  assert.equal(formatIvSuffix(9, 14, 12), '9EC');
  assert.equal(formatIvSuffix(15, 15, 15), '4*');

  // 3. Circled IV encoding across all 3 shade modes (0..15)
  assert.equal(WHITE_CIRCLED_IVS.length, 16);
  assert.equal(BLACK_CIRCLED_IVS.length, 16);
  assert.equal(
    formatIvSuffix(13, 14, 15, {
      ivFormat: 'circled',
      circledIvStyle: '15-black-rest-white',
    }),
    '⑬⑭⓯'
  );
  assert.equal(
    formatIvSuffix(0, 10, 15, {
      ivFormat: 'circled',
      circledIvStyle: '15-black-rest-white',
    }),
    '⓪⑩⓯'
  );
  assert.equal(
    formatIvSuffix(0, 10, 15, {
      ivFormat: 'circled',
      circledIvStyle: 'all-black',
    }),
    '⓿❿⓯'
  );
  assert.equal(
    formatIvSuffix(0, 10, 15, {
      ivFormat: 'circled',
      circledIvStyle: 'all-white',
    }),
    '⓪⑩⑮'
  );

  // 4. Custom Perfect (15/15/15) symbols: superscript ¹⁰⁰ (3 BMP chars, Pokémon GO valid), legacy 💯 migration, 100, and '' (Use IVs fallback)
  const arrowCircledConfig: NamingConfig = {
    ...DEFAULT_NAMING_CONFIG,
    ivFormat: 'circled',
    circledIvStyle: '15-black-rest-white',
    symbols: {
      ...DEFAULT_NAMING_CONFIG.symbols,
      XXL: '⇑',
      XXS: '▽',
    },
  };
  const xxlCircled = formatShowcaseNickname('Snorlax', 'XXL', 1064, arrowCircledConfig, {
    ivAttack: 14,
    ivDefense: 12,
    ivHp: 15,
  });
  assert.equal(xxlCircled.text, '⇑1064Snor⑭⑫⓯');
  assert.equal(xxlCircled.length, 12);

  const xxsUnshadedTri = formatShowcaseNickname('Pidgey', 'XXS', 85, arrowCircledConfig, {
    ivAttack: 9,
    ivDefense: 14,
    ivHp: 12,
  });
  assert.equal(xxsUnshadedTri.text, '▽085Pidge⑨⑭⑫');
  assert.equal(xxsUnshadedTri.length, 12);

  const perfectSuperscript100 = formatShowcaseNickname(
    'Dragonite',
    'XXL',
    1178,
    { ...arrowCircledConfig, perfectIvSymbol: '¹⁰⁰' },
    { ivAttack: 15, ivDefense: 15, ivHp: 15 }
  );
  // ⇑ (1) + 1178 (4) + Drag (4) + ¹⁰⁰ (3) = 12 visual characters!
  assert.equal(perfectSuperscript100.text, '⇑1178Drag¹⁰⁰');
  assert.equal(perfectSuperscript100.length, 12);

  // Legacy saved 💯 preference automatically migrates to ¹⁰⁰ so Pokémon GO never rejects the nickname
  const migratedLegacyEmoji = formatShowcaseNickname(
    'Dragonite',
    'XXL',
    1178,
    { ...arrowCircledConfig, perfectIvSymbol: '💯' },
    { ivAttack: 15, ivDefense: 15, ivHp: 15 }
  );
  assert.equal(migratedLegacyEmoji.text, '⇑1178Drag¹⁰⁰');
  assert.ok(!migratedLegacyEmoji.text.includes('💯'));

  const perfect100Digits = formatShowcaseNickname(
    'Dragonite',
    'XXL',
    1178,
    { ...DEFAULT_NAMING_CONFIG, perfectIvSymbol: '100' },
    { ivAttack: 15, ivDefense: 15, ivHp: 15 }
  );
  // X (1) + 1178 (4) + Drag (4) + 100 (3) = 12 chars
  assert.equal(perfect100Digits.text, 'X1178Drag100');
  assert.equal(perfect100Digits.length, 12);

  const perfectRawCircled = formatShowcaseNickname(
    'Eevee',
    'Normal',
    512,
    { ...arrowCircledConfig, perfectIvSymbol: '' },
    { ivAttack: 15, ivDefense: 15, ivHp: 15 }
  );
  assert.equal(perfectRawCircled.text, 'Eevee⓯⓯⓯');

  const perfectRawAllWhite = formatShowcaseNickname(
    'Eevee',
    'Normal',
    512,
    { ...arrowCircledConfig, circledIvStyle: 'all-white', perfectIvSymbol: '' },
    { ivAttack: 15, ivDefense: 15, ivHp: 15 }
  );
  assert.equal(perfectRawAllWhite.text, 'Eevee⑮⑮⑮');

  // 5. Re-scanning custom-named Pokémon with arrow/triangle prefixes & circled IVs or ¹⁰⁰ still identifies species via candy family
  const rescanCircledPidgeot = parsePokemonScreenshotText(
    `CP 2,134
     ⇑1077Pidg¹⁰⁰
     148 / 148 HP
     49.20 kg   2.42 m XXL
     WEIGHT   NORMAL / FLYING   HEIGHT
     2,500   264
     STARDUST   PIDGEY CANDY
     POWER UP   2,500   2`,
    POKEMON_SPECIES
  );
  assert.equal(rescanCircledPidgeot.speciesName, 'Pidgeot');
});

test('Power-Up Candy-to-Stardust ratios, PURIFY button, HUD line stripping, and post-Appraisal scrolled Summary merging detect Shadow & Purified reliably', () => {
  const mankeySpecies = findSpeciesByName('Mankey');
  assert.ok(mankeySpecies);

  // 1. Power-Up Candy-to-Stardust ratio classifier across all 27 Pokémon GO brackets + Unity IEEE-754 float32 rounding (800 * 1.2f = 961)
  assert.equal(classifyPowerUpStardustCandy(961, 2), 'shadow'); // Mankey screenshot: 800 * 1.2f -> 961 Stardust, ceil(1 * 1.2) -> 2 Candy
  assert.equal(classifyPowerUpStardustCandy(960, 2), 'shadow');
  assert.equal(classifyPowerUpStardustCandy(2640, 3), 'shadow'); // Base 2200/2 -> Shadow 2640/3
  // Ambiguous (3000, 3) without CP stays conservative (Normal L21 vs Shadow L19), and disambiguates via CP when species + CP fall strictly in L19
  assert.equal(classifyPowerUpStardustCandy(3000, 3), null);
  assert.equal(classifyPowerUpStardustCandy(3000, 3, { cp: 500, species: mankeySpecies }), 'shadow');
  assert.equal(classifyPowerUpStardustCandy(720, 1), 'purified'); // Base 800/1 -> Purified 720/1
  assert.equal(classifyPowerUpStardustCandy(1980, 2), 'purified'); // Base 2200/2 -> Purified 1980/2
  assert.equal(classifyPowerUpStardustCandy(2250, 2), 'purified'); // Base 2500/2 -> Purified 2250/2
  assert.equal(classifyPowerUpStardustCandy(360, 1, { isLucky: true }), 'purified'); // Lucky Purified 800 * 0.45 = 360
  assert.equal(classifyPowerUpStardustCandy(990, 2, { isLucky: true }), 'purified'); // Lucky Purified 2200 * 0.45 = 990
  assert.equal(classifyPowerUpStardustCandy(800, 1), null); // Normal
  assert.equal(classifyPowerUpStardustCandy(2200, 2), null); // Normal
  assert.equal(classifyPowerUpStardustCandy(400, 1, { isLucky: true }), null); // Normal Lucky

  const costParsed = extractPowerUpCostFromText('POWER UP 961 2\nEVOLVE 50');
  assert.deepEqual(costParsed, { stardust: 961, candy: 2 });

  // 2. Exact Shadow Mankey screenshot OCR payload (with overlapping PokeScale floating HUD lines)
  const shadowMankeyWithHud = parsePokemonScreenshotText(
    `CP233
     PokeScale · Linked 36.06kg ✓
     Stats ▾
     Mankey2D9   Mankey   IVs 2/13/9
     Mankey (XL) · 0.59m · 36.06kg · IVs 2/13/9
     Great   Ultra   48 / 48 HP   IVs
     G#694 Anni
     G694Annihila
     U#407 Anni
     U407Annihila
     IVs Only
     Mankey2D9
     G#1287 Prim
     G1287Primeap
     36.06kg   0.59m
     WEIGHT   FIGHTING   HEIGHT
     Copy Active Nickname
     8,267,582   7,185   579
     STARDUST   MANKEY CANDY   MANKEY CANDY XL
     PURIFY   3,000   3
     POWER UP   961   2
     EVOLVE   50
     GYMS & RAIDS   TRAINER BATTLES
     Karate Chop   10+2`,
    POKEMON_SPECIES
  );
  assert.equal(shadowMankeyWithHud.speciesName, 'Mankey');
  assert.equal(shadowMankeyWithHud.isShadow, true);
  assert.equal(shadowMankeyWithHud.isPurified, false);

  // 3. Even if PURIFY is scrolled off-screen, POWER UP 961 2 alone triggers Shadow!
  const shadowFromPowerUpOnly = parsePokemonScreenshotText(
    `CP 233
     Mankey
     48 / 48 HP
     36.06 kg   0.59 m
     WEIGHT   FIGHTING   HEIGHT
     STARDUST   MANKEY CANDY
     POWER UP   961   2
     EVOLVE   50`,
    POKEMON_SPECIES
  );
  assert.equal(shadowFromPowerUpOnly.isShadow, true);
  assert.equal(shadowFromPowerUpOnly.isPurified, false);

  // 4. Purified Pokémon detected from POWER UP 1,980 2 (0.9x Stardust) without Return move visible
  const purifiedFromPowerUpOnly = parsePokemonScreenshotText(
    `CP 710
     Sableye
     11.00 kg   0.50 m
     WEIGHT   DARK / GHOST   HEIGHT
     STARDUST   SABLEYE CANDY
     POWER UP   1,980   2`,
    POKEMON_SPECIES
  );
  assert.equal(purifiedFromPowerUpOnly.isPurified, true);
  assert.equal(purifiedFromPowerUpOnly.isShadow, false);

  // 5. Two-Step Linker & Scroll Queue merge post-Appraisal scrolled Summary frames (when HUD occludes height/weight)
  const step1TopSummary = parsePokemonScreenshotText(
    `CP 233
     Mankey
     48 / 48 HP
     36.06 kg   0.59 m XL
     WEIGHT   FIGHTING   HEIGHT`,
    POKEMON_SPECIES
  );
  assert.equal(step1TopSummary.isShadow ?? false, false);

  const baseMankeyInput: ScanInput = {
    speciesName: 'Mankey',
    baseHeight: 0.5,
    baseWeight: 28,
    xxlMaxRatio: 1.75,
    height: 0.59,
    weight: 36.06,
    sizeClass: 'XL',
    ivAttack: 10,
    ivDefense: 10,
    ivHp: 10,
    cp: 233,
  };

  const s1 = applyScannedFrameToLinker(
    INITIAL_LINKED_SCAN_STATE,
    baseMankeyInput,
    step1TopSummary,
    POKEMON_SPECIES
  );
  assert.equal(s1.nextLinkState.statusKind, 'awaiting-appraisal');

  const step2Appraisal: LocalScanResult = {
    rawOcrText: 'CP 233\nMankey\n36.06 kg\nAttack\nDefense\nHP',
    speciesName: 'Mankey',
    matchedSpecies: mankeySpecies,
    cp: 233,
    height: 0,
    weight: 36.06,
    sizeClass: 'Normal',
    ivAttack: 2,
    ivDefense: 13,
    ivHp: 9,
    ivVisible: true,
    isShadow: false,
    isPurified: false,
    isLucky: false,
    confidence: 'high',
    notes: '',
  };
  const s2 = applyScannedFrameToLinker(
    s1.nextLinkState,
    s1.nextInput,
    step2Appraisal,
    POKEMON_SPECIES
  );
  assert.equal(s2.nextLinkState.statusKind, 'linked');
  assert.equal(s2.nextInput.ivAttack, 2);
  assert.equal(s2.nextInput.ivDefense, 13);
  assert.equal(s2.nextInput.ivHp, 9);
  assert.equal(s2.nextInput.isShadow ?? false, false);

  // Step 3: User closes Appraisal and scrolls down revealing PURIFY & POWER UP 961 2 while HUD covers height/weight
  const step3ScrolledPartial = parsePokemonScreenshotText(
    `CP 233
     PokeScale · Linked 36.06kg ✓
     Mankey2D9
     STARDUST   MANKEY CANDY
     PURIFY   3,000   3
     POWER UP   961   2
     EVOLVE   50
     Karate Chop   10+2`,
    POKEMON_SPECIES
  );
  assert.equal(step3ScrolledPartial.isShadow, true);

  const s3 = applyScannedFrameToLinker(
    s2.nextLinkState,
    s2.nextInput,
    step3ScrolledPartial,
    POKEMON_SPECIES
  );
  assert.equal(s3.nextLinkState.statusKind, 'linked');
  assert.equal(s3.nextInput.ivAttack, 2);
  assert.equal(s3.nextInput.ivDefense, 13);
  assert.equal(s3.nextInput.ivHp, 9);
  assert.equal(s3.nextInput.isShadow, true);
  assert.equal(s3.nextInput.isPurified ?? false, false);

  // Verify Scroll Queue also preserves linked IVs and merges Shadow status on scrolled frames
  let qLinkState = INITIAL_LINKED_SCAN_STATE;
  let qInput = baseMankeyInput;
  let queue: ScrollQueueEntry[] = [];

  let qRes = applyScannedFrameToScrollQueue(
    qLinkState,
    qInput,
    queue,
    step1TopSummary,
    POKEMON_SPECIES,
    { now: 1000 }
  );
  qLinkState = qRes.nextLinkState;
  qInput = qRes.nextInput;
  queue = qRes.nextQueue;

  qRes = applyScannedFrameToScrollQueue(
    qLinkState,
    qInput,
    queue,
    step2Appraisal,
    POKEMON_SPECIES,
    { now: 2000 }
  );
  qLinkState = qRes.nextLinkState;
  qInput = qRes.nextInput;
  queue = qRes.nextQueue;
  assert.equal(queue[0].ivStatus, 'linked');
  assert.equal(queue[0].input.ivDefense, 13);

  qRes = applyScannedFrameToScrollQueue(
    qLinkState,
    qInput,
    queue,
    step3ScrolledPartial,
    POKEMON_SPECIES,
    { now: 3000 }
  );
  queue = qRes.nextQueue;
  assert.equal(queue.length, 1);
  assert.equal(queue[0].ivStatus, 'linked');
  assert.equal(queue[0].input.ivAttack, 2);
  assert.equal(queue[0].input.isShadow, true);
});

test('Android MainActivity hides Floating HUD Permission card once permission is granted and syncs v1.3.0 naming settings', async () => {
  const fs = await import('node:fs');
  const path = await import('node:path');
  const root = process.cwd();

  const mainKt = fs.readFileSync(
    path.join(root, 'android/app/src/main/java/app/pokescale/scanner/MainActivity.kt'),
    'utf8'
  );
  const engineKt = fs.readFileSync(
    path.join(root, 'android/app/src/main/java/app/pokescale/scanner/engine/ShowcaseEngine.kt'),
    'utf8'
  );

  // Floating HUD Permission card collapses to View.GONE once Settings.canDrawOverlays(this) is true
  assert.ok(mainKt.includes('private lateinit var step1PermissionCard: LinearLayout'));
  assert.ok(mainKt.includes('step1PermissionCard.visibility = if (overlayOk) View.GONE else View.VISIBLE'));

  // Android XXL/XXS arrow & unshaded/small triangle presets, Circled IV styles, and ¹⁰⁰ Perfect symbol parity (no 💯 or ▼ presets)
  assert.ok(mainKt.includes('"⇑" to "⇑"'));
  assert.ok(mainKt.includes('"⇈" to "⇈"'));
  assert.ok(mainKt.includes('"⇓" to "⇓"'));
  assert.ok(mainKt.includes('"⇊" to "⇊"'));
  assert.ok(mainKt.includes('"▽" to "▽"'));
  assert.ok(mainKt.includes('"▾" to "▾"'));
  assert.ok(mainKt.includes('"¹⁰⁰" to "¹⁰⁰"'));
  assert.ok(!mainKt.includes('"💯"'));
  assert.ok(!mainKt.includes('"▼" to "▼"'));
  assert.ok(!mainKt.includes('"♛"'));
  assert.ok(mainKt.includes('ivFormatChipViews'));
  assert.ok(mainKt.includes('circledStyleChipViews'));
  assert.ok(mainKt.includes('perfectSymbolChipViews'));
  assert.ok(mainKt.includes('ShowcaseEngine.saveNamingPreferences'));
  assert.ok(mainKt.includes('"ivFormat":') || engineKt.includes('put("ivFormat",'));
  assert.ok(mainKt.includes('"circledIvStyle":') || engineKt.includes('put("circledIvStyle",'));
  assert.ok(mainKt.includes('"perfectIvSymbol":') || engineKt.includes('put("perfectIvSymbol",'));

  assert.ok(engineKt.includes('fun formatIvSuffix'));
  assert.ok(engineKt.includes('whiteCircledIvs'));
  assert.ok(engineKt.includes('blackCircledIvs'));
  assert.ok(engineKt.includes('fun takeCodePoints'));
  assert.ok(mainKt.includes('WindowInsetsCompat.Type.systemBars()'));
  assert.ok(mainKt.includes('WindowInsetsCompat.Type.displayCutout()'));
  assert.ok(mainKt.includes('isAppearanceLightStatusBars = true'));
});

test('All Android Kotlin files across both github and play product flavors have valid cross-package project imports and balanced delimiters', async () => {
  const fs = await import('node:fs');
  const path = await import('node:path');
  const mainJavaRoot = path.join(process.cwd(), 'android/app/src/main/java');
  const githubJavaRoot = path.join(process.cwd(), 'android/app/src/github/java');
  const playJavaRoot = path.join(process.cwd(), 'android/app/src/play/java');

  function collectKtFiles(dir: string): string[] {
    const out: string[] = [];
    for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
      const full = path.join(dir, entry.name);
      if (entry.isDirectory()) {
        out.push(...collectKtFiles(full));
      } else if (entry.isFile() && entry.name.endsWith('.kt')) {
        out.push(full);
      }
    }
    return out.sort();
  }

  function stripKotlinStringsAndComments(src: string): string {
    let out = '';
    let i = 0;

    function readCodeUntil(stopAtClosingBrace: boolean): void {
      let braceDepth = 0;
      while (i < src.length) {
        if (src.startsWith('//', i)) {
          while (i < src.length && src[i] !== '\n') i++;
        } else if (src.startsWith('/*', i)) {
          i += 2;
          while (i < src.length && !src.startsWith('*/', i)) i++;
          i += 2;
        } else if (src.startsWith('"""', i)) {
          out += '""';
          i += 3;
          readTripleQuotedString();
        } else if (src[i] === '"') {
          out += '""';
          i++;
          readSingleQuotedString();
        } else if (src[i] === "'") {
          out += "''";
          i++;
          while (i < src.length && src[i] !== "'") {
            if (src[i] === '\\') i += 2;
            else i++;
          }
          i++;
        } else if (src[i] === '{') {
          braceDepth++;
          out += '{';
          i++;
        } else if (src[i] === '}') {
          if (stopAtClosingBrace && braceDepth === 0) {
            i++;
            return;
          }
          braceDepth--;
          out += '}';
          i++;
        } else {
          out += src[i];
          i++;
        }
      }
    }

    function readSingleQuotedString(): void {
      while (i < src.length) {
        if (src[i] === '\\') {
          i += 2;
        } else if (src.startsWith('${', i)) {
          out += '+(';
          i += 2;
          readCodeUntil(true);
          out += ')+';
        } else if (src[i] === '"') {
          i++;
          return;
        } else {
          i++;
        }
      }
    }

    function readTripleQuotedString(): void {
      while (i < src.length) {
        if (src.startsWith('"""', i)) {
          i += 3;
          while (i < src.length && src[i] === '"') i++;
          return;
        } else if (src.startsWith('${', i)) {
          out += '+(';
          i += 2;
          readCodeUntil(true);
          out += ')+';
        } else {
          i++;
        }
      }
    }

    readCodeUntil(false);
    return out;
  }

  function verifyFlavorSourceSet(flavorName: string, ktFiles: string[]) {
    assert.ok(ktFiles.length >= 9, `Expected all ${flavorName} Kotlin source files to be present`);

    const topLevelProjectSymbols = new Map<string, string>();
    const parsedFiles = ktFiles.map((filePath) => {
      const raw = fs.readFileSync(filePath, 'utf8');
      const clean = stripKotlinStringsAndComments(raw);
      const pkgMatch = /^package\s+([\w.]+)/m.exec(clean);
      assert.ok(pkgMatch, `Missing package declaration in ${filePath}`);
      const pkg = pkgMatch[1];

      const imports = new Set<string>();
      for (const imp of clean.matchAll(/^import\s+([\w.*]+)/gm)) {
        imports.add(imp[1]);
      }

      for (const decl of clean.matchAll(
        /^(?:data\s+class|sealed\s+class|enum\s+class|class|object|interface)\s+([A-Za-z0-9_]+)/gm
      )) {
        topLevelProjectSymbols.set(decl[1], pkg);
      }

      const pairs: Array<[string, string]> = [
        ['{', '}'],
        ['(', ')'],
        ['[', ']'],
      ];
      for (const [openCh, closeCh] of pairs) {
        let depth = 0;
        for (const ch of clean) {
          if (ch === openCh) depth++;
          else if (ch === closeCh) depth--;
          assert.ok(
            depth >= 0,
            `Unexpected closing "${closeCh}" in ${path.relative(process.cwd(), filePath)} (${flavorName})`
          );
        }
        assert.equal(
          depth,
          0,
          `Unbalanced "${openCh}${closeCh}" in ${path.relative(process.cwd(), filePath)} (net ${depth}, ${flavorName})`
        );
      }

      return { filePath, pkg, imports, clean };
    });

    for (const { filePath, pkg, imports, clean } of parsedFiles) {
      const rel = path.relative(process.cwd(), filePath);
      if (flavorName === 'play') {
        assert.ok(
          !/\bGithubApkUpdater\b/.test(clean),
          `Google Play flavor must contain zero GithubApkUpdater references (found in ${rel})`
        );
      }
      for (const [sym, symPkg] of topLevelProjectSymbols.entries()) {
        if (symPkg === pkg) continue;
        const refRegex = new RegExp(`\\b${sym}\\b`);
        if (refRegex.test(clean)) {
          const hasImport = imports.has(`${symPkg}.${sym}`) || imports.has(`${symPkg}.*`);
          assert.ok(
            hasImport,
            `Missing Kotlin import "${symPkg}.${sym}" in ${rel} (${flavorName} flavor)`
          );
        }
      }
    }
  }

  const mainFiles = collectKtFiles(mainJavaRoot);
  const githubFiles = collectKtFiles(githubJavaRoot);
  const playFiles = collectKtFiles(playJavaRoot);

  verifyFlavorSourceSet('github', [...mainFiles, ...githubFiles]);
  verifyFlavorSourceSet('play', [...mainFiles, ...playFiles]);
});

test('Pokémon with >3 tags (4-tag Shadow Mewtwo CP 4679): masks Appraisal-medallion-clipped weight (141.66kg -> 66kg) and links Summary <-> Appraisal via secondary CP in both orders', async () => {
  const fs = await import('node:fs');
  const path = await import('node:path');

  assert.equal(cpsMatchForSecondaryLink(4679, 4679), true);
  assert.equal(cpsMatchForSecondaryLink(4679, 4125), false);
  assert.equal(cpsMatchForSecondaryLink(undefined, 4679), false);

  const initialInput: ScanInput = {
    speciesName: 'Snorlax',
    baseHeight: 2.1,
    baseWeight: 460,
    xxlMaxRatio: 1.75,
    height: 3.6,
    weight: 950,
    sizeClass: 'XXL',
    ivAttack: 10,
    ivDefense: 10,
    ivHp: 10,
  };

  // 1. Screenshot 1: 4-tag Shadow Mewtwo Summary (CP4679, MewtwoCFF, 4 tags pushing WEIGHT row down, 141.66kg, 2.15m, PURIFY)
  const mewtwoSummary = parsePokemonScreenshotText(
    `CP4679
     2024 03/30
     MewtwoCFF
     107 / 192 HP
     Master League   Level 50
     keep shadow     Best Stats
     141.66kg   PSYCHIC   2.15m
     WEIGHT     PSYCHIC   HEIGHT
     8,269,457   2,301   683
     STARDUST   MEWTWO CANDY   MEWTWO CANDY XL
     3,745 MEWTWO MEGA ENERGY X   8,104 MEWTWO MEGA ENERGY Y
     PURIFY   20,000   20
     GYMS & RAIDS   TRAINER BATTLES
     Psycho Cut   4+1`,
    POKEMON_SPECIES
  );
  assert.equal(mewtwoSummary.speciesName, 'Mewtwo');
  assert.equal(mewtwoSummary.cp, 4679);
  assert.equal(mewtwoSummary.weight, 141.66);
  assert.equal(mewtwoSummary.height, 2.15);
  assert.equal(mewtwoSummary.isShadow, true);

  // 2. Screenshot 2: 4-tag Shadow Mewtwo Appraisal — 3-star medallion covers "141." and "WEIGH", leaving "66kg" and "'T"
  const mewtwoAppraisalClipped66 = parsePokemonScreenshotText(
    `CP4679
     2024 03/30
     MewtwoCFF
     107 / 192 HP
     Master League   Level 50
     keep shadow
     66kg
     T   PSYCHIC
     Attack
     Defense
     HP
     This Mewtwo was caught on 3/30/2024 around Denver, Colorado, United States.`,
    POKEMON_SPECIES,
    { detected: true, ivAttack: 12, ivDefense: 15, ivHp: 15 }
  );
  assert.equal(mewtwoAppraisalClipped66.speciesName, 'Mewtwo');
  assert.equal(mewtwoAppraisalClipped66.cp, 4679);
  // Clipped "66kg" without intact WEIGHT MUST be masked to 0 (never treated as a 66.00kg new Pokémon!)
  assert.equal(mewtwoAppraisalClipped66.weight, 0);
  assert.equal(mewtwoAppraisalClipped66.height, 0);

  // Direction A: Summary -> Appraisal links cleanly via CP 4679 secondary link, keeping 141.66kg, 2.15m, and Shadow!
  const step1 = applyScannedFrameToLinker(
    INITIAL_LINKED_SCAN_STATE,
    initialInput,
    mewtwoSummary,
    POKEMON_SPECIES,
    { now: 1000 }
  );
  assert.equal(step1.nextLinkState.statusKind, 'awaiting-appraisal');
  assert.equal(step1.nextInput.weight, 141.66);
  assert.equal(step1.nextInput.height, 2.15);
  assert.equal(step1.nextInput.isShadow, true);

  const step2 = applyScannedFrameToLinker(
    step1.nextLinkState,
    step1.nextInput,
    mewtwoAppraisalClipped66,
    POKEMON_SPECIES,
    { now: 2500 }
  );
  assert.equal(step2.didResetForNewWeight, false);
  assert.equal(step2.completedFullPokemon, true);
  assert.equal(step2.nextLinkState.isLinked, true);
  assert.equal(step2.nextLinkState.statusKind, 'linked');
  assert.ok(step2.nextLinkState.statusMessage.includes('CP 4679'));
  assert.equal(step2.nextInput.weight, 141.66);
  assert.equal(step2.nextInput.height, 2.15);
  assert.equal(step2.nextInput.ivAttack, 12);
  assert.equal(step2.nextInput.ivDefense, 15);
  assert.equal(step2.nextInput.ivHp, 15);
  assert.equal(step2.nextInput.isShadow, true);

  // Even if a partial decimal suffix survived on Appraisal (e.g. "41.66kg" with WEIGHT still readable),
  // Secondary CP Linking (CP 4679 === CP 4679) STILL prevents a false new-weight wipe and links 12/15/15 onto 141.66kg!
  const mewtwoAppraisalPartialDecimal: LocalScanResult = {
    ...mewtwoAppraisalClipped66,
    weight: 41.66,
  };
  const step2DecimalClip = applyScannedFrameToLinker(
    step1.nextLinkState,
    step1.nextInput,
    mewtwoAppraisalPartialDecimal,
    POKEMON_SPECIES,
    { now: 2600 }
  );
  assert.equal(step2DecimalClip.didResetForNewWeight, false);
  assert.equal(step2DecimalClip.completedFullPokemon, true);
  assert.equal(step2DecimalClip.nextLinkState.isLinked, true);
  assert.equal(step2DecimalClip.nextInput.weight, 141.66);
  assert.equal(step2DecimalClip.nextInput.height, 2.15);
  assert.equal(step2DecimalClip.nextInput.ivAttack, 12);
  assert.equal(step2DecimalClip.nextInput.ivDefense, 15);
  assert.equal(step2DecimalClip.nextInput.ivHp, 15);

  // Direction B: Appraisal FIRST (even with clipped weight 41.66kg or 0kg) -> Close Appraisal to Summary (141.66kg, CP 4679)
  const appFirst1 = applyScannedFrameToLinker(
    INITIAL_LINKED_SCAN_STATE,
    initialInput,
    mewtwoAppraisalPartialDecimal,
    POKEMON_SPECIES,
    { now: 5000 }
  );
  assert.equal(appFirst1.nextLinkState.statusKind, 'awaiting-summary');

  const appFirst2 = applyScannedFrameToLinker(
    appFirst1.nextLinkState,
    appFirst1.nextInput,
    mewtwoSummary,
    POKEMON_SPECIES,
    { now: 6500 }
  );
  assert.equal(appFirst2.didResetForNewWeight, false);
  assert.equal(appFirst2.completedFullPokemon, true);
  assert.equal(appFirst2.nextLinkState.isLinked, true);
  assert.equal(appFirst2.nextInput.weight, 141.66);
  assert.equal(appFirst2.nextInput.height, 2.15);
  assert.equal(appFirst2.nextInput.ivAttack, 12);
  assert.equal(appFirst2.nextInput.ivDefense, 15);
  assert.equal(appFirst2.nextInput.ivHp, 15);
  assert.equal(appFirst2.nextInput.isShadow, true);

  // Guard 1: Swiping sideways inside Appraisal to a DIFFERENT >3-tag Mewtwo (CP 4125, weight 0, IVs 15/13/14)
  // must NOT inherit CP 4679 Mewtwo's 2.15m / 141.66kg Summary!
  const otherMewtwoAppraisal = parsePokemonScreenshotText(
    `CP4125
     Mewtwo
     keep shadow
     52kg
     Attack
     Defense
     HP
     This Mewtwo was caught on 4/02/2024 around Denver, Colorado, United States.`,
    POKEMON_SPECIES,
    { detected: true, ivAttack: 15, ivDefense: 13, ivHp: 14 }
  );
  assert.equal(otherMewtwoAppraisal.weight, 0);
  const afterAppraisalSwipe = applyScannedFrameToLinker(
    step2.nextLinkState,
    step2.nextInput,
    otherMewtwoAppraisal,
    POKEMON_SPECIES,
    { now: 8000 }
  );
  assert.equal(afterAppraisalSwipe.nextLinkState.isLinked, false);
  assert.equal(afterAppraisalSwipe.nextLinkState.statusKind, 'awaiting-summary');
  assert.equal(afterAppraisalSwipe.nextInput.height, 0);
  assert.equal(afterAppraisalSwipe.nextInput.ivAttack, 15);
  assert.equal(afterAppraisalSwipe.nextInput.ivDefense, 13);
  assert.equal(afterAppraisalSwipe.nextInput.ivHp, 14);

  // Guard 2: Summary -> Summary swipe between two different Pokémon that share identical Raid CP (CP 2387)
  // still resets immediately on new weight!
  const raidMewtwoA = parsePokemonScreenshotText(
    `CP2387
     Mewtwo
     122.40kg   PSYCHIC   2.01m
     WEIGHT     PSYCHIC   HEIGHT
     GYMS & RAIDS`,
    POKEMON_SPECIES
  );
  const raidMewtwoB = parsePokemonScreenshotText(
    `CP2387
     Mewtwo
     135.10kg   PSYCHIC   2.12m
     WEIGHT     PSYCHIC   HEIGHT
     GYMS & RAIDS`,
    POKEMON_SPECIES
  );
  const raidStepA = applyScannedFrameToLinker(
    INITIAL_LINKED_SCAN_STATE,
    initialInput,
    raidMewtwoA,
    POKEMON_SPECIES,
    { now: 10_000 }
  );
  const raidStepB = applyScannedFrameToLinker(
    raidStepA.nextLinkState,
    raidStepA.nextInput,
    raidMewtwoB,
    POKEMON_SPECIES,
    { now: 11_000 }
  );
  assert.equal(raidStepB.didResetForNewWeight, true);
  assert.equal(raidStepB.nextInput.weight, 135.1);
  assert.equal(raidStepB.nextInput.height, 2.12);

  // Verify Kotlin parity for Secondary CP Linking & Close Appraisal CP anchor
  const showcaseKt = fs.readFileSync(
    path.join(
      process.cwd(),
      'android/app/src/main/java/app/pokescale/scanner/engine/ShowcaseEngine.kt'
    ),
    'utf8'
  );
  const overlayKt = fs.readFileSync(
    path.join(
      process.cwd(),
      'android/app/src/main/java/app/pokescale/scanner/overlay/PokeScaleOverlayService.kt'
    ),
    'utf8'
  );
  assert.ok(showcaseKt.includes('fun cpsMatchForSecondaryLink'));
  assert.ok(showcaseKt.includes('Linked CP ${summary.cp} ✓'));
  assert.ok(showcaseKt.includes('summaryRestoresTrueWeightForPendingAppraisal'));
  assert.ok(overlayKt.includes(' · CP ${scan.cp}'));
});

test('Ho-Oh 2nd move + Legacy OCR detection (including lncinerate glitch, out-of-order TRAINER BATTLES, 2 charged moves, cross-frame merge) and IVs Only 2+ suffix formatting', async () => {
  const hoOh = findSpeciesByName('Ho-Oh', POKEMON_SPECIES);
  assert.ok(hoOh);

  // 1. Standard Ho-Oh Summary with Incinerate + Brave Bird + Sacred Fire
  const standardHoOh = detectMovesFromOcrText(
    `CP 4340
     Ho-Oh
     131.67kg  FIRE / FLYING  3.18m
     WEIGHT    HEIGHT
     8,248,403 STARDUST  162 HO-OH CANDY
     GYMS & RAIDS   TRAINER BATTLES
     Incinerate 32+6
     Brave Bird 130
     Sacred Fire 120+24`,
    hoOh
  );
  assert.equal(standardHoOh.movesSectionVisible, true);
  assert.equal(standardHoOh.hasSecondMove, true);
  assert.equal(standardHoOh.hasLegacyMove, true);
  assert.ok(standardHoOh.detectedLegacyMoves.includes('Sacred Fire'));

  // 2. ML Kit capital-I -> lowercase-l glitch ("lncinerate")
  const glitchedIncinerate = detectMovesFromOcrText(
    `GYMS & RAIDS   TRAINER BATTLES
     lncinerate 32+6
     Brave Bird 130
     Sacred Fire 120+24`,
    hoOh
  );
  assert.equal(glitchedIncinerate.hasSecondMove, true);
  assert.equal(glitchedIncinerate.hasLegacyMove, true);
  assert.ok(glitchedIncinerate.detectedMoveNames.some((m) => m.toLowerCase() === 'incinerate'));

  // 3. Out-of-order TRAINER BATTLES emitted after Incinerate & Brave Bird
  const outOfOrderBlocks = detectMovesFromOcrText(
    `162 HO-OH CANDY
     Incinerate 32+6
     Brave Bird 130
     Sacred Fire 120+24
     TRAINER BATTLES`,
    hoOh
  );
  assert.equal(outOfOrderBlocks.movesSectionVisible, true);
  assert.equal(outOfOrderBlocks.hasSecondMove, true);
  assert.equal(outOfOrderBlocks.hasLegacyMove, true);

  // 4. Fast move occluded / missed -> 2 distinct Charged Moves without NEW ATTACK still proves 2nd move
  const twoChargedOnly = detectMovesFromOcrText(
    `GYMS & RAIDS   TRAINER BATTLES
     Brave Bird 130
     Sacred Fire 120+24`,
    hoOh
  );
  assert.equal(twoChargedOnly.movesSectionVisible, true);
  assert.equal(twoChargedOnly.hasSecondMove, true);
  assert.equal(twoChargedOnly.hasLegacyMove, true);

  // 5. Single-moved Ho-Oh with NEW ATTACK visible
  const singleMovedHoOh = detectMovesFromOcrText(
    `GYMS & RAIDS   TRAINER BATTLES
     Incinerate 32+6
     Sacred Fire 120+24
     NEW ATTACK 100,000 100`,
    hoOh
  );
  assert.equal(singleMovedHoOh.movesSectionVisible, true);
  assert.equal(singleMovedHoOh.hasSecondMove, false);
  assert.equal(singleMovedHoOh.hasLegacyMove, true);

  // 6. Cross-frame move merge in applyScannedFrameToLinker:
  // Frame 1 (Summary) sees Incinerate + Brave Bird; Frame 2 (scrolled down) sees Sacred Fire -> merges to dualMoved: true
  const initialInput: ScanInput = {
    speciesName: 'Ho-Oh',
    baseHeight: hoOh.baseHeight,
    baseWeight: hoOh.baseWeight,
    xxlMaxRatio: hoOh.xxlMaxRatio,
    height: 3.18,
    weight: 131.67,
    sizeClass: 'Normal',
    ivAttack: 15,
    ivDefense: 14,
    ivHp: 13,
  };
  const frame1 = parsePokemonScreenshotText(
    `CP 4340
     Ho-Oh
     131.67kg  FIRE / FLYING  3.18m
     WEIGHT    HEIGHT
     162 HO-OH CANDY
     GYMS & RAIDS   TRAINER BATTLES
     Incinerate 32+6
     Brave Bird 130`,
    POKEMON_SPECIES
  );
  const frame2 = parsePokemonScreenshotText(
    `CP 4340
     162 HO-OH CANDY
     GYMS & RAIDS   TRAINER BATTLES
     Brave Bird 130
     Sacred Fire 120+24`,
    POKEMON_SPECIES
  );
  const step1 = applyScannedFrameToLinker(
    INITIAL_LINKED_SCAN_STATE,
    initialInput,
    frame1,
    POKEMON_SPECIES,
    { now: 1000 }
  );
  const step2 = applyScannedFrameToLinker(
    step1.nextLinkState,
    step1.nextInput,
    frame2,
    POKEMON_SPECIES,
    { now: 2000 }
  );
  assert.equal(step2.nextInput.dualMoved, true);
  assert.equal(step2.nextInput.legacyMove, true);

  // 7. formatShowcaseNickname with ivsOnly: true appends 2 / + while honoring 12-char limit
  const hoOhIvs = { ivAttack: 15, ivDefense: 14, ivHp: 13 };
  assert.equal(
    formatShowcaseNickname('Ho-Oh', 'Normal', 0, DEFAULT_NAMING_CONFIG, hoOhIvs, {
      ivsOnly: true,
      dualMoved: true,
      legacyMove: true,
    }).text,
    'HoOhFED2+'
  );
  assert.equal(
    formatShowcaseNickname('Ho-Oh', 'Normal', 0, DEFAULT_NAMING_CONFIG, hoOhIvs, {
      ivsOnly: true,
      dualMoved: true,
      legacyMove: false,
    }).text,
    'HoOhFED2'
  );
  assert.equal(
    formatShowcaseNickname('Ho-Oh', 'Normal', 0, DEFAULT_NAMING_CONFIG, hoOhIvs, {
      ivsOnly: true,
      dualMoved: false,
      legacyMove: true,
    }).text,
    'HoOhFED+'
  );
  assert.equal(
    formatShowcaseNickname('Ho-Oh', 'Normal', 0, DEFAULT_NAMING_CONFIG, hoOhIvs, {
      ivsOnly: true,
      dualMoved: false,
      legacyMove: false,
    }).text,
    'HoOhFED'
  );

  // Long species truncation under 12-char budget
  assert.equal(
    formatShowcaseNickname('Feraligatr', 'Normal', 0, DEFAULT_NAMING_CONFIG, { ivAttack: 15, ivDefense: 15, ivHp: 14 }, {
      ivsOnly: true,
      dualMoved: true,
      legacyMove: true,
    }).text,
    'FeraligFFE2+'
  );

  // Perfect IVs (4*) + 2+
  assert.equal(
    formatShowcaseNickname('Ho-Oh', 'Normal', 0, DEFAULT_NAMING_CONFIG, { ivAttack: 15, ivDefense: 15, ivHp: 15 }, {
      ivsOnly: true,
      dualMoved: true,
      legacyMove: true,
    }).text,
    'HoOh4*2+'
  );

  // Circled IVs + 2+
  const circledConfig: NamingConfig = {
    ...DEFAULT_NAMING_CONFIG,
    ivFormat: 'circled',
  };
  assert.equal(
    formatShowcaseNickname('Ho-Oh', 'Normal', 0, circledConfig, hoOhIvs, {
      ivsOnly: true,
      dualMoved: true,
      legacyMove: true,
    }).text,
    'HoOh⓯⑭⑬2+'
  );

  // Custom dualMoveSymbol / legacyMoveSymbol
  const customMoveConfig: NamingConfig = {
    ...DEFAULT_NAMING_CONFIG,
    pvpNaming: {
      ...DEFAULT_NAMING_CONFIG.pvpNaming!,
      dualMoveSymbol: '②',
      legacyMoveSymbol: '†',
    },
  };
  assert.equal(
    formatShowcaseNickname('Ho-Oh', 'Normal', 0, customMoveConfig, hoOhIvs, {
      ivsOnly: true,
      dualMoved: true,
      legacyMove: true,
    }).text,
    'HoOhFED②†'
  );

  // 8. Static Kotlin parity checks across PvpRankingEngine, ShowcaseEngine, PokeScaleOverlayService, and MainActivity
  const fs = await import('node:fs');
  const path = await import('node:path');
  const root = process.cwd();
  const pvpEngineKt = fs.readFileSync(
    path.join(root, 'android/app/src/main/java/app/pokescale/scanner/engine/PvpRankingEngine.kt'),
    'utf8'
  );
  const showcaseKt = fs.readFileSync(
    path.join(root, 'android/app/src/main/java/app/pokescale/scanner/engine/ShowcaseEngine.kt'),
    'utf8'
  );
  const overlayKt = fs.readFileSync(
    path.join(root, 'android/app/src/main/java/app/pokescale/scanner/overlay/PokeScaleOverlayService.kt'),
    'utf8'
  );
  const mainActivityKt = fs.readFileSync(
    path.join(root, 'android/app/src/main/java/app/pokescale/scanner/MainActivity.kt'),
    'utf8'
  );

  assert.ok(pvpEngineKt.includes('fun inferDualMovedFromMoves'));
  assert.ok(pvpEngineKt.includes('chargedMoveRegex'));
  assert.ok(pvpEngineKt.includes('fastMoveRegex'));
  assert.ok(showcaseKt.includes('ocrLines = cleanedOcrLines'));
  assert.ok(showcaseKt.includes('dualMoved: Boolean = false'));
  assert.ok(showcaseKt.includes('legacyMove: Boolean = false'));
  assert.ok(overlayKt.includes('dualMoved = effectiveDualMoved(scan)'));
  assert.ok(overlayKt.includes('legacyMove = effectiveLegacyMove(scan)'));
  assert.ok(mainActivityKt.includes('dualMoved = manualDualMoveFlag'));
  assert.ok(mainActivityKt.includes('legacyMove = manualLegacyFlag'));
});

test('mergeNamingConfigLww syncs naming & HUD preferences across devices via Last-Write-Wins and migrates legacy symbols', () => {
  const remoteCustomized: Partial<NamingConfig> = {
    maxLength: 12,
    scoreDigits: 4,
    xxsScoreDigits: 3,
    order: 'symbol-score-name',
    separator: '',
    lettersOnly: true,
    nameCase: 'upper',
    appendHexIvs: true,
    ivFormat: 'circled',
    circledIvStyle: 'all-black',
    perfectIvSymbol: '💯',
    symbols: {
      XXL: '⇑',
      XL: '',
      Normal: '',
      XS: '',
      XXS: '▾',
    },
    pvpNaming: {
      greatPrefix: 'GL',
      ultraPrefix: 'UL',
      dualMoveSymbol: '②',
      legacyMoveSymbol: '†',
      shadowPrefix: 'Ⓢ',
      purifiedPrefix: 'Ⓟ',
      rankDigits: 3,
      defaultXxlCombo: true,
    },
  };

  // 1. Fresh install (localUpdatedAtMs = 0) pulls remote settings (ts = 1000) and sanitizes 💯 -> ¹⁰⁰
  const freshPull = mergeNamingConfigLww(DEFAULT_NAMING_CONFIG, 0, remoteCustomized, 1000);
  assert.equal(freshPull.appliedRemote, true);
  assert.equal(freshPull.updatedAtMs, 1000);
  assert.equal(freshPull.config.ivFormat, 'circled');
  assert.equal(freshPull.config.circledIvStyle, 'all-black');
  assert.equal(freshPull.config.perfectIvSymbol, '¹⁰⁰');
  assert.equal(freshPull.config.symbols.XXL, '⇑');
  assert.equal(freshPull.config.symbols.XXS, '▾');
  assert.equal(freshPull.config.pvpNaming?.defaultXxlCombo, true);
  assert.equal(freshPull.config.pvpNaming?.rankDigits, 3);

  // 2. Newer local settings (ts = 2000) beat older remote settings (ts = 1000)
  const localNewer: NamingConfig = {
    ...DEFAULT_NAMING_CONFIG,
    ivFormat: 'hex',
    symbols: { ...DEFAULT_NAMING_CONFIG.symbols, XXL: '▲' },
  };
  const localWins = mergeNamingConfigLww(localNewer, 2000, remoteCustomized, 1000);
  assert.equal(localWins.appliedRemote, false);
  assert.equal(localWins.updatedAtMs, 2000);
  assert.equal(localWins.config.symbols.XXL, '▲');

  // 3. Corrupt / null remote namingConfig preserves local config cleanly
  const corruptRemote = mergeNamingConfigLww(localNewer, 500, null, 9999);
  assert.equal(corruptRemote.appliedRemote, false);
  assert.equal(corruptRemote.updatedAtMs, 500);
  assert.equal(corruptRemote.config.symbols.XXL, '▲');
});

test('Size-only formatting (XXL, XXS, XL) appends dual and legacy move suffixes within 12-code-point budget and stays in parity across Web and Android', async () => {
  const bulbaIvs = { ivAttack: 0, ivDefense: 14, ivHp: 11 };

  // 1. XXL with IVs + dualMoved / legacyMove
  assert.equal(
    formatShowcaseNickname('Bulbasaur', 'XXL', 1074, DEFAULT_NAMING_CONFIG, bulbaIvs, {
      dualMoved: true,
      legacyMove: true,
    }).text,
    'X1074Bu0EB2+'
  );
  assert.equal(
    formatShowcaseNickname('Bulbasaur', 'XXL', 1074, DEFAULT_NAMING_CONFIG, bulbaIvs, {
      dualMoved: true,
      legacyMove: false,
    }).text,
    'X1074Bul0EB2'
  );
  assert.equal(
    formatShowcaseNickname('Bulbasaur', 'XXL', 1074, DEFAULT_NAMING_CONFIG, bulbaIvs, {
      dualMoved: false,
      legacyMove: true,
    }).text,
    'X1074Bul0EB+'
  );

  // 2. XXL without IVs (ivs: null)
  assert.equal(
    formatShowcaseNickname('Bulbasaur', 'XXL', 1074, DEFAULT_NAMING_CONFIG, null, {
      dualMoved: true,
      legacyMove: true,
    }).text,
    'X1074Bulba2+'
  );

  // 3. XXL with Perfect IVs (15/15/15 -> 4*)
  assert.equal(
    formatShowcaseNickname(
      'Bulbasaur',
      'XXL',
      1074,
      DEFAULT_NAMING_CONFIG,
      { ivAttack: 15, ivDefense: 15, ivHp: 15 },
      { dualMoved: true, legacyMove: true }
    ).text,
    'X1074Bul4*2+'
  );

  // 4. XXS with IVs
  assert.equal(
    formatShowcaseNickname(
      'Pidgey',
      'XXS',
      85,
      DEFAULT_NAMING_CONFIG,
      { ivAttack: 9, ivDefense: 14, ivHp: 12 },
      { dualMoved: true, legacyMove: true }
    ).text,
    'x085Pid9EC2+'
  );

  // 5. XL with forceIncludeSize: true
  assert.equal(
    formatShowcaseNickname(
      'Snorlax',
      'XL',
      895,
      DEFAULT_NAMING_CONFIG,
      { ivAttack: 14, ivDefense: 12, ivHp: 15 },
      { forceIncludeSize: true, dualMoved: true, legacyMove: true }
    ).text,
    '0895SnoECF2+'
  );

  // 6. Circled IVs + custom dual/legacy symbols on XXL stay within 12 code points
  const customCircledConfig: NamingConfig = {
    ...DEFAULT_NAMING_CONFIG,
    ivFormat: 'circled',
    pvpNaming: {
      ...DEFAULT_NAMING_CONFIG.pvpNaming!,
      dualMoveSymbol: '②',
      legacyMoveSymbol: '†',
    },
  };
  const circledXxl = formatShowcaseNickname(
    'Bulbasaur',
    'XXL',
    1074,
    customCircledConfig,
    bulbaIvs,
    { dualMoved: true, legacyMove: true }
  );
  assert.equal(circledXxl.text, 'X1074Bu⓪⑭⑪②†');
  assert.equal(codePointLength(circledXxl.text), 12);

  // 7. buildShowcaseCsv outputs 2+ suffix for saved XXL scans with dualMoved & legacyMove
  const savedScan: SavedScan = {
    id: 'test-bulba-xxl',
    createdAt: '2026-12-08T15:00:00.000Z',
    source: 'ocr',
    speciesName: 'Bulbasaur',
    baseHeight: 0.7,
    baseWeight: 6.9,
    xxlMaxRatio: 1.75,
    height: 1.14,
    weight: 12.1,
    sizeClass: 'XXL',
    ivAttack: 0,
    ivDefense: 14,
    ivHp: 11,
    dualMoved: true,
    legacyMove: true,
    score: calculateShowcaseScore({
      speciesName: 'Bulbasaur',
      baseHeight: 0.7,
      baseWeight: 6.9,
      xxlMaxRatio: 1.75,
      height: 1.14,
      weight: 12.1,
      sizeClass: 'XXL',
      ivAttack: 0,
      ivDefense: 14,
      ivHp: 11,
    }),
  };
  const csv = buildShowcaseCsv([savedScan], DEFAULT_NAMING_CONFIG);
  assert.ok(csv.includes('2+'), `Expected CSV to include 2+ move suffix, got:\n${csv}`);

  // 8. Static Web + Kotlin parity checks for Size-only dualMoved & legacyMove propagation
  const fs = await import('node:fs');
  const path = await import('node:path');
  const root = process.cwd();
  const pvpCardTsx = fs.readFileSync(
    path.join(root, 'src/components/PvpLeagueCard.tsx'),
    'utf8'
  );
  const showcaseKt = fs.readFileSync(
    path.join(root, 'android/app/src/main/java/app/pokescale/scanner/engine/ShowcaseEngine.kt'),
    'utf8'
  );
  const overlayKt = fs.readFileSync(
    path.join(root, 'android/app/src/main/java/app/pokescale/scanner/overlay/PokeScaleOverlayService.kt'),
    'utf8'
  );
  const mainActivityKt = fs.readFileSync(
    path.join(root, 'android/app/src/main/java/app/pokescale/scanner/MainActivity.kt'),
    'utf8'
  );

  assert.ok(pvpCardTsx.includes('forceIncludeSize: true, dualMoved, legacyMove'));
  assert.ok(pvpCardTsx.includes('dualMoved, legacyMove, isShadow, isPurified'));

  assert.ok(showcaseKt.includes('dualMoved = resolvedDualMoved'));
  assert.ok(showcaseKt.includes('legacyMove = resolvedLegacyMove'));
  assert.ok(showcaseKt.includes('dualMoved = active.dualMoved'));
  assert.ok(showcaseKt.includes('legacyMove = active.legacyMove'));
  assert.ok(showcaseKt.includes('dualMoved = mergedDualMoved'));
  assert.ok(showcaseKt.includes('legacyMove = mergedLegacyMove'));

  assert.ok(overlayKt.includes('private fun formatDefaultSizeNickname('));
  assert.ok(overlayKt.includes('is SelectedHudOption.DefaultSize -> {'));
  assert.ok(overlayKt.includes('formatDefaultSizeNickname(scan, namingPrefs)'));
  assert.ok(overlayKt.includes('val defaultSizeString = formatDefaultSizeNickname(scan, namingPrefs)'));
  assert.ok((overlayKt.match(/forceIncludeSize = true,\s*dualMoved =/g) ?? []).length >= 2);

  assert.ok((mainActivityKt.match(/dualMoved = manualDualMoveFlag/g) ?? []).length >= 3);
  assert.ok((mainActivityKt.match(/legacyMove = manualLegacyFlag/g) ?? []).length >= 3);
});

test('Latios Zen Headbutt + Luster Purge + NEW ATTACK never false-triggers 2nd move, detects Luster Purge Legacy, ignores DRAGON / PSYCHIC, and stays sticky across scroll-up', async () => {
  const latios = findSpeciesByName('Latios', POKEMON_SPECIES);
  assert.ok(latios, 'Latios must exist in POKEMON_SPECIES');

  // 1. Latios screenshot 1: Zen Headbutt + Luster Purge + NEW ATTACK
  const latiosWithNewAttack = detectMovesFromOcrText(
    `CP 3672
     Latios
     85.73kg  DRAGON / PSYCHIC  3.05m XXL
     WEIGHT   HEIGHT
     POWER UP 9,000 12
     GYMS & RAIDS   TRAINER BATTLES
     Zen Headbutt 11
     Luster Purge
     NEW ATTACK 100,000 100`,
    latios
  );
  assert.equal(latiosWithNewAttack.movesSectionVisible, true);
  assert.equal(latiosWithNewAttack.hasSecondMove, false);
  assert.equal(latiosWithNewAttack.hasLegacyMove, true);
  assert.deepEqual(latiosWithNewAttack.detectedLegacyMoves, ['Luster Purge']);
  assert.deepEqual(latiosWithNewAttack.detectedMoveNames, ['Zen Headbutt', 'Luster Purge']);

  // 2. Without NEW ATTACK visible, 1 Fast + 1 Charged (2 total moves) must NOT claim dual-moved
  const latiosNoNewAttack = detectMovesFromOcrText(
    `GYMS & RAIDS   TRAINER BATTLES
     Zen Headbutt 11
     Luster Purge`,
    latios
  );
  assert.equal(latiosNoNewAttack.hasSecondMove, null);
  assert.equal(latiosNoNewAttack.hasLegacyMove, true);
  assert.deepEqual(latiosNoNewAttack.detectedMoveNames, ['Zen Headbutt', 'Luster Purge']);
  assert.equal(inferDualMovedFromMoves(['Zen Headbutt', 'Luster Purge']), false);
  assert.equal(hasLegacyMoveForSpecies('Latios', ['Zen Headbutt', 'Luster Purge']), true);

  // 3. True dual-moved Latios (2 Charged Moves = 3 total moves, no NEW ATTACK)
  const latiosDualMoved = detectMovesFromOcrText(
    `GYMS & RAIDS   TRAINER BATTLES
     Zen Headbutt 11
     Luster Purge
     Dragon Claw`,
    latios
  );
  assert.equal(latiosDualMoved.hasSecondMove, true);
  assert.equal(latiosDualMoved.hasLegacyMove, true);
  assert.equal(latiosDualMoved.detectedMoveNames.length, 3);

  // 4. Scroll down then scroll back up in applyScannedFrameToLinker (screenshots 01:07 -> 01:14)
  const initialInput: ScanInput = {
    speciesName: 'Latios',
    baseHeight: latios.baseHeight,
    baseWeight: latios.baseWeight,
    xxlMaxRatio: latios.xxlMaxRatio,
    height: 3.05,
    weight: 85.73,
    sizeClass: 'XXL',
    ivAttack: 10,
    ivDefense: 10,
    ivHp: 10,
  };
  const topSummaryFrame = parsePokemonScreenshotText(
    `CP 3672
     Latios
     85.73kg  DRAGON / PSYCHIC  3.05m XXL
     WEIGHT   HEIGHT`,
    POKEMON_SPECIES
  );
  const appraisalFrame = parsePokemonScreenshotText(
    `Latios
     85.73kg  DRAGON / PSYCHIC
     WEIGHT
     IV 14/15/13`,
    POKEMON_SPECIES
  );
  // Scrolled down with LATIOS CANDY off-screen (species unknown on this partial frame)
  const scrolledMovesFrame = parsePokemonScreenshotText(
    `GYMS & RAIDS   TRAINER BATTLES
     Zen Headbutt 11
     Luster Purge
     NEW ATTACK 100,000 100`,
    POKEMON_SPECIES
  );
  const scrolledBackUpFrame = parsePokemonScreenshotText(
    `CP 3672
     Latios
     85.73kg  DRAGON / PSYCHIC  3.05m XXL
     WEIGHT   HEIGHT`,
    POKEMON_SPECIES
  );

  const s1 = applyScannedFrameToLinker(
    INITIAL_LINKED_SCAN_STATE,
    initialInput,
    topSummaryFrame,
    POKEMON_SPECIES,
    { now: 1000 }
  );
  assert.equal(s1.nextInput.dualMoved, false);
  assert.equal(s1.nextInput.legacyMove, false);
  assert.deepEqual(s1.nextInput.detectedMoves, []);

  const s2 = applyScannedFrameToLinker(
    s1.nextLinkState,
    s1.nextInput,
    appraisalFrame,
    POKEMON_SPECIES,
    { now: 2000 }
  );
  assert.equal(s2.completedFullPokemon, true);
  assert.equal(s2.nextInput.ivAttack, 14);
  assert.equal(s2.nextInput.ivDefense, 15);
  assert.equal(s2.nextInput.ivHp, 13);
  assert.equal(s2.nextInput.dualMoved, false);

  const s3 = applyScannedFrameToLinker(
    s2.nextLinkState,
    s2.nextInput,
    scrolledMovesFrame,
    POKEMON_SPECIES,
    { now: 3000 }
  );
  assert.equal(s3.nextInput.dualMoved, false);
  assert.equal(s3.nextInput.confirmedSingleMoved, true);
  assert.equal(s3.nextInput.legacyMove, true);
  assert.deepEqual(s3.nextInput.detectedMoves, ['Zen Headbutt', 'Luster Purge']);

  const s4 = applyScannedFrameToLinker(
    s3.nextLinkState,
    s3.nextInput,
    scrolledBackUpFrame,
    POKEMON_SPECIES,
    { now: 4000 }
  );
  assert.equal(s4.nextInput.dualMoved, false);
  assert.equal(s4.nextInput.confirmedSingleMoved, true);
  assert.equal(s4.nextInput.legacyMove, true);

  const latiosIvs = { ivAttack: 14, ivDefense: 15, ivHp: 13 };
  const latiosScore = calculateShowcaseScore(s4.nextInput).totalScore;
  assert.equal(latiosScore, 1112);

  const triangleConfig: NamingConfig = {
    ...DEFAULT_NAMING_CONFIG,
    symbols: { ...DEFAULT_NAMING_CONFIG.symbols, XXL: '▲' },
  };
  assert.equal(
    formatShowcaseNickname('Latios', 'XXL', latiosScore, triangleConfig, latiosIvs, {
      dualMoved: s4.nextInput.dualMoved,
      legacyMove: s4.nextInput.legacyMove,
    }).text,
    '▲1112LatEFD+'
  );
  assert.equal(
    formatShowcaseNickname('Latios', 'XXL', latiosScore, DEFAULT_NAMING_CONFIG, latiosIvs, {
      dualMoved: s4.nextInput.dualMoved,
      legacyMove: s4.nextInput.legacyMove,
    }).text,
    'X1112LatEFD+'
  );
  assert.equal(
    formatShowcaseNickname('Latios', 'XXL', latiosScore, DEFAULT_NAMING_CONFIG, latiosIvs, {
      ivsOnly: true,
      dualMoved: s4.nextInput.dualMoved,
      legacyMove: s4.nextInput.legacyMove,
    }).text,
    'LatiosEFD+'
  );

  // 5. Drill Peck substring collision regression (PECK must not match inside Drill Peck)
  const drillPeckOnly = detectMovesFromOcrText(
    `GYMS & RAIDS   TRAINER BATTLES
     Wing Attack
     Drill Peck`,
    findSpeciesByName('Zapdos', POKEMON_SPECIES)
  );
  assert.deepEqual(drillPeckOnly.detectedMoveNames, ['Wing Attack', 'Drill Peck']);
  assert.equal(drillPeckOnly.hasSecondMove, null);
  assert.equal(inferDualMovedFromMoves(['Wing Attack', 'Drill Peck']), false);

  // 6. Full TS SPECIES_LEGACY_MOVES <-> Kotlin PvpRankingEngine.kt speciesLegacyMoves parity
  const fs = await import('node:fs');
  const path = await import('node:path');
  const root = process.cwd();
  const pvpEngineKt = fs.readFileSync(
    path.join(root, 'android/app/src/main/java/app/pokescale/scanner/engine/PvpRankingEngine.kt'),
    'utf8'
  );
  const showcaseKt = fs.readFileSync(
    path.join(root, 'android/app/src/main/java/app/pokescale/scanner/engine/ShowcaseEngine.kt'),
    'utf8'
  );

  const ktLegacyStart = pvpEngineKt.indexOf('private val speciesLegacyMoves');
  const ktLegacyEnd = pvpEngineKt.indexOf('private val fastMoveRegex', ktLegacyStart);
  const ktLegacyBlock = pvpEngineKt.slice(ktLegacyStart, ktLegacyEnd);
  const ktLegacyMap = new Map<string, Set<string>>();
  for (const m of ktLegacyBlock.matchAll(/"([a-z0-9-]+)"\s+to\s+listOf\(([^)]+)\)/g)) {
    const moves = new Set<string>(
      [...m[2].matchAll(/"([^"]+)"/g)].map((x) => x[1])
    );
    ktLegacyMap.set(m[1], moves);
  }

  for (const [speciesKey, expectedMoves] of Object.entries(SPECIES_LEGACY_MOVES)) {
    const ktMoves = ktLegacyMap.get(speciesKey);
    assert.ok(ktMoves, `Kotlin speciesLegacyMoves missing species "${speciesKey}"`);
    for (const move of expectedMoves) {
      assert.ok(
        ktMoves.has(move),
        `Kotlin speciesLegacyMoves["${speciesKey}"] missing legacy move "${move}"`
      );
    }
  }

  assert.ok(pvpEngineKt.includes('matchEntire'));
  assert.ok(pvpEngineKt.includes('fun hasLegacyMoveForSpecies'));
  assert.ok(pvpEngineKt.includes('dualTypeRegex'));
  assert.ok(showcaseKt.includes('confirmedSingleMoved'));
});

test('Android Floating HUD v1.3.4 UX enhancements & Settings controls static parity', async () => {
  const fs = await import('node:fs');
  const path = await import('node:path');
  const root = process.cwd();
  const overlayKt = fs.readFileSync(
    path.join(root, 'android/app/src/main/java/app/pokescale/scanner/overlay/PokeScaleOverlayService.kt'),
    'utf8'
  );
  const mainActivityKt = fs.readFileSync(
    path.join(root, 'android/app/src/main/java/app/pokescale/scanner/MainActivity.kt'),
    'utf8'
  );

  for (const sym of [
    'DraggableOverlayLayout',
    'onInterceptTouchEvent',
    'scaledTouchSlop',
    'OverlayHudPreferences',
    'autoCollapseOnCopy: Boolean = false',
    'hapticOnLockOrCopy: Boolean = true',
    'saveHudPosition',
    'resetHudPosition',
    'setHudMinimized',
    'applyHudOpacity',
    'performHapticTick',
  ]) {
    assert.ok(overlayKt.includes(sym), `PokeScaleOverlayService.kt missing "${sym}"`);
  }

  for (const sym of [
    'buildFloatingHudSettingsCard',
    'Overlay Opacity',
    'Auto-Collapse on Copy',
    'Haptic Tick on IV Lock & Copy',
    'Reset Saved HUD Position',
  ]) {
    assert.ok(mainActivityKt.includes(sym), `MainActivity.kt missing "${sym}"`);
  }
});

test('Reliable XXS detection (badge priority, XX5 garble, 0.50x rounding, 2-step preservation) & Appraisal-only PvP parity', async () => {
  // 1. Left-column XS weight badge + right-column XXS height badge -> XXS
  const xsWeightWithXxsHeight = parsePokemonScreenshotText(
    `CP 387
     Slakoth
     14.01kg XS   0.40m XXS
     WEIGHT       HEIGHT
     SLAKOTH CANDY`,
    POKEMON_SPECIES
  );
  assert.equal(xsWeightWithXxsHeight.matchedSpecies?.name, 'Slakoth');
  assert.equal(xsWeightWithXxsHeight.sizeClass, 'XXS');

  // 2. Left-column XS weight badge + missed XXS badge with 2-decimal 0.50x height (0.15m / 0.30m) -> XXS
  const pidgeyXxsRounded = parsePokemonScreenshotText(
    `CP 112
     Pidgey
     0.85kg XS   0.15m
     WEIGHT      HEIGHT
     PIDGEY CANDY`,
    POKEMON_SPECIES
  );
  assert.equal(pidgeyXxsRounded.matchedSpecies?.name, 'Pidgey');
  assert.equal(pidgeyXxsRounded.sizeClass, 'XXS');

  // 3. ML Kit XX5 OCR garble on XXS pill -> XXS
  const xx5Garble = parsePokemonScreenshotText(
    `CP 250
     Pidgey
     0.90kg   0.14m XX5
     WEIGHT   HEIGHT
     PIDGEY CANDY`,
    POKEMON_SPECIES
  );
  assert.equal(xx5Garble.sizeClass, 'XXS');

  // 4. 2-step scanLinker preserves XXS symmetrically with XXL
  const summaryStep = parsePokemonScreenshotText(
    `CP 387
     Slakoth
     14.01kg   0.40m XXS
     WEIGHT    HEIGHT
     SLAKOTH CANDY`,
    POKEMON_SPECIES
  );
  const appraisalStep = parsePokemonScreenshotText(
    `CP 387
     Slakoth
     14.01kg
     WEIGHT
     Attack Defense HP
     This Slakoth was caught on 12/7/2026.`,
    POKEMON_SPECIES,
    { detected: true, ivAttack: 1, ivDefense: 10, ivHp: 9 }
  );
  const baseScanInput: ScanInput = {
    speciesName: 'Pidgeot',
    baseHeight: 1.5,
    baseWeight: 39.5,
    xxlMaxRatio: 1.75,
    height: 1.5,
    weight: 39.5,
    sizeClass: 'Normal',
    ivAttack: 10,
    ivDefense: 10,
    ivHp: 10,
  };
  const s1 = applyScannedFrameToLinker(INITIAL_LINKED_SCAN_STATE, baseScanInput, summaryStep, POKEMON_SPECIES);
  assert.equal(s1.nextInput.sizeClass, 'XXS');
  const s2 = applyScannedFrameToLinker(s1.nextLinkState, s1.nextInput, appraisalStep, POKEMON_SPECIES);
  assert.equal(s2.completedFullPokemon, true);
  assert.equal(s2.nextInput.sizeClass, 'XXS');

  // 5. Static Kotlin parity checks for ShowcaseEngine.kt & PokeScaleOverlayService.kt
  const fs = await import('node:fs');
  const path = await import('node:path');
  const root = process.cwd();
  const showcaseKt = fs.readFileSync(
    path.join(root, 'android/app/src/main/java/app/pokescale/scanner/engine/ShowcaseEngine.kt'),
    'utf8'
  );
  const overlayKt = fs.readFileSync(
    path.join(root, 'android/app/src/main/java/app/pokescale/scanner/overlay/PokeScaleOverlayService.kt'),
    'utf8'
  );

  assert.ok(showcaseKt.includes('fun extractExplicitSizeBadge'));
  assert.ok(showcaseKt.includes('val ivsDetected: Boolean = ivLinked'));
  assert.ok(showcaseKt.includes('baseHeight * 0.50 + 0.005'));
  assert.ok(showcaseKt.includes('summary.sizeClass == "XXS" || appraisal?.sizeClass == "XXS"'));
  assert.ok(overlayKt.includes('fun isAppraisalOnlyPvpReady'));
  assert.ok(overlayKt.includes('PvP Ready'));
});

test('Wimpod Candy XL wrap, leaked HUD noise, physical height guard, teal pill & post-appraisal upgrade parity', async () => {
  // 1. Wrapped "370 / WIMPOD CANDY / XL" & reordered "STARDUST / WIMPOD CANDY / WIMPOD CANDY / XL"
  //    with missed XXS pill OCR on Wimpod (0.25m / 0.50m = 0.50x) -> MUST be XXS, never XL
  const wimpodWrappedCandyXl = parsePokemonScreenshotText(
    `CP 143
     Wimpod
     44 / 44 HP
     2.64kg   0.25m
     WEIGHT   BUG / WATER   HEIGHT
     8,166,712   1,996   370
     STARDUST   WIMPOD CANDY   WIMPOD CANDY
     XL
     POWER UP   1,300   2
     EVOLVE   400`,
    POKEMON_SPECIES
  );
  assert.equal(wimpodWrappedCandyXl.matchedSpecies?.name, 'Wimpod');
  assert.equal(wimpodWrappedCandyXl.height, 0.25);
  assert.equal(wimpodWrappedCandyXl.weight, 2.64);
  assert.equal(wimpodWrappedCandyXl.sizeClass, 'XXS');

  // 2. Full-screen capture containing leaked PokeScale HUD lines (WimpodC13, Wimpod (XL), XL Size, 0261WimpoC13)
  const wimpodWithHudNoise = parsePokemonScreenshotText(
    `PokeScale · Linked 2.64kg ✓
     WimpodC13
     Wimpod (XL) · 0.25m · 2.64kg · IVs 12/1/3
     XL Size
     0261WimpoC13
     IVs Only
     CP 143
     Wimpod
     44 / 44 HP
     2.64kg   0.25m
     WEIGHT   HEIGHT
     8,166,712   1,996   370
     STARDUST   WIMPOD CANDY   WIMPOD CANDY
     XL`,
    POKEMON_SPECIES
  );
  assert.equal(wimpodWithHudNoise.matchedSpecies?.name, 'Wimpod');
  assert.equal(wimpodWithHudNoise.sizeClass, 'XXS');

  // 3. Physical height-ratio guard: spurious XL badge with 0.50x height -> XXS;
  //    spurious XS weight badge with 1.60x XXL height (missed XXL text) -> XXL
  const spuriousXlWithXxsHeight = parsePokemonScreenshotText(
    `CP 143
     Wimpod
     2.64kg XL   0.25m
     WEIGHT      HEIGHT
     WIMPOD CANDY`,
    POKEMON_SPECIES
  );
  assert.equal(spuriousXlWithXxsHeight.sizeClass, 'XXS');

  const spuriousXsWithXxlHeight = parsePokemonScreenshotText(
    `CP 418
     Pidgey
     1.20kg XS   0.48m
     WEIGHT      HEIGHT
     PIDGEY CANDY`,
    POKEMON_SPECIES
  );
  assert.equal(spuriousXsWithXxlHeight.sizeClass, 'XXL');

  // 4. Visual teal-pill detection on Cutiefly (baseHeight = 0.1m, 0.06m = 0.60x -> XXS when teal pill detected)
  const cutieflyTealPill = parsePokemonScreenshotText(
    `CP 210
     Cutiefly
     0.12kg   0.06m
     WEIGHT   HEIGHT
     CUTIEFLY CANDY`,
    POKEMON_SPECIES,
    undefined,
    'unknown',
    true
  );
  assert.equal(cutieflyTealPill.matchedSpecies?.name, 'Cutiefly');
  assert.equal(cutieflyTealPill.sizeClass, 'XXS');

  // 5. Post-Appraisal Summary frame upgrades stale 'XS' sizeClass to 'XXS' when teal pill / XXS badge lands
  //    (e.g. Cutiefly 0.06m = 0.60x initially missed teal pill -> 'XS', next frame detects teal pill -> 'XXS')
  const appraisalCutiefly = parsePokemonScreenshotText(
    `CP 210
     Cutiefly
     0.12kg
     WEIGHT
     Attack Defense HP
     This Cutiefly was caught on 12/10/2026.`,
    POKEMON_SPECIES,
    { detected: true, ivAttack: 12, ivDefense: 1, ivHp: 3 }
  );
  const summaryCutieflyNoPill = parsePokemonScreenshotText(
    `CP 210
     Cutiefly
     0.12kg   0.06m
     WEIGHT   HEIGHT
     CUTIEFLY CANDY`,
    POKEMON_SPECIES
  );
  assert.equal(summaryCutieflyNoPill.sizeClass, 'XS');

  const cutieflyInitialInput: ScanInput = {
    speciesName: 'Cutiefly',
    baseHeight: 0.1,
    baseWeight: 0.2,
    xxlMaxRatio: 1.55,
    height: 0.06,
    weight: 0.12,
    sizeClass: 'Normal',
    ivAttack: 12,
    ivDefense: 1,
    ivHp: 3,
  };
  const preLinked = applyScannedFrameToLinker(
    INITIAL_LINKED_SCAN_STATE,
    cutieflyInitialInput,
    appraisalCutiefly,
    POKEMON_SPECIES
  );
  const linkedPartial = applyScannedFrameToLinker(
    preLinked.nextLinkState,
    preLinked.nextInput,
    summaryCutieflyNoPill,
    POKEMON_SPECIES
  );
  assert.equal(linkedPartial.completedFullPokemon, true);
  assert.equal(linkedPartial.nextInput.sizeClass, 'XS');

  const postAppraisalXxs = applyScannedFrameToLinker(
    linkedPartial.nextLinkState,
    linkedPartial.nextInput,
    cutieflyTealPill,
    POKEMON_SPECIES
  );
  assert.equal(postAppraisalXxs.completedFullPokemon, true);
  assert.equal(postAppraisalXxs.nextInput.sizeClass, 'XXS');

  // 6. Static Kotlin parity checks for new XXS hardening symbols
  const fs = await import('node:fs');
  const path = await import('node:path');
  const root = process.cwd();
  const scannerKt = fs.readFileSync(
    path.join(root, 'android/app/src/main/java/app/pokescale/scanner/engine/AppraisalBarScanner.kt'),
    'utf8'
  );
  const showcaseKt = fs.readFileSync(
    path.join(root, 'android/app/src/main/java/app/pokescale/scanner/engine/ShowcaseEngine.kt'),
    'utf8'
  );
  const overlayKt = fs.readFileSync(
    path.join(root, 'android/app/src/main/java/app/pokescale/scanner/overlay/PokeScaleOverlayService.kt'),
    'utf8'
  );

  assert.ok(scannerKt.includes('fun detectHeightTealSizePill'));
  assert.ok(showcaseKt.includes('heightTealPillDetected: Boolean = false'));
  assert.ok(showcaseKt.includes('candyRowTopY'));
  assert.ok(showcaseKt.includes('upgradedSizeClass'));
  assert.ok(overlayKt.includes('fun filterOwnHudLines') || overlayKt.includes('private fun filterOwnHudLines'));
  assert.ok(overlayKt.includes('detectHeightTealSizePill'));
});

test('Shadow/Purified name prefixes, dual Shadow+Purified PvP evaluation, final league CP & XS vs XXS fix parity', async () => {
  // 1. Shadow & Purified prefix presets in formatPvpNickname and formatShowcaseNickname
  assert.equal(SHADOW_PURIFIED_PREFIX_PRESETS.length, 4);
  assert.equal(
    formatPvpNickname({
      speciesName: 'Pikachu',
      league: 'G',
      rank: 24,
      isShadow: true,
    }),
    'GⓈ24Pikachu'
  );
  assert.equal(
    formatPvpNickname({
      speciesName: 'Pikachu',
      league: 'G',
      rank: 24,
      isPurified: true,
    }),
    'GⓅ24Pikachu'
  );
  assert.equal(
    formatPvpNickname({
      speciesName: 'Pikachu',
      league: 'G',
      rank: 24,
      isShadow: true,
      shadowPrefix: '●',
      purifiedPrefix: '○',
    }),
    'G●24Pikachu'
  );
  assert.equal(
    formatPvpNickname({
      speciesName: 'Pikachu',
      league: 'G',
      rank: 24,
      isPurified: true,
      shadowPrefix: '●',
      purifiedPrefix: '○',
    }),
    'G○24Pikachu'
  );
  assert.equal(
    formatPvpNickname({
      speciesName: 'Pikachu',
      league: 'G',
      rank: 24,
      isShadow: true,
      shadowPrefix: 'S',
      purifiedPrefix: 'P',
    }),
    'GS24Pikachu'
  );
  assert.equal(
    formatPvpNickname({
      speciesName: 'Pikachu',
      league: 'G',
      rank: 24,
      isPurified: true,
      shadowPrefix: 'S',
      purifiedPrefix: 'P',
    }),
    'GP24Pikachu'
  );
  assert.equal(
    formatPvpNickname({
      speciesName: 'Pikachu',
      league: 'G',
      rank: 24,
      isShadow: true,
      shadowPrefix: '',
      purifiedPrefix: '',
    }),
    'G24Pikachu'
  );
  assert.equal(
    formatPvpNickname({
      speciesName: 'Bulbasaur',
      league: 'G',
      rank: 10,
      dualMoved: true,
      legacyMove: true,
      isShadow: true,
    }),
    'GⓈ10Bulbas2+'
  );
  assert.equal(
    formatShowcaseNickname(
      'Mewtwo',
      'Normal',
      0,
      DEFAULT_NAMING_CONFIG,
      { ivAttack: 15, ivDefense: 14, ivHp: 15 },
      { ivsOnly: true, isShadow: true }
    ).text,
    'ⓈMewtwoFEF'
  );
  assert.equal(
    formatShowcaseNickname(
      'Sableye',
      'Normal',
      0,
      DEFAULT_NAMING_CONFIG,
      { ivAttack: 15, ivDefense: 15, ivHp: 15 },
      { ivsOnly: true, isPurified: true }
    ).text,
    'ⓅSableye4*'
  );

  // mergeNamingConfigLww preserves explicit empty "" ("Off") shadow/purified prefixes
  const offConfig: NamingConfig = {
    ...DEFAULT_NAMING_CONFIG,
    pvpNaming: {
      ...DEFAULT_NAMING_CONFIG.pvpNaming!,
      shadowPrefix: '',
      purifiedPrefix: '',
    },
  };
  const mergedOff = mergeNamingConfigLww(DEFAULT_NAMING_CONFIG, 1000, offConfig, 2000);
  assert.equal(mergedOff.appliedRemote, true);
  assert.equal(mergedOff.config.pvpNaming?.shadowPrefix, '');
  assert.equal(mergedOff.config.pvpNaming?.purifiedPrefix, '');

  // 2. computePurifiedIvs & evaluatePurifiedPvpStages (+2/+2/+2 IVs capped at 15, Lv >= 25)
  assert.deepEqual(computePurifiedIvs(1, 14, 15), {
    ivAttack: 3,
    ivDefense: 15,
    ivHp: 15,
  });

  const sableye = findSpeciesByName('Sableye')!;
  const purSableye = evaluatePurifiedPvpStages(sableye, 1, 13, 13, POKEMON_SPECIES, 380);
  assert.deepEqual(purSableye.purifiedIvs, { ivAttack: 3, ivDefense: 15, ivHp: 15 });
  assert.equal(purSableye.purifiedLevel, 25);
  assert.ok(purSableye.purifiedCurrentCp !== null && purSableye.purifiedCurrentCp < 1500);
  const purSableyeGl = purSableye.evaluation.stages[0]?.leagues.find((l) => l.league === 'G');
  assert.ok(purSableyeGl && purSableyeGl.rank >= 1 && purSableyeGl.targetCp <= 1500);

  // High-CP Shadow Machop purified to Lv 25 Machamp exceeds GL 1500 CP -> GL hidden, UL included
  const machop = findSpeciesByName('Machop')!;
  const machamp = findSpeciesByName('Machamp')!;
  const purMachop = evaluatePurifiedPvpStages(machop, 0, 12, 13, POKEMON_SPECIES, 300);
  assert.equal(purMachop.purifiedLevel, 25);
  const machampStage = purMachop.evaluation.stages.find((st) => st.species.id === machamp.id);
  assert.ok(machampStage);
  assert.equal(machampStage.leagues.some((l) => l.league === 'G'), false);
  assert.ok(machampStage.leagues.some((l) => l.league === 'U'));
  assert.ok(
    machampStage.skippedLeagues.some((sk) => sk.league === 'G' && sk.reason.includes('Purified Lv25'))
  );

  // Purified candidate logging via buildPvpCandidateFromTap override fields
  const purLogged = buildPvpCandidateFromTap({
    tap: {
      kind: 'pvp-league',
      stage: purSableye.evaluation.stages[0],
      rankEntry: purSableyeGl!,
      nickname: `GⓅ${purSableyeGl!.rank}Sableye`,
    },
    input: {
      speciesName: 'Sableye',
      baseHeight: sableye.baseHeight,
      baseWeight: sableye.baseWeight,
      height: 0.5,
      weight: 11,
      sizeClass: 'Normal',
      ivAttack: 1,
      ivDefense: 13,
      ivHp: 13,
      cp: 380,
      isShadow: true,
    },
    scannedSpeciesObj: sableye,
    catalog: POKEMON_SPECIES,
    namingConfig: DEFAULT_NAMING_CONFIG,
    overrideIvs: { atkIv: 3, defIv: 15, staIv: 15 },
    overrideCurrentCp: purSableye.purifiedCurrentCp,
    overrideCurrentLevel: 25,
    overrideIsShadow: false,
    overrideIsPurified: true,
  });
  assert.ok(purLogged);
  assert.equal(purLogged.isShadow, false);
  assert.equal(purLogged.isPurified, true);
  assert.equal(purLogged.atkIv, 3);
  assert.equal(purLogged.defIv, 15);
  assert.equal(purLogged.staIv, 15);
  assert.equal(purLogged.currentLevel, 25);

  // 3. XS vs XXS regressions: explicit XS at 0.50x, XXS Weight + XS Height, XXS Weight + unbadged XS, false teal pill on XS
  const explicitXsBoundary = parsePokemonScreenshotText(
    `CP 312
     Pidgey
     0.95kg XS   0.15m XS
     WEIGHT      HEIGHT
     PIDGEY CANDY`,
    POKEMON_SPECIES
  );
  assert.equal(explicitXsBoundary.sizeClass, 'XS');

  const xxsWeightXsHeight = parsePokemonScreenshotText(
    `CP 450
     Pidgey
     0.65kg XXS   0.20m XS
     WEIGHT       HEIGHT
     PIDGEY CANDY`,
    POKEMON_SPECIES
  );
  assert.equal(xxsWeightXsHeight.sizeClass, 'XS');

  const xxsWeightUnbadgedXsHeight = parsePokemonScreenshotText(
    `CP 180
     Wimpod
     4.10kg XXS   0.34m
     WEIGHT       HEIGHT
     WIMPOD CANDY`,
    POKEMON_SPECIES
  );
  assert.equal(xxsWeightUnbadgedXsHeight.sizeClass, 'XS');

  const falseTealPillOnXs = parsePokemonScreenshotText(
    `CP 500
     Pikachu
     4.10kg   0.27m
     WEIGHT   HEIGHT
     PIKACHU CANDY`,
    POKEMON_SPECIES,
    undefined,
    'unknown',
    true
  );
  assert.equal(falseTealPillOnXs.sizeClass, 'XS');

  // 4. Static Kotlin parity checks
  const fs = await import('node:fs');
  const path = await import('node:path');
  const root = process.cwd();
  const showcaseKt = fs.readFileSync(
    path.join(root, 'android/app/src/main/java/app/pokescale/scanner/engine/ShowcaseEngine.kt'),
    'utf8'
  );
  const pvpEngineKt = fs.readFileSync(
    path.join(root, 'android/app/src/main/java/app/pokescale/scanner/engine/PvpRankingEngine.kt'),
    'utf8'
  );
  const scannerKt = fs.readFileSync(
    path.join(root, 'android/app/src/main/java/app/pokescale/scanner/engine/AppraisalBarScanner.kt'),
    'utf8'
  );
  const overlayKt = fs.readFileSync(
    path.join(root, 'android/app/src/main/java/app/pokescale/scanner/overlay/PokeScaleOverlayService.kt'),
    'utf8'
  );
  const mainActivityKt = fs.readFileSync(
    path.join(root, 'android/app/src/main/java/app/pokescale/scanner/MainActivity.kt'),
    'utf8'
  );

  assert.ok(showcaseKt.includes('pvpShadowPrefix'));
  assert.ok(showcaseKt.includes('pvpPurifiedPrefix'));
  assert.ok(showcaseKt.includes('hasSummaryHeight: Boolean = false'));
  assert.ok(showcaseKt.includes('tealPillAllowsXxs'));
  assert.ok(pvpEngineKt.includes('data class PurifiedPvpEvaluation'));
  assert.ok(pvpEngineKt.includes('fun computePurifiedIvs'));
  assert.ok(pvpEngineKt.includes('fun evaluatePurifiedPvpStages'));
  assert.ok(scannerKt.includes('g >= 180 && b >= 180'));
  assert.ok(overlayKt.includes('PurifiedIvsOnly'));
  assert.ok(overlayKt.includes('@${entry.targetCp}CP'));
  assert.ok(overlayKt.includes('Purify (+2)'));
  assert.ok(mainActivityKt.includes('etPvpShadowPrefix'));
  assert.ok(mainActivityKt.includes('etPvpPurifiedPrefix'));
  assert.ok(mainActivityKt.includes('pvpStatusPresetChipViews'));
  assert.ok(mainActivityKt.includes('@${entry.targetCp}CP'));
});

test('Android Tasker automation intents, transparent trampoline Activity, BroadcastReceiver, and Vibrator haptics satisfy static contracts', async () => {
  const fs = await import('node:fs');
  const path = await import('node:path');
  const root = process.cwd();

  const manifest = fs.readFileSync(
    path.join(root, 'android/app/src/main/AndroidManifest.xml'),
    'utf8'
  );
  const themesXml = fs.readFileSync(
    path.join(root, 'android/app/src/main/res/values/themes.xml'),
    'utf8'
  );
  const overlayControlActivityKt = fs.readFileSync(
    path.join(
      root,
      'android/app/src/main/java/app/pokescale/scanner/overlay/OverlayControlActivity.kt'
    ),
    'utf8'
  );
  const overlayControlReceiverKt = fs.readFileSync(
    path.join(
      root,
      'android/app/src/main/java/app/pokescale/scanner/overlay/OverlayControlReceiver.kt'
    ),
    'utf8'
  );
  const overlayKt = fs.readFileSync(
    path.join(
      root,
      'android/app/src/main/java/app/pokescale/scanner/overlay/PokeScaleOverlayService.kt'
    ),
    'utf8'
  );
  const mainActivityKt = fs.readFileSync(
    path.join(root, 'android/app/src/main/java/app/pokescale/scanner/MainActivity.kt'),
    'utf8'
  );

  // Manifest contracts
  assert.ok(manifest.includes('android.permission.VIBRATE'));
  assert.ok(manifest.includes('android:name=".overlay.PokeScaleOverlayService"'));
  assert.ok(manifest.includes('android:exported="false"'));
  assert.ok(manifest.includes('android:name=".overlay.OverlayControlActivity"'));
  assert.ok(manifest.includes('android:theme="@style/Theme.PokeScale.Transparent"'));
  assert.ok(!manifest.includes('android:noHistory="true"'));
  assert.ok(manifest.includes('app.pokescale.scanner.action.START_OVERLAY'));
  assert.ok(manifest.includes('app.pokescale.scanner.action.STOP_OVERLAY'));
  assert.ok(manifest.includes('app.pokescale.scanner.action.TOGGLE_OVERLAY'));
  assert.ok(manifest.includes('android:scheme="pokescale"'));
  assert.ok(manifest.includes('android:host="overlay"'));
  assert.ok(manifest.includes('android:name=".overlay.OverlayControlReceiver"'));
  assert.ok(manifest.includes('android:exported="true"'));

  // Transparent theme contract
  assert.ok(themesXml.includes('Theme.PokeScale.Transparent'));

  // Trampoline Activity & Receiver contracts
  assert.ok(overlayControlActivityKt.includes('PokeScaleOverlayService.ACTION_START'));
  assert.ok(overlayControlActivityKt.includes('PokeScaleOverlayService.ACTION_STOP'));
  assert.ok(overlayControlActivityKt.includes('PokeScaleOverlayService.ACTION_TOGGLE'));
  assert.ok(overlayControlActivityKt.includes('PokeScaleOverlayService.stopRunningOverlay'));
  assert.ok(overlayControlReceiverKt.includes('PokeScaleOverlayService.ACTION_START'));
  assert.ok(overlayControlReceiverKt.includes('PokeScaleOverlayService.ACTION_STOP'));
  assert.ok(overlayControlReceiverKt.includes('PokeScaleOverlayService.ACTION_TOGGLE'));
  assert.ok(overlayControlReceiverKt.includes('PokeScaleOverlayService.stopRunningOverlay'));

  // Haptics & unified stop helper contracts
  assert.ok(overlayKt.includes('const val ACTION_TOGGLE'));
  assert.ok(overlayKt.includes('fun stopRunningOverlay'));
  assert.ok(overlayKt.includes('fun performHapticTick'));
  assert.ok(overlayKt.includes('VibratorManager'));
  assert.ok(overlayKt.includes('VibrationEffect.createOneShot'));
  assert.ok(overlayKt.includes('VibrationAttributes.USAGE_MEDIA'));
  assert.ok(mainActivityKt.includes('fun buildTaskerAutomationCard'));
  assert.ok(mainActivityKt.includes('PokeScaleOverlayService.stopRunningOverlay'));
  assert.ok(mainActivityKt.includes('PokeScaleOverlayService.performHapticTick'));
});

test('Gender-branched PvP evolutions & dimorphic stats (Lechonk/Oinkologne, Ralts/Kirlia, Snorunt, Burmy, Combee, Salandit, Indeedee, Basculin) match Web and Android', async () => {
  const fs = await import('node:fs');
  const path = await import('node:path');
  const root = process.cwd();

  const lechonk = POKEMON_SPECIES.find((s) => s.dexNumber === 915)!;
  const oinkMale = POKEMON_SPECIES.find((s) => s.dexNumber === 916 && s.form === 'MALE')!;
  const oinkFemale = POKEMON_SPECIES.find((s) => s.dexNumber === 916 && s.form === 'FEMALE')!;
  assert.ok(lechonk);
  assert.equal(oinkMale.name, 'Oinkologne (Male)');
  assert.equal(oinkMale.baseAttack, 186);
  assert.equal(oinkMale.baseDefense, 153);
  assert.equal(oinkMale.baseStamina, 242);
  assert.equal(oinkFemale.name, 'Oinkologne (Female)');
  assert.equal(oinkFemale.baseAttack, 169);
  assert.equal(oinkFemale.baseDefense, 162);
  assert.equal(oinkFemale.baseStamina, 251);

  assert.equal(formatPvpStageLabel('Oinkologne (Male)'), 'Oinkologne ♂');
  assert.equal(formatPvpStageLabel('Oinkologne (Female)'), 'Oinkologne ♀');
  assert.equal(isGenderSensitivePvpSpecies(lechonk, POKEMON_SPECIES), true);

  // 1. Lechonk gender-branched PvP stages & distinct Male vs Female GL/UL ranks
  const lechonkMaleStages = getReachableEvolutionStages(lechonk, POKEMON_SPECIES, 'male');
  assert.deepEqual(
    lechonkMaleStages.map((s) => s.name),
    ['Oinkologne (Male)', 'Lechonk']
  );
  const lechonkFemaleStages = getReachableEvolutionStages(lechonk, POKEMON_SPECIES, 'female');
  assert.deepEqual(
    lechonkFemaleStages.map((s) => s.name),
    ['Oinkologne (Female)', 'Lechonk']
  );
  const lechonkAllStages = getReachableEvolutionStages(lechonk, POKEMON_SPECIES, 'unknown');
  assert.deepEqual(
    lechonkAllStages.map((s) => s.name).sort(),
    ['Lechonk', 'Oinkologne (Female)', 'Oinkologne (Male)']
  );

  const maleEval = evaluatePvpStages(lechonk, 0, 15, 14, POKEMON_SPECIES, null, 'male');
  const femaleEval = evaluatePvpStages(lechonk, 0, 15, 14, POKEMON_SPECIES, null, 'female');
  const maleGl = maleEval.stages[0].leagues.find((l) => l.league === 'G')!;
  const femaleGl = femaleEval.stages[0].leagues.find((l) => l.league === 'G')!;
  assert.notEqual(maleGl.rank, femaleGl.rank);
  assert.notEqual(maleGl.targetCp, femaleGl.targetCp);

  // 2. Direct OCR + gender disambiguation on Oinkologne & Indeedee
  const oinkSummaryText = `CP 1480
Oinkologne
88.4kg   NORMAL   0.98m
120   LECHONK CANDY`;
  assert.equal(
    parsePokemonScreenshotText(oinkSummaryText, POKEMON_SPECIES, undefined, 'female').speciesName,
    'Oinkologne (Female)'
  );
  assert.equal(
    parsePokemonScreenshotText(oinkSummaryText, POKEMON_SPECIES, undefined, 'male').speciesName,
    'Oinkologne (Male)'
  );

  const indeedeeSummaryText = `CP 1950
Indeedee
27.5kg   PSYCHIC / NORMAL   0.90m
40   INDEEDEE CANDY`;
  assert.equal(
    parsePokemonScreenshotText(indeedeeSummaryText, POKEMON_SPECIES, undefined, 'female').speciesName,
    'Indeedee (Female)'
  );
  assert.equal(
    parsePokemonScreenshotText(indeedeeSummaryText, POKEMON_SPECIES, undefined, 'male').speciesName,
    'Indeedee (Male)'
  );

  // 3. Ralts & Kirlia: Female excludes Gallade; Male keeps both Gardevoir and Gallade
  const ralts = POKEMON_SPECIES.find((s) => s.dexNumber === 280)!;
  const kirlia = POKEMON_SPECIES.find((s) => s.dexNumber === 281)!;
  assert.deepEqual(
    getReachableEvolutionStages(ralts, POKEMON_SPECIES, 'female').map((s) => s.name),
    ['Gardevoir', 'Kirlia', 'Ralts']
  );
  assert.deepEqual(
    getReachableEvolutionStages(ralts, POKEMON_SPECIES, 'male')
      .map((s) => s.name)
      .sort(),
    ['Gallade', 'Gardevoir', 'Kirlia', 'Ralts']
  );
  assert.deepEqual(
    getReachableEvolutionStages(kirlia, POKEMON_SPECIES, 'female').map((s) => s.name),
    ['Gardevoir', 'Kirlia']
  );
  assert.deepEqual(
    getReachableEvolutionStages(kirlia, POKEMON_SPECIES, 'male')
      .map((s) => s.name)
      .sort(),
    ['Gallade', 'Gardevoir', 'Kirlia']
  );

  // 4. Snorunt: Male excludes Froslass; Female keeps Glalie and Froslass
  const snorunt = POKEMON_SPECIES.find((s) => s.dexNumber === 361)!;
  assert.deepEqual(
    getReachableEvolutionStages(snorunt, POKEMON_SPECIES, 'male').map((s) => s.name),
    ['Glalie', 'Snorunt']
  );
  assert.deepEqual(
    getReachableEvolutionStages(snorunt, POKEMON_SPECIES, 'female')
      .map((s) => s.name)
      .sort(),
    ['Froslass', 'Glalie', 'Snorunt']
  );

  // 5. Combee & Salandit: Male cannot evolve!
  const combee = POKEMON_SPECIES.find((s) => s.dexNumber === 415)!;
  const salandit = POKEMON_SPECIES.find((s) => s.dexNumber === 757)!;
  assert.deepEqual(
    getReachableEvolutionStages(combee, POKEMON_SPECIES, 'male').map((s) => s.name),
    ['Combee']
  );
  assert.deepEqual(
    getReachableEvolutionStages(combee, POKEMON_SPECIES, 'female').map((s) => s.name),
    ['Vespiquen', 'Combee']
  );
  assert.deepEqual(
    getReachableEvolutionStages(salandit, POKEMON_SPECIES, 'male').map((s) => s.name),
    ['Salandit']
  );
  assert.deepEqual(
    getReachableEvolutionStages(salandit, POKEMON_SPECIES, 'female').map((s) => s.name),
    ['Salazzle', 'Salandit']
  );

  // 6. Burmy cloak lock + gender branch (Male -> Mothim; Female -> matching-cloak Wormadam)
  const burmyTrash = POKEMON_SPECIES.find((s) => s.dexNumber === 412 && s.form === 'TRASH')!;
  assert.deepEqual(
    getReachableEvolutionStages(burmyTrash, POKEMON_SPECIES, 'male').map((s) => s.name),
    ['Mothim', 'Burmy (Trash)']
  );
  assert.deepEqual(
    getReachableEvolutionStages(burmyTrash, POKEMON_SPECIES, 'female').map((s) => s.name),
    ['Wormadam (Trash)', 'Burmy (Trash)']
  );

  // 7. Basculin White-Striped -> Basculegion Male/Female
  const basculinWs = POKEMON_SPECIES.find((s) => s.id === '0550-basculin-white_striped')!;
  assert.deepEqual(
    getReachableEvolutionStages(basculinWs, POKEMON_SPECIES, 'male').map((s) => s.name),
    ['Basculegion (Male)', 'Basculin (White-Striped)']
  );
  assert.deepEqual(
    getReachableEvolutionStages(basculinWs, POKEMON_SPECIES, 'female').map((s) => s.name),
    ['Basculegion (Female)', 'Basculin (White-Striped)']
  );

  // 8. 2-step linker propagates gender from Summary to Appraisal-linked ScanInput
  const lechonkSummary = parsePokemonScreenshotText(
    `CP 310
Lechonk
10.5kg   NORMAL   0.52m
120   LECHONK CANDY`,
    POKEMON_SPECIES,
    undefined,
    'female'
  );
  assert.equal(lechonkSummary.gender, 'female');
  const step1 = applyScannedFrameToLinker(
    INITIAL_LINKED_SCAN_STATE,
    {
      speciesName: 'Lechonk',
      baseHeight: 0.5,
      baseWeight: 10.2,
      height: 0.52,
      weight: 10.5,
      sizeClass: 'Normal',
      ivAttack: 10,
      ivDefense: 10,
      ivHp: 10,
    },
    lechonkSummary,
    POKEMON_SPECIES,
    { now: 1000 }
  );
  const lechonkAppraisal = parsePokemonScreenshotText(
    `CP 310
Lechonk
10.5kg
This Lechonk was caught on 12/16/2026.`,
    POKEMON_SPECIES,
    { detected: true, ivAttack: 0, ivDefense: 15, ivHp: 14 },
    'unknown'
  );
  const step2 = applyScannedFrameToLinker(
    step1.nextLinkState,
    step1.nextInput,
    lechonkAppraisal,
    POKEMON_SPECIES,
    { now: 2500 }
  );
  assert.equal(step2.completedFullPokemon, true);
  assert.equal(step2.nextInput.gender, 'female');

  // 9. Byte-identical Web and Android speciesSeed.json
  const webSeed = fs.readFileSync(path.join(root, 'src/data/speciesSeed.json'), 'utf8');
  const androidSeed = fs.readFileSync(
    path.join(root, 'android/app/src/main/assets/speciesSeed.json'),
    'utf8'
  );
  assert.equal(webSeed, androidSeed);
});

test('XXL & XXS size-before-PvP combo defaults ON for both Web & Android and migrates cleanly', async () => {
  const fs = await import('node:fs');
  const path = await import('node:path');
  const root = process.cwd();

  // 1. Default ON for both XXL and XXS PvP combos
  assert.equal(DEFAULT_PVP_NAMING_CONFIG.defaultXxlCombo, true);
  assert.equal(DEFAULT_PVP_NAMING_CONFIG.defaultXxsCombo, true);

  // 2. XXL Shadow Tentacool -> ▲1026U●585Te (size prefix before PvP rank)
  assert.equal(
    formatPvpNickname({
      speciesName: 'Tentacruel',
      league: 'U',
      rank: 585,
      isShadow: true,
      shadowPrefix: '●',
      xxlScore: 1026,
      xxlSymbol: '▲',
      scoreDigits: 4,
      maxLength: 12,
    }),
    '▲1026U●585Te'
  );

  // 3. XXS Bulbasaur -> x240G10Bul2+ (XXS size prefix before PvP rank)
  assert.equal(
    formatPvpNickname({
      speciesName: 'Bulbasaur',
      league: 'G',
      rank: 10,
      dualMoved: true,
      legacyMove: true,
      xxlScore: 240,
      xxlSymbol: 'x',
      scoreDigits: 3,
      maxLength: 12,
    }),
    'x240G10Bul2+'
  );

  // 4. Legacy config migration: missing defaultXxsCombo upgrades both to true; explicit false stays false
  const legacyRemote: Partial<NamingConfig> = {
    maxLength: 12,
    order: 'symbol-score-name',
    pvpNaming: {
      greatPrefix: 'G',
      ultraPrefix: 'U',
      dualMoveSymbol: '2',
      legacyMoveSymbol: '+',
      shadowPrefix: 'Ⓢ',
      purifiedPrefix: 'Ⓟ',
      rankDigits: 0,
      defaultXxlCombo: false,
    },
  };
  const migrated = mergeNamingConfigLww(DEFAULT_NAMING_CONFIG, 0, legacyRemote, 5000);
  assert.equal(migrated.config.pvpNaming?.defaultXxlCombo, true);
  assert.equal(migrated.config.pvpNaming?.defaultXxsCombo, true);

  const explicitOffRemote: Partial<NamingConfig> = {
    maxLength: 12,
    order: 'symbol-score-name',
    pvpNaming: {
      greatPrefix: 'G',
      ultraPrefix: 'U',
      dualMoveSymbol: '2',
      legacyMoveSymbol: '+',
      shadowPrefix: 'Ⓢ',
      purifiedPrefix: 'Ⓟ',
      rankDigits: 0,
      defaultXxlCombo: false,
      defaultXxsCombo: false,
    },
  };
  const keptOff = mergeNamingConfigLww(DEFAULT_NAMING_CONFIG, 0, explicitOffRemote, 6000);
  assert.equal(keptOff.config.pvpNaming?.defaultXxlCombo, false);
  assert.equal(keptOff.config.pvpNaming?.defaultXxsCombo, false);

  // 5. Android Kotlin parity contracts
  const showcaseKt = fs.readFileSync(
    path.join(root, 'android/app/src/main/java/app/pokescale/scanner/engine/ShowcaseEngine.kt'),
    'utf8'
  );
  const pvpEngineKt = fs.readFileSync(
    path.join(root, 'android/app/src/main/java/app/pokescale/scanner/engine/PvpRankingEngine.kt'),
    'utf8'
  );
  const overlayKt = fs.readFileSync(
    path.join(root, 'android/app/src/main/java/app/pokescale/scanner/overlay/PokeScaleOverlayService.kt'),
    'utf8'
  );
  const mainActivityKt = fs.readFileSync(
    path.join(root, 'android/app/src/main/java/app/pokescale/scanner/MainActivity.kt'),
    'utf8'
  );

  assert.ok(showcaseKt.includes('pvpDefaultXxsCombo'));
  assert.ok(showcaseKt.includes('defaultXxsCombo'));
  assert.ok(showcaseKt.includes('val gender: PokemonGender = PokemonGender.UNKNOWN'));
  assert.ok(pvpEngineKt.includes('fun isGenderSensitivePvpSpecies'));
  assert.ok(pvpEngineKt.includes('fun formatPvpStageLabel'));
  assert.ok(pvpEngineKt.includes('gender: PokemonGender = PokemonGender.UNKNOWN'));
  assert.ok(overlayKt.includes('includeXxsComboInPvp'));
  assert.ok(overlayKt.includes('resolvePvpSizeCombo'));
  assert.ok(overlayKt.includes('btnToggleGender'));
  assert.ok(mainActivityKt.includes('switchPvpDefaultXxsCombo'));
  assert.ok(mainActivityKt.includes('manualGenderChipViews'));
});

test('Android Closed Beta banner uses exact zero-PII Google Group & Play Store testing URLs and is wired into Web/PWA', async () => {
  const fs = await import('node:fs');
  const path = await import('node:path');
  const root = process.cwd();

  const bannerTsx = fs.readFileSync(
    path.join(root, 'src/components/AndroidClosedBetaBanner.tsx'),
    'utf8'
  );
  const appTsx = fs.readFileSync(path.join(root, 'src/App.tsx'), 'utf8');
  const apkPanelTsx = fs.readFileSync(
    path.join(root, 'src/components/AndroidApkPanel.tsx'),
    'utf8'
  );

  assert.ok(bannerTsx.includes('https://groups.google.com/g/pokescale-testers'));
  assert.ok(bannerTsx.includes('https://play.google.com/apps/testing/app.pokescale.scanner'));
  assert.ok(bannerTsx.includes('Android Closed Beta (Google Play)'));
  assert.ok(bannerTsx.includes('Member emails hidden'));
  assert.ok(bannerTsx.includes('100% free, ad-free, and'));
  assert.ok(bannerTsx.includes('same Gmail active in Google Play Store'));
  assert.ok(bannerTsx.includes('pokescale.androidBetaBannerDismissed.v1'));
  assert.ok(bannerTsx.includes('isIOS'));
  assert.ok(bannerTsx.includes('rel="noopener noreferrer"'));
  assert.ok(!bannerTsx.includes('Play Billing') && !bannerTsx.includes('AdMob'));
  assert.ok(!bannerTsx.includes('mailto:') && !bannerTsx.includes('@gmail.com'));
  assert.ok(appTsx.includes('<AndroidClosedBetaBanner variant="banner" />'));
  assert.ok(apkPanelTsx.includes('<AndroidClosedBetaBanner variant="card" />'));
  assert.ok(!apkPanelTsx.includes('Play Billing'));
});

test('Screen-order move detection, normalizeMoveOrder, and moveOrderReliable export parity across Web & Android', async () => {
  const fs = await import('node:fs');
  const path = await import('node:path');
  const { detectMovesFromOcrText, normalizeMoveOrder } = await import('./pvpRanking');
  const { buildSilphScopeWebExport } = await import('./pvpCandidates');

  const charizard = findSpeciesByName('Charizard', POKEMON_SPECIES);
  assert.ok(charizard);

  // Charged 1 is an Elite/Legacy move (Blast Burn) placed above normal Charged 2 (Dragon Claw)
  const dualMoveOcr = `
    POWER UP
    GYMS & RAIDS
    TRAINER BATTLES
    Wing Attack 10
    Blast Burn 110
    Dragon Claw 50
  `;
  const dualRes = detectMovesFromOcrText(dualMoveOcr, charizard);
  assert.deepEqual(dualRes.detectedMoveNames, ['Wing Attack', 'Blast Burn', 'Dragon Claw']);
  assert.equal(dualRes.hasLegacyMove, true);
  assert.equal(dualRes.hasSecondMove, true);
  assert.equal(dualRes.moveOrderReliable, true);

  // Single charged move -> moveOrderReliable must be false
  const singleMoveOcr = `
    GYMS & RAIDS
    Wing Attack 10
    Blast Burn 110
    NEW ATTACK
  `;
  const singleRes = detectMovesFromOcrText(singleMoveOcr, charizard);
  assert.equal(singleRes.hasSecondMove, false);
  assert.equal(singleRes.moveOrderReliable, false);

  // normalizeMoveOrder puts Fast before Charged while preserving Charged 1 -> Charged 2 order
  assert.deepEqual(
    normalizeMoveOrder(['Blast Burn', 'Dragon Claw', 'Wing Attack', 'Blast Burn']),
    ['Wing Attack', 'Blast Burn', 'Dragon Claw']
  );

  // buildSilphScopeWebExport includes moveOrderReliable when true and omits when false
  const exportJsonReliable = buildSilphScopeWebExport([
    {
      id: 'charizard|1498|0/15/14|charizard|G',
      loggedAtMs: 1000,
      updatedAtMs: 1000,
      scannedSpecies: 'Charizard',
      targetSpecies: 'Charizard',
      league: 'G',
      cpCap: 1500,
      currentCp: 1498,
      currentLevel: 19,
      targetLevel: 19,
      targetCp: 1498,
      atkIv: 0,
      defIv: 15,
      staIv: 14,
      ivPercent: 64.4,
      rank: 2,
      statProductPct: 99.8,
      isShadow: false,
      isPurified: false,
      isLucky: false,
      dualMoved: true,
      legacyMove: true,
      detectedMoves: ['Wing Attack', 'Blast Burn', 'Dragon Claw'],
      moveOrderReliable: true,
      evolveCandyCost: null,
      pvpNickname: 'G2Charizar2+',
      sourceDevice: 'web',
    },
  ]);
  const decodedReliable = JSON.parse(
    Buffer.from(exportJsonReliable.url.split('#import=')[1], 'base64url').toString('utf8')
  );
  assert.equal(decodedReliable.candidates[0].moveOrderReliable, true);

  // Static Kotlin parity checks
  const root = process.cwd();
  const pvpKt = fs.readFileSync(
    path.join(root, 'android/app/src/main/java/app/pokescale/scanner/engine/PvpRankingEngine.kt'),
    'utf8'
  );
  const showcaseKt = fs.readFileSync(
    path.join(root, 'android/app/src/main/java/app/pokescale/scanner/engine/ShowcaseEngine.kt'),
    'utf8'
  );
  const storeKt = fs.readFileSync(
    path.join(root, 'android/app/src/main/java/app/pokescale/scanner/pvp/PvpCandidateStore.kt'),
    'utf8'
  );
  assert.ok(pvpKt.includes('fun normalizeMoveOrder'));
  assert.ok(pvpKt.includes('val moveOrderReliable: Boolean'));
  assert.ok(showcaseKt.includes('PvpRankingEngine.normalizeMoveOrder'));
  assert.ok(showcaseKt.includes('moveOrderReliable'));
  assert.ok(storeKt.includes('PvpRankingEngine.normalizeMoveOrder'));
  assert.ok(storeKt.includes('put("moveOrderReliable", true)'));
});











