import { editDistance, findSpeciesByName } from '../data/pokemonSpecies';
import type { LocalScanResult, PokemonSpecies, SizeClass } from '../types/showcase';
import { inferSizeClassFromRatio } from './showcase';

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
 * Pure OCR text parser that extracts Pokémon species, CP, height (m), weight (kg),
 * and size badge (XXL, XL, XS, XXS) from raw Tesseract OCR output.
 */
export function parsePokemonScreenshotText(
  rawText: string,
  catalog: PokemonSpecies[],
  barsResult?: AppraisalBarScanResult
): LocalScanResult {
  const normalized = rawText.replace(/[|]/g, 'I').replace(/\r/g, '\n');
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

  // 2. Extract Weight in kg (e.g. "1,048.4 kg", "8.01 kg", ".95 kg")
  let weight = 0;
  const weightMatches = [
    ...unitText.matchAll(/(?:(\d{1,4}(?:,\d{3})*(?:\.\d{1,3})?|\.\d{1,3}))\s*kg\b/gi),
  ];
  if (weightMatches.length > 0) {
    const rawVal = weightMatches[0][1].replace(/,/g, '');
    weight = Number(rawVal) || 0;
  }

  // 3. Detect Appraisal overlay / Team Leader occlusion on right-side Height column:
  //    Spark/Blanche/Candela stands on the right, clipping "0.46m" -> "46m" and "HEIGHT" -> "GHT".
  //    Note: Pokémon GO replaces HEIGHT with TALLEST/SHORTEST and WEIGHT with HEAVIEST/LIGHTEST on size records!
  const hasIntactWeightLabel = /\b(?:WEIGHT|HEAVIEST|LIGHTEST)\b/i.test(unitText);
  const hasIntactHeightLabel = /\b(?:HEIGHT|TALLEST|SHORTEST)\b/i.test(unitText);
  const hasSummaryBottomControls =
    /\b(?:GYMS\s*&\s*RAIDS|TRAINER\s*BATTLES|NEW\s*ATTACK|POWER\s+UP)\b/i.test(unitText);
  const hasLeaderAppraisalSpeech =
    /\b(?:check\s+out\s+your|want\s+me\s+to\s+check|take\s+a\s+look|overall,\s+your|size\s+of\s+your|biggest\s+ones|in\s+the\s+world|colossal|whopper|teeny|caught\s+on)\b/i.test(
      unitText
    );
  const shouldMaskAppraisalHeight =
    hasLeaderAppraisalSpeech ||
    Boolean(barsResult?.detected && hasIntactWeightLabel && !hasIntactHeightLabel) ||
    (hasIntactWeightLabel && !hasIntactHeightLabel && !hasSummaryBottomControls);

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

  // 4. Detect Explicit Size Badge (strip "<NAME> CANDY (XL)" and "CANDY XL" first so level 31+ screens never false-trigger XL)
  const candyStrippedText = unitText
    .replace(/\b[A-Za-zÀ-ÖØ-öø-ÿ'.-]+\s+CANDY(?:\s*XL)?\b/gi, ' ')
    .replace(/\b(?:CANDY\s*XL|XL\s*CANDY)\b/gi, ' ');
  let explicitSize: SizeClass | null = null;
  if (!shouldMaskAppraisalHeight) {
    const badgeMatch = /(?:^|[^a-z]|\d\s*m\s*)(XXL|XXS|XL|XS)(?![a-z])/i.exec(candyStrippedText);
    if (badgeMatch) {
      explicitSize = badgeMatch[1].toUpperCase() as SizeClass;
    }
  } else {
    // Allow explicit XXL badge on Appraisal if visible on an unoccluded screenshot
    const badgeMatch = /(?:^|[^a-z]|\d\s*m\s*)(XXL|XXS|XL|XS)(?![a-z])/i.exec(candyStrippedText);
    if (badgeMatch) {
      explicitSize = badgeMatch[1].toUpperCase() as SizeClass;
    }
  }

  // 5. Match Species Name against the local 1,148+ species catalog (prefer non-candy lines first, then full text fallback)
  let matchedSpecies: PokemonSpecies | undefined;
  const candyStrippedLower = candyStrippedText.toLowerCase();
  const lowerText = unitText.toLowerCase();
  const sortedByLen = [...catalog].sort((a, b) => b.name.length - a.name.length);
  for (const targetHaystack of [candyStrippedLower, lowerText]) {
    if (matchedSpecies) break;
    for (const sp of sortedByLen) {
      const spLower = sp.name.toLowerCase();
      if (spLower.length >= 3) {
        const escaped = spLower.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
        const re = new RegExp(`(^|[^a-z])${escaped}([^a-z]|$)`, 'i');
        if (re.test(targetHaystack)) {
          matchedSpecies = sp;
          break;
        }
      }
    }
  }

  // Fuzzy token/line fallback if OCR slightly garbled a character (e.g. "Sn0rlax", "Drag0nite")
  if (!matchedSpecies) {
    const stopWords = new Set([
      'weight',
      'height',
      'power',
      'candy',
      'stardust',
      'evolve',
      'attack',
      'defense',
      'normal',
      'appraise',
    ]);
    const candidateTokens = lines
      .flatMap((line) => line.split(/\s+/))
      .map((tok) => tok.replace(/[^A-Za-z0-9'.-]/g, ''))
      .filter((tok) => tok.length >= 4 && !stopWords.has(tok.toLowerCase()) && !/^cp\d+/i.test(tok));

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

  // Disambiguate tall regional/size forms (e.g. "Exeggutor" 18m/720kg -> "Exeggutor (Alolan)")
  if (matchedSpecies && (rawHeight > 0 || weight > 0)) {
    const baseName = matchedSpecies.name.split(' (')[0].trim().toLowerCase();
    const siblings = catalog.filter(
      (s) =>
        s.dexNumber === matchedSpecies!.dexNumber ||
        s.name.split(' (')[0].trim().toLowerCase() === baseName
    );
    const hasExplicitParenFormInText =
      matchedSpecies.name.includes('(') && lowerText.includes(matchedSpecies.name.toLowerCase());
    if (siblings.length > 1 && !hasExplicitParenFormInText) {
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
      const initialHRatio =
        rawHeight > 0 ? rawHeight / Math.max(0.05, matchedSpecies.baseHeight) : expectedRatio;
      const initialWRatio =
        weight > 0 ? weight / Math.max(0.05, matchedSpecies.baseWeight) : expectedRatio;
      const isPumpkabooFamily = matchedSpecies.dexNumber === 710 || matchedSpecies.dexNumber === 711;
      const initialPlausible =
        !isPumpkabooFamily &&
        initialHRatio >= expectedRatio * 0.68 &&
        initialHRatio <= (explicitSize === 'XXL' ? 2.25 : expectedRatio * 1.32) &&
        initialWRatio >= 0.25 &&
        initialWRatio <= 2.95;

      if (!initialPlausible) {
        let bestSib = matchedSpecies;
        let bestErr = Infinity;
        for (const sib of siblings) {
          const hRatio = rawHeight > 0 ? rawHeight / Math.max(0.05, sib.baseHeight) : expectedRatio;
          const hPenalty = rawHeight > 0 && (hRatio < 0.35 || hRatio > 2.45) ? 4 : 0;
          const hErr =
            rawHeight > 0 ? Math.abs(Math.log(Math.max(0.05, hRatio) / expectedRatio)) + hPenalty : 0;
          const wRatio = weight > 0 ? weight / Math.max(0.05, sib.baseWeight) : expectedRatio;
          const wErr =
            weight > 0 ? Math.abs(Math.log(Math.max(0.05, wRatio) / expectedRatio)) * 0.65 : 0;
          if (hErr + wErr < bestErr) {
            bestErr = hErr + wErr;
            bestSib = sib;
          }
        }
        matchedSpecies = bestSib;
      }
    }
  }

  // Plausibility guard against clipped integer spikes
  const height =
    rawHeight > 0 && matchedSpecies && matchedSpecies.baseHeight > 0
      ? rawHeight / matchedSpecies.baseHeight >= 0.2 && rawHeight / matchedSpecies.baseHeight <= 3.6
        ? rawHeight
        : 0
      : rawHeight;

  // Determine final size class (explicit badge wins; otherwise infer from species height ratio)
  let sizeClass: SizeClass = explicitSize ?? 'Normal';
  if (!explicitSize && matchedSpecies && height > 0 && matchedSpecies.baseHeight > 0) {
    sizeClass = inferSizeClassFromRatio(
      height / matchedSpecies.baseHeight,
      matchedSpecies.xxlThresholdRatio
    );
  }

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

  onProgress?.(22, 'Scanning IV appraisal bars via pixel color geometry…');
  const imageData = ctx.getImageData(0, 0, canvas.width, canvas.height);
  const barsResult = analyzeAppraisalBarsFromImageData(
    imageData.data,
    canvas.width,
    canvas.height
  );

  onProgress?.(45, 'Reading text locally (Tesseract OCR worker)…');
  const worker = await getSharedOcrWorker();
  const result = await worker.recognize(canvas);

  onProgress?.(100, 'Scan complete');
  return parsePokemonScreenshotText(result.data.text || '', catalog, barsResult);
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


