import { BUNDLED_SPECIES_DB } from '../data/pokemonSpecies';
import type { PokemonSpecies, SpeciesDatabasePayload } from '../types/showcase';
import { fetchOpenSourceSpeciesDatabase } from '../utils/openSourceSync';

const IDB_NAME = 'pokescale_species_db';
const IDB_STORE = 'datasets';
const IDB_PRIMARY_KEY = 'latest_open_source_v2';
const CUSTOM_SPECIES_STORAGE_KEY = 'pokescale.customSpecies.v1';

function openIdb(): Promise<IDBDatabase> {
  return new Promise((resolve, reject) => {
    if (typeof indexedDB === 'undefined') {
      reject(new Error('IndexedDB unavailable'));
      return;
    }
    const req = indexedDB.open(IDB_NAME, 1);
    req.onupgradeneeded = () => {
      const db = req.result;
      if (!db.objectStoreNames.contains(IDB_STORE)) {
        db.createObjectStore(IDB_STORE);
      }
    };
    req.onsuccess = () => resolve(req.result);
    req.onerror = () => reject(req.error ?? new Error('IndexedDB open error'));
  });
}

async function readCachedPayloadFromIdb(): Promise<SpeciesDatabasePayload | null> {
  try {
    const db = await openIdb();
    return await new Promise((resolve, reject) => {
      const tx = db.transaction(IDB_STORE, 'readonly');
      const store = tx.objectStore(IDB_STORE);
      const getReq = store.get(IDB_PRIMARY_KEY);
      getReq.onsuccess = () => resolve((getReq.result as SpeciesDatabasePayload) ?? null);
      getReq.onerror = () => reject(getReq.error);
    });
  } catch {
    return null;
  }
}

async function writeCachedPayloadToIdb(payload: SpeciesDatabasePayload): Promise<void> {
  try {
    const db = await openIdb();
    await new Promise<void>((resolve, reject) => {
      const tx = db.transaction(IDB_STORE, 'readwrite');
      const store = tx.objectStore(IDB_STORE);
      store.put(payload, IDB_PRIMARY_KEY);
      tx.oncomplete = () => resolve();
      tx.onerror = () => reject(tx.error);
    });
  } catch {
    // Ignore IDB write failure in private browsing
  }
}

export function loadCustomSpeciesOverrides(): PokemonSpecies[] {
  try {
    const raw = localStorage.getItem(CUSTOM_SPECIES_STORAGE_KEY);
    if (!raw) return [];
    const parsed = JSON.parse(raw);
    return Array.isArray(parsed) ? parsed : [];
  } catch {
    return [];
  }
}

export function saveCustomSpeciesOverrides(customList: PokemonSpecies[]): void {
  try {
    localStorage.setItem(CUSTOM_SPECIES_STORAGE_KEY, JSON.stringify(customList));
  } catch {
    // Ignore storage quota errors
  }
}

export function mergeSpeciesWithOverrides(
  baseList: PokemonSpecies[],
  overrides: PokemonSpecies[]
): PokemonSpecies[] {
  if (overrides.length === 0) return baseList;
  const byKey = new Map<string, PokemonSpecies>();
  for (const sp of baseList) {
    byKey.set(sp.name.toLowerCase(), sp);
  }
  for (const ov of overrides) {
    byKey.set(ov.name.toLowerCase(), ov);
  }
  return [...byKey.values()].sort((a, b) => {
    if (a.dexNumber !== b.dexNumber) return a.dexNumber - b.dexNumber;
    if (!a.form && b.form) return -1;
    if (a.form && !b.form) return 1;
    return a.name.localeCompare(b.name);
  });
}

/**
 * Loads the fastest local species database snapshot (IndexedDB synced copy -> Server cache -> Bundled Game Master seed).
 */
export async function loadInitialSpeciesDatabase(): Promise<SpeciesDatabasePayload> {
  const idbCached = await readCachedPayloadFromIdb();
  if (idbCached && Array.isArray(idbCached.species) && idbCached.species.length > 0) {
    return idbCached;
  }

  try {
    const res = await fetch('/api/species');
    if (res.ok) {
      const serverDb = (await res.json()) as SpeciesDatabasePayload;
      if (Array.isArray(serverDb.species) && serverDb.species.length > 0) {
        await writeCachedPayloadToIdb(serverDb);
        return serverDb;
      }
    }
  } catch {
    // Offline fallback to bundled seed
  }

  return BUNDLED_SPECIES_DB;
}

/**
 * Dynamically pulls the latest species & regional/size form stats from open-source repositories
 * (PokeMiners Game Master + PoGoAPI + PokéAPI), persisting to both server disk cache and browser IndexedDB.
 */
export async function syncSpeciesDatabaseNow(): Promise<SpeciesDatabasePayload> {
  try {
    const res = await fetch('/api/species/sync', { method: 'POST' });
    if (res.ok) {
      const synced = (await res.json()) as SpeciesDatabasePayload;
      await writeCachedPayloadToIdb(synced);
      return synced;
    }
  } catch {
    // Fall back to direct browser CORS fetch against GitHub raw / PoGoAPI / PokéAPI if running static
  }

  const directSynced = await fetchOpenSourceSpeciesDatabase();
  await writeCachedPayloadToIdb(directSynced);
  return directSynced;
}
