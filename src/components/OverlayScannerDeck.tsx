import React, { useState } from 'react';
import { createPortal } from 'react-dom';
import {
  Check,
  ChevronLeft,
  ChevronRight,
  Copy,
  ExternalLink,
  Film,
  Layers,
  Minimize2,
  MonitorPlay,
  PlusCircle,
  Sparkles,
  Square,
  Trash2,
  X,
} from 'lucide-react';
import { useFloatingOverlayHud, type HudDisplayData } from '../hooks/useFloatingOverlayHud';
import type { NamingConfig } from '../types/showcase';
import type { ScrollQueueEntry } from '../utils/scanLinker';
import { formatShowcaseNickname, shouldShowShowcaseScore } from '../utils/showcase';

interface OverlayScannerDeckProps {
  scrollQueue: ScrollQueueEntry[];
  activeQueueIndex: number;
  onSelectQueueIndex: (index: number) => void;
  onClearQueue: () => void;
  onSaveQueueToBox: () => void;
  namingConfig: NamingConfig;
  currentHudData: HudDisplayData;
  isLiveStreaming: boolean;
  liveStatusText: string;
  isScanning: boolean;
  onStartLiveStream: () => Promise<void>;
  onStopLiveStream: () => void;
  onPickScrollMedia: () => void;
  onRunDemoScroll: () => Promise<void>;
  onEnterCompactView: () => void;
  onOpenApkStudio: () => void;
}

async function copyTextWithFallback(text: string, targetWin: Window = window): Promise<void> {
  try {
    await targetWin.navigator.clipboard.writeText(text);
  } catch {
    const doc = targetWin.document;
    const ta = doc.createElement('textarea');
    ta.value = text;
    ta.style.position = 'fixed';
    ta.style.opacity = '0';
    doc.body.appendChild(ta);
    ta.select();
    doc.execCommand('copy');
    doc.body.removeChild(ta);
  }
}

export function OverlayScannerDeck({
  scrollQueue,
  activeQueueIndex,
  onSelectQueueIndex,
  onClearQueue,
  onSaveQueueToBox,
  namingConfig,
  currentHudData,
  isLiveStreaming,
  liveStatusText,
  isScanning,
  onStartLiveStream,
  onStopLiveStream,
  onPickScrollMedia,
  onRunDemoScroll,
  onEnterCompactView,
  onOpenApkStudio,
}: OverlayScannerDeckProps) {
  const [copiedId, setCopiedId] = useState<string | null>(null);
  const [savedBatchConfirm, setSavedBatchConfirm] = useState(false);

  const supportsDisplayMedia =
    typeof navigator !== 'undefined' &&
    Boolean(navigator.mediaDevices) &&
    typeof navigator.mediaDevices.getDisplayMedia === 'function';

  const handlePrevQueue = () => {
    if (scrollQueue.length === 0) return;
    const nextIdx = activeQueueIndex > 0 ? activeQueueIndex - 1 : scrollQueue.length - 1;
    onSelectQueueIndex(nextIdx);
  };

  const handleNextQueue = () => {
    if (scrollQueue.length === 0) return;
    const nextIdx = activeQueueIndex < scrollQueue.length - 1 ? activeQueueIndex + 1 : 0;
    onSelectQueueIndex(nextIdx);
  };

  const {
    overlayType,
    docPipWindow,
    overlayNotice,
    openOverlay,
    closeOverlay,
  } = useFloatingOverlayHud({
    hudData: currentHudData,
    onPrevQueue: handlePrevQueue,
    onNextQueue: handleNextQueue,
  });

  async function handleCopyEntry(
    entry: ScrollQueueEntry,
    idx: number,
    advanceAfterCopy: boolean,
    targetWin: Window = window
  ) {
    const nick = formatShowcaseNickname(
      entry.input.speciesName,
      entry.input.sizeClass,
      entry.score.totalScore,
      namingConfig,
      entry.ivStatus === 'linked'
        ? {
            ivAttack: entry.input.ivAttack,
            ivDefense: entry.input.ivDefense,
            ivHp: entry.input.ivHp,
          }
        : null,
      {
        dualMoved: Boolean(entry.input.dualMoved),
        legacyMove: Boolean(entry.input.legacyMove),
        isShadow: Boolean(entry.input.isShadow) && !entry.input.isPurified,
        isPurified: Boolean(entry.input.isPurified),
      }
    ).text;
    if (!nick) return;
    await copyTextWithFallback(nick, targetWin);
    setCopiedId(entry.id);
    window.setTimeout(() => setCopiedId((prev) => (prev === entry.id ? null : prev)), 1500);
    if (advanceAfterCopy && idx < scrollQueue.length - 1) {
      onSelectQueueIndex(idx + 1);
    } else {
      onSelectQueueIndex(idx);
    }
  }

  async function handleCopyHudCurrent(targetWin: Window = window) {
    if (!currentHudData.nickname) return;
    await copyTextWithFallback(currentHudData.nickname, targetWin);
    setCopiedId('hud-active');
    window.setTimeout(() => setCopiedId((prev) => (prev === 'hud-active' ? null : prev)), 1500);
    if (scrollQueue.length > 1 && activeQueueIndex < scrollQueue.length - 1) {
      onSelectQueueIndex(activeQueueIndex + 1);
    }
  }

  const renderInteractiveHudCard = (targetWin: Window, isEmbeddedDock: boolean) => (
    <div
      data-testid="floating-overlay-hud"
      className={
        isEmbeddedDock
          ? 'fixed bottom-18 md:bottom-5 right-4 z-50 w-[340px] max-w-[calc(100vw-2rem)] rounded-2xl bg-slate-950 text-white border border-slate-800 shadow-2xl p-4 flex flex-col gap-3'
          : 'w-full h-screen bg-slate-950 text-white p-4 flex flex-col justify-between gap-2.5 select-none'
      }
    >
      <div className="flex items-center justify-between gap-2 text-xs text-slate-400">
        <span className="font-semibold text-slate-200 truncate">
          PokeScale HUD · {currentHudData.queuePositionLabel}
        </span>
        <div className="flex items-center gap-2 shrink-0">
          <span className="font-mono text-[11px] text-sky-400">{currentHudData.linkBadge}</span>
          {isEmbeddedDock && (
            <button
              type="button"
              onClick={closeOverlay}
              aria-label="Close floating HUD preview"
              className="p-1 rounded-md text-slate-400 hover:text-white hover:bg-slate-800"
            >
              <X className="w-3.5 h-3.5" aria-hidden="true" />
            </button>
          )}
        </div>
      </div>

      <div className="flex items-baseline justify-between gap-3">
        <code className="font-mono text-2xl font-bold tracking-wider text-white truncate">
          {currentHudData.nickname || '—'}
        </code>
        {currentHudData.showScore && (
          <span className="font-mono text-lg font-bold text-amber-400 tabular-nums shrink-0">
            {currentHudData.totalScore.toLocaleString()} pts
          </span>
        )}
      </div>

      <div className="text-xs text-slate-300 font-mono tabular-nums truncate">
        {currentHudData.speciesName} ({currentHudData.sizeClass}) ·{' '}
        {currentHudData.heightM.toFixed(2)} m · {currentHudData.weightKg.toFixed(2)} kg ·{' '}
        {currentHudData.ivLabel}
      </div>

      <div className="flex items-center gap-2 pt-1">
        <button
          type="button"
          onClick={handlePrevQueue}
          disabled={scrollQueue.length <= 1}
          aria-label="Previous scrolled Pokémon"
          className="min-h-[40px] min-w-[40px] rounded-xl bg-slate-800 hover:bg-slate-700 disabled:opacity-40 flex items-center justify-center text-slate-200 transition-colors shrink-0"
        >
          <ChevronLeft className="w-4 h-4" aria-hidden="true" />
        </button>

        <button
          type="button"
          onClick={() => void handleCopyHudCurrent(targetWin)}
          className="flex-1 min-h-[40px] px-3 rounded-xl bg-blue-600 hover:bg-blue-500 text-xs font-semibold text-white inline-flex items-center justify-center gap-1.5 transition-colors whitespace-nowrap"
        >
          {copiedId === 'hud-active' ? (
            <>
              <Check className="w-3.5 h-3.5" aria-hidden="true" />
              Copied {scrollQueue.length > 1 ? '· Next' : ''}
            </>
          ) : (
            <>
              <Copy className="w-3.5 h-3.5" aria-hidden="true" />
              Copy{scrollQueue.length > 1 ? ' & Next' : ' Nickname'}
            </>
          )}
        </button>

        <button
          type="button"
          onClick={handleNextQueue}
          disabled={scrollQueue.length <= 1}
          aria-label="Next scrolled Pokémon"
          className="min-h-[40px] min-w-[40px] rounded-xl bg-slate-800 hover:bg-slate-700 disabled:opacity-40 flex items-center justify-center text-slate-200 transition-colors shrink-0"
        >
          <ChevronRight className="w-4 h-4" aria-hidden="true" />
        </button>
      </div>
    </div>
  );

  return (
    <div className="flex flex-col gap-4">
      {/* Primary Overlay & Scroll Control Surface */}
      <div className="rounded-xl bg-slate-50/90 p-4 flex flex-col gap-4">
        {supportsDisplayMedia ? (
          <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-3">
            <div className="min-w-0">
              <p className="text-sm font-bold text-slate-900">
                {isLiveStreaming
                  ? 'Real-Time Screen Stream Active'
                  : 'Real-Time Overlay Scanner & Multi-Pokémon Scroll'}
              </p>
              <p className="text-xs text-slate-600 mt-0.5 leading-relaxed">{liveStatusText}</p>
            </div>

            <div className="flex flex-wrap items-center gap-2 shrink-0">
              {isLiveStreaming ? (
                <button
                  type="button"
                  onClick={onStopLiveStream}
                  className="inline-flex items-center gap-1.5 min-h-[42px] px-3.5 py-2 rounded-xl bg-rose-600 hover:bg-rose-700 text-xs font-semibold text-white transition-colors whitespace-nowrap"
                >
                  <Square className="w-3.5 h-3.5" aria-hidden="true" />
                  Stop Live Stream
                </button>
              ) : (
                <button
                  type="button"
                  onClick={async () => {
                    await onStartLiveStream();
                  }}
                  className="inline-flex items-center gap-1.5 min-h-[42px] px-3.5 py-2 rounded-xl bg-blue-600 hover:bg-blue-700 text-xs font-semibold text-white transition-colors whitespace-nowrap"
                >
                  <MonitorPlay className="w-4 h-4" aria-hidden="true" />
                  Start Live Screen
                </button>
              )}

              <button
                type="button"
                onClick={() => {
                  if (overlayType !== 'none') {
                    closeOverlay();
                  } else {
                    void openOverlay();
                  }
                }}
                className="inline-flex items-center gap-1.5 min-h-[42px] px-3.5 py-2 rounded-xl bg-slate-900 hover:bg-slate-800 text-xs font-semibold text-white transition-colors whitespace-nowrap"
              >
                <ExternalLink className="w-3.5 h-3.5" aria-hidden="true" />
                {overlayType !== 'none' ? 'Close Floating HUD' : 'Pop Out Floating HUD'}
              </button>
            </div>
          </div>
        ) : (
          <div className="flex flex-col gap-3">
            <div>
              <p className="text-sm font-bold text-slate-900">
                Scrolling Through Pokémon GO on Phone (Android &amp; iOS)
              </p>
              <p className="text-xs text-slate-600 mt-1 leading-relaxed">
                Android Chrome and iOS Safari block web apps from reading another app&apos;s live
                screen in the background (Android&apos;s <span className="font-mono">MediaProjection</span>{' '}
                is limited to native <span className="font-mono">.apk</span> apps like CalcyIV). Use{' '}
                <strong>Scroll &amp; Screen-Record</strong> to swipe through all your Pokémon in one
                pass, then pop out the <strong>Floating PiP HUD</strong> on top of Pokémon GO to
                rename them in order:
              </p>
            </div>

            <div className="flex flex-wrap items-center gap-2">
              <button
                type="button"
                disabled={isScanning}
                onClick={onPickScrollMedia}
                className="inline-flex items-center gap-1.5 min-h-[44px] px-4 py-2 rounded-xl bg-blue-600 hover:bg-blue-700 text-xs font-semibold text-white transition-colors whitespace-nowrap disabled:opacity-50"
              >
                <Film className="w-4 h-4" aria-hidden="true" />
                Scan Scroll Video / Batch
              </button>

              <button
                type="button"
                onClick={() => {
                  if (overlayType !== 'none') {
                    closeOverlay();
                  } else {
                    void openOverlay();
                  }
                }}
                className="inline-flex items-center gap-1.5 min-h-[44px] px-4 py-2 rounded-xl bg-slate-900 hover:bg-slate-800 text-xs font-semibold text-white transition-colors whitespace-nowrap"
              >
                <ExternalLink className="w-3.5 h-3.5" aria-hidden="true" />
                {overlayType !== 'none' ? 'Close Floating HUD' : 'Float HUD Over Pokémon GO'}
              </button>
            </div>
          </div>
        )}

        {/* Secondary Utility Actions: Upload Scroll Video (on desktop too), Compact Pop-Up Mode, Demo Scroll */}
        <div className="pt-3 border-t border-slate-200/70 flex flex-wrap items-center justify-between gap-2">
          <div className="flex flex-wrap items-center gap-2">
            {supportsDisplayMedia && (
              <button
                type="button"
                disabled={isScanning}
                onClick={onPickScrollMedia}
                className="inline-flex items-center gap-1.5 min-h-[36px] px-3 py-1.5 rounded-lg bg-white hover:bg-slate-100 border border-slate-200 text-xs font-semibold text-slate-700 transition-colors whitespace-nowrap disabled:opacity-50"
              >
                <Film className="w-3.5 h-3.5 text-blue-600" aria-hidden="true" />
                Scan Scroll Video
              </button>
            )}

            <button
              type="button"
              onClick={onEnterCompactView}
              className="inline-flex items-center gap-1.5 min-h-[36px] px-3 py-1.5 rounded-lg bg-white hover:bg-slate-100 border border-slate-200 text-xs font-semibold text-slate-700 transition-colors whitespace-nowrap"
            >
              <Minimize2 className="w-3.5 h-3.5 text-slate-600" aria-hidden="true" />
              Compact View (Split-Screen / Pop-Up)
            </button>

            <button
              type="button"
              onClick={onOpenApkStudio}
              className="inline-flex items-center gap-1.5 min-h-[36px] px-3 py-1.5 rounded-lg bg-slate-900 hover:bg-slate-800 text-xs font-semibold text-white transition-colors whitespace-nowrap"
            >
              Real-Time Android APK
            </button>
          </div>

          <button
            type="button"
            disabled={isScanning}
            onClick={() => void onRunDemoScroll()}
            className="inline-flex items-center gap-1.5 min-h-[36px] px-3 py-1.5 rounded-lg bg-blue-50 hover:bg-blue-100 text-xs font-semibold text-blue-700 transition-colors whitespace-nowrap disabled:opacity-50"
          >
            <Sparkles className="w-3.5 h-3.5" aria-hidden="true" />
            Demo Scroll (3 Pokémon)
          </button>
        </div>

        {overlayNotice && (
          <p className="text-xs text-slate-600 bg-white rounded-lg px-3 py-2 leading-relaxed">
            {overlayNotice}
          </p>
        )}
      </div>

      {/* Scanned Multi-Pokémon Scroll Queue */}
      <div
        data-testid="scroll-session-queue"
        className="pt-2 border-t border-slate-100 divide-y divide-slate-100"
      >
        <div className="px-4 py-3 flex flex-wrap items-center justify-between gap-2">
          <div className="flex items-center gap-2">
            <Layers className="w-4 h-4 text-blue-600 shrink-0" aria-hidden="true" />
            <span className="text-xs font-bold text-slate-900">
              Scrolled Pokémon Queue ({scrollQueue.length})
            </span>
          </div>

          {scrollQueue.length > 0 && (
            <div className="flex items-center gap-2">
              <button
                type="button"
                onClick={() => {
                  onSaveQueueToBox();
                  setSavedBatchConfirm(true);
                  window.setTimeout(() => setSavedBatchConfirm(false), 1800);
                }}
                className="inline-flex items-center gap-1 min-h-[32px] px-2.5 py-1 rounded-lg bg-slate-900 hover:bg-slate-800 text-[11px] font-semibold text-white transition-colors whitespace-nowrap"
              >
                {savedBatchConfirm ? (
                  <>
                    <Check className="w-3 h-3 text-emerald-400" aria-hidden="true" />
                    Saved to Box
                  </>
                ) : (
                  <>
                    <PlusCircle className="w-3 h-3" aria-hidden="true" />
                    Save All ({scrollQueue.length}) to Box
                  </>
                )}
              </button>

              <button
                type="button"
                onClick={onClearQueue}
                aria-label="Clear scrolled Pokémon queue"
                className="inline-flex items-center gap-1 min-h-[32px] px-2 py-1 rounded-lg text-[11px] font-medium text-slate-500 hover:text-rose-600 hover:bg-rose-50 transition-colors whitespace-nowrap"
              >
                <Trash2 className="w-3 h-3" aria-hidden="true" />
                Clear
              </button>
            </div>
          )}
        </div>

        {scrollQueue.length === 0 ? (
          <div className="px-4 py-5 text-xs text-slate-500 leading-relaxed">
            No Pokémon in the current scroll pass yet. Start a live screen stream, upload a
            screen-recording clip of you swiping through Pokémon GO (Summary-only or Summary →
            Appraise), or click <strong>Demo Scroll (3 Pokémon)</strong> to see them queue up in
            swipe order.
          </div>
        ) : (
          <ul className="divide-y divide-slate-100 max-h-64 overflow-y-auto">
            {scrollQueue.map((entry, idx) => {
              const formatted = formatShowcaseNickname(
                entry.input.speciesName,
                entry.input.sizeClass,
                entry.score.totalScore,
                namingConfig,
                entry.ivStatus === 'linked'
                  ? {
                      ivAttack: entry.input.ivAttack,
                      ivDefense: entry.input.ivDefense,
                      ivHp: entry.input.ivHp,
                    }
                  : null,
                {
                  dualMoved: Boolean(entry.input.dualMoved),
                  legacyMove: Boolean(entry.input.legacyMove),
                  isShadow: Boolean(entry.input.isShadow) && !entry.input.isPurified,
                  isPurified: Boolean(entry.input.isPurified),
                }
              );
              const active = idx === activeQueueIndex;
              const copied = copiedId === entry.id;

              return (
                <li
                  key={entry.id}
                  className={`px-4 py-2.5 flex items-center justify-between gap-3 transition-colors ${
                    active ? 'bg-blue-50/60' : 'hover:bg-slate-50'
                  }`}
                >
                  <button
                    type="button"
                    onClick={() => onSelectQueueIndex(idx)}
                    className="min-w-0 flex-1 text-left flex items-center gap-3 min-h-[40px]"
                  >
                    <span className="font-mono text-xs font-bold text-slate-400 tabular-nums shrink-0">
                      #{idx + 1}
                    </span>
                    <div className="min-w-0">
                      <div className="flex items-baseline gap-2">
                        <code className="font-mono text-sm font-bold text-slate-900 truncate">
                          {formatted.text}
                        </code>
                        {shouldShowShowcaseScore(entry.input.sizeClass, false) && (
                          <span className="font-mono text-xs font-semibold text-blue-700 tabular-nums shrink-0">
                            {entry.score.totalScore.toLocaleString()} pts
                          </span>
                        )}
                      </div>
                      <p className="text-[11px] text-slate-500 font-mono tabular-nums truncate">
                        {entry.input.speciesName} ({entry.input.sizeClass}) · {entry.input.height.toFixed(2)}m ·{' '}
                        {entry.input.weight.toFixed(2)}kg ·{' '}
                        {entry.ivStatus === 'linked'
                          ? `IVs ${entry.input.ivAttack}/${entry.input.ivDefense}/${entry.input.ivHp} (Linked)`
                          : shouldShowShowcaseScore(entry.input.sizeClass, false)
                          ? `Est. IVs (${entry.score.totalScore - entry.score.ivPoints}–${
                              entry.score.totalScore - entry.score.ivPoints + 50
                            })`
                          : 'Est. IVs'}
                      </p>
                    </div>
                  </button>

                  <button
                    type="button"
                    onClick={() => void handleCopyEntry(entry, idx, true)}
                    className="min-h-[38px] px-3 rounded-lg bg-white hover:bg-slate-900 hover:text-white border border-slate-200 text-xs font-semibold text-slate-800 inline-flex items-center gap-1.5 transition-colors whitespace-nowrap shrink-0"
                  >
                    {copied ? (
                      <>
                        <Check className="w-3.5 h-3.5 text-emerald-600" aria-hidden="true" />
                        Copied
                      </>
                    ) : (
                      <>
                        <Copy className="w-3.5 h-3.5" aria-hidden="true" />
                        Copy{idx < scrollQueue.length - 1 ? ' & Next' : ''}
                      </>
                    )}
                  </button>
                </li>
              );
            })}
          </ul>
        )}
      </div>

      {/* Render Document Picture-in-Picture Portal when active */}
      {overlayType === 'doc-pip' &&
        docPipWindow &&
        createPortal(renderInteractiveHudCard(docPipWindow, false), docPipWindow.document.body)}

      {/* Render In-Page Floating HUD Preview Dock when inside preview iframe */}
      {overlayType === 'in-page-dock' && renderInteractiveHudCard(window, true)}
    </div>
  );
}
