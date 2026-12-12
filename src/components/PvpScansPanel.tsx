import React, { useMemo, useRef, useState } from 'react';
import {
  Check,
  Cloud,
  Copy,
  Download,
  FileSpreadsheet,
  FolderSync,
  Layers,
  RefreshCw,
  Search,
  Send,
  Settings,
  Swords,
  Trash2,
  Upload,
  X,
} from 'lucide-react';
import type {
  NamingConfig,
  PokemonSpecies,
  PvpCandidateRecord,
} from '../types/showcase';
import {
  DEFAULT_WEB_GOOGLE_DRIVE_CLIENT_ID,
  clearDriveSessionToken,
  getConfiguredGoogleDriveClientId,
  getCustomSavedGoogleDriveClientId,
  saveGoogleDriveClientId,
} from '../utils/googleDriveSync';
import {
  type CsvImportFilterMode,
  buildPvpExportPayload,
  buildSilphScopeCsv,
  buildSilphScopeWebExport,
  getActivePvpCandidates,
  parseImportedPvpCsv,
} from '../utils/pvpCandidates';

type LeagueFilter = 'all' | 'G' | 'U' | 'M' | 'unsent';

interface PvpScansPanelProps {
  candidates: PvpCandidateRecord[];
  speciesCatalog: PokemonSpecies[];
  namingConfig: NamingConfig;
  driveConnected: boolean;
  driveAccountEmail: string | null;
  driveSyncing: boolean;
  lastDriveSyncMs: number | null;
  driveError: string | null;
  onSyncDriveNow: () => Promise<void>;
  onDisconnectDrive: () => void;
  onDeleteCandidate: (id: string) => void;
  onDeleteSelectedCandidates: (ids: string[]) => void;
  onPruneSentCandidates: () => void;
  onMarkSentToSilphScope: (ids: string[]) => void;
  onCommitCsvImport: (imported: PvpCandidateRecord[]) => void;
  onNavigateScanner: () => void;
}

function formatRelativeTime(tsMs: number | null): string {
  if (!tsMs) return 'Never';
  const diffMin = Math.max(0, Math.round((Date.now() - tsMs) / 60_000));
  if (diffMin < 1) return 'Just now';
  if (diffMin < 60) return `${diffMin}m ago`;
  const diffHr = Math.round(diffMin / 60);
  if (diffHr < 24) return `${diffHr}h ago`;
  return `${Math.round(diffHr / 24)}d ago`;
}

async function copySafe(text: string): Promise<void> {
  try {
    await navigator.clipboard.writeText(text);
  } catch {
    const ta = document.createElement('textarea');
    ta.value = text;
    ta.style.position = 'fixed';
    ta.style.opacity = '0';
    document.body.appendChild(ta);
    ta.select();
    document.execCommand('copy');
    document.body.removeChild(ta);
  }
}

export function PvpScansPanel({
  candidates,
  speciesCatalog,
  namingConfig,
  driveConnected,
  driveAccountEmail,
  driveSyncing,
  lastDriveSyncMs,
  driveError,
  onSyncDriveNow,
  onDisconnectDrive,
  onDeleteCandidate,
  onDeleteSelectedCandidates,
  onPruneSentCandidates,
  onMarkSentToSilphScope,
  onCommitCsvImport,
  onNavigateScanner,
}: PvpScansPanelProps) {
  const [leagueFilter, setLeagueFilter] = useState<LeagueFilter>('all');
  const [groupBySpecies, setGroupBySpecies] = useState<boolean>(false);
  const [searchQuery, setSearchQuery] = useState<string>('');
  const [selectedIds, setSelectedIds] = useState<Set<string>>(() => new Set());
  const [exportBanner, setExportBanner] = useState<{
    message: string;
    showIvLabLink?: boolean;
  } | null>(null);
  const [copiedJson, setCopiedJson] = useState<boolean>(false);

  // Google Drive optional account / advanced override drawer state
  const [showDriveConfig, setShowDriveConfig] = useState<boolean>(false);
  const [clientIdDraft, setClientIdDraft] = useState<string>(() =>
    getCustomSavedGoogleDriveClientId()
  );

  // CSV Import modal state
  const [importModalOpen, setImportModalOpen] = useState<boolean>(false);
  const [csvRawText, setCsvRawText] = useState<string>('');
  const [csvFilterMode, setCsvFilterMode] = useState<CsvImportFilterMode>('all-valid');
  const csvFileRef = useRef<HTMLInputElement | null>(null);

  const activeCandidates = useMemo(
    () => getActivePvpCandidates(candidates),
    [candidates]
  );

  const filteredCandidates = useMemo(() => {
    const q = searchQuery.trim().toLowerCase();
    return activeCandidates.filter((c) => {
      if (leagueFilter === 'G' && c.league !== 'G') return false;
      if (leagueFilter === 'U' && c.league !== 'U') return false;
      if (leagueFilter === 'M' && c.league !== 'M') return false;
      if (leagueFilter === 'unsent' && c.sentToSilphScopeAtMs != null) return false;
      if (q) {
        const hay =
          `${c.scannedSpecies} ${c.targetSpecies} ${c.pvpNickname} ${c.detectedMoves.join(' ')}`.toLowerCase();
        if (!hay.includes(q)) return false;
      }
      return true;
    });
  }, [activeCandidates, leagueFilter, searchQuery]);

  const groupedSections = useMemo(() => {
    if (!groupBySpecies) {
      return [{ species: 'All Candidates', items: filteredCandidates }];
    }
    const groups = new Map<string, PvpCandidateRecord[]>();
    for (const item of filteredCandidates) {
      const key = item.scannedSpecies;
      const arr = groups.get(key) ?? [];
      arr.push(item);
      groups.set(key, arr);
    }
    return [...groups.entries()].map(([species, items]) => ({ species, items }));
  }, [filteredCandidates, groupBySpecies]);

  const effectiveSelectedRecords = useMemo(() => {
    const chosen = filteredCandidates.filter((c) => selectedIds.has(c.id));
    return chosen.length > 0 ? chosen : filteredCandidates;
  }, [filteredCandidates, selectedIds]);

  const allFilteredSelected =
    filteredCandidates.length > 0 &&
    filteredCandidates.every((c) => selectedIds.has(c.id));

  const csvImportPreview = useMemo(() => {
    if (!importModalOpen || !csvRawText.trim()) return null;
    return parseImportedPvpCsv(csvRawText, speciesCatalog, namingConfig, csvFilterMode);
  }, [importModalOpen, csvRawText, speciesCatalog, namingConfig, csvFilterMode]);

  function toggleRowSelection(id: string) {
    setSelectedIds((prev) => {
      const next = new Set(prev);
      if (next.has(id)) {
        next.delete(id);
      } else {
        next.add(id);
      }
      return next;
    });
  }

  function handleSelectAllFiltered() {
    if (allFilteredSelected) {
      setSelectedIds(new Set());
    } else {
      setSelectedIds(new Set(filteredCandidates.map((c) => c.id)));
    }
  }

  function handleSelectUnsent() {
    const unsent = filteredCandidates.filter((c) => c.sentToSilphScopeAtMs == null);
    setSelectedIds(new Set(unsent.map((c) => c.id)));
  }

  async function handleSendToSilphScope() {
    if (effectiveSelectedRecords.length === 0) return;
    const { json, url, fitsInUrl } = buildSilphScopeWebExport(effectiveSelectedRecords);
    const ids = effectiveSelectedRecords.map((c) => c.id);
    onMarkSentToSilphScope(ids);

    if (fitsInUrl) {
      const link = document.createElement('a');
      link.href = url;
      link.target = '_blank';
      link.rel = 'noopener noreferrer';
      document.body.appendChild(link);
      link.click();
      document.body.removeChild(link);
      await copySafe(json);
      setExportBanner({
        message: `Opened SilphScope IV Lab with ${effectiveSelectedRecords.length} candidate${
          effectiveSelectedRecords.length === 1 ? '' : 's'
        } (also copied JSON to clipboard as backup).`,
      });
    } else {
      await copySafe(json);
      setExportBanner({
        message: `Copied ${effectiveSelectedRecords.length} candidates — open SilphScope IV Lab → Paste PokeScale JSON.`,
        showIvLabLink: true,
      });
    }
  }

  async function handleCopyJson() {
    if (effectiveSelectedRecords.length === 0) return;
    const payload = buildPvpExportPayload(effectiveSelectedRecords);
    await copySafe(JSON.stringify(payload, null, 2));
    setCopiedJson(true);
    setExportBanner({
      message: `Copied ${payload.candidates.length} candidate${
        payload.candidates.length === 1 ? '' : 's'
      } as pokescale_pvp_v1 JSON.`,
      showIvLabLink: true,
    });
    window.setTimeout(() => setCopiedJson(false), 1600);
  }

  function handleDownloadJson() {
    if (effectiveSelectedRecords.length === 0) return;
    const payload = buildPvpExportPayload(effectiveSelectedRecords);
    const blob = new Blob([JSON.stringify(payload, null, 2)], { type: 'application/json' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = `pokescale-pvp-scans-${new Date().toISOString().slice(0, 10)}.json`;
    document.body.appendChild(a);
    a.click();
    document.body.removeChild(a);
    URL.revokeObjectURL(url);
    setExportBanner({
      message: `Downloaded ${payload.candidates.length} candidates (.json).`,
      showIvLabLink: true,
    });
  }

  function handleDownloadCsv() {
    if (effectiveSelectedRecords.length === 0) return;
    const csv = buildSilphScopeCsv(effectiveSelectedRecords);
    const blob = new Blob([csv], { type: 'text/csv;charset=utf-8' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = `pokescale-pvp-candidates-${new Date().toISOString().slice(0, 10)}.csv`;
    document.body.appendChild(a);
    a.click();
    document.body.removeChild(a);
    URL.revokeObjectURL(url);
    setExportBanner({
      message: `Exported ${effectiveSelectedRecords.length} candidates to CSV.`,
      showIvLabLink: true,
    });
  }

  function handleCsvFileUpload(e: React.ChangeEvent<HTMLInputElement>) {
    const file = e.target.files?.[0];
    if (!file) return;
    const reader = new FileReader();
    reader.onload = () => {
      if (typeof reader.result === 'string') {
        setCsvRawText(reader.result);
      }
    };
    reader.readAsText(file);
    e.target.value = '';
  }

  function handleCommitImport() {
    if (!csvImportPreview || csvImportPreview.candidates.length === 0) return;
    onCommitCsvImport(csvImportPreview.candidates);
    setImportModalOpen(false);
    setCsvRawText('');
    setExportBanner({
      message: `Imported ${csvImportPreview.candidates.length} PvP candidate${
        csvImportPreview.candidates.length === 1 ? '' : 's'
      } (${csvImportPreview.format === 'calcyiv' ? 'Calcy IV' : 'PokéGenie'} CSV).`,
    });
  }

  const configuredClientId = getConfiguredGoogleDriveClientId();
  const sentCount = activeCandidates.filter((c) => c.sentToSilphScopeAtMs != null).length;

  return (
    <div data-testid="pvp-scans-panel" className="flex flex-col gap-5">
      {/* Status Header + Google Drive Sync + Import Trigger */}
      <section className="bg-white border border-slate-200 rounded-2xl p-4 sm:p-5 flex flex-col gap-4">
        <div className="flex flex-col lg:flex-row lg:items-center justify-between gap-4">
          <div className="flex flex-col gap-1.5">
            <div className="flex flex-wrap items-center gap-2.5">
              <h2 className="text-base font-bold text-slate-900">
                <span data-testid="pvp-active-count" className="font-mono tabular-nums">
                  {activeCandidates.length}
                </span>{' '}
                Logged PvP Candidate{activeCandidates.length === 1 ? '' : 's'}
              </h2>
              <span
                data-testid="pvp-drive-auth-badge"
                className={`inline-flex items-center gap-1.5 px-2.5 py-1 rounded-lg text-xs font-semibold border ${
                  driveSyncing
                    ? 'bg-sky-50 border-sky-200 text-sky-800'
                    : driveConnected
                    ? 'bg-emerald-50 border-emerald-200 text-emerald-800'
                    : 'bg-slate-100 border-slate-200 text-slate-600'
                }`}
              >
                {driveSyncing ? (
                  <>↻ Syncing with Google Drive…</>
                ) : driveConnected ? (
                  <>
                    <Check className="w-3.5 h-3.5 text-emerald-600 shrink-0" aria-hidden="true" />
                    Connected{driveAccountEmail ? `: ${driveAccountEmail}` : ' to Google Drive'} ·{' '}
                    Synced {formatRelativeTime(lastDriveSyncMs)}
                  </>
                ) : driveAccountEmail && lastDriveSyncMs ? (
                  <>
                    Session paused ({driveAccountEmail}) · Last synced{' '}
                    {formatRelativeTime(lastDriveSyncMs)} · Click Sync to refresh
                  </>
                ) : configuredClientId ? (
                  <>Not signed in — Local Only</>
                ) : (
                  <>Local Only — Connect Google Drive</>
                )}
              </span>
            </div>
            <p className="text-xs text-slate-500">
              Only Pokémon whose Great, Ultra, or 94%+ Master (IVs Only) naming button was
              explicitly tapped—or imported from PokéGenie / Calcy IV CSV—are stored here.
            </p>
          </div>

          <div className="flex flex-wrap items-center gap-2">
            <button
              type="button"
              data-testid="pvp-drive-sync-btn"
              disabled={driveSyncing}
              onClick={() => void onSyncDriveNow()}
              className="min-h-[42px] px-3.5 py-2 rounded-xl bg-slate-900 hover:bg-slate-800 disabled:opacity-60 text-white text-xs font-semibold inline-flex items-center gap-1.5 whitespace-nowrap"
            >
              <RefreshCw
                className={`w-3.5 h-3.5 ${driveSyncing ? 'animate-spin' : ''}`}
                aria-hidden="true"
              />
              {driveSyncing
                ? 'Syncing…'
                : driveConnected
                ? 'Sync Now'
                : 'Sign in & Sync Drive'}
            </button>

            <button
              type="button"
              data-testid="pvp-drive-setup-btn"
              onClick={() => setShowDriveConfig((v) => !v)}
              className="min-h-[42px] px-3 py-2 rounded-xl bg-slate-100 hover:bg-slate-200 text-slate-700 text-xs font-semibold inline-flex items-center gap-1.5 whitespace-nowrap"
            >
              <Cloud className="w-3.5 h-3.5 text-blue-600" aria-hidden="true" />
              Drive Options
              <Settings className="w-3 h-3 opacity-60" aria-hidden="true" />
            </button>

            <button
              type="button"
              data-testid="pvp-open-csv-import-btn"
              onClick={() => setImportModalOpen(true)}
              className="min-h-[42px] px-3.5 py-2 rounded-xl bg-blue-50 hover:bg-blue-100 border border-blue-200 text-blue-800 text-xs font-semibold inline-flex items-center gap-1.5 whitespace-nowrap"
            >
              <Upload className="w-3.5 h-3.5" aria-hidden="true" />
              Import CSV
            </button>
          </div>
        </div>

        {driveError && (
          <div className="rounded-xl bg-amber-50 border border-amber-200 px-3.5 py-2.5 text-xs text-amber-900 flex items-center justify-between gap-2">
            <span>{driveError}</span>
            <button
              type="button"
              onClick={() => setShowDriveConfig(true)}
              className="font-semibold underline shrink-0"
            >
              Options
            </button>
          </div>
        )}

        {showDriveConfig && (
          <div
            data-testid="drive-setup-drawer"
            className="rounded-xl bg-slate-50 border border-slate-200 p-4 flex flex-col gap-3"
          >
            <div className="flex items-start justify-between gap-3">
              <div>
                <h3 className="text-xs font-bold text-slate-900">
                  Your Personal Google Drive Sync (drive.file scope only)
                </h3>
                <p className="text-xs text-slate-600 mt-0.5">
                  Clicking <strong>Sign in &amp; Sync Drive</strong> authenticates with your own
                  Google account and syncs a single{' '}
                  <code className="font-mono">PokeScale_PvP_Scans_v1.json</code> file in your own
                  Google Drive. Built-in Client ID is pre-configured—leave the override box blank
                  unless testing your own custom Google Cloud project.
                </p>
              </div>
              {(driveConnected || driveAccountEmail) && (
                <button
                  type="button"
                  data-testid="pvp-drive-signout-btn"
                  onClick={() => {
                    clearDriveSessionToken();
                    onDisconnectDrive();
                  }}
                  className="text-xs font-semibold text-rose-600 hover:underline shrink-0"
                >
                  Sign Out
                </button>
              )}
            </div>

            <div className="flex flex-col sm:flex-row gap-2">
              <label htmlFor="drive-client-id-input" className="sr-only">
                Optional Custom Google OAuth Client ID Override
              </label>
              <input
                id="drive-client-id-input"
                type="text"
                value={clientIdDraft}
                onChange={(e) => setClientIdDraft(e.target.value)}
                placeholder={`Built-in default active (${DEFAULT_WEB_GOOGLE_DRIVE_CLIENT_ID.slice(0, 18)}…)`}
                className="flex-1 min-h-[40px] px-3 rounded-lg bg-white border border-slate-300 text-xs font-mono text-slate-900 focus:outline-none focus:border-blue-600"
              />
              <button
                type="button"
                onClick={() => {
                  saveGoogleDriveClientId(clientIdDraft);
                  setShowDriveConfig(false);
                }}
                className="min-h-[40px] px-4 rounded-lg bg-blue-600 hover:bg-blue-700 text-white text-xs font-semibold whitespace-nowrap"
              >
                {clientIdDraft.trim() ? 'Save Custom ID' : 'Use Built-In Default'}
              </button>
            </div>
          </div>
        )}
      </section>

      {/* Filters + Search + SilphScope Export Toolbar */}
      <section className="bg-white border border-slate-200 rounded-2xl p-4 sm:p-5 flex flex-col gap-4">
        <div className="flex flex-col lg:flex-row lg:items-center justify-between gap-3">
          {/* League Filter Chips */}
          <div className="flex flex-wrap items-center gap-1.5">
            {(
              [
                ['all', `All (${activeCandidates.length})`],
                ['G', 'Great'],
                ['U', 'Ultra'],
                ['M', 'Master >93%'],
                ['unsent', 'Unsent Only'],
              ] as const
            ).map(([key, label]) => (
              <button
                key={key}
                type="button"
                data-testid={`pvp-filter-${key}`}
                onClick={() => setLeagueFilter(key)}
                className={`min-h-[38px] px-3 py-1.5 rounded-lg text-xs font-semibold transition-colors whitespace-nowrap ${
                  leagueFilter === key
                    ? 'bg-slate-900 text-white'
                    : 'bg-slate-100 text-slate-700 hover:bg-slate-200'
                }`}
              >
                {label}
              </button>
            ))}

            <button
              type="button"
              data-testid="pvp-group-by-species"
              aria-pressed={groupBySpecies}
              onClick={() => setGroupBySpecies((v) => !v)}
              className={`min-h-[38px] px-3 py-1.5 rounded-lg text-xs font-semibold border inline-flex items-center gap-1.5 transition-colors whitespace-nowrap ${
                groupBySpecies
                  ? 'bg-blue-50 border-blue-300 text-blue-800'
                  : 'bg-white border-slate-200 text-slate-700 hover:bg-slate-50'
              }`}
            >
              <Layers className="w-3.5 h-3.5" aria-hidden="true" />
              Group by Species
            </button>
          </div>

          {/* Search Box */}
          <div className="relative w-full lg:w-64">
            <Search
              className="w-4 h-4 text-slate-400 absolute left-3 top-1/2 -translate-y-1/2 pointer-events-none"
              aria-hidden="true"
            />
            <input
              type="search"
              aria-label="Filter PvP candidates"
              value={searchQuery}
              onChange={(e) => setSearchQuery(e.target.value)}
              placeholder="Search species, rank, string…"
              className="w-full min-h-[38px] pl-9 pr-3 rounded-lg bg-slate-50 border border-slate-200 text-xs text-slate-900 focus:outline-none focus:border-blue-600"
            />
          </div>
        </div>

        {/* Selection + Export Bar */}
        <div className="flex flex-wrap items-center justify-between gap-2.5 pt-3 border-t border-slate-100">
          <div className="flex flex-wrap items-center gap-2">
            <button
              type="button"
              data-testid="pvp-select-all-btn"
              onClick={handleSelectAllFiltered}
              disabled={filteredCandidates.length === 0}
              className="min-h-[38px] px-3 rounded-lg bg-slate-100 hover:bg-slate-200 disabled:opacity-50 text-xs font-semibold text-slate-800 whitespace-nowrap"
            >
              {allFilteredSelected ? 'Clear Selection' : 'Select All Filtered'}
            </button>
            <button
              type="button"
              data-testid="pvp-select-unsent-btn"
              onClick={handleSelectUnsent}
              disabled={filteredCandidates.length === 0}
              className="min-h-[38px] px-3 rounded-lg bg-slate-100 hover:bg-slate-200 disabled:opacity-50 text-xs font-semibold text-slate-800 whitespace-nowrap"
            >
              Select All Unsent
            </button>
            <span className="text-xs text-slate-500 font-mono tabular-nums">
              {selectedIds.size > 0
                ? `${selectedIds.size} selected`
                : `${filteredCandidates.length} ready`}
            </span>
          </div>

          <div className="flex flex-wrap items-center gap-2">
            <button
              type="button"
              data-testid="pvp-send-silphscope-btn"
              disabled={effectiveSelectedRecords.length === 0}
              onClick={() => void handleSendToSilphScope()}
              className="min-h-[42px] px-4 py-2 rounded-xl bg-blue-600 hover:bg-blue-700 disabled:opacity-50 text-white text-xs font-semibold inline-flex items-center gap-1.5 whitespace-nowrap"
            >
              <Send className="w-3.5 h-3.5" aria-hidden="true" />
              Send Selected to SilphScope ({effectiveSelectedRecords.length})
            </button>

            <button
              type="button"
              data-testid="pvp-copy-json-btn"
              disabled={effectiveSelectedRecords.length === 0}
              onClick={() => void handleCopyJson()}
              className="min-h-[40px] px-3 py-2 rounded-xl bg-slate-900 hover:bg-slate-800 disabled:opacity-50 text-white text-xs font-semibold inline-flex items-center gap-1.5 whitespace-nowrap"
            >
              {copiedJson ? (
                <Check className="w-3.5 h-3.5 text-emerald-400" aria-hidden="true" />
              ) : (
                <Copy className="w-3.5 h-3.5" aria-hidden="true" />
              )}
              {copiedJson ? 'Copied JSON' : 'Copy JSON'}
            </button>

            <button
              type="button"
              data-testid="pvp-download-json-btn"
              disabled={effectiveSelectedRecords.length === 0}
              onClick={handleDownloadJson}
              className="min-h-[40px] px-3 py-2 rounded-xl bg-slate-100 hover:bg-slate-200 disabled:opacity-50 text-slate-800 text-xs font-semibold inline-flex items-center gap-1.5 whitespace-nowrap"
            >
              <Download className="w-3.5 h-3.5" aria-hidden="true" />
              Download .json
            </button>

            <button
              type="button"
              data-testid="pvp-export-csv-btn"
              disabled={effectiveSelectedRecords.length === 0}
              onClick={handleDownloadCsv}
              className="min-h-[40px] px-3 py-2 rounded-xl bg-slate-100 hover:bg-slate-200 disabled:opacity-50 text-slate-800 text-xs font-semibold inline-flex items-center gap-1.5 whitespace-nowrap"
            >
              <FileSpreadsheet className="w-3.5 h-3.5" aria-hidden="true" />
              Export CSV
            </button>

            {sentCount > 0 && (
              <button
                type="button"
                data-testid="pvp-prune-sent-btn"
                onClick={onPruneSentCandidates}
                className="min-h-[40px] px-3 py-2 rounded-xl bg-slate-100 hover:bg-slate-200 text-slate-700 text-xs font-semibold whitespace-nowrap"
              >
                Prune Sent ({sentCount})
              </button>
            )}

            {selectedIds.size > 0 && (
              <button
                type="button"
                data-testid="pvp-delete-selected-btn"
                onClick={() => {
                  onDeleteSelectedCandidates([...selectedIds]);
                  setSelectedIds(new Set());
                }}
                className="min-h-[40px] px-3 py-2 rounded-xl bg-rose-50 hover:bg-rose-100 text-rose-700 text-xs font-semibold inline-flex items-center gap-1.5 whitespace-nowrap"
              >
                <Trash2 className="w-3.5 h-3.5" aria-hidden="true" />
                Delete ({selectedIds.size})
              </button>
            )}
          </div>
        </div>

        <div className="flex flex-wrap items-center justify-between gap-2 text-xs text-slate-500">
          <span>
            Companion battle overlay &amp; IV Lab:{' '}
            <a
              href="https://silphscopepvp.com"
              target="_blank"
              rel="noopener noreferrer"
              data-testid="silphscope-companion-link"
              className="font-medium text-slate-600 underline decoration-slate-300 underline-offset-2 hover:text-blue-600 hover:decoration-blue-400 transition-colors"
            >
              silphscopepvp.com ↗
            </a>
          </span>
          <span>
            Exports open directly in{' '}
            <a
              href="https://silphscopepvp.com/?view=ivlab"
              target="_blank"
              rel="noopener noreferrer"
              data-testid="silphscope-ivlab-link"
              className="font-medium text-slate-600 underline decoration-slate-300 underline-offset-2 hover:text-blue-600 hover:decoration-blue-400 transition-colors"
            >
              SilphScope IV Lab
            </a>{' '}
            or save as JSON / CSV
          </span>
        </div>

        {exportBanner && (
          <div
            role="status"
            data-testid="pvp-export-banner"
            className="rounded-xl bg-emerald-50 border border-emerald-200 px-3.5 py-2.5 text-xs text-emerald-900 flex items-center justify-between gap-2"
          >
            <span>
              {exportBanner.message}
              {exportBanner.showIvLabLink && (
                <a
                  href="https://silphscopepvp.com/?view=ivlab"
                  target="_blank"
                  rel="noopener noreferrer"
                  data-testid="pvp-banner-silphscope-link"
                  className="ml-1.5 font-medium underline decoration-emerald-400/70 underline-offset-2 hover:text-emerald-950 whitespace-nowrap"
                >
                  Open silphscopepvp.com ↗
                </a>
              )}
            </span>
            <button
              type="button"
              aria-label="Dismiss notification"
              onClick={() => setExportBanner(null)}
              className="p-1 text-emerald-700 hover:text-emerald-900"
            >
              <X className="w-3.5 h-3.5" aria-hidden="true" />
            </button>
          </div>
        )}
      </section>

      {/* Candidate List or Empty State */}
      {filteredCandidates.length === 0 ? (
        <section
          data-testid="pvp-empty-state"
          className="bg-white border border-slate-200 rounded-2xl p-8 text-center flex flex-col items-center gap-3"
        >
          <Swords className="w-8 h-8 text-slate-300" aria-hidden="true" />
          <div className="max-w-md">
            <h3 className="text-sm font-bold text-slate-900">No PvP Candidates Logged Yet</h3>
            <p className="text-xs text-slate-500 mt-1 leading-relaxed">
              Tap any <strong>Great</strong> or <strong>Ultra</strong> league naming option on the
              Scanner (or tap <strong>IVs Only · ML</strong> on a &gt;93% Pokémon) to log
              candidates without flooding your log during fast swiping.
            </p>
          </div>
          <div className="flex flex-wrap items-center justify-center gap-2 pt-1">
            <button
              type="button"
              onClick={onNavigateScanner}
              className="min-h-[40px] px-4 rounded-xl bg-blue-600 hover:bg-blue-700 text-white text-xs font-semibold"
            >
              Go to Scanner
            </button>
            <button
              type="button"
              onClick={() => setImportModalOpen(true)}
              className="min-h-[40px] px-4 rounded-xl bg-slate-100 hover:bg-slate-200 text-slate-800 text-xs font-semibold"
            >
              Import PokéGenie / Calcy IV CSV
            </button>
          </div>
          <p className="text-[11px] text-slate-400 pt-1">
            Analyze exported rosters &amp; battle matchups at{' '}
            <a
              href="https://silphscopepvp.com"
              target="_blank"
              rel="noopener noreferrer"
              data-testid="pvp-empty-silphscope-link"
              className="text-slate-500 underline decoration-slate-300 underline-offset-2 hover:text-blue-600 hover:decoration-blue-400 transition-colors"
            >
              silphscopepvp.com ↗
            </a>
          </p>
        </section>
      ) : (
        <div className="flex flex-col gap-4">
          {groupedSections.map((group) => (
            <section
              key={group.species}
              className="bg-white border border-slate-200 rounded-2xl overflow-hidden"
            >
              {groupBySpecies && (
                <div className="px-4 py-2.5 bg-slate-50 border-b border-slate-200 flex items-center justify-between text-xs font-bold text-slate-800">
                  <span>{group.species}</span>
                  <span className="font-mono text-slate-500 tabular-nums">
                    {group.items.length} entr{group.items.length === 1 ? 'y' : 'ies'}
                  </span>
                </div>
              )}

              <div className="divide-y divide-slate-100">
                {group.items.map((item) => {
                  const isChecked = selectedIds.has(item.id);
                  const leagueTag =
                    item.league === 'G' ? 'GL' : item.league === 'U' ? 'UL' : 'ML';
                  const leagueColor =
                    item.league === 'G'
                      ? 'text-blue-700'
                      : item.league === 'U'
                      ? 'text-amber-700'
                      : 'text-amber-600';
                  const flags: string[] = [];
                  if (item.isShadow) flags.push('Shadow');
                  if (item.isPurified) flags.push('Purified');
                  if (item.isLucky) flags.push('Lucky');
                  if (item.dualMoved) flags.push('2nd');
                  if (item.legacyMove) flags.push('Legacy');

                  return (
                    <div
                      key={item.id}
                      data-testid={`pvp-candidate-row-${item.id}`}
                      className={`px-4 py-3.5 flex flex-col sm:flex-row sm:items-center justify-between gap-3 transition-colors ${
                        isChecked ? 'bg-blue-50/40' : 'hover:bg-slate-50/70'
                      }`}
                    >
                      <div className="flex items-start gap-3 min-w-0">
                        <input
                          type="checkbox"
                          checked={isChecked}
                          onChange={() => toggleRowSelection(item.id)}
                          aria-label={`Select ${item.targetSpecies} ${leagueTag} #${item.rank}`}
                          className="mt-1 h-4 w-4 rounded border-slate-300 text-blue-600 focus:ring-blue-500 shrink-0"
                        />

                        <div className="flex flex-col gap-1 min-w-0">
                          <div className="flex flex-wrap items-baseline gap-x-2 gap-y-0.5 text-sm">
                            <span className={`font-mono font-bold ${leagueColor}`}>
                              {leagueTag}
                            </span>
                            <span className="font-bold text-slate-900">
                              {item.scannedSpecies.toLowerCase() === item.targetSpecies.toLowerCase()
                                ? item.targetSpecies
                                : `${item.scannedSpecies} → ${item.targetSpecies}`}
                            </span>
                            <span className="font-mono text-xs font-semibold text-slate-700 tabular-nums">
                              #{item.rank} ({item.statProductPct.toFixed(1)}%)
                            </span>
                          </div>

                          <div className="flex flex-wrap items-center gap-x-2 gap-y-0.5 text-xs text-slate-600 font-mono tabular-nums">
                            <span>
                              IVs {item.atkIv}/{item.defIv}/{item.staIv} ({item.ivPercent.toFixed(1)}%)
                            </span>
                            <span aria-hidden="true" className="text-slate-300">
                              ·
                            </span>
                            <span>
                              {item.currentCp ? `CP ${item.currentCp}` : 'CP —'}
                              {item.currentLevel ? ` L${item.currentLevel.toFixed(1)}` : ''} →{' '}
                              {item.targetCp} L{item.targetLevel.toFixed(1)}
                            </span>
                            {item.evolveCandyCost != null && (
                              <>
                                <span aria-hidden="true" className="text-slate-300">
                                  ·
                                </span>
                                <span>{item.evolveCandyCost} Candy</span>
                              </>
                            )}
                            {flags.length > 0 && (
                              <>
                                <span aria-hidden="true" className="text-slate-300">
                                  ·
                                </span>
                                <span className="font-sans font-medium text-slate-700">
                                  {flags.join(' · ')}
                                </span>
                              </>
                            )}
                            {item.sentToSilphScopeAtMs != null && (
                              <>
                                <span aria-hidden="true" className="text-slate-300">
                                  ·
                                </span>
                                <span className="font-sans text-emerald-700 font-semibold">
                                  Sent {formatRelativeTime(item.sentToSilphScopeAtMs)}
                                </span>
                              </>
                            )}
                          </div>
                        </div>
                      </div>

                      <div className="flex items-center justify-between sm:justify-end gap-3 pl-7 sm:pl-0 shrink-0">
                        <div className="text-left sm:text-right">
                          <code className="font-mono text-sm font-bold text-slate-900">
                            {item.pvpNickname}
                          </code>
                          <p className="text-[11px] text-slate-400">
                            {formatRelativeTime(item.updatedAtMs)} · {item.sourceDevice}
                          </p>
                        </div>

                        <button
                          type="button"
                          onClick={() => {
                            onDeleteCandidate(item.id);
                            setSelectedIds((prev) => {
                              const next = new Set(prev);
                              next.delete(item.id);
                              return next;
                            });
                          }}
                          aria-label={`Delete ${item.targetSpecies} ${leagueTag}`}
                          className="min-h-[40px] min-w-[40px] rounded-lg text-slate-400 hover:text-rose-600 hover:bg-rose-50 flex items-center justify-center transition-colors"
                        >
                          <Trash2 className="w-4 h-4" aria-hidden="true" />
                        </button>
                      </div>
                    </div>
                  );
                })}
              </div>
            </section>
          ))}
        </div>
      )}

      {/* PokéGenie / Calcy IV CSV Import Modal */}
      {importModalOpen && (
        <div
          role="dialog"
          aria-modal="true"
          aria-label="Import PokéGenie or Calcy IV CSV"
          data-testid="pvp-csv-import-modal"
          className="fixed inset-0 z-50 bg-slate-950/60 backdrop-blur-xs flex items-center justify-center p-4"
        >
          <div className="bg-white border border-slate-200 rounded-2xl max-w-2xl w-full p-5 sm:p-6 flex flex-col gap-4 max-h-[90vh] overflow-y-auto shadow-xl">
            <div className="flex items-center justify-between gap-3">
              <div>
                <h3 className="text-base font-bold text-slate-900">
                  Import PokéGenie / Calcy IV CSV
                </h3>
                <p className="text-xs text-slate-500 mt-0.5">
                  Auto-detects PokéGenie or Calcy IV headers, skips Little Cup (500 CP), evaluates
                  Great / Ultra / 94%+ Master ranks, and deduplicates cleanly.
                </p>
              </div>
              <button
                type="button"
                aria-label="Close CSV import"
                onClick={() => setImportModalOpen(false)}
                className="min-h-[38px] min-w-[38px] rounded-lg hover:bg-slate-100 flex items-center justify-center text-slate-500"
              >
                <X className="w-4 h-4" aria-hidden="true" />
              </button>
            </div>

            <div className="flex flex-wrap items-center justify-between gap-2">
              <div className="flex flex-wrap items-center gap-1.5">
                {(
                  [
                    ['pvp-marked', 'Marked for PvP use only'],
                    ['top-50', 'Top Rank ≤ 50'],
                    ['all-valid', 'All Valid'],
                  ] as const
                ).map(([mode, label]) => (
                  <button
                    key={mode}
                    type="button"
                    data-testid={`csv-filter-${mode}`}
                    onClick={() => setCsvFilterMode(mode)}
                    className={`min-h-[36px] px-3 rounded-lg text-xs font-semibold transition-colors ${
                      csvFilterMode === mode
                        ? 'bg-slate-900 text-white'
                        : 'bg-slate-100 text-slate-700 hover:bg-slate-200'
                    }`}
                  >
                    {label}
                  </button>
                ))}
              </div>

              <div>
                <input
                  ref={csvFileRef}
                  type="file"
                  accept=".csv,text/csv"
                  onChange={handleCsvFileUpload}
                  className="hidden"
                />
                <button
                  type="button"
                  onClick={() => csvFileRef.current?.click()}
                  className="min-h-[36px] px-3 rounded-lg bg-blue-50 hover:bg-blue-100 border border-blue-200 text-blue-800 text-xs font-semibold inline-flex items-center gap-1.5"
                >
                  <FolderSync className="w-3.5 h-3.5" aria-hidden="true" />
                  Choose .csv File
                </button>
              </div>
            </div>

            <label htmlFor="pvp-csv-paste-input" className="sr-only">
              Paste PokéGenie or Calcy IV CSV
            </label>
            <textarea
              id="pvp-csv-paste-input"
              data-testid="pvp-csv-textarea"
              rows={7}
              value={csvRawText}
              onChange={(e) => setCsvRawText(e.target.value)}
              placeholder="Paste PokéGenie or Calcy IV CSV contents here, or choose a .csv file above…"
              className="w-full rounded-xl border border-slate-300 bg-slate-50 p-3 font-mono text-xs text-slate-900 focus:outline-none focus:border-blue-600"
            />

            {csvImportPreview && (
              <div
                data-testid="pvp-csv-preview-summary"
                className="rounded-xl bg-slate-50 border border-slate-200 p-3.5 flex flex-col gap-2 text-xs"
              >
                <div className="flex flex-wrap items-center justify-between gap-2 font-semibold text-slate-800">
                  <span>
                    Detected: {csvImportPreview.format === 'calcyiv' ? 'Calcy IV' : 'PokéGenie'} ·{' '}
                    {csvImportPreview.candidates.length} candidate
                    {csvImportPreview.candidates.length === 1 ? '' : 's'} ready to import
                  </span>
                  <span className="font-mono text-slate-500">
                    Rows: {csvImportPreview.totalRows} · LC skipped:{' '}
                    {csvImportPreview.skippedLittleCup} · Filtered:{' '}
                    {csvImportPreview.skippedFilteredOut}
                  </span>
                </div>

                {csvImportPreview.candidates.length > 0 && (
                  <ul className="divide-y divide-slate-200 font-mono text-[11px] text-slate-700 max-h-36 overflow-y-auto">
                    {csvImportPreview.candidates.slice(0, 8).map((c) => (
                      <li key={c.id} className="py-1 flex items-center justify-between gap-2">
                        <span className="truncate">
                          {c.league === 'M' ? 'ML' : c.league} · {c.targetSpecies} #{c.rank} (
                          {c.atkIv}/{c.defIv}/{c.staIv})
                        </span>
                        <span className="font-bold text-slate-900 shrink-0">{c.pvpNickname}</span>
                      </li>
                    ))}
                  </ul>
                )}
              </div>
            )}

            <div className="flex items-center justify-end gap-2 pt-1">
              <button
                type="button"
                onClick={() => setImportModalOpen(false)}
                className="min-h-[42px] px-4 rounded-xl bg-slate-100 hover:bg-slate-200 text-slate-800 text-xs font-semibold"
              >
                Cancel
              </button>
              <button
                type="button"
                data-testid="pvp-csv-commit-btn"
                disabled={!csvImportPreview || csvImportPreview.candidates.length === 0}
                onClick={handleCommitImport}
                className="min-h-[42px] px-4 rounded-xl bg-blue-600 hover:bg-blue-700 disabled:opacity-50 text-white text-xs font-semibold"
              >
                Import {csvImportPreview?.candidates.length ?? 0} Candidates
              </button>
            </div>
          </div>
        </div>
      )}
    </div>
  );
}
