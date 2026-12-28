import { findSpeciesByName } from '../data/pokemonSpecies';
import type {
  NamingConfig,
  PokemonSpecies,
  PvpCandidateExportPayload,
  PvpCandidateRecord,
  PvpEvolutionStageResult,
  PvpLeague,
  PvpLeagueRank,
  PvpSourceDevice,
  ScanInput,
} from '../types/showcase';
import {
  MASTER_LEAGUE_CAP,
  calculateMasterLeagueCandidate,
  calculatePvpLeagueRank,
  evaluatePvpStages,
  formatPvpNickname,
  inferPokemonLevelFromCp,
  normalizeMoveOrder,
} from './pvpRanking';
import { DEFAULT_PVP_NAMING_CONFIG } from './showcase';

export const PVP_CANDIDATES_STORAGE_KEY = 'pokescale_pvp_candidates_v1';
export const TOMBSTONE_TTL_MS = 30 * 24 * 60 * 60 * 1000;
export const MASTER_LEAGUE_IV_TOTAL_MIN = 42; // 42/45 = 93.3% (> 93%)

export type CsvImportFilterMode = 'pvp-marked' | 'top-50' | 'all-valid';

export function buildPvpCandidateId(params: {
  scannedSpecies: string;
  currentCp?: number | null;
  atkIv: number;
  defIv: number;
  staIv: number;
  targetSpecies: string;
  league: PvpLeague;
}): string {
  const scanned = params.scannedSpecies.trim().toLowerCase();
  const cp = typeof params.currentCp === 'number' && Number.isFinite(params.currentCp) && params.currentCp > 0
    ? Math.round(params.currentCp)
    : 0;
  const target = params.targetSpecies.trim().toLowerCase();
  return `${scanned}|${cp}|${params.atkIv}/${params.defIv}/${params.staIv}|${target}|${params.league}`;
}

export function isMasterLeagueEligibleIv(atkIv: number, defIv: number, staIv: number): boolean {
  return atkIv + defIv + staIv >= MASTER_LEAGUE_IV_TOTAL_MIN;
}

export function resolveEffectiveEvolveCandyCost(
  species: PokemonSpecies | undefined,
  isPurified: boolean
): number | null {
  if (!species) return null;
  if (species.freeTradeEvolve) return 0;
  if (isPurified) {
    if (species.evolveCandyCostPurified != null) return species.evolveCandyCostPurified;
    if (species.evolveCandyCost != null) return Math.floor((species.evolveCandyCost * 9) / 10);
  }
  return species.evolveCandyCost ?? null;
}

export function buildPvpCandidateFromTap(params: {
  tap:
    | {
        kind: 'pvp-league';
        stage: PvpEvolutionStageResult;
        rankEntry: PvpLeagueRank;
        nickname: string;
      }
    | {
        kind: 'ivs-only';
        nickname: string;
      };
  input: ScanInput;
  scannedSpeciesObj?: PokemonSpecies;
  catalog: PokemonSpecies[];
  namingConfig: NamingConfig;
  sourceDevice?: PvpSourceDevice;
  nowMs?: number;
  overrideIvs?: { atkIv: number; defIv: number; staIv: number };
  overrideCurrentCp?: number | null;
  overrideCurrentLevel?: number | null;
  overrideIsShadow?: boolean;
  overrideIsPurified?: boolean;
}): PvpCandidateRecord | null {
  const { tap, input, scannedSpeciesObj, catalog, namingConfig } = params;
  const nowMs = params.nowMs ?? Date.now();
  const atkIv = Math.max(0, Math.min(15, Math.round(params.overrideIvs?.atkIv ?? input.ivAttack)));
  const defIv = Math.max(0, Math.min(15, Math.round(params.overrideIvs?.defIv ?? input.ivDefense)));
  const staIv = Math.max(0, Math.min(15, Math.round(params.overrideIvs?.staIv ?? input.ivHp)));
  const ivTotal = atkIv + defIv + staIv;
  const ivPercent = Number(((ivTotal / 45) * 100).toFixed(1));
  const isPurified = params.overrideIsPurified ?? Boolean(input.isPurified);
  const isShadow = !isPurified && (params.overrideIsShadow ?? Boolean(input.isShadow));
  const isLucky = Boolean(input.isLucky);
  const dualMoved = Boolean(input.dualMoved);
  const legacyMove = Boolean(input.legacyMove);

  const baseSpecies =
    scannedSpeciesObj ??
    (input.speciesName.trim() ? findSpeciesByName(input.speciesName, catalog) : undefined);
  const scannedSpeciesName = (baseSpecies?.name ?? input.speciesName).trim();
  if (!scannedSpeciesName) return null;

  const rawCp =
    params.overrideCurrentCp !== undefined ? params.overrideCurrentCp : input.cp;
  const currentCp =
    typeof rawCp === 'number' && Number.isFinite(rawCp) && rawCp >= 10
      ? Math.round(rawCp)
      : null;
  const currentLevel =
    params.overrideCurrentLevel !== undefined
      ? params.overrideCurrentLevel
      : baseSpecies
      ? inferPokemonLevelFromCp(baseSpecies, atkIv, defIv, staIv, currentCp)
      : null;
  const evolveCandyCost = resolveEffectiveEvolveCandyCost(baseSpecies, isPurified);
  const detectedMoves = normalizeMoveOrder(input.detectedMoves ?? []);
  const moveOrderReliable = Boolean(input.moveOrderReliable);

  if (tap.kind === 'ivs-only') {
    if (!isMasterLeagueEligibleIv(atkIv, defIv, staIv)) {
      return null;
    }
    const ml = baseSpecies
      ? calculateMasterLeagueCandidate(baseSpecies, atkIv, defIv, staIv, catalog, input.gender ?? 'unknown')
      : null;
    const targetSpeciesName = ml?.targetSpecies.name ?? scannedSpeciesName;
    const targetLevel = ml?.rankEntry.targetLevel ?? 50.0;
    const targetCp = ml?.rankEntry.targetCp ?? currentCp ?? 0;
    const rank = ml?.rankEntry.rank ?? 1;
    const statProductPct = ml?.rankEntry.statProductPct ?? ivPercent;

    return {
      id: buildPvpCandidateId({
        scannedSpecies: scannedSpeciesName,
        currentCp,
        atkIv,
        defIv,
        staIv,
        targetSpecies: targetSpeciesName,
        league: 'M',
      }),
      loggedAtMs: nowMs,
      updatedAtMs: nowMs,
      deletedAtMs: null,
      scannedSpecies: scannedSpeciesName,
      targetSpecies: targetSpeciesName,
      league: 'M',
      cpCap: MASTER_LEAGUE_CAP,
      currentCp,
      currentLevel,
      targetLevel,
      targetCp,
      atkIv,
      defIv,
      staIv,
      ivPercent,
      rank,
      statProductPct,
      isShadow,
      isPurified,
      isLucky,
      dualMoved,
      legacyMove,
      detectedMoves,
      moveOrderReliable,
      evolveCandyCost:
        targetSpeciesName.toLowerCase() === scannedSpeciesName.toLowerCase()
          ? null
          : evolveCandyCost,
      pvpNickname: tap.nickname.slice(0, namingConfig.maxLength),
      sentToSilphScopeAtMs: null,
      sourceDevice: params.sourceDevice ?? 'web',
    };
  }

  // Great ('G') or Ultra ('U') League tap — Little Cup ('500') never generated/logged
  if (tap.rankEntry.league !== 'G' && tap.rankEntry.league !== 'U') {
    return null;
  }
  const targetSpeciesName = tap.stage.species.name;
  return {
    id: buildPvpCandidateId({
      scannedSpecies: scannedSpeciesName,
      currentCp,
      atkIv,
      defIv,
      staIv,
      targetSpecies: targetSpeciesName,
      league: tap.rankEntry.league,
    }),
    loggedAtMs: nowMs,
    updatedAtMs: nowMs,
    deletedAtMs: null,
    scannedSpecies: scannedSpeciesName,
    targetSpecies: targetSpeciesName,
    league: tap.rankEntry.league,
    cpCap: tap.rankEntry.cpCap as 1500 | 2500,
    currentCp,
    currentLevel,
    targetLevel: tap.rankEntry.targetLevel,
    targetCp: tap.rankEntry.targetCp,
    atkIv,
    defIv,
    staIv,
    ivPercent,
    rank: tap.rankEntry.rank,
    statProductPct: tap.rankEntry.statProductPct,
    isShadow,
    isPurified,
    isLucky,
    dualMoved,
    legacyMove,
    detectedMoves,
    moveOrderReliable,
    evolveCandyCost:
      targetSpeciesName.toLowerCase() === scannedSpeciesName.toLowerCase()
        ? null
        : evolveCandyCost,
    pvpNickname: tap.nickname.slice(0, namingConfig.maxLength),
    sentToSilphScopeAtMs: null,
    sourceDevice: params.sourceDevice ?? 'web',
  };
}

export function upsertPvpCandidate(
  list: PvpCandidateRecord[],
  incoming: PvpCandidateRecord
): PvpCandidateRecord[] {
  const idx = list.findIndex((item) => item.id === incoming.id);
  if (idx === -1) {
    return [incoming, ...list];
  }
  const existing = list[idx];
  const merged: PvpCandidateRecord = {
    ...incoming,
    loggedAtMs: Math.min(existing.loggedAtMs, incoming.loggedAtMs),
    updatedAtMs: Math.max(existing.updatedAtMs, incoming.updatedAtMs),
    deletedAtMs: null,
    detectedMoves:
      incoming.detectedMoves.length > 0 ? incoming.detectedMoves : existing.detectedMoves,
    moveOrderReliable:
      incoming.detectedMoves.length > 0
        ? Boolean(incoming.moveOrderReliable)
        : Boolean(existing.moveOrderReliable),
    sentToSilphScopeAtMs:
      incoming.sentToSilphScopeAtMs ?? existing.sentToSilphScopeAtMs ?? null,
  };
  const next = [...list];
  next[idx] = merged;
  return next;
}

export function softDeletePvpCandidate(
  list: PvpCandidateRecord[],
  id: string,
  nowMs = Date.now()
): PvpCandidateRecord[] {
  return list.map((item) =>
    item.id === id
      ? {
          ...item,
          deletedAtMs: nowMs,
          updatedAtMs: Math.max(item.updatedAtMs, nowMs),
        }
      : item
  );
}

export function markCandidatesSentToSilphScope(
  list: PvpCandidateRecord[],
  ids: Iterable<string>,
  nowMs = Date.now()
): PvpCandidateRecord[] {
  const idSet = new Set(ids);
  if (idSet.size === 0) return list;
  return list.map((item) =>
    idSet.has(item.id)
      ? {
          ...item,
          sentToSilphScopeAtMs: nowMs,
          updatedAtMs: Math.max(item.updatedAtMs, nowMs),
        }
      : item
  );
}

export function pruneSentPvpCandidates(
  list: PvpCandidateRecord[],
  nowMs = Date.now()
): PvpCandidateRecord[] {
  return list.map((item) =>
    !item.deletedAtMs && item.sentToSilphScopeAtMs != null
      ? {
          ...item,
          deletedAtMs: nowMs,
          updatedAtMs: Math.max(item.updatedAtMs, nowMs),
        }
      : item
  );
}

export function pruneExpiredTombstones(
  list: PvpCandidateRecord[],
  nowMs = Date.now()
): PvpCandidateRecord[] {
  const cutoff = nowMs - TOMBSTONE_TTL_MS;
  return list.filter((item) => {
    if (item.deletedAtMs == null) return true;
    return item.deletedAtMs >= cutoff;
  });
}

function effectiveRecordTimestamp(item: PvpCandidateRecord): number {
  return Math.max(item.updatedAtMs || 0, item.deletedAtMs ?? 0);
}

export function mergePvpCandidateLists(
  localList: PvpCandidateRecord[],
  remoteList: PvpCandidateRecord[],
  nowMs = Date.now()
): PvpCandidateRecord[] {
  const map = new Map<string, PvpCandidateRecord>();
  for (const item of [...localList, ...remoteList]) {
    if (!item || typeof item.id !== 'string' || !item.id) continue;
    const normalized: PvpCandidateRecord = {
      ...item,
      isPurified: Boolean(item.isPurified),
      isShadow: !item.isPurified && Boolean(item.isShadow),
      isLucky: Boolean(item.isLucky),
      dualMoved: Boolean(item.dualMoved),
      legacyMove: Boolean(item.legacyMove),
      detectedMoves: Array.isArray(item.detectedMoves) ? item.detectedMoves : [],
      moveOrderReliable: Boolean(item.moveOrderReliable),
    };
    const prev = map.get(normalized.id);
    if (!prev) {
      map.set(normalized.id, normalized);
      continue;
    }
    const prevTs = effectiveRecordTimestamp(prev);
    const nextTs = effectiveRecordTimestamp(normalized);
    if (nextTs > prevTs) {
      map.set(normalized.id, {
        ...normalized,
        loggedAtMs: Math.min(prev.loggedAtMs || normalized.loggedAtMs, normalized.loggedAtMs),
        sentToSilphScopeAtMs:
          normalized.sentToSilphScopeAtMs ?? prev.sentToSilphScopeAtMs ?? null,
      });
    } else if (nextTs === prevTs && !normalized.deletedAtMs && prev.deletedAtMs) {
      map.set(normalized.id, normalized);
    }
  }

  return pruneExpiredTombstones([...map.values()], nowMs).sort(
    (a, b) => b.updatedAtMs - a.updatedAtMs
  );
}

export function getActivePvpCandidates(list: PvpCandidateRecord[]): PvpCandidateRecord[] {
  return list
    .filter((item) => item.deletedAtMs == null)
    .sort((a, b) => b.updatedAtMs - a.updatedAtMs);
}

export function buildPvpExportPayload(
  list: PvpCandidateRecord[],
  exportedAt = new Date().toISOString()
): PvpCandidateExportPayload {
  return {
    schema: 'pokescale_pvp_v1',
    exportedAt,
    candidates: getActivePvpCandidates(list),
  };
}

export function loadStoredPvpCandidates(): PvpCandidateRecord[] {
  try {
    const raw = localStorage.getItem(PVP_CANDIDATES_STORAGE_KEY);
    if (!raw) return [];
    const parsed = JSON.parse(raw);
    const items = Array.isArray(parsed)
      ? parsed
      : Array.isArray(parsed?.candidates)
      ? parsed.candidates
      : [];
    return pruneExpiredTombstones(items as PvpCandidateRecord[]);
  } catch {
    return [];
  }
}

export function saveStoredPvpCandidates(list: PvpCandidateRecord[]): void {
  try {
    const cleaned = pruneExpiredTombstones(list);
    localStorage.setItem(PVP_CANDIDATES_STORAGE_KEY, JSON.stringify(cleaned));
  } catch {
    // Ignore storage quota errors
  }
}

export function encodeUtf8ToBase64Url(text: string): string {
  const bytes = new TextEncoder().encode(text);
  let binary = '';
  for (let i = 0; i < bytes.length; i++) {
    binary += String.fromCharCode(bytes[i]);
  }
  const base64 =
    typeof btoa === 'function'
      ? btoa(binary)
      : Buffer.from(bytes).toString('base64');
  return base64.replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
}

export function buildSilphScopeWebExport(selected: PvpCandidateRecord[]): {
  payload: PvpCandidateExportPayload;
  json: string;
  url: string;
  fitsInUrl: boolean;
} {
  const payload = buildPvpExportPayload(selected);
  const compactPayload = {
    schema: payload.schema,
    exportedAt: payload.exportedAt,
    candidates: payload.candidates.map((c) => {
      const stripped: Record<string, unknown> = {
        id: c.id,
        loggedAtMs: c.loggedAtMs,
        updatedAtMs: c.updatedAtMs,
        scannedSpecies: c.scannedSpecies,
        targetSpecies: c.targetSpecies,
        league: c.league,
        cpCap: c.cpCap,
        currentCp: c.currentCp,
        currentLevel: c.currentLevel,
        targetLevel: c.targetLevel,
        targetCp: c.targetCp,
        atkIv: c.atkIv,
        defIv: c.defIv,
        staIv: c.staIv,
        ivPercent: c.ivPercent,
        rank: c.rank,
        statProductPct: c.statProductPct,
        isShadow: c.isShadow,
        isPurified: c.isPurified,
        isLucky: c.isLucky,
        dualMoved: c.dualMoved,
        legacyMove: c.legacyMove,
        pvpNickname: c.pvpNickname,
        sourceDevice: c.sourceDevice,
      };
      if (c.detectedMoves.length > 0) stripped.detectedMoves = c.detectedMoves;
      if (c.moveOrderReliable) stripped.moveOrderReliable = true;
      if (c.evolveCandyCost != null) stripped.evolveCandyCost = c.evolveCandyCost;
      return stripped;
    }),
  };
  const compactJson = JSON.stringify(compactPayload);
  const prettyJson = JSON.stringify(payload, null, 2);
  const encoded = encodeUtf8ToBase64Url(compactJson);
  const url = `https://silphscopepvp.com/?view=ivlab#import=${encoded}`;
  return {
    payload,
    json: prettyJson,
    url,
    fitsInUrl: url.length < 24000,
  };
}

function escapeCsvCell(value: string | number | null | undefined): string {
  const raw = value == null ? '' : String(value);
  const trimmedStart = raw.replace(/^[ \t]+/, '');
  const safe =
    /^[=@\t\r]/.test(trimmedStart) ||
    (/^[+-]/.test(trimmedStart) && !/^[+-]?\d+(\.\d+)?$/.test(trimmedStart))
      ? `'${raw}`
      : raw;
  if (safe.includes(',') || safe.includes('"') || safe.includes('\n')) {
    return `"${safe.replace(/"/g, '""')}"`;
  }
  return safe;
}

export function buildSilphScopeCsv(selected: PvpCandidateRecord[]): string {
  const headers = [
    'Name',
    'Form',
    'CP',
    'Level',
    'Atk IV',
    'Def IV',
    'Sta IV',
    'IV %',
    'Target Evolution',
    'League',
    'CP Cap',
    'Target CP',
    'Target Level',
    'Rank',
    'Stat Product %',
    'Shadow/Purified',
    'Lucky',
    '2nd Move',
    'Legacy Move',
    'Evolve Candy',
    'PvP Nickname',
    'Detected Moves',
    'Source',
  ];

  const active = getActivePvpCandidates(selected);
  const rows = active.map((c) => {
    const formMatch = /\(([^)]+)\)/.exec(c.scannedSpecies);
    const baseName = c.scannedSpecies.split(' (')[0].trim();
    const leagueLabel =
      c.league === 'G' ? 'Great' : c.league === 'U' ? 'Ultra' : 'Master';
    const shdPur = c.isPurified ? 'Purified' : c.isShadow ? 'Shadow' : 'Normal';
    return [
      baseName,
      formMatch ? formMatch[1] : 'Normal',
      c.currentCp ?? '',
      c.currentLevel ?? '',
      c.atkIv,
      c.defIv,
      c.staIv,
      c.ivPercent,
      c.targetSpecies,
      leagueLabel,
      c.cpCap,
      c.targetCp,
      c.targetLevel,
      c.rank,
      c.statProductPct,
      shdPur,
      c.isLucky ? 'Yes' : 'No',
      c.dualMoved ? 'Yes' : 'No',
      c.legacyMove ? 'Yes' : 'No',
      c.evolveCandyCost ?? '',
      c.pvpNickname,
      c.detectedMoves.join(' / '),
      c.sourceDevice,
    ]
      .map(escapeCsvCell)
      .join(',');
  });

  return [headers.join(','), ...rows].join('\n');
}

export interface CsvImportSummary {
  format: 'pokegenie' | 'calcyiv' | 'unknown';
  totalRows: number;
  skippedLittleCup: number;
  skippedFilteredOut: number;
  skippedInvalid: number;
  candidates: PvpCandidateRecord[];
}

function splitCsvLines(csvText: string): { delimiter: ',' | ';'; rows: string[][] } {
  const clean = csvText.replace(/^\uFEFF/, '').replace(/\r\n/g, '\n').replace(/\r/g, '\n');
  const firstLine = clean.split('\n').find((l) => l.trim().length > 0) ?? '';
  const semiCount = (firstLine.match(/;/g) ?? []).length;
  const commaCount = (firstLine.match(/,/g) ?? []).length;
  const delimiter: ',' | ';' = semiCount > commaCount ? ';' : ',';

  const rows: string[][] = [];
  let row: string[] = [];
  let cell = '';
  let inQuotes = false;

  for (let i = 0; i < clean.length; i++) {
    const ch = clean[i];
    if (inQuotes) {
      if (ch === '"') {
        if (clean[i + 1] === '"') {
          cell += '"';
          i++;
        } else {
          inQuotes = false;
        }
      } else {
        cell += ch;
      }
      continue;
    }

    if (ch === '"') {
      inQuotes = true;
    } else if (ch === delimiter) {
      row.push(cell.trim());
      cell = '';
    } else if (ch === '\n') {
      row.push(cell.trim());
      if (row.some((v) => v !== '')) rows.push(row);
      row = [];
      cell = '';
    } else {
      cell += ch;
    }
  }
  row.push(cell.trim());
  if (row.some((v) => v !== '')) rows.push(row);

  return { delimiter, rows };
}

function parseIntOrNull(raw?: string): number | null {
  if (!raw) return null;
  const cleaned = raw.replace(/[^0-9.-]/g, '');
  if (!cleaned) return null;
  const n = Number(cleaned);
  return Number.isFinite(n) ? Math.round(n) : null;
}

function parseBoolFlag(raw?: string): boolean {
  if (!raw) return false;
  const lower = raw.trim().toLowerCase();
  return (
    lower === '1' ||
    lower === 'true' ||
    lower === 'yes' ||
    lower === 'y' ||
    lower === 'lucky' ||
    lower === '✓'
  );
}

export function parseImportedPvpCsv(
  csvText: string,
  catalog: PokemonSpecies[],
  namingConfig: NamingConfig,
  filterMode: CsvImportFilterMode = 'all-valid',
  nowMs = Date.now()
): CsvImportSummary {
  const { rows } = splitCsvLines(csvText);
  if (rows.length < 2) {
    return {
      format: 'unknown',
      totalRows: 0,
      skippedLittleCup: 0,
      skippedFilteredOut: 0,
      skippedInvalid: 0,
      candidates: [],
    };
  }

  const headers = rows[0].map((h) => h.trim().toLowerCase());
  const colIndex = (candidates: string[]): number => {
    for (const key of candidates) {
      const idx = headers.findIndex((h) => h === key || h.includes(key));
      if (idx !== -1) return idx;
    }
    return -1;
  };

  const isPokeGenie =
    headers.some((h) => h.includes('marked for pvp')) ||
    headers.some((h) => h.includes('rank % (g)')) ||
    headers.some((h) => h.includes('atk iv'));
  const isCalcy =
    !isPokeGenie &&
    (headers.some((h) => h === 'nr' || h.includes('att iv') || h.includes('fast move')) ||
      headers.some((h) => h === 'pvp' || h.includes('special move')));

  const format: CsvImportSummary['format'] = isPokeGenie
    ? 'pokegenie'
    : isCalcy
    ? 'calcyiv'
    : 'pokegenie';
  const sourceDevice: PvpSourceDevice =
    format === 'calcyiv' ? 'import-calcyiv' : 'import-pokegenie';

  const nameIdx = colIndex(['name', 'pokemon', 'pokémon', 'species']);
  const formIdx = colIndex(['form']);
  const cpIdx = colIndex(['cp']);
  const atkIdx = colIndex(['atk iv', 'att iv', 'attack iv', 'atk', 'attack']);
  const defIdx = colIndex(['def iv', 'defense iv', 'def', 'defense']);
  const staIdx = colIndex(['sta iv', 'stamina iv', 'hp iv', 'hp', 'sta']);
  const shadowPurIdx = colIndex(['shadow/purified', 'shadow', 'purified']);
  const shadowOnlyIdx = headers.findIndex(
    (h) => h.includes('shadow') && !h.includes('purified')
  );
  const purifiedOnlyIdx = headers.findIndex(
    (h) => h.includes('purified') && !h.includes('shadow')
  );
  const luckyIdx = colIndex(['lucky']);
  const pvpMarkedIdx = colIndex(['marked for pvp', 'pvp use', 'pvp']);
  const fastMoveIdx = colIndex(['quick move', 'fast move', 'move 1']);
  const charge1Idx = colIndex(['charge move 1', 'charge move', 'special move', 'charged move 1']);
  const charge2Idx = colIndex(['charge move 2', 'charged move 2', '2nd charge']);
  const leagueHintIdx = colIndex(['league', 'pvp league', 'marked league']);
  const evoHintIdx = colIndex(['target', 'pvp pokemon', 'evolution']);

  let skippedLittleCup = 0;
  let skippedFilteredOut = 0;
  let skippedInvalid = 0;
  let outList: PvpCandidateRecord[] = [];
  const pvpCfg = { ...DEFAULT_PVP_NAMING_CONFIG, ...(namingConfig.pvpNaming ?? {}) };

  for (let r = 1; r < rows.length; r++) {
    const cols = rows[r];
    if (!cols || cols.length < 3) {
      skippedInvalid++;
      continue;
    }

    const rawName = (nameIdx !== -1 ? cols[nameIdx] : cols[0])?.trim() ?? '';
    const rawForm = formIdx !== -1 ? cols[formIdx]?.trim() ?? '' : '';
    if (!rawName) {
      skippedInvalid++;
      continue;
    }

    const lookupQuery =
      rawForm && !/^normal$/i.test(rawForm) && !rawName.includes('(')
        ? `${rawName} (${rawForm})`
        : rawName;
    const matchedSp = findSpeciesByName(lookupQuery, catalog) ?? findSpeciesByName(rawName, catalog);
    if (!matchedSp) {
      skippedInvalid++;
      continue;
    }

    const atk = parseIntOrNull(atkIdx !== -1 ? cols[atkIdx] : undefined);
    const def = parseIntOrNull(defIdx !== -1 ? cols[defIdx] : undefined);
    const sta = parseIntOrNull(staIdx !== -1 ? cols[staIdx] : undefined);
    if (
      atk == null ||
      def == null ||
      sta == null ||
      atk < 0 ||
      atk > 15 ||
      def < 0 ||
      def > 15 ||
      sta < 0 ||
      sta > 15
    ) {
      skippedInvalid++;
      continue;
    }

    const rawCp = parseIntOrNull(cpIdx !== -1 ? cols[cpIdx] : undefined);
    const cp = rawCp != null && rawCp >= 10 ? rawCp : undefined;

    const leagueRaw = (leagueHintIdx !== -1 ? cols[leagueHintIdx] : '')?.trim() ?? '';
    const pvpRaw = (pvpMarkedIdx !== -1 ? cols[pvpMarkedIdx] : '')?.trim() ?? '';
    const evoHint = (evoHintIdx !== -1 ? cols[evoHintIdx] : '')?.trim() ?? '';

    const combinedLeagueText = `${leagueRaw} ${pvpRaw}`.toUpperCase();
    const isExplicitLittleCupOnly =
      (/\bLITTLE\b|\(L\)|\bLC\b|\b500\b/.test(combinedLeagueText)) &&
      !/\bGREAT\b|\(G\)|\bGL\b|\bULTRA\b|\(U\)|\bUL\b|\bMASTER\b|\(M\)|\bML\b/.test(
        combinedLeagueText
      );
    if (isExplicitLittleCupOnly) {
      skippedLittleCup++;
      continue;
    }

    const shdPurVal = shadowPurIdx !== -1 ? cols[shadowPurIdx]?.toLowerCase() ?? '' : '';
    const purOnlyVal = purifiedOnlyIdx !== -1 ? cols[purifiedOnlyIdx]?.trim().toLowerCase() ?? '' : '';
    const shdOnlyVal = shadowOnlyIdx !== -1 ? cols[shadowOnlyIdx]?.trim().toLowerCase() ?? '' : '';
    const isPurified =
      shdPurVal.includes('purified') ||
      shdPurVal === '2' ||
      purOnlyVal === 'purified' ||
      parseBoolFlag(purOnlyVal);
    const isShadow =
      !isPurified &&
      (shdPurVal.includes('shadow') ||
        shdPurVal === '1' ||
        shdOnlyVal === 'shadow' ||
        parseBoolFlag(shdOnlyVal));
    const isLucky = luckyIdx !== -1 && parseBoolFlag(cols[luckyIdx]);

    const fastMove = fastMoveIdx !== -1 ? cols[fastMoveIdx]?.trim() ?? '' : '';
    const ch1 = charge1Idx !== -1 ? cols[charge1Idx]?.trim() ?? '' : '';
    const ch2 = charge2Idx !== -1 ? cols[charge2Idx]?.trim() ?? '' : '';
    const detectedMoves = [fastMove, ch1, ch2].filter(Boolean);
    const dualMoved = Boolean(ch1 && ch2);

    const isMarkedForPvp =
      pvpRaw !== '' &&
      !/^(0|false|no|n|none|-)$/i.test(pvpRaw);

    if (filterMode === 'pvp-marked' && pvpMarkedIdx !== -1 && !isMarkedForPvp) {
      skippedFilteredOut++;
      continue;
    }

    const dummyInput: ScanInput = {
      speciesName: matchedSp.name,
      baseHeight: matchedSp.baseHeight,
      baseWeight: matchedSp.baseWeight,
      xxlMaxRatio: matchedSp.xxlMaxRatio,
      height: matchedSp.baseHeight,
      weight: matchedSp.baseWeight,
      sizeClass: 'Normal',
      ivAttack: atk,
      ivDefense: def,
      ivHp: sta,
      cp,
      dualMoved,
      legacyMove: false,
      isShadow,
      isPurified,
      isLucky,
      detectedMoves,
      moveOrderReliable: true,
    };

    const evalRes = evaluatePvpStages(matchedSp, atk, def, sta, catalog, cp);
    let candidatesForRow: PvpCandidateRecord[] = [];

    for (const stage of evalRes.stages) {
      if (
        evoHint &&
        stage.species.name.toLowerCase() !== evoHint.toLowerCase() &&
        !stage.species.name.toLowerCase().includes(evoHint.toLowerCase())
      ) {
        continue;
      }
      for (const leagueEntry of stage.leagues) {
        if (leagueRaw) {
          const wantG = /\bGREAT\b|\(G\)|\bGL\b/i.test(leagueRaw);
          const wantU = /\bULTRA\b|\(U\)|\bUL\b/i.test(leagueRaw);
          if ((wantG || wantU) && !((leagueEntry.league === 'G' && wantG) || (leagueEntry.league === 'U' && wantU))) {
            continue;
          }
        }
        const nick = formatPvpNickname({
          speciesName: stage.species.name,
          league: leagueEntry.league,
          rank: leagueEntry.rank,
          dualMoved,
          legacyMove: false,
          isShadow,
          isPurified,
          shadowPrefix: pvpCfg.shadowPrefix,
          purifiedPrefix: pvpCfg.purifiedPrefix,
          maxLength: namingConfig.maxLength,
          greatPrefix: pvpCfg.greatPrefix,
          ultraPrefix: pvpCfg.ultraPrefix,
          dualMoveSymbol: pvpCfg.dualMoveSymbol,
          legacyMoveSymbol: pvpCfg.legacyMoveSymbol,
          rankDigits: pvpCfg.rankDigits,
        });
        const rec = buildPvpCandidateFromTap({
          tap: { kind: 'pvp-league', stage, rankEntry: leagueEntry, nickname: nick },
          input: dummyInput,
          scannedSpeciesObj: matchedSp,
          catalog,
          namingConfig,
          sourceDevice,
          nowMs: nowMs + r,
        });
        if (rec) candidatesForRow.push(rec);
      }
    }

    // Master League (>93% IV) when eligible
    if (isMasterLeagueEligibleIv(atk, def, sta)) {
      const wantMasterExplicit =
        !leagueRaw || /\bMASTER\b|\(M\)|\bML\b/i.test(leagueRaw);
      if (wantMasterExplicit) {
        const ml = calculateMasterLeagueCandidate(matchedSp, atk, def, sta, catalog);
        if (ml) {
          const ivPct = Math.round(((atk + def + sta) / 45) * 100);
          const mlRec = buildPvpCandidateFromTap({
            tap: {
              kind: 'ivs-only',
              nickname: `${ml.targetSpecies.name.slice(0, 7)}${ivPct}%`.slice(
                0,
                namingConfig.maxLength
              ),
            },
            input: dummyInput,
            scannedSpeciesObj: matchedSp,
            catalog,
            namingConfig,
            sourceDevice,
            nowMs: nowMs + r,
          });
          if (mlRec) candidatesForRow.push(mlRec);
        }
      }
    }

    if (filterMode === 'top-50') {
      candidatesForRow = candidatesForRow.filter((c) => c.rank <= 50 || (c.league === 'M' && c.ivPercent > 93));
      if (candidatesForRow.length === 0) {
        skippedFilteredOut++;
        continue;
      }
    }

    if (candidatesForRow.length === 0) {
      skippedFilteredOut++;
      continue;
    }

    for (const c of candidatesForRow) {
      outList = upsertPvpCandidate(outList, c);
    }
  }

  return {
    format,
    totalRows: Math.max(0, rows.length - 1),
    skippedLittleCup,
    skippedFilteredOut,
    skippedInvalid,
    candidates: outList,
  };
}
