import React, { useMemo, useState } from 'react';
import {
  ArrowUpRight,
  CheckCircle2,
  Database,
  ExternalLink,
  Plus,
  RefreshCw,
  Search,
  Trash2,
} from 'lucide-react';
import type { PokemonSpecies, SpeciesDatabaseMeta } from '../types/showcase';

interface SpeciesDatabasePanelProps {
  speciesCatalog: PokemonSpecies[];
  meta: SpeciesDatabaseMeta;
  customOverrides: PokemonSpecies[];
  isSyncing: boolean;
  syncMessage: string | null;
  syncError: string | null;
  onSyncNow: () => void;
  onSelectForScanner: (species: PokemonSpecies) => void;
  onAddCustomOverride: (species: PokemonSpecies) => void;
  onRemoveCustomOverride: (name: string) => void;
}

const POKEMON_TYPES = [
  'All Types',
  'Normal',
  'Fire',
  'Water',
  'Grass',
  'Electric',
  'Ice',
  'Fighting',
  'Poison',
  'Ground',
  'Flying',
  'Psychic',
  'Bug',
  'Rock',
  'Ghost',
  'Dragon',
  'Dark',
  'Steel',
  'Fairy',
] as const;

type SortField = 'dex' | 'height-desc' | 'weight-desc' | 'name';

export function SpeciesDatabasePanel({
  speciesCatalog,
  meta,
  customOverrides,
  isSyncing,
  syncMessage,
  syncError,
  onSyncNow,
  onSelectForScanner,
  onAddCustomOverride,
  onRemoveCustomOverride,
}: SpeciesDatabasePanelProps) {
  const [query, setQuery] = useState('');
  const [selectedType, setSelectedType] = useState<string>('All Types');
  const [formsOnly, setFormsOnly] = useState(false);
  const [sortBy, setSortBy] = useState<SortField>('dex');
  const [visibleLimit, setVisibleLimit] = useState(60);

  // Custom entry form state
  const [showAddForm, setShowAddForm] = useState(false);
  const [customDex, setCustomDex] = useState('1026');
  const [customName, setCustomName] = useState('');
  const [customType, setCustomType] = useState('Normal');
  const [customHeight, setCustomHeight] = useState('');
  const [customWeight, setCustomWeight] = useState('');
  const [customXxlMax, setCustomXxlMax] = useState('1.75');
  const [formError, setFormError] = useState<string | null>(null);

  const customNamesSet = useMemo(
    () => new Set(customOverrides.map((c) => c.name.toLowerCase())),
    [customOverrides]
  );

  const filteredSpecies = useMemo(() => {
    const q = query.trim().toLowerCase();
    const list = speciesCatalog.filter((sp) => {
      if (formsOnly && !sp.form) return false;
      if (selectedType !== 'All Types' && !sp.types.includes(selectedType)) return false;
      if (q) {
        const dexStr = String(sp.dexNumber);
        const paddedDex = dexStr.padStart(3, '0');
        return (
          sp.name.toLowerCase().includes(q) ||
          dexStr === q.replace(/^#/, '') ||
          paddedDex === q.replace(/^#/, '')
        );
      }
      return true;
    });

    return [...list].sort((a, b) => {
      if (sortBy === 'height-desc') return b.baseHeight - a.baseHeight;
      if (sortBy === 'weight-desc') return b.baseWeight - a.baseWeight;
      if (sortBy === 'name') return a.name.localeCompare(b.name);
      if (a.dexNumber !== b.dexNumber) return a.dexNumber - b.dexNumber;
      return a.name.localeCompare(b.name);
    });
  }, [speciesCatalog, query, selectedType, formsOnly, sortBy]);

  const displayedRows = filteredSpecies.slice(0, visibleLimit);

  function handleSaveCustom(e: React.FormEvent) {
    e.preventDefault();
    const trimmedName = customName.trim();
    const h = Number(customHeight);
    const w = Number(customWeight);
    const dex = Math.max(1, Math.round(Number(customDex) || 1));

    if (!trimmedName) {
      setFormError('Enter a species or form name.');
      return;
    }
    if (!Number.isFinite(h) || h <= 0) {
      setFormError('Base height must be greater than 0 m.');
      return;
    }
    if (!Number.isFinite(w) || w <= 0) {
      setFormError('Base weight must be greater than 0 kg.');
      return;
    }

    const kVal = Number(customXxlMax);
    setFormError(null);
    onAddCustomOverride({
      id: `custom-${dex}-${trimmedName.toLowerCase().replace(/[^a-z0-9]+/g, '-')}`,
      dexNumber: dex,
      name: trimmedName,
      types: [customType],
      baseHeight: Number(h.toFixed(3)),
      baseWeight: Number(w.toFixed(3)),
      heightStdDev: Number((h * 0.125).toFixed(4)),
      weightStdDev: Number((w * 0.125).toFixed(4)),
      xxlThresholdRatio: 1.5,
      xxlMaxRatio: Number.isFinite(kVal) && kVal > 1 ? Number(kVal.toFixed(4)) : 1.75,
    });
    setCustomName('');
    setCustomHeight('');
    setCustomWeight('');
    setCustomXxlMax('1.75');
    setShowAddForm(false);
  }

  return (
    <div className="flex flex-col gap-6">
      {/* Open-Source Sync Header Card */}
      <section
        aria-label="Open-Source Species Database Sync"
        className="bg-white border border-slate-200 rounded-2xl p-6 flex flex-col gap-5"
      >
        <div className="flex flex-col md:flex-row md:items-start justify-between gap-4">
          <div>
            <div className="flex items-center gap-2">
              <Database className="w-5 h-5 text-blue-600 shrink-0" aria-hidden="true" />
              <h2 className="text-lg font-bold text-slate-900">
                Local &amp; Open-Source Species Stats
              </h2>
            </div>
            <p className="text-sm text-slate-500 mt-1">
              <span className="font-mono font-semibold text-slate-800 tabular-nums">
                {speciesCatalog.length.toLocaleString()}
              </span>{' '}
              total entries ({meta.speciesCount.toLocaleString()} National Dex species ·{' '}
              {meta.formsCount.toLocaleString()} regional &amp; size forms) · Last synced{' '}
              <span className="font-mono tabular-nums text-slate-700">
                {new Date(meta.lastSyncedAt).toLocaleDateString()}
              </span>
            </p>
          </div>

          <div className="flex flex-wrap items-center gap-2.5 shrink-0">
            <button
              type="button"
              onClick={() => setShowAddForm((prev) => !prev)}
              className="inline-flex items-center gap-1.5 px-3.5 py-2 min-h-[40px] text-xs font-semibold text-slate-800 bg-white border border-slate-300 rounded-xl hover:bg-slate-50 transition-colors whitespace-nowrap"
            >
              <Plus className="w-4 h-4" aria-hidden="true" />
              {showAddForm ? 'Cancel Custom Entry' : 'Add Custom Entry'}
            </button>

            <button
              type="button"
              disabled={isSyncing}
              onClick={onSyncNow}
              className="inline-flex items-center gap-2 px-4 py-2 min-h-[40px] text-xs font-semibold text-white bg-blue-600 hover:bg-blue-700 disabled:opacity-60 rounded-xl transition-colors whitespace-nowrap"
            >
              <RefreshCw
                className={`w-3.5 h-3.5 ${isSyncing ? 'animate-spin' : ''}`}
                aria-hidden="true"
              />
              {isSyncing ? 'Syncing Open-Source Data…' : 'Sync Open-Source Data'}
            </button>
          </div>
        </div>

        {/* Open-Source Data Provenance */}
        <div className="grid grid-cols-1 md:grid-cols-3 gap-3 pt-1">
          {meta.sources.map((src) => (
            <div
              key={src.name}
              className="p-3.5 rounded-xl bg-slate-50 border border-slate-200/80 flex flex-col justify-between gap-2"
            >
              <div className="flex items-start justify-between gap-2">
                <span className="text-xs font-semibold text-slate-900 leading-snug">
                  {src.name}
                </span>
                <a
                  href={src.url}
                  target="_blank"
                  rel="noreferrer"
                  aria-label={`Open ${src.name} repository`}
                  className="text-slate-400 hover:text-blue-600 shrink-0"
                >
                  <ExternalLink className="w-3.5 h-3.5" aria-hidden="true" />
                </a>
              </div>
              <p className="text-xs font-mono text-slate-500 tabular-nums">
                {src.status === 'synced' ? 'Live synced' : 'Bundled offline snapshot'} ·{' '}
                {src.recordCount.toLocaleString()} records
              </p>
            </div>
          ))}
        </div>

        {syncMessage && !syncError && (
          <div
            role="status"
            className="flex items-center gap-2 p-3 rounded-xl bg-emerald-50 border border-emerald-200 text-emerald-900 text-xs"
          >
            <CheckCircle2 className="w-4 h-4 text-emerald-600 shrink-0" aria-hidden="true" />
            <span>{syncMessage}</span>
          </div>
        )}

        {syncError && (
          <div
            role="alert"
            className="p-3 rounded-xl bg-rose-50 border border-rose-200 text-rose-800 text-xs"
          >
            {syncError}
          </div>
        )}

        {/* Optional Custom Species / Override Form */}
        {showAddForm && (
          <form
            onSubmit={handleSaveCustom}
            className="p-4 rounded-xl bg-slate-50 border border-slate-200 flex flex-col gap-4"
          >
            <h3 className="text-sm font-bold text-slate-900">
              Add or Override Local Species Dimensions
            </h3>
            <div className="grid grid-cols-1 sm:grid-cols-5 gap-3">
              <div>
                <label htmlFor="custom-dex" className="block text-xs font-semibold text-slate-700 mb-1">
                  Dex #
                </label>
                <input
                  id="custom-dex"
                  type="number"
                  min={1}
                  max={9999}
                  value={customDex}
                  onChange={(e) => setCustomDex(e.target.value)}
                  className="w-full h-10 px-3 text-sm font-mono tabular-nums bg-white border border-slate-300 rounded-lg"
                />
              </div>
              <div className="sm:col-span-2">
                <label htmlFor="custom-name" className="block text-xs font-semibold text-slate-700 mb-1">
                  Species / Form Name
                </label>
                <input
                  id="custom-name"
                  type="text"
                  placeholder="e.g. Terapagos (Stellar)"
                  value={customName}
                  onChange={(e) => setCustomName(e.target.value)}
                  className="w-full h-10 px-3 text-sm bg-white border border-slate-300 rounded-lg"
                />
              </div>
              <div>
                <label htmlFor="custom-height" className="block text-xs font-semibold text-slate-700 mb-1">
                  Base Height (m)
                </label>
                <input
                  id="custom-height"
                  type="number"
                  step="0.01"
                  min="0.01"
                  placeholder="1.70"
                  value={customHeight}
                  onChange={(e) => setCustomHeight(e.target.value)}
                  className="w-full h-10 px-3 text-sm font-mono tabular-nums bg-white border border-slate-300 rounded-lg"
                />
              </div>
              <div>
                <label htmlFor="custom-weight" className="block text-xs font-semibold text-slate-700 mb-1">
                  Base Weight (kg)
                </label>
                <input
                  id="custom-weight"
                  type="number"
                  step="0.1"
                  min="0.01"
                  placeholder="77.0"
                  value={customWeight}
                  onChange={(e) => setCustomWeight(e.target.value)}
                  className="w-full h-10 px-3 text-sm font-mono tabular-nums bg-white border border-slate-300 rounded-lg"
                />
              </div>
            </div>

            <div className="flex flex-wrap items-center justify-between gap-3">
              <div className="flex flex-wrap items-center gap-3">
                <div className="flex items-center gap-2">
                  <label htmlFor="custom-type" className="text-xs font-semibold text-slate-700">
                    Primary Type:
                  </label>
                  <select
                    id="custom-type"
                    value={customType}
                    onChange={(e) => setCustomType(e.target.value)}
                    className="h-9 px-2.5 text-xs font-semibold bg-white border border-slate-300 rounded-lg"
                  >
                    {POKEMON_TYPES.filter((t) => t !== 'All Types').map((t) => (
                      <option key={t} value={t}>
                        {t}
                      </option>
                    ))}
                  </select>
                </div>
                <div className="flex items-center gap-2">
                  <label htmlFor="custom-xxl-cap" className="text-xs font-semibold text-slate-700">
                    XXL Ceiling:
                  </label>
                  <select
                    id="custom-xxl-cap"
                    value={customXxlMax}
                    onChange={(e) => setCustomXxlMax(e.target.value)}
                    className="h-9 px-2.5 text-xs font-mono font-semibold bg-white border border-slate-300 rounded-lg"
                  >
                    <option value="1.55">1.55× (Compact)</option>
                    <option value="1.75">1.75× (Standard)</option>
                    <option value="2.00">2.00× (Extended)</option>
                  </select>
                </div>
                {formError && (
                  <span role="alert" className="text-xs text-rose-600">
                    {formError}
                  </span>
                )}
              </div>

              <button
                type="submit"
                className="px-4 py-2 text-xs font-semibold text-white bg-slate-900 hover:bg-slate-800 rounded-lg transition-colors"
              >
                Save to Local DB
              </button>
            </div>
          </form>
        )}
      </section>

      {/* Searchable Pokédex Showcase Table */}
      <section
        aria-label="Species Dimensions Directory"
        className="bg-white border border-slate-200 rounded-2xl overflow-hidden"
      >
        <div className="p-6 border-b border-slate-200 flex flex-col md:flex-row md:items-center justify-between gap-3">
          <div className="relative flex-1 max-w-md">
            <Search
              className="w-4 h-4 text-slate-400 absolute left-3 top-1/2 -translate-y-1/2 pointer-events-none"
              aria-hidden="true"
            />
            <input
              type="search"
              value={query}
              onChange={(e) => {
                setQuery(e.target.value);
                setVisibleLimit(60);
              }}
              placeholder="Search 1,148+ species or Dex # (e.g. Pumpkaboo, 143, Alolan)"
              aria-label="Search Pokémon species database"
              className="w-full h-10 pl-9 pr-3 text-sm bg-white border border-slate-300 rounded-lg focus:outline-none focus:border-blue-600"
            />
          </div>

          <div className="flex flex-wrap items-center gap-2.5">
            <select
              aria-label="Filter by Pokémon type"
              value={selectedType}
              onChange={(e) => {
                setSelectedType(e.target.value);
                setVisibleLimit(60);
              }}
              className="h-10 px-3 text-xs font-semibold text-slate-800 bg-white border border-slate-300 rounded-lg"
            >
              {POKEMON_TYPES.map((t) => (
                <option key={t} value={t}>
                  {t}
                </option>
              ))}
            </select>

            <button
              type="button"
              aria-pressed={formsOnly}
              onClick={() => {
                setFormsOnly((p) => !p);
                setVisibleLimit(60);
              }}
              className={`h-10 px-3 text-xs font-semibold rounded-lg border transition-colors whitespace-nowrap ${
                formsOnly
                  ? 'bg-slate-900 text-white border-slate-900'
                  : 'bg-white text-slate-700 border-slate-300 hover:bg-slate-50'
              }`}
            >
              Regional &amp; Size Forms
            </button>

            <select
              aria-label="Sort species database"
              value={sortBy}
              onChange={(e) => setSortBy(e.target.value as SortField)}
              className="h-10 px-3 text-xs font-semibold text-slate-800 bg-white border border-slate-300 rounded-lg"
            >
              <option value="dex">Sort: Pokédex #</option>
              <option value="height-desc">Sort: Tallest Base</option>
              <option value="weight-desc">Sort: Heaviest Base</option>
              <option value="name">Sort: Name A–Z</option>
            </select>
          </div>
        </div>

        <div className="overflow-x-auto">
          <table className="w-full text-left border-collapse">
            <thead>
              <tr className="border-b border-slate-200 bg-slate-50/70 text-xs font-semibold text-slate-500">
                <th className="py-3 pl-6 pr-3">Dex</th>
                <th className="py-3 px-4">Species / Form</th>
                <th className="py-3 px-4">Types</th>
                <th className="py-3 px-4 text-right">Base Height</th>
                <th className="py-3 px-4 text-right">Base Weight</th>
                <th className="py-3 px-4 text-right">XXL Range</th>
                <th className="py-3 pl-4 pr-6 text-right">Use in Scanner</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-100 text-sm">
              {displayedRows.map((sp) => {
                const xxlRatio = sp.xxlThresholdRatio && sp.xxlThresholdRatio > 1 ? sp.xxlThresholdRatio : 1.5;
                const xxlMaxRatio = sp.xxlMaxRatio && sp.xxlMaxRatio > 1 ? sp.xxlMaxRatio : 1.75;
                const xxlMinM = (sp.baseHeight * xxlRatio).toFixed(2);
                const isCustom = customNamesSet.has(sp.name.toLowerCase());
                return (
                  <tr key={sp.id} className="hover:bg-slate-50/80 transition-colors">
                    <td className="py-3 pl-6 pr-3 font-mono text-xs text-slate-400 tabular-nums">
                      #{String(sp.dexNumber).padStart(4, '0')}
                    </td>
                    <td className="py-3 px-4 font-semibold text-slate-900">
                      {sp.name}
                      {isCustom && (
                        <span className="text-xs font-normal text-blue-600 ml-2">· Custom</span>
                      )}
                    </td>
                    <td className="py-3 px-4 text-xs text-slate-600">
                      {sp.types.join(' · ')}
                    </td>
                    <td className="py-3 px-4 text-right font-mono text-xs font-semibold text-slate-900 tabular-nums">
                      {sp.baseHeight} m
                    </td>
                    <td className="py-3 px-4 text-right font-mono text-xs font-semibold text-slate-900 tabular-nums">
                      {sp.baseWeight} kg
                    </td>
                    <td className="py-3 px-4 text-right font-mono text-xs text-amber-700 tabular-nums whitespace-nowrap">
                      ≥ {xxlMinM} m · {xxlMaxRatio.toFixed(2)}× cap
                    </td>
                    <td className="py-3 pl-4 pr-6 text-right">
                      <div className="inline-flex items-center gap-1.5">
                        <button
                          type="button"
                          onClick={() => onSelectForScanner(sp)}
                          aria-label={`Load ${sp.name} into scanner`}
                          className="inline-flex items-center gap-1 px-2.5 py-1.5 text-xs font-semibold text-blue-700 bg-blue-50 hover:bg-blue-100 rounded-lg transition-colors whitespace-nowrap"
                        >
                          Select
                          <ArrowUpRight className="w-3.5 h-3.5" aria-hidden="true" />
                        </button>
                        {isCustom && (
                          <button
                            type="button"
                            onClick={() => onRemoveCustomOverride(sp.name)}
                            aria-label={`Remove custom entry ${sp.name}`}
                            className="p-1.5 text-slate-400 hover:text-rose-600 rounded-lg hover:bg-rose-50 transition-colors"
                          >
                            <Trash2 className="w-4 h-4" aria-hidden="true" />
                          </button>
                        )}
                      </div>
                    </td>
                  </tr>
                );
              })}
            </tbody>
          </table>
        </div>

        {filteredSpecies.length > visibleLimit && (
          <div className="p-4 border-t border-slate-100 flex items-center justify-between text-xs text-slate-500">
            <span>
              Showing {displayedRows.length.toLocaleString()} of{' '}
              {filteredSpecies.length.toLocaleString()} matching entries
            </span>
            <button
              type="button"
              onClick={() => setVisibleLimit((prev) => prev + 100)}
              className="px-3.5 py-2 font-semibold text-slate-800 bg-white border border-slate-300 rounded-lg hover:bg-slate-50 transition-colors"
            >
              Show 100 More
            </button>
          </div>
        )}
      </section>
    </div>
  );
}
