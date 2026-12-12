import React, { useMemo, useState } from 'react';
import {
  ArrowUpRight,
  Check,
  Copy,
  Download,
  Search,
  Trash2,
} from 'lucide-react';
import type { NamingConfig, SavedScan } from '../types/showcase';
import {
  buildShowcaseCsv,
  formatShowcaseNickname,
  shouldShowShowcaseScore,
} from '../utils/showcase';

interface ShowcaseBoxPanelProps {
  scans: SavedScan[];
  namingConfig: NamingConfig;
  onLoadIntoScanner: (scan: SavedScan) => void;
  onDeleteScan: (id: string) => void;
  onNavigateScanner: () => void;
}

type FilterMode = 'all' | 'xxl' | 'top1000';
type SortMode = 'score-desc' | 'newest' | 'height-ratio';

export function ShowcaseBoxPanel({
  scans,
  namingConfig,
  onLoadIntoScanner,
  onDeleteScan,
  onNavigateScanner,
}: ShowcaseBoxPanelProps) {
  const [search, setSearch] = useState('');
  const [filterMode, setFilterMode] = useState<FilterMode>('all');
  const [sortMode, setSortMode] = useState<SortMode>('score-desc');
  const [copiedId, setCopiedId] = useState<string | null>(null);
  const [copiedAll, setCopiedAll] = useState(false);

  const visibleScans = useMemo(() => {
    const q = search.trim().toLowerCase();
    const filtered = scans.filter((scan) => {
      if (filterMode === 'xxl' && scan.sizeClass !== 'XXL') return false;
      if (filterMode === 'top1000' && scan.score.totalScore < 1000) return false;
      if (q) {
        const nick = formatShowcaseNickname(
          scan.speciesName,
          scan.sizeClass,
          scan.score.totalScore,
          namingConfig,
          {
            ivAttack: scan.ivAttack,
            ivDefense: scan.ivDefense,
            ivHp: scan.ivHp,
          },
          {
            dualMoved: Boolean(scan.dualMoved),
            legacyMove: Boolean(scan.legacyMove),
            isShadow: Boolean(scan.isShadow) && !scan.isPurified,
            isPurified: Boolean(scan.isPurified),
          }
        ).text;
        return (
          scan.speciesName.toLowerCase().includes(q) ||
          nick.toLowerCase().includes(q)
        );
      }
      return true;
    });

    return [...filtered].sort((a, b) => {
      if (sortMode === 'newest') {
        return new Date(b.createdAt).getTime() - new Date(a.createdAt).getTime();
      }
      if (sortMode === 'height-ratio') {
        return b.score.heightRatio - a.score.heightRatio;
      }
      return b.score.totalScore - a.score.totalScore;
    });
  }, [scans, search, filterMode, sortMode, namingConfig]);

  async function copyText(text: string) {
    try {
      await navigator.clipboard.writeText(text);
    } catch {
      const textarea = document.createElement('textarea');
      textarea.value = text;
      textarea.style.position = 'fixed';
      textarea.style.opacity = '0';
      document.body.appendChild(textarea);
      textarea.select();
      document.execCommand('copy');
      document.body.removeChild(textarea);
    }
  }

  async function handleCopyRow(scan: SavedScan) {
    const nick = formatShowcaseNickname(
      scan.speciesName,
      scan.sizeClass,
      scan.score.totalScore,
      namingConfig,
      {
        ivAttack: scan.ivAttack,
        ivDefense: scan.ivDefense,
        ivHp: scan.ivHp,
      },
      {
        dualMoved: Boolean(scan.dualMoved),
        legacyMove: Boolean(scan.legacyMove),
        isShadow: Boolean(scan.isShadow) && !scan.isPurified,
        isPurified: Boolean(scan.isPurified),
      }
    ).text;
    await copyText(nick);
    setCopiedId(scan.id);
    window.setTimeout(() => setCopiedId((prev) => (prev === scan.id ? null : prev)), 1800);
  }

  async function handleCopyAll() {
    if (visibleScans.length === 0) return;
    const lines = visibleScans.map(
      (scan) =>
        formatShowcaseNickname(
          scan.speciesName,
          scan.sizeClass,
          scan.score.totalScore,
          namingConfig,
          {
            ivAttack: scan.ivAttack,
            ivDefense: scan.ivDefense,
            ivHp: scan.ivHp,
          },
          {
            dualMoved: Boolean(scan.dualMoved),
            legacyMove: Boolean(scan.legacyMove),
            isShadow: Boolean(scan.isShadow) && !scan.isPurified,
            isPurified: Boolean(scan.isPurified),
          }
        ).text
    );
    await copyText(lines.join('\n'));
    setCopiedAll(true);
    window.setTimeout(() => setCopiedAll(false), 2000);
  }

  function handleExportCsv() {
    if (visibleScans.length === 0) return;
    const csv = buildShowcaseCsv(visibleScans, namingConfig);
    const blob = new Blob([csv], { type: 'text/csv;charset=utf-8;' });
    const url = URL.createObjectURL(blob);
    const link = document.createElement('a');
    link.href = url;
    link.download = 'pokescale-showcase-box.csv';
    document.body.appendChild(link);
    link.click();
    document.body.removeChild(link);
    URL.revokeObjectURL(url);
  }

  const xxlCount = scans.filter((s) => s.sizeClass === 'XXL').length;
  const highestScore = scans.reduce(
    (max, s) =>
      shouldShowShowcaseScore(s.sizeClass, s.sizeClass === 'XL')
        ? Math.max(max, s.score.totalScore)
        : max,
    0
  );

  return (
    <section
      aria-label="Saved Showcase Box"
      className="bg-white border border-slate-200 rounded-2xl overflow-hidden"
    >
      {/* Box Header & Summary Metrics */}
      <div className="p-6 border-b border-slate-200 flex flex-col gap-5">
        <div className="flex flex-col sm:flex-row sm:items-end justify-between gap-4">
          <div>
            <h2 className="text-lg font-bold text-slate-900">Showcase Box</h2>
            <p className="text-sm text-slate-500 mt-0.5">
              {scans.length} saved · {xxlCount} XXL · Top score{' '}
              <span className="font-mono font-semibold text-slate-800 tabular-nums">
                {highestScore.toLocaleString()}
              </span>
            </p>
          </div>

          <div className="flex flex-wrap items-center gap-2">
            <button
              type="button"
              disabled={visibleScans.length === 0}
              onClick={handleCopyAll}
              className="inline-flex items-center gap-1.5 px-3.5 py-2 min-h-[40px] text-xs font-semibold text-slate-800 bg-white border border-slate-300 rounded-lg hover:bg-slate-50 transition-colors disabled:opacity-40 whitespace-nowrap shrink-0"
            >
              {copiedAll ? (
                <>
                  <Check className="w-3.5 h-3.5 text-emerald-600" aria-hidden="true" />
                  Copied {visibleScans.length} Names
                </>
              ) : (
                <>
                  <Copy className="w-3.5 h-3.5" aria-hidden="true" />
                  Copy All Names
                </>
              )}
            </button>

            <button
              type="button"
              disabled={visibleScans.length === 0}
              onClick={handleExportCsv}
              className="inline-flex items-center gap-1.5 px-3.5 py-2 min-h-[40px] text-xs font-semibold text-slate-800 bg-white border border-slate-300 rounded-lg hover:bg-slate-50 transition-colors disabled:opacity-40 whitespace-nowrap shrink-0"
            >
              <Download className="w-3.5 h-3.5" aria-hidden="true" />
              Export CSV
            </button>
          </div>
        </div>

        {/* Search, Filter Tabs, Sort */}
        <div className="flex flex-col md:flex-row items-stretch md:items-center justify-between gap-3">
          <div className="relative flex-1 max-w-sm">
            <Search
              className="w-4 h-4 text-slate-400 absolute left-3 top-1/2 -translate-y-1/2 pointer-events-none"
              aria-hidden="true"
            />
            <input
              type="search"
              value={search}
              onChange={(e) => setSearch(e.target.value)}
              placeholder="Filter by species or rename string"
              aria-label="Filter showcase box"
              className="w-full h-10 pl-9 pr-3 text-sm bg-white border border-slate-300 rounded-lg focus:outline-none focus:border-blue-600"
            />
          </div>

          <div className="flex flex-wrap items-center gap-3">
            <div
              role="group"
              aria-label="Filter saved Pokémon"
              className="inline-flex items-center gap-1 p-1 bg-slate-100 rounded-lg"
            >
              {(
                [
                  { id: 'all', label: 'All' },
                  { id: 'xxl', label: 'XXL Only' },
                  { id: 'top1000', label: '1,000+ Score' },
                ] as const
              ).map((tab) => (
                <button
                  key={tab.id}
                  type="button"
                  aria-pressed={filterMode === tab.id}
                  onClick={() => setFilterMode(tab.id)}
                  className={`px-3 py-1.5 text-xs font-semibold rounded-md transition-colors whitespace-nowrap shrink-0 ${
                    filterMode === tab.id
                      ? 'bg-white text-slate-900 shadow-xs'
                      : 'text-slate-600 hover:text-slate-900'
                  }`}
                >
                  {tab.label}
                </button>
              ))}
            </div>

            <label className="inline-flex items-center gap-2 text-xs text-slate-600">
              <span className="sr-only">Sort scans</span>
              <select
                aria-label="Sort saved Pokémon"
                value={sortMode}
                onChange={(e) => setSortMode(e.target.value as SortMode)}
                className="h-10 px-3 text-xs font-semibold text-slate-800 bg-white border border-slate-300 rounded-lg focus:outline-none focus:border-blue-600"
              >
                <option value="score-desc">Sort: Highest Score</option>
                <option value="newest">Sort: Recently Added</option>
                <option value="height-ratio">Sort: Tallest Ratio</option>
              </select>
            </label>
          </div>
        </div>
      </div>

      {/* Empty States */}
      {scans.length === 0 ? (
        <div className="p-12 text-center">
          <p className="text-base font-semibold text-slate-900">Your Showcase Box is empty</p>
          <p className="text-sm text-slate-500 mt-1 max-w-md mx-auto">
            Scan a Pokémon GO screenshot or enter measurements in the Scanner to build your
            ranked showcase roster.
          </p>
          <button
            type="button"
            onClick={onNavigateScanner}
            className="mt-5 px-4 py-2.5 text-sm font-semibold text-white bg-blue-600 hover:bg-blue-700 rounded-xl transition-colors"
          >
            Go to Scanner
          </button>
        </div>
      ) : visibleScans.length === 0 ? (
        <div className="p-12 text-center">
          <p className="text-base font-semibold text-slate-900">No matching Pokémon found</p>
          <p className="text-sm text-slate-500 mt-1">
            Try clearing your search or switching back to All sizes.
          </p>
          <button
            type="button"
            onClick={() => {
              setSearch('');
              setFilterMode('all');
            }}
            className="mt-4 px-4 py-2 text-xs font-semibold text-slate-700 border border-slate-300 rounded-lg hover:bg-slate-50 transition-colors"
          >
            Reset Filters
          </button>
        </div>
      ) : (
        <>
          {/* Desktop High-Density Table */}
          <div className="hidden md:block overflow-x-auto">
            <table className="w-full text-left border-collapse">
              <thead>
                <tr className="border-b border-slate-200 bg-slate-50/70 text-xs font-semibold text-slate-500">
                  <th className="py-3 pl-6 pr-4">Pasteable String</th>
                  <th className="py-3 px-4">Species &amp; Size</th>
                  <th className="py-3 px-4 text-right">Score</th>
                  <th className="py-3 px-4 text-right">Height / Weight</th>
                  <th className="py-3 px-4 text-right">IVs</th>
                  <th className="py-3 pl-4 pr-6 text-right">Actions</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100 text-sm">
                {visibleScans.map((scan) => {
                  const formatted = formatShowcaseNickname(
                    scan.speciesName,
                    scan.sizeClass,
                    scan.score.totalScore,
                    namingConfig,
                    {
                      ivAttack: scan.ivAttack,
                      ivDefense: scan.ivDefense,
                      ivHp: scan.ivHp,
                    },
                    {
                      dualMoved: Boolean(scan.dualMoved),
                      legacyMove: Boolean(scan.legacyMove),
                      isShadow: Boolean(scan.isShadow) && !scan.isPurified,
                      isPurified: Boolean(scan.isPurified),
                    }
                  );
                  const isCopied = copiedId === scan.id;
                  return (
                    <tr key={scan.id} className="hover:bg-slate-50/80 transition-colors">
                      <td className="py-3.5 pl-6 pr-4">
                        <div className="flex items-center gap-2.5">
                          <code className="font-mono text-sm font-bold text-slate-900">
                            {formatted.text}
                          </code>
                          <button
                            type="button"
                            onClick={() => handleCopyRow(scan)}
                            aria-label={`Copy ${formatted.text}`}
                            className={`inline-flex items-center gap-1 px-2 py-1 text-xs font-medium rounded-md border transition-colors whitespace-nowrap ${
                              isCopied
                                ? 'border-emerald-300 bg-emerald-50 text-emerald-700'
                                : 'border-slate-200 bg-white text-slate-600 hover:text-slate-900 hover:border-slate-300'
                            }`}
                          >
                            {isCopied ? (
                              <>
                                <Check className="w-3 h-3" aria-hidden="true" />
                                Copied
                              </>
                            ) : (
                              <>
                                <Copy className="w-3 h-3" aria-hidden="true" />
                                Copy
                              </>
                            )}
                          </button>
                        </div>
                      </td>

                      <td className="py-3.5 px-4">
                        <span className="font-semibold text-slate-900">{scan.speciesName}</span>
                        <span className="text-xs text-slate-500 ml-2">
                          ·{' '}
                          <span className={scan.sizeClass === 'XXL' ? 'font-semibold text-amber-700' : ''}>
                            {scan.sizeClass}
                          </span>
                          {shouldShowShowcaseScore(scan.sizeClass, scan.sizeClass === 'XL')
                            ? ` · ${scan.score.tier}`
                            : ''}
                        </span>
                      </td>

                      <td className="py-3.5 px-4 text-right font-mono font-bold text-slate-900 tabular-nums">
                        {shouldShowShowcaseScore(scan.sizeClass, scan.sizeClass === 'XL')
                          ? scan.score.totalScore.toLocaleString()
                          : '—'}
                      </td>

                      <td className="py-3.5 px-4 text-right font-mono text-xs text-slate-600 tabular-nums">
                        {scan.height.toFixed(2)} m · {scan.weight.toFixed(2)} kg
                      </td>

                      <td className="py-3.5 px-4 text-right font-mono text-xs text-slate-600 tabular-nums">
                        {scan.ivAttack}/{scan.ivDefense}/{scan.ivHp} ({scan.score.ivPercent}%)
                      </td>

                      <td className="py-3.5 pl-4 pr-6 text-right">
                        <div className="inline-flex items-center gap-1.5">
                          <button
                            type="button"
                            onClick={() => onLoadIntoScanner(scan)}
                            aria-label={`Open ${scan.speciesName} in scanner`}
                            className="p-2 text-slate-500 hover:text-blue-600 rounded-lg hover:bg-blue-50 transition-colors"
                          >
                            <ArrowUpRight className="w-4 h-4" aria-hidden="true" />
                          </button>
                          <button
                            type="button"
                            onClick={() => onDeleteScan(scan.id)}
                            aria-label={`Delete ${scan.speciesName} (${formatted.text})`}
                            className="p-2 text-slate-400 hover:text-rose-600 rounded-lg hover:bg-rose-50 transition-colors"
                          >
                            <Trash2 className="w-4 h-4" aria-hidden="true" />
                          </button>
                        </div>
                      </td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
          </div>

          {/* Mobile Touch List */}
          <ul className="md:hidden divide-y divide-slate-100">
            {visibleScans.map((scan) => {
              const formatted = formatShowcaseNickname(
                scan.speciesName,
                scan.sizeClass,
                scan.score.totalScore,
                namingConfig,
                {
                  ivAttack: scan.ivAttack,
                  ivDefense: scan.ivDefense,
                  ivHp: scan.ivHp,
                },
                {
                  dualMoved: Boolean(scan.dualMoved),
                  legacyMove: Boolean(scan.legacyMove),
                  isShadow: Boolean(scan.isShadow) && !scan.isPurified,
                  isPurified: Boolean(scan.isPurified),
                }
              );
              const isCopied = copiedId === scan.id;
              return (
                <li key={scan.id} className="p-4 flex flex-col gap-3">
                  <div className="flex items-start justify-between gap-3">
                    <div>
                      <code className="font-mono text-base font-bold text-slate-900">
                        {formatted.text}
                      </code>
                      <p className="text-xs text-slate-500 mt-0.5">
                        {scan.speciesName} ·{' '}
                        <span className={scan.sizeClass === 'XXL' ? 'font-semibold text-amber-700' : ''}>
                          {scan.sizeClass}
                        </span>{' '}
                        · {scan.height.toFixed(2)} m · {scan.weight.toFixed(2)} kg
                      </p>
                    </div>
                    <span className="font-mono text-lg font-bold text-slate-900 tabular-nums">
                      {shouldShowShowcaseScore(scan.sizeClass, scan.sizeClass === 'XL')
                        ? scan.score.totalScore.toLocaleString()
                        : '—'}
                    </span>
                  </div>

                  <div className="flex items-center justify-between gap-2">
                    <span className="text-xs font-mono text-slate-500 tabular-nums">
                      IV {scan.ivAttack}/{scan.ivDefense}/{scan.ivHp} · {scan.score.ivPercent}%
                    </span>
                    <div className="flex items-center gap-2">
                      <button
                        type="button"
                        onClick={() => handleCopyRow(scan)}
                        className={`min-h-[40px] px-3 text-xs font-semibold rounded-lg border inline-flex items-center gap-1.5 ${
                          isCopied
                            ? 'border-emerald-300 bg-emerald-50 text-emerald-700'
                            : 'border-slate-300 bg-white text-slate-800'
                        }`}
                      >
                        {isCopied ? (
                          <>
                            <Check className="w-3.5 h-3.5" aria-hidden="true" />
                            Copied
                          </>
                        ) : (
                          <>
                            <Copy className="w-3.5 h-3.5" aria-hidden="true" />
                            Copy
                          </>
                        )}
                      </button>
                      <button
                        type="button"
                        onClick={() => onLoadIntoScanner(scan)}
                        aria-label={`Edit ${scan.speciesName}`}
                        className="min-h-[40px] min-w-[40px] flex items-center justify-center rounded-lg border border-slate-200 text-slate-600"
                      >
                        <ArrowUpRight className="w-4 h-4" aria-hidden="true" />
                      </button>
                      <button
                        type="button"
                        onClick={() => onDeleteScan(scan.id)}
                        aria-label={`Delete ${scan.speciesName}`}
                        className="min-h-[40px] min-w-[40px] flex items-center justify-center rounded-lg border border-slate-200 text-slate-400"
                      >
                        <Trash2 className="w-4 h-4" aria-hidden="true" />
                      </button>
                    </div>
                  </div>
                </li>
              );
            })}
          </ul>
        </>
      )}
    </section>
  );
}
