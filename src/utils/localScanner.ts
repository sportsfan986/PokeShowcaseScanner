import { editDistance, findSpeciesByName } from '../data/pokemonSpecies';
import type { LocalScanResult, PokemonSpecies, SizeClass } from '../types/showcase';
import { CP_MULTIPLIERS, calculatePokemonCp, detectMovesFromOcrText } from './pvpRanking';
import { inferSizeClassFromRatio } from './showcase';

export type PokemonGender = 'male' | 'female' | 'unknown';

export interface AppraisalBarScanResult {
  detected: boolean;
  ivAttack: number;
  ivDefense: number;
  ivHp: number;
}

/**
 * Pure pixel analyzer for Pokémon GO appraisal screenshots (like CalcyIV & PokéGenie).
 * Scans horizontal pixel rows in the lower 65% of the screenshot to locate the three
 * horizontal IV stat bars (Attack, Defense, HP):
 *  - Orange bar fill (1-14 IV):  R >= 195, 110 <= G <= 195, B <= 95
 *  - Pink/Red bar fill (15 IV):  R >= 195, 55 <= G <= 135, 65 <= B <= 165
 *  - Unfilled track gray:        195 <= R <= 242, 200 <= G <= 245, 205 <= B <= 248 (low saturation)
 */
export function analyzeAppraisalBarsFromImageData(
  data: Uint8ClampedArray,
  width: number,
  height: number
): AppraisalBarScanResult {
  if (width < 80 || height < 80) {
    return { detected: false, ivAttack: 10, ivDefense: 10, ivHp: 10 };
  }

  const isPortraitPhone = height / width >= 1.9;
  const startY = Math.floor(height * (isPortraitPhone ? 0.5 : 0.35));
  const endY = Math.floor(height * 0.96);
  const xStart = Math.floor(width * 0.04);
  const xEnd = isPortraitPhone ? Math.floor(width * 0.525) : Math.floor(width * 0.96);
  const maxBarStartX = Math.floor(width * 0.28);
  const minBarWidth = Math.max(40, Math.floor(width * (isPortraitPhone ? 0.26 : 0.21)));
  const maxBarWidth = Math.floor(width * (isPortraitPhone ? 0.44 : 0.88));
  const maxDividerGap = Math.max(4, Math.floor(width * 0.013));

  interface RowCandidate {
    y: number;
    leftX: number;
    rightX: number;
    lastFilledX: number;
    filledPixels: number;
    crimsonPixels: number;
    totalTrackPixels: number;
  }

  const classifyPixel = (r: number, g: number, b: number): number => {
    // 1 = orange partial IV bar (rejects Spark's yellow jacket via r - g >= 48)
    if (r >= 198 && g >= 105 && g <= 188 && b <= 105 && r - b >= 105 && r - g >= 48) {
      return 1;
    }
    // 2 = crimson 15-IV max bar
    if (r >= 190 && g >= 45 && g <= 145 && b >= 60 && b <= 168 && r - g >= 68) {
      return 2;
    }
    // 4 = pure card white divider
    if (r >= 245 && g >= 245 && b >= 245) {
      return 4;
    }
    // 3 = unfilled neutral gray bar track
    const maxC = Math.max(r, g, b);
    const minC = Math.min(r, g, b);
    if (r >= 180 && r <= 245 && g >= 180 && g <= 247 && b >= 180 && b <= 250 && maxC - minC <= 22) {
      return 3;
    }
    // 5 = anti-aliased pastel blend between bar fill/track and white segment divider
    if (r >= 215 && g >= 120 && b >= 70 && (r >= g || maxC - minC <= 30)) {
      return 5;
    }
    return 0;
  };

  const rowCandidates: RowCandidate[] = [];

  for (let y = startY; y < endY; y++) {
    let best: RowCandidate | null = null;

    let curStart = -1;
    let curEnd = -1;
    let curLastFilled = -1;
    let curFilled = 0;
    let curCrimson = 0;
    let curTrack = 0;
    let dividerGap = 0;

    const flushCurrent = () => {
      if (curStart !== -1 && curEnd >= curStart) {
        const spanW = curEnd - curStart + 1;
        if (spanW >= minBarWidth && spanW <= maxBarWidth && curTrack >= spanW * 0.78) {
          const cand: RowCandidate = {
            y,
            leftX: curStart,
            rightX: curEnd,
            lastFilledX: curLastFilled,
            filledPixels: curFilled,
            crimsonPixels: curCrimson,
            totalTrackPixels: spanW,
          };
          if (!best || cand.totalTrackPixels > best.totalTrackPixels) {
            best = cand;
          }
        }
      }
      curStart = -1;
      curEnd = -1;
      curLastFilled = -1;
      curFilled = 0;
      curCrimson = 0;
      curTrack = 0;
      dividerGap = 0;
    };

    for (let x = xStart; x < xEnd; x++) {
      const idx = (y * width + x) * 4;
      const pk = classifyPixel(data[idx], data[idx + 1], data[idx + 2]);
      if (pk === 1 || pk === 2 || pk === 3) {
        if (curStart === -1) {
          if (x > maxBarStartX) continue;
          curStart = x;
        }
        curEnd = x;
        curTrack += 1 + dividerGap;
        dividerGap = 0;
        if (pk === 1 || pk === 2) {
          curFilled++;
          curLastFilled = x;
          if (pk === 2) curCrimson++;
        }
      } else if (pk === 4 || pk === 5) {
        if (curStart !== -1 && dividerGap < maxDividerGap) {
          dividerGap++;
        } else if (curStart !== -1) {
          flushCurrent();
        }
      } else {
        if (curStart !== -1 && dividerGap < 2) {
          dividerGap++;
        } else if (curStart !== -1) {
          flushCurrent();
        }
      }
    }
    flushCurrent();

    if (best) {
      rowCandidates.push(best);
    }
  }

  if (rowCandidates.length < 6) {
    return { detected: false, ivAttack: 10, ivDefense: 10, ivHp: 10 };
  }

  interface BarCluster {
    minY: number;
    maxY: number;
    midY: number;
    leftX: number;
    rightX: number;
    lastFilledX: number;
    filledPixels: number;
    crimsonPixels: number;
    widthPx: number;
  }

  const medianInt = (vals: number[]): number => {
    const sorted = [...vals].sort((a, b) => a - b);
    return sorted[Math.floor(sorted.length / 2)];
  };

  const clusters: BarCluster[] = [];
  let batch: RowCandidate[] = [rowCandidates[0]];

  const flushBatch = (rows: RowCandidate[]) => {
    if (rows.length < 2) return;
    const medLeft = medianInt(rows.map((r) => r.leftX));
    const medRight = medianInt(rows.map((r) => r.rightX));
    clusters.push({
      minY: rows[0].y,
      maxY: rows[rows.length - 1].y,
      midY: rows[Math.floor(rows.length / 2)].y,
      leftX: medLeft,
      rightX: medRight,
      lastFilledX: medianInt(rows.map((r) => r.lastFilledX)),
      filledPixels: medianInt(rows.map((r) => r.filledPixels)),
      crimsonPixels: medianInt(rows.map((r) => r.crimsonPixels)),
      widthPx: medRight - medLeft + 1,
    });
  };

  for (let i = 1; i < rowCandidates.length; i++) {
    const prev = rowCandidates[i - 1];
    const cur = rowCandidates[i];
    if (cur.y - prev.y <= 4 && Math.abs(cur.leftX - batch[0].leftX) <= Math.max(12, width * 0.04)) {
      batch.push(cur);
    } else {
      flushBatch(batch);
      batch = [cur];
    }
  }
  flushBatch(batch);

  if (clusters.length < 3) {
    return { detected: false, ivAttack: 10, ivDefense: 10, ivHp: 10 };
  }

  for (let i = 0; i <= clusters.length - 3; i++) {
    const c1 = clusters[i];
    const c2 = clusters[i + 1];
    const c3 = clusters[i + 2];

    const alignedLeft =
      Math.abs(c1.leftX - c2.leftX) <= width * 0.05 &&
      Math.abs(c2.leftX - c3.leftX) <= width * 0.05;
    const alignedWidth =
      Math.abs(c1.widthPx - c2.widthPx) <= width * 0.07 &&
      Math.abs(c2.widthPx - c3.widthPx) <= width * 0.07;
    const gap1 = c2.midY - c1.midY;
    const gap2 = c3.midY - c2.midY;
    const evenSpacing =
      gap1 > 8 && gap2 > 8 && Math.abs(gap1 - gap2) <= Math.max(18, gap1 * 0.4);

    if (alignedLeft && alignedWidth && evenSpacing) {
      const consensusLeft = medianInt([c1.leftX, c2.leftX, c3.leftX]);
      const consensusRight = medianInt([c1.rightX, c2.rightX, c3.rightX]);
      const consensusWidth = Math.max(1, consensusRight - consensusLeft + 1);

      const toIv = (c: BarCluster): number => {
        if (c.filledPixels <= 1 || c.lastFilledX < consensusLeft) return 0;
        if (c.crimsonPixels >= Math.max(4, Math.floor(c.filledPixels * 0.55))) return 15;
        const span = Math.max(0, c.lastFilledX - consensusLeft + 1);
        return Math.min(14, Math.max(1, Math.round((span / consensusWidth) * 15)));
      };

      return {
        detected: true,
        ivAttack: toIv(c1),
        ivDefense: toIv(c2),
        ivHp: toIv(c3),
      };
    }
  }

  return { detected: false, ivAttack: 10, ivDefense: 10, ivHp: 10 };
}

/**
 * Detects the Pokémon GO gender symbol (`♂` Male vs `♀` Female) printed in muted slate-teal
 * (~RGB 190,206,211) on the right edge of the Pokémon info card (~82%..95% X, ~34%..56% Y).
 *
 * Uses 8-connected component clustering + aspect/quadrant/corner geometry:
 * - Male (`♂`): square aspect (~0.98), arrow in top-right (TR ~44% vs TL ~16%, TR corner ~22% vs TL ~0%).
 * - Female (`♀`): tall narrow aspect (~0.66), horizontally symmetric (|TR - TL| <= 0.12), bottom cross stem.
 */
export function analyzeGenderIconFromImageData(
  data: Uint8ClampedArray,
  width: number,
  height: number
): PokemonGender {
  if (width < 120 || height < 180) return 'unknown';

  const x0 = Math.max(0, Math.floor(width * 0.82));
  const x1 = Math.min(width, Math.floor(width * 0.95));
  const y0 = Math.max(0, Math.floor(height * 0.34));
  const y1 = Math.min(height, Math.floor(height * 0.56));
  const rw = x1 - x0;
  const rh = y1 - y0;
  if (rw < 12 || rh < 20) return 'unknown';

  const mask = new Uint8Array(rw * rh);
  for (let ry = 0; ry < rh; ry++) {
    const y = y0 + ry;
    for (let rx = 0; rx < rw; rx++) {
      const idx = (y * width + (x0 + rx)) * 4;
      const r = data[idx];
      const g = data[idx + 1];
      const b = data[idx + 2];
      const maxC = Math.max(r, g, b);
      const minC = Math.min(r, g, b);
      if (
        maxC <= 228 &&
        minC >= 85 &&
        Math.abs(r - g) <= 38 &&
        Math.abs(g - b) <= 38 &&
        b >= r - 18
      ) {
        mask[ry * rw + rx] = 1;
      }
    }
  }

  const minH = Math.max(10, Math.floor(height * 0.015));
  const maxH = Math.max(minH + 4, Math.floor(height * 0.05));
  const minW = Math.max(8, Math.floor(width * 0.02));
  const maxW = Math.max(minW + 4, Math.floor(width * 0.088));

  const visited = new Uint8Array(rw * rh);
  const queueX = new Int32Array(rw * rh);
  const queueY = new Int32Array(rw * rh);

  let bestPtsX: Int32Array | null = null;
  let bestPtsY: Int32Array | null = null;
  let bestCount = 0;
  let bestMinX = 0;
  let bestMaxX = 0;
  let bestMinY = 0;
  let bestMaxY = 0;

  for (let sy = 0; sy < rh; sy++) {
    for (let sx = 0; sx < rw; sx++) {
      const startIdx = sy * rw + sx;
      if (!mask[startIdx] || visited[startIdx]) continue;

      let qHead = 0;
      let qTail = 0;
      queueX[qTail] = sx;
      queueY[qTail] = sy;
      qTail++;
      visited[startIdx] = 1;

      let cMinX = sx;
      let cMaxX = sx;
      let cMinY = sy;
      let cMaxY = sy;

      while (qHead < qTail) {
        const cx = queueX[qHead];
        const cy = queueY[qHead];
        qHead++;

        if (cx < cMinX) cMinX = cx;
        if (cx > cMaxX) cMaxX = cx;
        if (cy < cMinY) cMinY = cy;
        if (cy > cMaxY) cMaxY = cy;

        for (let dy = -1; dy <= 1; dy++) {
          const ny = cy + dy;
          if (ny < 0 || ny >= rh) continue;
          for (let dx = -1; dx <= 1; dx++) {
            if (dx === 0 && dy === 0) continue;
            const nx = cx + dx;
            if (nx < 0 || nx >= rw) continue;
            const nIdx = ny * rw + nx;
            if (mask[nIdx] && !visited[nIdx]) {
              visited[nIdx] = 1;
              queueX[qTail] = nx;
              queueY[qTail] = ny;
              qTail++;
            }
          }
        }
      }

      const compCount = qTail;
      const compW = cMaxX - cMinX + 1;
      const compH = cMaxY - cMinY + 1;
      if (compCount < 24 || compH < minH || compH > maxH || compW < minW || compW > maxW) {
        continue;
      }

      // Confirm component sits cleanly on the bright white/Lucky Pokémon card background
      let brightHits = 0;
      let borderChecks = 0;
      const topBorderY = Math.max(0, cMinY - 3);
      const botBorderY = Math.min(rh - 1, cMaxY + 3);
      const stepX = Math.max(1, Math.floor(compW / 4));
      const bxStart = Math.max(0, cMinX - 3);
      const bxEnd = Math.min(rw - 1, cMaxX + 3);

      for (const by of [topBorderY, botBorderY]) {
        for (let bx = bxStart; bx <= bxEnd; bx += stepX) {
          const idx = ((y0 + by) * width + (x0 + bx)) * 4;
          const r = data[idx];
          const g = data[idx + 1];
          const b = data[idx + 2];
          const luma = (r * 77 + g * 150 + b * 29) >> 8;
          borderChecks++;
          if (luma >= 220 && Math.max(r, g, b) >= 228) {
            brightHits++;
          }
        }
      }

      if (borderChecks > 0 && brightHits / borderChecks >= 0.65 && compCount > bestCount) {
        bestCount = compCount;
        bestPtsX = queueX.slice(0, compCount);
        bestPtsY = queueY.slice(0, compCount);
        bestMinX = cMinX;
        bestMaxX = cMaxX;
        bestMinY = cMinY;
        bestMaxY = cMaxY;
      }
    }
  }

  if (!bestPtsX || !bestPtsY || bestCount < 24) return 'unknown';

  const compW = bestMaxX - bestMinX + 1;
  const compH = bestMaxY - bestMinY + 1;
  const aspect = compW / compH;
  const midX = (bestMinX + bestMaxX) * 0.5;
  const midY = (bestMinY + bestMaxY) * 0.5;

  let tl = 0;
  let tr = 0;
  let bl = 0;
  let br = 0;
  let tlCorner = 0;
  let trCorner = 0;

  const tlLimitX = bestMinX + compW * 0.35;
  const tlLimitY = bestMinY + compH * 0.25;
  const trLimitX = bestMinX + compW * 0.7;
  const trLimitY = bestMinY + compH * 0.3;

  for (let i = 0; i < bestCount; i++) {
    const px = bestPtsX[i];
    const py = bestPtsY[i];
    if (px <= midX && py <= midY) tl++;
    else if (px > midX && py <= midY) tr++;
    else if (px <= midX && py > midY) bl++;
    else br++;

    if (px <= tlLimitX && py <= tlLimitY) tlCorner++;
    if (px >= trLimitX && py <= trLimitY) trCorner++;
  }

  const tlFrac = tl / bestCount;
  const trFrac = tr / bestCount;
  const blFrac = bl / bestCount;
  const brFrac = br / bestCount;
  const tlCornerFrac = tlCorner / bestCount;
  const trCornerFrac = trCorner / bestCount;

  if (aspect >= 0.82 && trFrac - tlFrac >= 0.1 && trCornerFrac > tlCornerFrac + 0.05) {
    return 'male';
  }
  if (aspect <= 0.82 && Math.abs(trFrac - tlFrac) <= 0.12 && Math.abs(blFrac - brFrac) <= 0.12) {
    return 'female';
  }
  if (trFrac - tlFrac >= 0.14 && trCornerFrac >= 0.14) {
    return 'male';
  }
  return 'unknown';
}

const MALE_ONLY_DEX_NUMBERS = new Set<number>([
  32, 33, 34, // Nidoran♂, Nidorino, Nidoking
  106, 107, 128, 236, 237, 313, 381,
  414, // Mothim (Burmy candy branch)
  475, // Gallade (Ralts candy branch)
  538, 539, 627, 628, 641, 642, 645,
  859, 860, 861,
  1014, 1015, 1016,
]);

const FEMALE_ONLY_DEX_NUMBERS = new Set<number>([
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

function inferGenderFromOcrText(text: string): PokemonGender {
  const hasMale = text.includes('♂');
  const hasFemale = text.includes('♀');
  if (hasMale && !hasFemale) return 'male';
  if (hasFemale && !hasMale) return 'female';
  return 'unknown';
}

function isNidoranCandyToken(rawToken: string): boolean {
  const alphaOnly = rawToken.replace(/[^A-Za-z0-9]/g, '').toLowerCase();
  return (
    alphaOnly === 'nidoran' ||
    alphaOnly === 'nidorano' ||
    alphaOnly === 'nidoran0' ||
    alphaOnly === 'nidorand' ||
    alphaOnly === 'nidoran9' ||
    alphaOnly === 'nidoranq'
  );
}

function filterCandyFamilyByGender(
  members: PokemonSpecies[],
  observedGender: PokemonGender
): PokemonSpecies[] {
  if (observedGender === 'unknown' || members.length <= 1) return members;
  const compatible = members.filter((sp) => isSpeciesGenderCompatible(sp, observedGender));
  return compatible.length > 0 ? compatible : members;
}

const POKEMON_TYPES_SET = new Set([
  'normal',
  'fire',
  'water',
  'grass',
  'electric',
  'ice',
  'fighting',
  'poison',
  'ground',
  'flying',
  'psychic',
  'bug',
  'rock',
  'ghost',
  'dragon',
  'dark',
  'steel',
  'fairy',
]);

const POKEMON_TYPES_PATTERN =
  'NORMAL|FIRE|WATER|GRASS|ELECTRIC|ICE|FIGHTING|POISON|GROUND|FLYING|PSYCHIC|BUG|ROCK|GHOST|DRAGON|DARK|STEEL|FAIRY';

interface EvolutionSignal {
  evolveCandyCost: number | null;
  hasEvolveButton: boolean;
  confirmedNoEvolveButton: boolean;
  activeMegaSpeciesHint: string | null;
}

function extractEvolutionSignal(text: string): EvolutionSignal {
  // Detect Pokémon GO's pink Mega Evolve / Primal Reversion section (often split across 2 lines: "MEGA\nEVOLVE 100"
  // plus "Mega Evolve your Pokémon for bonus Candy and boosted CP" below it).
  const hasMegaEvolveSection =
    /\b(?:MEGA[\s\n0-9,./]{0,24}EVOLVE|PRIMAL[\s\n0-9,./]{0,24}REVERSION|(?:MEGA\s+)?EVOLVE\s+YOUR\s+POK[EÉ]MON|BONUS\s+CANDY\s+AND\s+BOOSTED\s+CP)\b/i.test(
      text
    );

  const megaEnergySpeciesMatch =
    /\b([A-Za-zÀ-ÖØ-öø-ÿ'.♀♂-]+(?:\s+[A-Za-zÀ-ÖØ-öø-ÿ'.♀♂-]+)?)\s+(?:MEGA|PRIMAL)\s+ENERGY\b/i.exec(
      text
    );
  const rawMegaSpecies = megaEnergySpeciesMatch
    ? megaEnergySpeciesMatch[1]
        .replace(/^\d[\d,.\s]*/, '')
        .trim()
        .split(/\s+/)
        .pop()
        ?.toLowerCase() ?? null
    : null;

  const withoutTempEvolve = text
    .replace(/\b(?:MEGA\s+)?EVOLVE\s+YOUR\s+POK[EÉ]MON[^\n]*/gi, ' ')
    .replace(/\b(?:MEGA|PRIMAL)\b[\s\n0-9,./]{0,24}\b(?:EVOLVE|REVERSION)\b(?:\s*[0-9]{1,4})?/gi, ' ')
    .replace(
      /\b[A-Za-zÀ-ÖØ-öø-ÿ'.♀♂-]+(?:\s+[A-Za-zÀ-ÖØ-öø-ÿ'.♀♂-]+)?\s+(?:MEGA|PRIMAL|FUSION|SOLAR|LUNAR|CROWNED(?:\s+SWORD|\s+SHIELD)?)\s+ENERGY\b/gi,
      ' '
    );

  const upperControlsSlice = withoutTempEvolve.split(
    /\b(?:GYMS\s*&\s*RAIDS|TRAINER\s*BATTLES|NEW\s*ATTACK|BONUS\s+CANDY)\b/i
  )[0];

  const costMatch = /\bEVOLVE\b[^\n0-9]{0,24}\b(12|25|50|100|200|400|10|22|45|90|180|360|0)\b/i.exec(
    upperControlsSlice
  );
  if (costMatch) {
    return {
      evolveCandyCost: Number(costMatch[1]),
      hasEvolveButton: true,
      confirmedNoEvolveButton: false,
      activeMegaSpeciesHint: null,
    };
  }

  const multilineCostMatch =
    /\bEVOLVE\s*\n\s*(12|25|50|100|200|400|10|22|45|90|180|360|0)\b/i.exec(upperControlsSlice);
  if (multilineCostMatch) {
    return {
      evolveCandyCost: Number(multilineCostMatch[1]),
      hasEvolveButton: true,
      confirmedNoEvolveButton: false,
      activeMegaSpeciesHint: null,
    };
  }

  const hasEvolveButton = /\bEVOLVE\b/i.test(upperControlsSlice);
  const hasPowerUp = /\bPOWER\s+UP\b/i.test(upperControlsSlice);
  const hasLowerAnchors =
    hasMegaEvolveSection ||
    /\b(?:GYMS\s*&\s*RAIDS|TRAINER\s*BATTLES|NEW\s*ATTACK)\b/i.test(text);

  return {
    evolveCandyCost: null,
    hasEvolveButton,
    confirmedNoEvolveButton: !hasEvolveButton && (hasMegaEvolveSection || (hasPowerUp && hasLowerAnchors)),
    activeMegaSpeciesHint: !hasEvolveButton && hasMegaEvolveSection ? rawMegaSpecies : null,
  };
}

function extractObservedTypes(text: string): string[] {
  const upperSlice = text.split(/\b(?:STARDUST|POWER\s+UP|GYMS\s*&\s*RAIDS|TRAINER\s*BATTLES)\b/i)[0];
  const dualRe = new RegExp(
    `\\b(${POKEMON_TYPES_PATTERN})\\s*(?:\\/|\\||[Il1·•])\\s*(${POKEMON_TYPES_PATTERN})\\b`,
    'i'
  );
  const dualMatch = dualRe.exec(upperSlice);
  if (dualMatch) {
    const t1 = dualMatch[1].toLowerCase();
    const t2 = dualMatch[2].toLowerCase();
    return t1 === t2 ? [t1] : [t1, t2];
  }

  // Adjacent dual types on same line when OCR dropped the slash ("ICE FAIRY", "DARK NORMAL")
  const spaceDualRe = new RegExp(
    `\\b(${POKEMON_TYPES_PATTERN})\\s{1,6}(${POKEMON_TYPES_PATTERN})\\b`,
    'i'
  );
  const spaceDualMatch = spaceDualRe.exec(upperSlice);
  if (spaceDualMatch) {
    const t1 = spaceDualMatch[1].toLowerCase();
    const t2 = spaceDualMatch[2].toLowerCase();
    return t1 === t2 ? [t1] : [t1, t2];
  }

  // Single-type center badge sits on the WEIGHT / HEIGHT row or immediately between them
  const singleNearLabelsRe = new RegExp(
    `(?:WEIGHT|HEAVIEST|LIGHTEST)[\\s\\n]+(${POKEMON_TYPES_PATTERN})\\b|\\b(${POKEMON_TYPES_PATTERN})[\\s\\n]+(?:HEIGHT|TALLEST|SHORTEST)`,
    'i'
  );
  const nearMatch = singleNearLabelsRe.exec(upperSlice);
  if (nearMatch) {
    return [(nearMatch[1] || nearMatch[2]).toLowerCase()];
  }

  const standaloneTypes: string[] = [];
  for (const rawLine of upperSlice.split('\n')) {
    const clean = rawLine.trim().toLowerCase();
    if (POKEMON_TYPES_SET.has(clean) && !standaloneTypes.includes(clean)) {
      standaloneTypes.push(clean);
      if (standaloneTypes.length === 2) break;
    }
  }
  return standaloneTypes;
}

const SIGNATURE_MOVE_TYPE_PATTERNS: Array<{ type: string; pattern: RegExp }> = [
  {
    type: 'ice',
    pattern:
      /\b(?:POWDER\s+SNOW|ICE\s+SHARD|ICE\s+FANG|FROST\s+BREATH|AVALANCHE|ICY\s+WIND|ICE\s+BEAM|BLIZZARD|FREEZE[- ]DRY|AURORA\s+BEAM|ICICLE\s+SPEAR|TRIPLE\s+AXEL|GLACIATE)\b/i,
  },
  {
    type: 'fire',
    pattern:
      /\b(?:EMBER|FIRE\s+SPIN|FIRE\s+FANG|INCINERATE|FLAMETHROWER|FIRE\s+BLAST|OVERHEAT|FLAME\s+CHARGE|MYSTICAL\s+FIRE|HEAT\s+WAVE|BLAST\s+BURN|FUSION\s+FLARE|BLAZE\s+KICK|MAGMA\s+STORM)\b/i,
  },
  {
    type: 'steel',
    pattern:
      /\b(?:METAL\s+CLAW|BULLET\s+PUNCH|IRON\s+TAIL|STEEL\s+WING|METAL\s+SOUND|IRON\s+HEAD|GYRO\s+BALL|FLASH\s+CANNON|HEAVY\s+SLAM|METEOR\s+MASH|MAGNET\s+BOMB|MIRROR\s+SHOT|DOOM\s+DESIRE|SUNSTEEL\s+STRIKE)\b/i,
  },
  {
    type: 'dark',
    pattern:
      /\b(?:SNARL|FEINT\s+ATTACK|SUCKER\s+PUNCH|FOUL\s+PLAY|DARK\s+PULSE|OBSTRUCT|NIGHT\s+SLASH|PAYBACK|CRUNCH|BRUTAL\s+SWING|THROAT\s+CHOP|DARKEST\s+LARIAT)\b/i,
  },
  {
    type: 'poison',
    pattern:
      /\b(?:POISON\s+JAB|POISON\s+STING|ACID|SLUDGE\s+WAVE|SLUDGE\s+BOMB|GUNK\s+SHOT|POISON\s+FANG|ACID\s+SPRAY|CROSS\s+POISON)\b/i,
  },
  {
    type: 'water',
    pattern:
      /\b(?:WATER\s+GUN|WATERFALL|BUBBLE|SPLASH|HYDRO\s+PUMP|SURF|SCALD|AQUA\s+TAIL|AQUA\s+JET|MUDDY\s+WATER|LIQUIDATION|RAZOR\s+SHELL|HYDRO\s+CANNON|ORIGIN\s+PULSE)\b/i,
  },
  {
    type: 'psychic',
    pattern:
      /\b(?:CONFUSION|PSYCHO\s+CUT|EXTRASENSORY|ZEN\s+HEADBUTT|PSYBEAM|PSYCHIC|PSYSHOCK|FUTURE\s+SIGHT|SYNCHRONOISE|PSYSTRIKE|LUSTER\s+PURGE|MIST\s+BALL)\b/i,
  },
  {
    type: 'fighting',
    pattern:
      /\b(?:COUNTER|LOW\s+KICK|ROCK\s+SMASH|DOUBLE\s+KICK|KARATE\s+CHOP|FORCE\s+PALM|CLOSE\s+COMBAT|CROSS\s+CHOP|DYNAMIC\s+PUNCH|SUPERPOWER|AURA\s+SPHERE|SACRED\s+SWORD|FLYING\s+PRESS)\b/i,
  },
  {
    type: 'ghost',
    pattern:
      /\b(?:SHADOW\s+CLAW|HEX|ASTONISH|LICK|SHADOW\s+BALL|OMINOUS\s+WIND|POLTERGEIST|SHADOW\s+PUNCH|SHADOW\s+BONE|NIGHT\s+SHADE|MOONGEIST\s+BEAM)\b/i,
  },
  {
    type: 'electric',
    pattern:
      /\b(?:VOLT\s+SWITCH|THUNDER\s+SHOCK|SPARK|CHARGE\s+BEAM|THUNDER\s+FANG|WILD\s+CHARGE|THUNDERBOLT|DISCHARGE|ZAP\s+CANNON|FUSION\s+BOLT)\b/i,
  },
  {
    type: 'grass',
    pattern:
      /\b(?:VINE\s+WHIP|RAZOR\s+LEAF|BULLET\s+SEED|MAGICAL\s+LEAF|LEAFAGE|SEED\s+BOMB|ENERGY\s+BALL|SOLAR\s+BEAM|LEAF\s+BLADE|GRASS\s+KNOT|FRENZY\s+PLANT|TRAILBLAZE)\b/i,
  },
  {
    type: 'dragon',
    pattern:
      /\b(?:DRAGON\s+TAIL|DRAGON\s+BREATH|DRAGON\s+CLAW|OUTRAGE|DRACO\s+METEOR|BREAKING\s+SWIPE|DRAGON\s+HAMMER|DRAGON\s+PULSE|ROAR\s+OF\s+TIME|SPACIAL\s+REND)\b/i,
  },
  {
    type: 'fairy',
    pattern:
      /\b(?:CHARM|FAIRY\s+WIND|GEOMANCY|DAZZLING\s+GLEAM|PLAY\s+ROUGH|MOONBLAST|DISARMING\s+VOICE|STRANGE\s+STEAM)\b/i,
  },
  {
    type: 'rock',
    pattern:
      /\b(?:ROCK\s+THROW|SMACK\s+DOWN|ROLLOUT|ROCK\s+SLIDE|STONE\s+EDGE|ROCK\s+BLAST|POWER\s+GEM|METEOR\s+BEAM|ROCK\s+WRECKER)\b/i,
  },
  {
    type: 'ground',
    pattern:
      /\b(?:MUD[- ]SLAP|MUD\s+SHOT|SAND\s+ATTACK|EARTHQUAKE|DRILL\s+RUN|EARTH\s+POWER|BULLDOZE|SAND\s+TOMB|HIGH\s+HORSEPOWER|PRECIPICE\s+BLADES|SCORCHING\s+SANDS)\b/i,
  },
];

function inferMoveTypesFromText(text: string): string[] {
  const hits: string[] = [];
  for (const entry of SIGNATURE_MOVE_TYPE_PATTERNS) {
    if (entry.pattern.test(text)) {
      hits.push(entry.type);
    }
  }
  return hits;
}

function extractCandyFamilyMembers(
  text: string,
  catalog: PokemonSpecies[],
  observedGender: PokemonGender = 'unknown'
): PokemonSpecies[] {
  const candyRegex =
    /\b([A-Za-zÀ-ÖØ-öø-ÿ'.♀♂-]+(?:[°+*?09])?(?:\s+[A-Za-zÀ-ÖØ-öø-ÿ'.♀♂-]+(?:[°+*?09])?)?)\s+CANDY(?:\s*XL)?\b/gi;
  const ignoreWords = new Set(['rare', 'xl', 'stardust', 'mega', 'primal', 'bonus']);
  const detectedEntries: Array<{ cand: string; rawCandy: string }> = [];

  for (const match of text.matchAll(candyRegex)) {
    const rawCandy = match[1].replace(/^\d+\s+/, '').trim();
    if (!rawCandy) continue;
    // Take trailing species word(s) if preceded by OCR noise words
    const tokens = rawCandy.split(/\s+/).filter((t) => !ignoreWords.has(t.toLowerCase()));
    if (tokens.length === 0) continue;
    detectedEntries.push({ cand: tokens.join(' ').toLowerCase(), rawCandy });
    if (tokens.length > 1) {
      detectedEntries.push({ cand: tokens[tokens.length - 1].toLowerCase(), rawCandy });
    }
  }

  if (detectedEntries.length === 0) return [];

  for (const { cand, rawCandy } of detectedEntries) {
    // Gender-branching Nidoran♀ vs Nidoran♂ candy handling:
    // Never lump or drop ♂/♀ into Dex #29 Nidoran♀ blindly!
    if (isNidoranCandyToken(cand)) {
      const effectiveGender: PokemonGender =
        observedGender !== 'unknown'
          ? observedGender
          : cand.includes('♂') || rawCandy.includes('♂')
          ? 'male'
          : cand.includes('♀') || rawCandy.includes('♀')
          ? 'female'
          : 'unknown';
      const nidoPool =
        effectiveGender === 'male'
          ? catalog.filter((sp) => sp.familyId === 'FAMILY_NIDORAN_MALE')
          : effectiveGender === 'female'
          ? catalog.filter((sp) => sp.familyId === 'FAMILY_NIDORAN_FEMALE')
          : catalog.filter(
              (sp) =>
                sp.familyId === 'FAMILY_NIDORAN_MALE' || sp.familyId === 'FAMILY_NIDORAN_FEMALE'
            );
      if (nidoPool.length > 0) return nidoPool;
    }

    const directFamily = catalog.filter(
      (sp) =>
        sp.candyName?.toLowerCase() === cand ||
        sp.name.split(' (')[0].trim().toLowerCase() === cand
    );
    if (directFamily.length > 0) {
      const familyIds = new Set(
        directFamily.map((sp) => sp.familyId).filter((fid): fid is string => Boolean(fid))
      );
      const rawFamily =
        familyIds.size > 0
          ? catalog.filter(
              (sp) =>
                (sp.familyId && familyIds.has(sp.familyId)) ||
                sp.candyName?.toLowerCase() === cand
            )
          : directFamily;
      return filterCandyFamilyByGender(rawFamily, observedGender);
    }
  }

  return [];
}

function extractCustomNicknameHints(lines: string[]): string[] {
  const hints: string[] = [];
  for (const line of lines.slice(0, 8)) {
    if (/\b(?:CP|HP|WEIGHT|HEIGHT|STARDUST|CANDY|POWER|EVOLVE|SHOWCASE)\b/i.test(line)) {
      continue;
    }
    const withoutCircledOrSuperscript = line
      .replace(/¹⁰⁰/gu, '')
      .replace(/[\u2460-\u246E\u24EA-\u24EF\u24FF\u2776-\u277F]{1,3}$/u, '');
    const preCompact = withoutCircledOrSuperscript.replace(/[^A-Za-z0-9*★✪⇑⇈▲⇓⇊▽▾]/g, '');
    if (preCompact.length < 4 || preCompact.length > 16) continue;
    // Strip leading Showcase prefix like "X1055", "⇑1077", or "⇓085" and trailing "4*" / "100" / 3-char hex IVs like "327" / "9EC"
    const stripped = preCompact
      .replace(/^[^A-Za-z0-9]{0,3}[A-Za-z]{0,3}\d{2,5}/, '')
      .replace(/(?:4[*★xX]|100|[★✪]|[0-9A-Fa-f]{3})$/, '')
      .replace(/[^A-Za-z0-9]/g, '')
      .replace(/\d+$/, '');
    const compact = preCompact.replace(/[^A-Za-z0-9]/g, '');
    const alphaChunks = compact.match(/[A-Za-z]{3,}/g) ?? [];
    for (const chunk of [stripped, ...alphaChunks]) {
      const lower = chunk.toLowerCase();
      if (lower.length >= 3 && !POKEMON_TYPES_SET.has(lower)) {
        hints.push(lower);
      }
    }
  }
  return [...new Set(hints)];
}

function rankBestCandidateInCandyFamily(
  family: PokemonSpecies[],
  evoSignal: EvolutionSignal,
  observedTypes: string[],
  rawHeight: number,
  weight: number,
  explicitSize: SizeClass | null,
  nicknameHints: string[],
  inferredMoveTypes: string[] = [],
  upperCardText = '',
  observedGender: PokemonGender = 'unknown'
): PokemonSpecies | undefined {
  if (family.length === 0) return undefined;
  if (family.length === 1) return family[0];

  const expectedRatio =
    explicitSize === 'XXL'
      ? 1.62
      : explicitSize === 'XL'
      ? 1.35
      : explicitSize === 'XS'
      ? 0.65
      : explicitSize === 'XXS'
      ? 0.48
      : 1.0;

  let bestSpecies = family[0];
  let bestScore = -Infinity;

  for (const sp of family) {
    let score = 0;

    // 0a. Strict Gender Compatibility Check (eliminates Nidoqueen on Male, Gallade on Female,
    //     Vespiquen on Male Combee, Salazzle on Male Salandit, Wormadam vs Mothim, Froslass on Male)
    if (!isSpeciesGenderCompatible(sp, observedGender)) {
      score -= 140;
    }

    // 0. Explicit form/region keyword on card or tag (e.g. "Alolan", "Galarian", "Hisuian", "Paldean", "Origin")
    const formMatch = /\(([^)]+)\)/.exec(sp.name);
    const formLabel = formMatch ? formMatch[1].trim().toLowerCase() : '';
    if (
      formLabel.length >= 4 &&
      upperCardText &&
      new RegExp(`\\b${formLabel.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}\\b`, 'i').test(upperCardText)
    ) {
      score += 70;
    }

    // 0b. Exact Pokémon GO Pumpkaboo (#710) & Gourgeist (#711) size-variety rules
    const isPumpkabooOrGourgeist = sp.dexNumber === 710 || sp.dexNumber === 711;
    if (isPumpkabooOrGourgeist) {
      if (!formLabel) {
        // Prefer explicit named variety (Small/Average/Large/Super) over bare duplicate alias
        score -= 4;
      } else if (explicitSize === 'XXL') {
        score += formLabel === 'super' ? 65 : -35;
      } else if (explicitSize === 'XL') {
        score += formLabel === 'large' ? 65 : -30;
      } else if (explicitSize === 'XS' || explicitSize === 'XXS') {
        score += formLabel === 'small' ? 65 : -30;
      } else if (rawHeight > 0 && explicitSize === null) {
        score += formLabel === 'average' ? 18 : 0;
      }
    }

    // 1. Evolution candy cost & Evolve button presence (also separates Galarian Farfetch'd/Corsola/Mr. Mime/Linoone & Hisuian Qwilfish!)
    const spCost = sp.evolveCandyCost ?? null;
    const spPurifiedCost = sp.evolveCandyCostPurified ?? null;
    if (evoSignal.evolveCandyCost !== null) {
      if (spCost === evoSignal.evolveCandyCost || spPurifiedCost === evoSignal.evolveCandyCost) {
        score += 85;
      } else if (sp.freeTradeEvolve && evoSignal.evolveCandyCost === 0) {
        score += 75;
      } else if (spCost !== null) {
        score -= 55;
      } else {
        score -= 90;
      }
    } else if (evoSignal.hasEvolveButton) {
      score += spCost !== null ? 35 : -45;
    } else if (evoSignal.confirmedNoEvolveButton) {
      score += spCost === null ? 55 : -55;
    }

    // 1b. Active Mega/Primal Evolve button species tie-breaker (ONLY when MEGA EVOLVE button is on screen!)
    const spBaseClean = sp.name.split(' (')[0].trim().toLowerCase();
    if (evoSignal.activeMegaSpeciesHint && spBaseClean === evoSignal.activeMegaSpeciesHint) {
      score += 60;
    }

    // 2. Observed Pokémon types (disambiguates 100% of Alolan/Galarian/Hisuian/Paldean forms!)
    const spTypes = sp.types.map((t) => t.toLowerCase());
    if (observedTypes.length > 0 && spTypes.length > 0) {
      const matchedCount = observedTypes.filter((t) => spTypes.includes(t)).length;
      if (matchedCount === observedTypes.length && spTypes.length === observedTypes.length) {
        score += 55;
      } else if (matchedCount > 0) {
        score += 12 - 15 * Math.abs(spTypes.length - matchedCount);
      } else {
        score -= 60;
      }
    } else if (inferredMoveTypes.length > 0 && spTypes.length > 0) {
      // 2b. Fast/Charged Move STAB type fallback when small center type label was missed by OCR
      const moveTypeMatches = inferredMoveTypes.filter((t) => spTypes.includes(t)).length;
      if (moveTypeMatches > 0) {
        score += 26 * moveTypeMatches;
      } else {
        score -= 14;
      }
    }

    // 3. Height & Weight physical plausibility against Pokédex base dimensions + Game Master XXL ceiling
    if (rawHeight > 0 && sp.baseHeight > 0) {
      const hRatio = rawHeight / sp.baseHeight;
      const kMax = sp.xxlMaxRatio ?? 1.75;
      const targetRatio = isPumpkabooOrGourgeist ? Math.min(kMax, 0.96) : expectedRatio;
      const logErr = Math.abs(Math.log(Math.max(0.05, hRatio) / targetRatio));
      const ceilingPenalty = hRatio > kMax * 1.06 ? 42 : 0;
      const outOfBoundsPenalty = hRatio < 0.32 || hRatio > 2.45 ? 35 : 0;
      score += Math.max(-65, 24 - logErr * 28 - ceilingPenalty - outOfBoundsPenalty);
    }
    if (weight > 0 && sp.baseWeight > 0) {
      const wRatio = weight / sp.baseWeight;
      const targetWRatio = isPumpkabooOrGourgeist ? 1.0 : expectedRatio;
      const logErr = Math.abs(Math.log(Math.max(0.05, wRatio) / targetWRatio));
      const outOfBoundsPenalty = wRatio < 0.15 || wRatio > 3.1 ? 25 : 0;
      score += Math.max(-35, 16 - logErr * 18 - outOfBoundsPenalty);
    }

    // 4. Custom nickname prefix hint (e.g. "X1055Weed327" -> "weed" matches "Weedle", "X1178Pidge4*" -> "pidge")
    const baseLower = spBaseClean.replace(/[^a-z]/g, '');
    if (nicknameHints.some((h) => baseLower.startsWith(h) || (h.length >= 4 && baseLower.includes(h)))) {
      score += 25;
    }

    // Mild tie-breaker preferring canonical base form when all type, evolve, and size signals are tied
    if (!sp.name.includes('(')) {
      score += 1.5;
    }

    if (score > bestScore) {
      bestScore = score;
      bestSpecies = sp;
    }
  }

  return bestSpecies;
}

interface PowerUpBracket {
  minLevel: number;
  maxLevel: number;
  baseDust: number;
  baseCandy: number;
}

/**
 * Standard Pokémon GO Power-Up (Stardust, Candy/Candy XL) brackets across Levels 1.0–49.5.
 * - Normal:   (baseDust, baseCandy) or Lucky (baseDust / 2, baseCandy)
 * - Shadow:   1.2x Stardust & 1.2x Candy (Unity IEEE-754 float32 CeilToInt(base * 1.2f), e.g. 800 -> 961, 1 -> 2)
 * - Purified: 0.9x Stardust & 0.9x Candy (or Lucky Purified 0.45x Stardust & 0.9x Candy)
 */
const POWER_UP_BRACKETS: readonly PowerUpBracket[] = [
  { minLevel: 1.0, maxLevel: 2.5, baseDust: 200, baseCandy: 1 },
  { minLevel: 3.0, maxLevel: 4.5, baseDust: 400, baseCandy: 1 },
  { minLevel: 5.0, maxLevel: 6.5, baseDust: 600, baseCandy: 1 },
  { minLevel: 7.0, maxLevel: 8.5, baseDust: 800, baseCandy: 1 },
  { minLevel: 9.0, maxLevel: 10.5, baseDust: 1000, baseCandy: 1 },
  { minLevel: 11.0, maxLevel: 12.5, baseDust: 1300, baseCandy: 2 },
  { minLevel: 13.0, maxLevel: 14.5, baseDust: 1600, baseCandy: 2 },
  { minLevel: 15.0, maxLevel: 16.5, baseDust: 1900, baseCandy: 2 },
  { minLevel: 17.0, maxLevel: 18.5, baseDust: 2200, baseCandy: 2 },
  { minLevel: 19.0, maxLevel: 20.5, baseDust: 2500, baseCandy: 2 },
  { minLevel: 21.0, maxLevel: 22.5, baseDust: 3000, baseCandy: 3 },
  { minLevel: 23.0, maxLevel: 24.5, baseDust: 3500, baseCandy: 3 },
  { minLevel: 25.0, maxLevel: 25.5, baseDust: 4000, baseCandy: 3 },
  { minLevel: 26.0, maxLevel: 26.5, baseDust: 4000, baseCandy: 4 },
  { minLevel: 27.0, maxLevel: 28.5, baseDust: 4500, baseCandy: 4 },
  { minLevel: 29.0, maxLevel: 30.5, baseDust: 5000, baseCandy: 4 },
  { minLevel: 31.0, maxLevel: 32.5, baseDust: 6000, baseCandy: 6 },
  { minLevel: 33.0, maxLevel: 34.5, baseDust: 7000, baseCandy: 8 },
  { minLevel: 35.0, maxLevel: 36.5, baseDust: 8000, baseCandy: 10 },
  { minLevel: 37.0, maxLevel: 38.5, baseDust: 9000, baseCandy: 12 },
  { minLevel: 39.0, maxLevel: 39.5, baseDust: 10000, baseCandy: 15 },
  { minLevel: 40.0, maxLevel: 41.5, baseDust: 10000, baseCandy: 10 },
  { minLevel: 42.0, maxLevel: 43.5, baseDust: 11000, baseCandy: 10 },
  { minLevel: 44.0, maxLevel: 45.5, baseDust: 12000, baseCandy: 12 },
  { minLevel: 46.0, maxLevel: 47.5, baseDust: 13000, baseCandy: 15 },
  { minLevel: 48.0, maxLevel: 48.5, baseDust: 14000, baseCandy: 17 },
  { minLevel: 49.0, maxLevel: 49.5, baseDust: 15000, baseCandy: 20 },
];

function isCpPlausibleForBracket(
  bracket: PowerUpBracket,
  cp?: number,
  species?: PokemonSpecies
): boolean {
  if (
    !cp ||
    cp < 10 ||
    !species ||
    !(species.baseAttack && species.baseDefense && species.baseStamina)
  ) {
    return true;
  }
  const minIdx = Math.max(
    0,
    Math.min(CP_MULTIPLIERS.length - 1, Math.round((bracket.minLevel - 1) * 2))
  );
  const maxIdx = Math.max(
    0,
    Math.min(CP_MULTIPLIERS.length - 1, Math.round((bracket.maxLevel - 1) * 2))
  );
  const minCp = calculatePokemonCp(
    species.baseAttack,
    species.baseDefense,
    species.baseStamina,
    0,
    0,
    0,
    CP_MULTIPLIERS[minIdx]
  );
  const maxCp = calculatePokemonCp(
    species.baseAttack,
    species.baseDefense,
    species.baseStamina,
    15,
    15,
    15,
    CP_MULTIPLIERS[maxIdx]
  );
  // Allow ±2 CP margin for rounding / half-level edge cases
  return cp >= minCp - 2 && cp <= maxCp + 2;
}

/**
 * Classifies a Pokémon's Power-Up (stardust, candy) cost pair as `'shadow'`, `'purified'`, or `null`
 * (Normal or ambiguous boundary). Handles Niantic's IEEE-754 single-precision float32 `1.2f` ceiling
 * (e.g. `800 * 1.2f -> 961` Stardust and `2` Candy for Level 7.0–8.5 Shadow Pokémon).
 */
export function classifyPowerUpStardustCandy(
  stardust: number,
  candy: number,
  options?: { isLucky?: boolean; cp?: number; species?: PokemonSpecies }
): 'shadow' | 'purified' | null {
  if (!Number.isInteger(stardust) || !Number.isInteger(candy) || stardust < 80 || candy < 1 || candy > 30) {
    return null;
  }
  const isLucky = Boolean(options?.isLucky);
  const cp = options?.cp;
  const species = options?.species;
  const f32Shadow = Math.fround(1.2);
  const f32Purified = Math.fround(0.9);

  let matchesNormal = false;
  let matchesShadow = false;
  let matchesPurified = false;

  for (const b of POWER_UP_BRACKETS) {
    if (!isCpPlausibleForBracket(b, cp, species)) continue;

    // 1. Normal & Lucky Normal
    const normalDust = b.baseDust;
    const luckyNormalDust = Math.round(b.baseDust * 0.5);
    if (candy === b.baseCandy) {
      if (!isLucky && stardust === normalDust) matchesNormal = true;
      if (stardust === luckyNormalDust) matchesNormal = true;
    }

    // 2. Shadow (Shadow Pokémon cannot be traded, so they are never Lucky)
    if (!isLucky) {
      const shDustExact = Math.round(b.baseDust * 1.2);
      const shDustCeilF32 = Math.ceil(b.baseDust * f32Shadow);
      const shCandyExact = Math.ceil(b.baseCandy * 1.2 - 1e-9);
      const shCandyCeilF32 = Math.ceil(b.baseCandy * f32Shadow);
      const dustOk = stardust >= Math.min(shDustExact, shDustCeilF32) && stardust <= Math.max(shDustExact, shDustCeilF32);
      const candyOk = candy >= Math.min(shCandyExact, shCandyCeilF32) && candy <= Math.max(shCandyExact, shCandyCeilF32);
      if (dustOk && candyOk) {
        matchesShadow = true;
      }
    }

    // 3. Purified & Lucky Purified (0.9x and 0.45x)
    const purDustExact = Math.round(b.baseDust * 0.9);
    const purDustFloorF32 = Math.floor(b.baseDust * f32Purified);
    const purDustCeilF32 = Math.ceil(b.baseDust * f32Purified);
    const luckyPurDustMin = Math.floor(b.baseDust * 0.45) - 1;
    const luckyPurDustMax = Math.ceil(b.baseDust * 0.45) + 1;

    const purCandyMin = Math.max(1, Math.floor(b.baseCandy * 0.9));
    const purCandyMax = Math.max(1, Math.ceil(b.baseCandy * f32Purified));
    if (candy >= purCandyMin && candy <= purCandyMax) {
      const nonLuckyPurDustOk =
        !isLucky &&
        stardust >= Math.min(purDustExact, purDustFloorF32) - 1 &&
        stardust <= Math.max(purDustExact, purDustCeilF32) + 1;
      const luckyPurDustOk = stardust >= luckyPurDustMin && stardust <= luckyPurDustMax;
      if (nonLuckyPurDustOk || (isLucky && luckyPurDustOk)) {
        matchesPurified = true;
      }
    }
  }

  if (matchesShadow && !matchesNormal && !matchesPurified) return 'shadow';
  if (matchesPurified && !matchesNormal && !matchesShadow) return 'purified';
  return null;
}

/**
 * Extracts the (stardust, candy) cost pair printed directly to the right of Pokémon GO's
 * green `POWER UP` pill button (e.g. `POWER UP  961  2` or `POWER UP  1,980  2`).
 */
export function extractPowerUpCostFromText(
  rawText: string
): { stardust: number; candy: number } | null {
  const powerUpRe =
    /\bPOWER\s+UP\b[^\d\n]{0,16}(\d{1,2},\d{3}|\d{2,5})[^\d\n]{1,16}(\d{1,2})\b/gi;
  for (const match of rawText.matchAll(powerUpRe)) {
    const stardust = Number(match[1].replace(/,/g, ''));
    const candy = Number(match[2]);
    if (stardust >= 80 && stardust <= 20000 && candy >= 1 && candy <= 30) {
      return { stardust, candy };
    }
  }
  const multilineRe =
    /\bPOWER\s+UP\b\s*\n\s*(\d{1,2},\d{3}|\d{2,5})(?:[^\d\n]{1,16}|\s*\n\s*)(\d{1,2})\b/i;
  const multi = multilineRe.exec(rawText);
  if (multi) {
    const stardust = Number(multi[1].replace(/,/g, ''));
    const candy = Number(multi[2]);
    if (stardust >= 80 && stardust <= 20000 && candy >= 1 && candy <= 30) {
      return { stardust, candy };
    }
  }
  return null;
}

/**
 * Strips lines rendered by PokeScale's own Android Floating HUD if the user uploaded a screenshot
 * captured while the floating overlay was visible on screen.
 */
function stripPokeScaleHudLines(text: string): string {
  return text
    .split('\n')
    .filter((rawLine) => {
      const line = rawLine.trim();
      if (!line) return false;
      if (/^PokeScale\s*[·•-]/i.test(line)) return false;
      if (/\bCopy\s+Active\s+Nickname\b/i.test(line)) return false;
      if (/\d+\.\d{2}\s*m\s*[·•]\s*\d+\.\d{2}\s*kg\s*[·•]\s*(?:IVs|Est\s+IVs)/i.test(line)) {
        return false;
      }
      if (/^(?:Shadow|Purified|Lucky)\s*✦$/i.test(line)) return false;
      if (/^Stats\s*[▾▴▼▲]$/i.test(line)) return false;
      if (/^[GU][^\s0-9]{0,2}#[0-9]{1,4}\b/i.test(line)) return false;
      if (/@\d{3,4}CP\b/i.test(line)) return false;
      if (/^Pur(?:ified)?\s*\(\+2\)/i.test(line)) return false;
      if (/^Pur\s+[0-9]{1,3}%\s*[·•]\s*ML(?:\s*✓)?$/i.test(line)) return false;
      if (/^(?:XXL|XXS|XL|XS)\s+Size(?:\s*✓)?$/i.test(line)) return false;
      if (/^IVs\s+Only(?:\s*✓)?$/i.test(line)) return false;
      if (/^[A-Za-z][A-Za-z0-9' .♀♂-]+\s+\((?:XXL|XXS|XL|XS|Normal)\)(?:\s*[·•]|$)/i.test(line)) {
        return false;
      }
      if (/^Close\s+Appraisal$/i.test(line)) return false;
      if (/^Copy(?:\s*✓)?$/i.test(line)) return false;
      if (/^\d{1,3}%\s*[·•]\s*ML(?:\s*✓)?$/i.test(line)) return false;
      return true;
    })
    .join('\n');
}

/**
 * Pure OCR text parser that extracts Pokémon species, CP, height (m), weight (kg),
 * and size badge (XXL, XL, XS, XXS) from raw Tesseract OCR output.
 */
export function parsePokemonScreenshotText(
  rawText: string,
  catalog: PokemonSpecies[],
  barsResult?: AppraisalBarScanResult,
  detectedGender: PokemonGender = 'unknown',
  heightTealPillDetected = false
): LocalScanResult {
  const hudCleaned = stripPokeScaleHudLines(rawText.replace(/\r/g, '\n'));
  const normalized = hudCleaned.replace(/[|]/g, 'I');
  const lines = normalized
    .split('\n')
    .map((l) => l.trim())
    .filter(Boolean);

  // 1. Extract CP (e.g. "CP 2,941", "CP 2941", or "CP418")
  let cp: number | undefined;
  const cpMatch = /\bCP\s*(\d{1,2},\d{3}|\d{2,5})\b/i.exec(normalized);
  if (cpMatch) {
    cp = Number(cpMatch[1].replace(/,/g, ''));
  }

  // Convert European decimal commas only immediately before m/kg (e.g. "0,79 m" -> "0.79 m")
  const unitText = normalized.replace(
    /(\d),(\d{1,2})(?=\s*(?:m|kg)(?![a-z])|\s*m\s*(?:XXL|XXS|XL|XS))/gi,
    '$1.$2'
  );

  // 2. Detect Appraisal overlay / Team Leader & 3-Star Medallion occlusion:
  //    - Right side: Spark/Blanche/Candela clips "0.46m" -> "46m" and "HEIGHT" -> "GHT".
  //    - Left side (>3 tags / 2+ tag rows): 3-star Appraisal Stamp Medallion overlaps WEIGHT,
  //      covering "WEIGHT" ("'T") and clipping "141.66kg" -> "66kg" ("66.00kg").
  //    Note: Pokémon GO replaces HEIGHT with TALLEST/SHORTEST and WEIGHT with HEAVIEST/LIGHTEST on size records!
  const hasIntactWeightLabel = /\b(?:WEIGHT|HEAVIEST|LIGHTEST)\b/i.test(unitText);
  const hasIntactHeightLabel = /\b(?:HEIGHT|TALLEST|SHORTEST)\b/i.test(unitText);
  const hasSummaryBottomControls =
    /\b(?:GYMS\s*&\s*RAIDS|TRAINER\s*BATTLES|NEW\s*ATTACK|POWER\s+UP)\b/i.test(unitText);
  const hasLeaderAppraisalSpeech =
    /\b(?:check\s+out\s+your|want\s+me\s+to\s+check|take\s+a\s+look|overall,\s+your|size\s+of\s+your|biggest\s+ones|in\s+the\s+world|colossal|whopper|teeny|caught\s+on|hatched\s+on|traded\s+on)\b/i.test(
      unitText
    );
  const hasAppraisalStatHeaders =
    /\bATTACK\b[\s\S]{0,80}\bDEFENSE\b[\s\S]{0,80}\bHP\b/i.test(unitText);
  const shouldMaskAppraisalHeight =
    hasLeaderAppraisalSpeech ||
    Boolean(barsResult?.detected && !hasIntactHeightLabel) ||
    (hasAppraisalStatHeaders && !hasSummaryBottomControls && !hasIntactHeightLabel) ||
    (hasIntactWeightLabel && !hasIntactHeightLabel && !hasSummaryBottomControls);

  // 3. Extract Weight in kg (e.g. "1,048.4 kg", "141.66kg", "8.01 kg", ".95 kg").
  //    On Appraisal screens with >3 tags, the 3-star stamp overlaps the WEIGHT block (!hasIntactWeightLabel)
  //    and clips leading digits/decimal (e.g. "141.66kg" -> "66kg"); mask clipped Appraisal weights to 0
  //    so secondary CP linking cleanly pairs Summary + Appraisal without false new-weight resets.
  let weight = 0;
  const weightMatches = [
    ...unitText.matchAll(/(?:(\d{1,4}(?:,\d{3})*(?:\.\d{1,3})?|\.\d{1,3}))\s*kg\b/gi),
  ];
  if (weightMatches.length > 0) {
    const rawToken = weightMatches[0][1];
    const parsedWeight = Number(rawToken.replace(/,/g, '')) || 0;
    const hasDecimalPoint = rawToken.includes('.');
    const isClippedByAppraisalMedallion =
      shouldMaskAppraisalHeight &&
      (!hasIntactWeightLabel || (!hasDecimalPoint && parsedWeight < 1000));
    if (!isClippedByAppraisalMedallion) {
      weight = parsedWeight;
    }
  }

  // Extract Height in m ONLY when not masked:
  // - Decimal heights ("0.46m", "18.42m") on Summary
  // - Whole-meter heights ("2m", "9m", "18m") for tall Pokémon ONLY when intact "HEIGHT" label is visible
  let rawHeight = 0;
  if (!shouldMaskAppraisalHeight) {
    const decimalHeightMatches = [
      ...unitText.matchAll(
        /(?:(\d{1,3}\.\d{1,3}|\.\d{1,3}))\s*m(?:(?=\s*(?:XXL|XXS|XL|XS)(?![a-z]))|(?![a-z]))/gi
      ),
    ];
    if (decimalHeightMatches.length > 0) {
      rawHeight = Number(decimalHeightMatches[0][1]) || 0;
    } else if (hasIntactHeightLabel) {
      const wholeMeterMatches = [
        ...unitText.matchAll(
          /(?:^|[^0-9.])([1-9]\d{0,2})\s*m(?:(?=\s*(?:XXL|XXS|XL|XS)(?![a-z]))|(?![a-z]))/gi
        ),
      ];
      if (wholeMeterMatches.length > 0) {
        rawHeight = Number(wholeMeterMatches[0][1]) || 0;
      }
    }
  }

  // 4. Detect Explicit Size Badge (truncate before lower Stardust/Candy XL section, then strip
  //    "<NAME> CANDY (XL)", "<NAME> MEGA/PRIMAL/FUSION ENERGY", Showcase tags, and "XL Size" HUD labels)
  const candyLinePattern =
    /\b[A-Za-zÀ-ÖØ-öø-ÿ'.♀♂-]+(?:\s+[A-Za-zÀ-ÖØ-öø-ÿ'.♀♂-]+)?\s+CANDY(?:\s*XL)?\b/i;
  const controlsCutPattern = /\b(?:STARDUST|POWER\s+UP|EVOLVE|GYMS\s*&\s*RAIDS|TRAINER\s+BATTLES)\b/i;
  const hasMeasurementsAbove = /\b(?:WEIGHT|HEIGHT|HEAVIEST|LIGHTEST|TALLEST|SHORTEST)\b|\d\s*(?:kg|m)\b/i.test(
    unitText
  );
  let badgeSourceSlice = unitText;
  if (hasMeasurementsAbove) {
    const cutOffsets = [controlsCutPattern.exec(unitText)?.index, candyLinePattern.exec(unitText)?.index].filter(
      (idx): idx is number => typeof idx === 'number' && idx > 0
    );
    if (cutOffsets.length > 0) {
      badgeSourceSlice = unitText.slice(0, Math.min(...cutOffsets));
    }
  }
  const badgeSliceLines: string[] = [];
  let linesSinceCandyOrDust = Number.POSITIVE_INFINITY;
  for (const rawLine of badgeSourceSlice.split('\n')) {
    const trimmed = rawLine.trim();
    if (/\b(?:CANDY|STARDUST)\b/i.test(trimmed)) {
      linesSinceCandyOrDust = 0;
    } else if (Number.isFinite(linesSinceCandyOrDust)) {
      linesSinceCandyOrDust += 1;
    }
    if (linesSinceCandyOrDust >= 1 && linesSinceCandyOrDust <= 3 && /^XL$/i.test(trimmed)) {
      continue;
    }
    badgeSliceLines.push(rawLine);
  }
  const badgeSourceJoined = badgeSliceLines.join('\n');

  const candyAndEnergyStrippedForSpecies = unitText
    .replace(
      /\b[A-Za-zÀ-ÖØ-öø-ÿ'.♀♂-]+(?:\s+[A-Za-zÀ-ÖØ-öø-ÿ'.♀♂-]+)?\s+(?:MEGA|PRIMAL|FUSION|SOLAR|LUNAR|CROWNED)\s+ENERGY\b/gi,
      ' '
    )
    .replace(/\b[A-Za-zÀ-ÖØ-öø-ÿ'.♀♂-]+(?:\s+[A-Za-zÀ-ÖØ-öø-ÿ'.♀♂-]+)?\s+CANDY(?:\s*XL)?\b/gi, ' ')
    .replace(/\b(?:CANDY\s*XL|XL\s*CANDY)\b/gi, ' ')
    .replace(/\bShowcase(?:XXL|XXS|XL|XS)\b/gi, ' ');

  const candyAndEnergyStrippedText = badgeSourceJoined
    .replace(
      /\b[A-Za-zÀ-ÖØ-öø-ÿ'.♀♂-]+(?:\s+[A-Za-zÀ-ÖØ-öø-ÿ'.♀♂-]+)?\s+(?:MEGA|PRIMAL|FUSION|SOLAR|LUNAR|CROWNED)\s+ENERGY\b/gi,
      ' '
    )
    .replace(/\b[A-Za-zÀ-ÖØ-öø-ÿ'.♀♂-]+(?:\s+[A-Za-zÀ-ÖØ-öø-ÿ'.♀♂-]+)?\s+CANDY(?:\s*XL)?\b/gi, ' ')
    .replace(/\b(?:CANDY\s*XL|XL\s*CANDY)\b/gi, ' ')
    .replace(/\bShowcase(?:XXL|XXS|XL|XS)\b/gi, ' ')
    .replace(/\b(?:XXL|XXS|XL|XS)\s+Size\b/gi, ' ');

  let explicitSize: SizeClass | null = null;
  if (!shouldMaskAppraisalHeight) {
    const sizeBadgePriority = (tok: string): number => {
      const up = tok.toUpperCase();
      if (up === 'XXL') return 4;
      if (up === 'XXS' || up === 'XX5') return 3;
      if (up === 'XL') return 2;
      if (up === 'XS') return 1;
      return 0;
    };
    const normalizeBadge = (tok: string): SizeClass => {
      const up = tok.toUpperCase();
      return (up === 'XX5' ? 'XXS' : up) as SizeClass;
    };

    // 4a. Prefer an explicit badge directly adjacent to a height measurement (e.g. "0.40m XXS", "0.32m XS")
    const heightAdjacentMatches = [
      ...candyAndEnergyStrippedText.matchAll(
        /(?:\d+(?:\.\d+)?|\.\d+)\s*m\s*(XXL|XXS|XX5|XL|XS)(?![a-z0-9])/gi
      ),
    ];
    if (heightAdjacentMatches.length > 0) {
      let bestPrio = 0;
      for (const m of heightAdjacentMatches) {
        const prio = sizeBadgePriority(m[1]);
        if (prio > bestPrio) {
          bestPrio = prio;
          explicitSize = normalizeBadge(m[1]);
        }
      }
    }

    // 4b. Otherwise, when a height measurement is present, strip Weight-column badges directly attached to "kg"
    //     (e.g. "1.10kg XXS   0.32m" or "0.85kg XS   0.15m") without stripping wide-spaced height badges ("7.5kg   XL 0.50m").
    if (!explicitSize) {
      const hasHeightInText = rawHeight > 0;
      const weightBadgesStripped = hasHeightInText
        ? candyAndEnergyStrippedText.replace(
            /(?:\d{1,4}(?:,\d{3})*(?:\.\d{1,3})?|\.\d{1,3})[ \t]?kg[ \t]?(?:XXL|XXS|XX5|XL|XS)(?![a-z0-9])/gi,
            ' '
          )
        : candyAndEnergyStrippedText;

      let bestBadgePriority = 0;
      for (const m of weightBadgesStripped.matchAll(
        /(?:^|[^a-z]|\d\s*m\s*)(XXL|XXS|XX5|XL|XS)(?![a-z0-9])/gi
      )) {
        const prio = sizeBadgePriority(m[1]);
        if (prio > bestBadgePriority) {
          bestBadgePriority = prio;
          explicitSize = normalizeBadge(m[1]);
        }
      }
    }
  }

  // 5. Match Species Name against the local 1,148+ species catalog:
  //    5a. Explicit caught/hatched/traded footer banner ("This Pidgey was caught on...") or Team Leader speech ("your Rowlet")
  let matchedSpecies: PokemonSpecies | undefined;
  const sortedByLen = [...catalog].sort((a, b) => b.name.length - a.name.length);
  const lowerText = unitText.toLowerCase();

  const caughtBannerMatch =
    /\bThis\s+([A-Za-zÀ-ÖØ-öø-ÿ'.♀♂-]+(?:\s+[A-Za-zÀ-ÖØ-öø-ÿ'.♀♂-]+)?)\s+was\s+(?:caught|hatched|traded)\b/i.exec(
      unitText
    ) ??
    /\b(?:check\s+out|size\s+of|overall,)\s+your\s+([A-Za-zÀ-ÖØ-öø-ÿ'.♀♂-]+(?:\s+[A-Za-zÀ-ÖØ-öø-ÿ'.♀♂-]+)?)(?=[?!.,\s]|$)/i.exec(
      unitText
    );
  if (caughtBannerMatch) {
    const bannerSpecies = findSpeciesByName(caughtBannerMatch[1].trim(), catalog);
    if (bannerSpecies) {
      matchedSpecies = bannerSpecies;
    }
  }

  //    5b/5c. Evolution, typing, and Candy-Family signals (computed BEFORE trusting a title word so
  //           an evolved Pokémon nicknamed after its pre-evolution — e.g. "↑↑Rattata" on an Alolan
  //           Raticate with 1.18m / 42.17kg and NO EVOLVE button — or nicknamed after another species
  //           never overrides the true species!)
  const evoSignal = extractEvolutionSignal(unitText);
  const observedTypes = extractObservedTypes(unitText);
  const inferredMoveTypes = observedTypes.length === 0 ? inferMoveTypesFromText(unitText) : [];
  const upperCardSlice = candyAndEnergyStrippedForSpecies.split(
    /\b(?:GYMS\s*&\s*RAIDS|TRAINER\s*BATTLES)\b/i
  )[0];
  const upperNonMoveText = upperCardSlice.toLowerCase();
  const effectiveGender: PokemonGender =
    detectedGender !== 'unknown' ? detectedGender : inferGenderFromOcrText(unitText);
  const candyFamily = extractCandyFamilyMembers(unitText, catalog, effectiveGender);

  const isSpeciesPlausibleForSummaryScreen = (
    candidate: PokemonSpecies,
    familyMembers: PokemonSpecies[]
  ): boolean => {
    const baseKey = candidate.name.split(' (')[0].trim().toLowerCase();
    const siblings = familyMembers.filter(
      (s) =>
        s.dexNumber === candidate.dexNumber ||
        s.name.split(' (')[0].trim().toLowerCase() === baseKey
    );
    if (siblings.length === 0 || siblings.length === familyMembers.length) return true;

    if (
      effectiveGender !== 'unknown' &&
      !siblings.some((s) => isSpeciesGenderCompatible(s, effectiveGender))
    ) {
      return false;
    }

    const obsCost = evoSignal.evolveCandyCost;
    if (obsCost !== null) {
      const anyMatchesCost = siblings.some((sib) => {
        const c = sib.evolveCandyCost ?? null;
        const p =
          sib.evolveCandyCostPurified ?? (c !== null ? Math.floor((c * 9) / 10) : null);
        return (
          (c !== null && c === obsCost) ||
          (p !== null && p === obsCost) ||
          (obsCost === 0 && Boolean(sib.freeTradeEvolve))
        );
      });
      if (!anyMatchesCost) return false;
    } else if (evoSignal.hasEvolveButton) {
      if (!siblings.some((s) => s.evolveCandyCost != null || Boolean(s.freeTradeEvolve))) {
        return false;
      }
    } else if (evoSignal.confirmedNoEvolveButton) {
      if (!siblings.some((s) => s.evolveCandyCost == null)) {
        return false;
      }
    }

    if (rawHeight > 0) {
      const anyHeightPlausible = siblings.some(
        (s) =>
          s.baseHeight > 0 &&
          rawHeight / s.baseHeight >= 0.25 &&
          rawHeight / s.baseHeight <= 2.8
      );
      if (!anyHeightPlausible) return false;
    }

    if (weight > 0) {
      const anyWeightPlausible = siblings.some(
        (s) =>
          s.baseWeight > 0 &&
          weight / s.baseWeight >= 0.15 &&
          weight / s.baseWeight <= 4.5
      );
      if (!anyWeightPlausible) return false;
    }

    return true;
  };

  if (!matchedSpecies && candyFamily.length > 0) {
    const familySortedByLen = [...candyFamily].sort((a, b) => b.name.length - a.name.length);
    let exactInFamily: PokemonSpecies | undefined;
    for (const sp of familySortedByLen) {
      const spLower = sp.name.toLowerCase();
      if (spLower.length >= 3) {
        const escaped = spLower.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
        const re = new RegExp(`(^|[^a-z])${escaped}([^a-z]|$)`, 'i');
        if (re.test(upperNonMoveText)) {
          exactInFamily = sp;
          break;
        }
      }
    }

    if (exactInFamily && isSpeciesPlausibleForSummaryScreen(exactInFamily, candyFamily)) {
      matchedSpecies = exactInFamily;
    } else {
      const nicknameHints = exactInFamily ? [] : extractCustomNicknameHints(lines);
      matchedSpecies = rankBestCandidateInCandyFamily(
        candyFamily,
        evoSignal,
        observedTypes,
        rawHeight,
        weight,
        explicitSize,
        nicknameHints,
        inferredMoveTypes,
        upperCardSlice,
        effectiveGender
      );
    }
  }

  //    5b fallback (when Candy line is occluded, e.g. on Appraisal): whole-word species match on upper card
  const genderCompatibleSorted =
    effectiveGender !== 'unknown'
      ? sortedByLen.filter((sp) => isSpeciesGenderCompatible(sp, effectiveGender))
      : sortedByLen;
  if (!matchedSpecies) {
    for (const sp of genderCompatibleSorted) {
      const spLower = sp.name.toLowerCase();
      if (spLower.length >= 3) {
        const escaped = spLower.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
        const re = new RegExp(`(^|[^a-z])${escaped}([^a-z]|$)`, 'i');
        if (re.test(upperNonMoveText)) {
          matchedSpecies = sp;
          break;
        }
      }
    }
  }

  //    5d. Fuzzy token fallback if OCR slightly garbled a 1-digit typo (e.g. "Sn0rlax", "Drag0nite") —
  //        strictly skip multi-digit custom nicknames like "X1055Weed327", "X1077Pidg9EC", or "Pidgeot4*"!
  if (!matchedSpecies) {
    const stopWords = new Set([
      'weight',
      'height',
      'tallest',
      'shortest',
      'heaviest',
      'lightest',
      'power',
      'candy',
      'energy',
      'stardust',
      'evolve',
      'attack',
      'defense',
      'normal',
      'appraise',
      'showcase',
      'mighty',
      'lucky',
    ]);
    const upperLines = upperCardSlice
      .split('\n')
      .map((l) => l.trim())
      .filter(Boolean);
    const candidateTokens = upperLines
      .flatMap((line) => line.split(/\s+/))
      .filter((rawTok) => !/4[*★]$/i.test(rawTok))
      .map((tok) => tok.replace(/[^A-Za-z0-9'.-]/g, ''))
      .filter((tok) => {
        if (tok.length < 4) return false;
        if (stopWords.has(tok.toLowerCase()) || POKEMON_TYPES_SET.has(tok.toLowerCase())) return false;
        if (/^cp\d+/i.test(tok)) return false;
        const digitCount = (tok.match(/\d/g) ?? []).length;
        return digitCount <= 1;
      });

    let bestDist = Infinity;
    for (const tok of candidateTokens) {
      const found = findSpeciesByName(tok, catalog);
      if (found) {
        const d = editDistance(
          tok.toLowerCase().replace(/[^a-z0-9]/g, ''),
          found.name.toLowerCase().replace(/[^a-z0-9]/g, '')
        );
        if (d < bestDist) {
          bestDist = d;
          matchedSpecies = found;
        }
      }
    }
  }

  // Disambiguate ALL regional, size, and battle forms (e.g. Vulpix ICE -> Alolan, Farfetch'd EVOLVE 50 -> Galarian,
  // Pumpkaboo XXL -> Super, Exeggutor 18m -> Alolan, Dialga 7m -> Origin) using Types + Move Types + Evolve Cost + Dimensions!
  if (matchedSpecies) {
    const baseName = matchedSpecies.name.split(' (')[0].trim().toLowerCase();
    const siblings = catalog.filter(
      (s) =>
        s.dexNumber === matchedSpecies!.dexNumber ||
        s.name.split(' (')[0].trim().toLowerCase() === baseName
    );
    const hasExplicitParenFormInText =
      matchedSpecies.name.includes('(') && lowerText.includes(matchedSpecies.name.toLowerCase());
    const hasAnyFormSignal =
      rawHeight > 0 ||
      weight > 0 ||
      observedTypes.length > 0 ||
      inferredMoveTypes.length > 0 ||
      evoSignal.evolveCandyCost !== null ||
      evoSignal.hasEvolveButton ||
      evoSignal.confirmedNoEvolveButton ||
      explicitSize !== null;
    if (siblings.length > 1 && !hasExplicitParenFormInText && hasAnyFormSignal) {
      matchedSpecies =
        rankBestCandidateInCandyFamily(
          siblings,
          evoSignal,
          observedTypes,
          rawHeight,
          weight,
          explicitSize,
          [],
          inferredMoveTypes,
          upperCardSlice
        ) ?? matchedSpecies;
    }
  }

  // Plausibility guard against clipped integer spikes
  const height =
    rawHeight > 0 && matchedSpecies && matchedSpecies.baseHeight > 0
      ? rawHeight / matchedSpecies.baseHeight >= 0.12 && rawHeight / matchedSpecies.baseHeight <= 3.6
        ? rawHeight
        : 0
      : rawHeight;

  // Determine final size class (XXL/XXS wins; validate explicit badges against physical height ratio)
  const isPumpkabooFamily = matchedSpecies
    ? matchedSpecies.dexNumber === 710 || matchedSpecies.dexNumber === 711
    : false;
  const heightRatio =
    matchedSpecies && height > 0 && matchedSpecies.baseHeight > 0
      ? height / matchedSpecies.baseHeight
      : 0;

  const inferredFromRatio: SizeClass =
    matchedSpecies && height > 0 && matchedSpecies.baseHeight > 0
      ? height <= matchedSpecies.baseHeight * 0.5 + 0.005 &&
        heightRatio < (matchedSpecies.xxlThresholdRatio ?? 1.5)
        ? 'XXS'
        : inferSizeClassFromRatio(heightRatio, matchedSpecies.xxlThresholdRatio)
      : 'Normal';

  let validatedBadge: SizeClass | null = explicitSize;
  if (!isPumpkabooFamily && heightRatio > 0 && explicitSize !== null && matchedSpecies) {
    if ((explicitSize === 'XL' || explicitSize === 'XXL') && heightRatio < 1.05) {
      validatedBadge = null;
    } else if ((explicitSize === 'XS' || explicitSize === 'XXS') && heightRatio > 0.95) {
      validatedBadge = null;
    } else if (explicitSize === 'XXS' && height > matchedSpecies.baseHeight * 0.58 + 0.015) {
      validatedBadge = null;
    }
  }

  const effectiveTealPill = !shouldMaskAppraisalHeight && heightTealPillDetected;
  const tealPillAllowsXxs =
    effectiveTealPill &&
    matchedSpecies != null &&
    height > 0 &&
    height <= matchedSpecies.baseHeight * 0.55 + 0.015 &&
    (validatedBadge !== 'XS' || height <= matchedSpecies.baseHeight * 0.52 + 0.012);
  const sizeClass: SizeClass =
    validatedBadge === 'XXL' || validatedBadge === 'XXS'
      ? validatedBadge
      : tealPillAllowsXxs
      ? 'XXS'
      : effectiveTealPill && heightRatio >= 1.15
      ? 'XXL'
      : validatedBadge !== null
      ? validatedBadge
      : inferredFromRatio;

  // Check if OCR text explicitly contains numeric IV notation like "15/14/15" when bars weren't detected
  let ivAttack = barsResult?.detected ? barsResult.ivAttack : 10;
  let ivDefense = barsResult?.detected ? barsResult.ivDefense : 10;
  let ivHp = barsResult?.detected ? barsResult.ivHp : 10;
  let ivVisible = Boolean(barsResult?.detected);

  if (!ivVisible) {
    const ivTextMatch = /\b(1[0-5]|[0-9])\s*\/\s*(1[0-5]|[0-9])\s*\/\s*(1[0-5]|[0-9])\b/.exec(
      normalized
    );
    if (ivTextMatch) {
      ivAttack = Number(ivTextMatch[1]);
      ivDefense = Number(ivTextMatch[2]);
      ivHp = Number(ivTextMatch[3]);
      ivVisible = true;
    }
  }

  const foundFieldsCount =
    (matchedSpecies ? 1 : 0) + (height > 0 ? 1 : 0) + (weight > 0 ? 1 : 0) + (ivVisible ? 1 : 0);
  const confidence: LocalScanResult['confidence'] =
    foundFieldsCount >= 4 ? 'high' : foundFieldsCount >= 2 ? 'medium' : 'low';

  const notesParts: string[] = [];
  if (!matchedSpecies) notesParts.push('Species name was not clear—please verify species.');
  if (height <= 0 || weight <= 0) {
    notesParts.push('Height or weight text was occluded—verify measurements below.');
  }
  if (!ivVisible) {
    notesParts.push('Appraisal bars not detected; IVs defaulted to 10/10/10.');
  }

  const moveDetection = detectMovesFromOcrText(normalized, matchedSpecies);

  const isLucky =
    /\bLUCKY\s+POK[EÉ]MON\b/i.test(normalized) || /^\s*LUCKY\s*$/im.test(upperCardSlice);

  // Detect Shadow and Purified flags (strictly mutually exclusive):
  // 1. Seeing the pink "PURIFY" button (not "PURIFIED") or "FRUSTRATION" ALWAYS triggers Shadow immediately.
  // 2. Seeing "PURIFIED", "RETURN", or a 10%-discounted Purified evolve cost triggers Purified.
  // 3. Power-Up Candy-to-Stardust ratio (e.g. "POWER UP 961 2" -> Shadow, "POWER UP 720 1" -> Purified)
  //    catches both Shadow and Purified even when PURIFY/moves are scrolled off screen!
  const hasPurifyButton = /\bP\s*U\s*R\s*[I1l]\s*F\s*[YV]\b/i.test(normalized);
  const hasFrustrationMove =
    moveDetection.detectedMoveNames.some((m) => m.toLowerCase() === 'frustration') ||
    /\bFRUSTRATION\b/i.test(normalized);
  const hasPurifiedMoveOrBadge =
    moveDetection.detectedMoveNames.some((m) => m.toLowerCase() === 'return') ||
    /\bRETURN\b/i.test(normalized) ||
    /\bPUR[I1l]F[I1l]ED\b/i.test(normalized) ||
    (evoSignal.evolveCandyCost !== null &&
      matchedSpecies?.evolveCandyCostPurified != null &&
      matchedSpecies.evolveCandyCostPurified !== matchedSpecies.evolveCandyCost &&
      evoSignal.evolveCandyCost === matchedSpecies.evolveCandyCostPurified) ||
    (evoSignal.evolveCandyCost !== null &&
      [10, 22, 45, 90, 180, 360].includes(evoSignal.evolveCandyCost));

  const powerUpCost = extractPowerUpCostFromText(normalized);
  const powerUpRatioClass = powerUpCost
    ? classifyPowerUpStardustCandy(powerUpCost.stardust, powerUpCost.candy, {
        isLucky,
        cp,
        species: matchedSpecies,
      })
    : null;

  let isShadow = false;
  let isPurified = false;
  if (!isLucky && (hasPurifyButton || hasFrustrationMove)) {
    isShadow = true;
  } else if (hasPurifiedMoveOrBadge) {
    isPurified = true;
  } else if (powerUpRatioClass === 'shadow') {
    isShadow = true;
  } else if (powerUpRatioClass === 'purified') {
    isPurified = true;
  }

  return {
    speciesName: matchedSpecies?.name ?? '',
    matchedSpecies,
    height,
    weight,
    sizeClass,
    ivAttack,
    ivDefense,
    ivHp,
    ivVisible,
    cp,
    isShadow,
    isPurified,
    isLucky,
    moveDetection,
    confidence,
    rawOcrText: rawText.trim(),
    notes: notesParts.join(' '),
  };
}

type SharedWorkerInstance = {
  recognize: (image: HTMLCanvasElement) => Promise<{ data: { text: string } }>;
};

let sharedWorkerPromise: Promise<SharedWorkerInstance> | null = null;

async function getSharedOcrWorker(): Promise<SharedWorkerInstance> {
  if (!sharedWorkerPromise) {
    sharedWorkerPromise = (async () => {
      const Tesseract = await import('tesseract.js');
      const worker = await Tesseract.createWorker('eng');
      return worker as unknown as SharedWorkerInstance;
    })().catch((err) => {
      sharedWorkerPromise = null;
      throw err;
    });
  }
  return sharedWorkerPromise;
}

/**
 * Computes a compact 24x24 grayscale signature for fast live-video frame change detection.
 */
export function computeFrameSignature(
  ctx: CanvasRenderingContext2D,
  width: number,
  height: number
): Uint8Array {
  const grid = 24;
  const sig = new Uint8Array(grid * grid);
  const stepX = Math.max(1, Math.floor(width / grid));
  const stepY = Math.max(1, Math.floor(height / grid));
  const data = ctx.getImageData(0, 0, width, height).data;
  for (let gy = 0; gy < grid; gy++) {
    const py = Math.min(height - 1, gy * stepY);
    for (let gx = 0; gx < grid; gx++) {
      const px = Math.min(width - 1, gx * stepX);
      const idx = (py * width + px) * 4;
      sig[gy * grid + gx] = (data[idx] * 3 + data[idx + 1] * 4 + data[idx + 2]) >> 3;
    }
  }
  return sig;
}

export function frameSignatureDelta(a: Uint8Array | null, b: Uint8Array): number {
  if (!a || a.length !== b.length) return 255;
  let sum = 0;
  for (let i = 0; i < a.length; i++) {
    sum += Math.abs(a[i] - b[i]);
  }
  return sum / a.length;
}

/**
 * Scans an already-drawn HTMLCanvasElement locally (used by single screenshots, multi-file batches,
 * screen-recording video samplers, and real-time getDisplayMedia live streams).
 */
export async function scanCanvasElementLocally(
  canvas: HTMLCanvasElement,
  catalog: PokemonSpecies[],
  onProgress?: (pct: number, stage: string) => void
): Promise<LocalScanResult> {
  const ctx = canvas.getContext('2d');
  if (!ctx) {
    throw new Error('Browser 2D canvas unavailable for pixel scanning.');
  }

  onProgress?.(22, 'Scanning IV appraisal bars & gender icon via pixel geometry…');
  const imageData = ctx.getImageData(0, 0, canvas.width, canvas.height);
  const barsResult = analyzeAppraisalBarsFromImageData(
    imageData.data,
    canvas.width,
    canvas.height
  );
  const detectedGender = analyzeGenderIconFromImageData(
    imageData.data,
    canvas.width,
    canvas.height
  );

  onProgress?.(45, 'Reading text locally (Tesseract OCR worker)…');
  const worker = await getSharedOcrWorker();
  const result = await worker.recognize(canvas);

  onProgress?.(100, 'Scan complete');
  return parsePokemonScreenshotText(result.data.text || '', catalog, barsResult, detectedGender);
}

/**
 * Runs 100% local in-browser screenshot scanning using Canvas pixel bar detection + Tesseract.js OCR.
 * Zero network LLM calls; all image data stays on the user's device.
 */
export async function scanPokemonScreenshotLocally(
  fileOrDataUrl: File | string,
  catalog: PokemonSpecies[],
  onProgress?: (pct: number, stage: string) => void
): Promise<LocalScanResult> {
  onProgress?.(8, 'Loading screenshot into local canvas…');

  const dataUrl =
    typeof fileOrDataUrl === 'string'
      ? fileOrDataUrl
      : await new Promise<string>((resolve, reject) => {
          const reader = new FileReader();
          reader.onload = () =>
            typeof reader.result === 'string'
              ? resolve(reader.result)
              : reject(new Error('Failed to read image'));
          reader.onerror = () => reject(reader.error ?? new Error('Failed to read image'));
          reader.readAsDataURL(fileOrDataUrl);
        });

  const img = await new Promise<HTMLImageElement>((resolve, reject) => {
    const el = new Image();
    el.onload = () => resolve(el);
    el.onerror = () => reject(new Error('Could not decode screenshot image.'));
    el.src = dataUrl;
  });

  const canvas = document.createElement('canvas');
  canvas.width = img.naturalWidth || img.width;
  canvas.height = img.naturalHeight || img.height;
  const ctx = canvas.getContext('2d');
  if (!ctx) {
    throw new Error('Browser 2D canvas unavailable for pixel scanning.');
  }
  ctx.drawImage(img, 0, 0);

  return scanCanvasElementLocally(canvas, catalog, onProgress);
}

/**
 * Samples frames from a screen-recording video (.mp4, .mov, .webm) locally and invokes onFrameResult
 * for each distinct screen state (e.g. Summary -> Appraisal).
 */
export async function scanPokemonVideoLocally(
  videoFile: File,
  catalog: PokemonSpecies[],
  onFrameScanned: (frameResult: LocalScanResult, previewUrl: string, progressPct: number) => void,
  onProgress?: (pct: number, stage: string) => void
): Promise<void> {
  const objectUrl = URL.createObjectURL(videoFile);
  try {
    const video = document.createElement('video');
    video.muted = true;
    video.playsInline = true;
    video.preload = 'auto';
    video.src = objectUrl;

    await new Promise<void>((resolve, reject) => {
      video.onloadedmetadata = () => resolve();
      video.onerror = () => reject(new Error('Could not decode screen-recording video.'));
    });

    const rawDuration =
      Number.isFinite(video.duration) && video.duration > 0 ? video.duration : 6;
    const duration = Math.min(300, rawDuration);
    const sampleIntervalSec = duration > 60 ? 1.0 : 0.75;
    const timestamps: number[] = [];
    for (let t = 0.15; t <= duration; t += sampleIntervalSec) {
      timestamps.push(Number(t.toFixed(2)));
    }
    if (timestamps.length === 0) timestamps.push(0);

    const canvas = document.createElement('canvas');
    canvas.width = video.videoWidth || 540;
    canvas.height = video.videoHeight || 960;
    const ctx = canvas.getContext('2d');
    if (!ctx) throw new Error('Canvas unavailable for video frame sampling.');

    let prevSig: Uint8Array | null = null;

    for (let i = 0; i < timestamps.length; i++) {
      const t = timestamps[i];
      const pct = Math.round(((i + 1) / timestamps.length) * 100);
      onProgress?.(pct, `Sampling scroll video at ${t.toFixed(1)}s / ${duration.toFixed(0)}s…`);

      await new Promise<void>((resolve) => {
        const onSeeked = () => {
          video.removeEventListener('seeked', onSeeked);
          resolve();
        };
        video.addEventListener('seeked', onSeeked);
        video.currentTime = t;
      });

      ctx.drawImage(video, 0, 0, canvas.width, canvas.height);
      const sig = computeFrameSignature(ctx, canvas.width, canvas.height);
      if (frameSignatureDelta(prevSig, sig) < 4.0) {
        continue;
      }
      prevSig = sig;

      const scanned = await scanCanvasElementLocally(canvas, catalog);
      if (scanned.height > 0 || scanned.weight > 0 || scanned.ivVisible) {
        onFrameScanned(scanned, canvas.toDataURL('image/jpeg', 0.82), pct);
      }
    }
  } finally {
    URL.revokeObjectURL(objectUrl);
  }
}

/**
 * Generates a realistic synthetic Pokémon GO appraisal screenshot PNG data URL on a local canvas
 * so users can test the real local OCR + pixel IV bar scanner without needing a phone screenshot handy.
 */
export function renderDemoAppraisalScreenshot(params?: {
  speciesName?: string;
  cp?: number;
  heightM?: number;
  weightKg?: number;
  sizeClass?: SizeClass;
  ivAttack?: number;
  ivDefense?: number;
  ivHp?: number;
}): string {
  const {
    speciesName = 'Garchomp',
    cp = 3842,
    heightM = 3.46,
    weightKg = 212.8,
    sizeClass = 'XXL',
    ivAttack = 15,
    ivDefense = 14,
    ivHp = 15,
  } = params ?? {};

  const width = 540;
  const height = 920;
  const canvas = document.createElement('canvas');
  canvas.width = width;
  canvas.height = height;
  const ctx = canvas.getContext('2d');
  if (!ctx) return '';

  // Clean Pokémon GO summary backdrop
  const grad = ctx.createLinearGradient(0, 0, 0, height);
  grad.addColorStop(0, '#1e3a5f');
  grad.addColorStop(0.32, '#2b5876');
  grad.addColorStop(0.32, '#ffffff');
  grad.addColorStop(1, '#f8fafc');
  ctx.fillStyle = grad;
  ctx.fillRect(0, 0, width, height);

  // Top CP Header
  ctx.fillStyle = '#ffffff';
  ctx.textAlign = 'center';
  ctx.font = 'bold 42px Arial, sans-serif';
  ctx.fillText(`CP ${cp}`, width / 2, 95);

  // White Pokémon Summary Sheet
  ctx.fillStyle = '#ffffff';
  ctx.fillRect(24, 260, width - 48, height - 284);

  // Species Name
  ctx.fillStyle = '#1e293b';
  ctx.font = 'bold 40px Arial, sans-serif';
  ctx.fillText(speciesName, width / 2, 335);

  // Weight & Height Row with XXL badge
  ctx.font = 'bold 28px Arial, sans-serif';
  ctx.fillStyle = '#0f172a';
  ctx.fillText(`${weightKg.toFixed(1)} kg`, width * 0.28, 425);
  ctx.fillText(`${heightM.toFixed(2)} m`, width * 0.72, 425);

  ctx.font = 'bold 18px Arial, sans-serif';
  ctx.fillStyle = '#64748b';
  ctx.fillText('WEIGHT', width * 0.28, 456);
  ctx.fillText('HEIGHT', width * 0.72, 456);

  if (sizeClass !== 'Normal') {
    ctx.fillStyle = '#0ea5e9';
    ctx.font = 'bold 22px Arial, sans-serif';
    ctx.fillText(sizeClass, width * 0.86, 405);
  }

  // Appraisal Overlay Box (lower half)
  const cardTop = 530;
  ctx.fillStyle = '#ffffff';
  ctx.strokeStyle = '#cbd5e1';
  ctx.lineWidth = 2;
  ctx.strokeRect(48, cardTop, width - 96, 310);

  const stats = [
    { label: 'Attack', val: ivAttack, y: cardTop + 70 },
    { label: 'Defense', val: ivDefense, y: cardTop + 155 },
    { label: 'HP', val: ivHp, y: cardTop + 240 },
  ];

  const barLeft = 78;
  const barWidth = width - 156;
  const barHeight = 18;

  for (const st of stats) {
    ctx.textAlign = 'left';
    ctx.fillStyle = '#334155';
    ctx.font = 'bold 22px Arial, sans-serif';
    ctx.fillText(st.label, barLeft, st.y - 12);

    // Gray track
    ctx.fillStyle = '#dce2ea';
    ctx.fillRect(barLeft, st.y, barWidth, barHeight);

    // Filled orange (1-14) or crimson/pink (15)
    const fillW = Math.round((st.val / 15) * barWidth);
    ctx.fillStyle = st.val === 15 ? '#e2556b' : '#ee9219';
    if (fillW > 0) {
      ctx.fillRect(barLeft, st.y, fillW, barHeight);
    }

    // 3-segment white dividers at 5/15 and 10/15
    ctx.fillStyle = '#ffffff';
    ctx.fillRect(barLeft + Math.round(barWidth / 3) - 2, st.y, 4, barHeight);
    ctx.fillRect(barLeft + Math.round((barWidth * 2) / 3) - 2, st.y, 4, barHeight);
  }

  return canvas.toDataURL('image/png');
}

function renderCustomPokemonScreenFrame(params: {
  speciesName: string;
  cp: number;
  heightM: number;
  weightKg: number;
  sizeClass: SizeClass;
  mode: 'summary' | 'appraisal';
  ivAttack?: number;
  ivDefense?: number;
  ivHp?: number;
}): string {
  const width = 540;
  const height = 920;
  const canvas = document.createElement('canvas');
  canvas.width = width;
  canvas.height = height;
  const ctx = canvas.getContext('2d');
  if (!ctx) return '';

  const grad = ctx.createLinearGradient(0, 0, 0, height);
  grad.addColorStop(0, '#1e3a5f');
  grad.addColorStop(0.32, '#2b5876');
  grad.addColorStop(0.32, '#ffffff');
  grad.addColorStop(1, '#f8fafc');
  ctx.fillStyle = grad;
  ctx.fillRect(0, 0, width, height);

  ctx.fillStyle = '#ffffff';
  ctx.textAlign = 'center';
  ctx.font = 'bold 40px Arial, sans-serif';
  ctx.fillText(`CP ${params.cp}`, width / 2, 95);

  ctx.fillStyle = '#ffffff';
  ctx.fillRect(24, 260, width - 48, height - 284);

  ctx.fillStyle = '#1e293b';
  ctx.font = 'bold 40px Arial, sans-serif';
  ctx.fillText(params.speciesName, width / 2, 335);

  if (params.mode === 'summary') {
    ctx.font = 'bold 28px Arial, sans-serif';
    ctx.fillStyle = '#0f172a';
    ctx.fillText(`${params.weightKg.toFixed(2)} kg`, width * 0.28, 425);
    ctx.font = 'bold 18px Arial, sans-serif';
    ctx.fillStyle = '#64748b';
    ctx.fillText('WEIGHT', width * 0.28, 456);
  } else {
    // Team Leader occludes left weight column during Appraisal
    ctx.fillStyle = '#334155';
    ctx.fillRect(42, 370, 210, 140);
  }

  ctx.textAlign = 'center';
  ctx.font = 'bold 28px Arial, sans-serif';
  ctx.fillStyle = '#0f172a';
  ctx.fillText(`${params.heightM.toFixed(2)} m`, width * 0.74, 425);
  ctx.font = 'bold 18px Arial, sans-serif';
  ctx.fillStyle = '#64748b';
  ctx.fillText('HEIGHT', width * 0.74, 456);

  if (params.sizeClass !== 'Normal') {
    ctx.fillStyle = '#0ea5e9';
    ctx.font = 'bold 22px Arial, sans-serif';
    ctx.fillText(params.sizeClass, width * 0.88, 405);
  }

  if (params.mode === 'summary') {
    ctx.textAlign = 'left';
    ctx.fillStyle = '#475569';
    ctx.font = 'bold 22px Arial, sans-serif';
    ctx.fillText('Fast Attack', 72, 580);
    ctx.fillText('Charged Attack', 72, 640);
  } else {
    const cardTop = 525;
    ctx.fillStyle = '#ffffff';
    ctx.fillRect(48, cardTop, width - 96, 315);
    ctx.strokeStyle = '#cbd5e1';
    ctx.lineWidth = 2;
    ctx.strokeRect(48, cardTop, width - 96, 315);

    const stats = [
      { label: 'Attack', val: params.ivAttack ?? 10, y: cardTop + 70 },
      { label: 'Defense', val: params.ivDefense ?? 10, y: cardTop + 155 },
      { label: 'HP', val: params.ivHp ?? 10, y: cardTop + 240 },
    ];

    const barLeft = 78;
    const barWidth = width - 156;
    const barHeight = 18;

    for (const st of stats) {
      ctx.textAlign = 'left';
      ctx.fillStyle = '#334155';
      ctx.font = 'bold 22px Arial, sans-serif';
      ctx.fillText(st.label, barLeft, st.y - 12);

      ctx.fillStyle = '#dce2ea';
      ctx.fillRect(barLeft, st.y, barWidth, barHeight);

      const fillW = Math.round((st.val / 15) * barWidth);
      ctx.fillStyle = st.val === 15 ? '#e2556b' : '#ee9219';
      if (fillW > 0) {
        ctx.fillRect(barLeft, st.y, fillW, barHeight);
      }

      ctx.fillStyle = '#ffffff';
      ctx.fillRect(barLeft + Math.round(barWidth / 3) - 2, st.y, 4, barHeight);
      ctx.fillRect(barLeft + Math.round((barWidth * 2) / 3) - 2, st.y, 4, barHeight);
    }
  }

  return canvas.toDataURL('image/png');
}

/**
 * Generates an authentic 2-screenshot Pokémon GO pair for testing 2-step height-linked scanning:
 *  - Step 1 (Summary): Species + Weight (8.01 kg) + Height (0.79 m) + XXL badge (no IV bars)
 *  - Step 2 (Appraisal): Team Leader overlay covers Weight on the left, while Height (0.79 m)
 *    remains visible on the right alongside 3/1/6 IV appraisal bars!
 */
export function renderDemoTwoStepPair(): {
  summaryDataUrl: string;
  appraisalDataUrl: string;
} {
  return {
    summaryDataUrl: renderCustomPokemonScreenFrame({
      speciesName: 'Jigglypuff',
      cp: 418,
      heightM: 0.79,
      weightKg: 8.01,
      sizeClass: 'XXL',
      mode: 'summary',
    }),
    appraisalDataUrl: renderCustomPokemonScreenFrame({
      speciesName: 'Jigglypuff',
      cp: 418,
      heightM: 0.79,
      weightKg: 8.01,
      sizeClass: 'XXL',
      mode: 'appraisal',
      ivAttack: 3,
      ivDefense: 1,
      ivHp: 6,
    }),
  };
}

/**
 * Generates a 5-frame sequence simulating scrolling through 3 XXL Pokémon in Pokémon GO:
 *  - #1 Jigglypuff (Summary 0.79m/8.01kg -> Appraisal 3/1/6 linked = 1,008 pts)
 *  - #2 Snorlax (Summary-only quick swipe 3.44m/920.50kg, skipped appraisal)
 *  - #3 Wailord (Summary 26.80m/884.20kg -> Appraisal 15/14/15 linked)
 */
export function renderDemoMultiScrollFrames(): Array<{ label: string; dataUrl: string }> {
  return [
    {
      label: '#1 Jigglypuff (Summary)',
      dataUrl: renderCustomPokemonScreenFrame({
        speciesName: 'Jigglypuff',
        cp: 418,
        heightM: 0.79,
        weightKg: 8.01,
        sizeClass: 'XXL',
        mode: 'summary',
      }),
    },
    {
      label: '#1 Jigglypuff (Appraisal)',
      dataUrl: renderCustomPokemonScreenFrame({
        speciesName: 'Jigglypuff',
        cp: 418,
        heightM: 0.79,
        weightKg: 8.01,
        sizeClass: 'XXL',
        mode: 'appraisal',
        ivAttack: 3,
        ivDefense: 1,
        ivHp: 6,
      }),
    },
    {
      label: '#2 Snorlax (Quick Swipe Summary)',
      dataUrl: renderCustomPokemonScreenFrame({
        speciesName: 'Snorlax',
        cp: 2941,
        heightM: 3.44,
        weightKg: 920.5,
        sizeClass: 'XXL',
        mode: 'summary',
      }),
    },
    {
      label: '#3 Wailord (Summary)',
      dataUrl: renderCustomPokemonScreenFrame({
        speciesName: 'Wailord',
        cp: 1988,
        heightM: 26.8,
        weightKg: 884.2,
        sizeClass: 'XXL',
        mode: 'summary',
      }),
    },
    {
      label: '#3 Wailord (Appraisal)',
      dataUrl: renderCustomPokemonScreenFrame({
        speciesName: 'Wailord',
        cp: 1988,
        heightM: 26.8,
        weightKg: 884.2,
        sizeClass: 'XXL',
        mode: 'appraisal',
        ivAttack: 15,
        ivDefense: 14,
        ivHp: 15,
      }),
    },
  ];
}


