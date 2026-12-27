import React, { useState } from 'react';
import {
  ChevronDown,
  ChevronUp,
  ExternalLink,
  Smartphone,
  X,
} from 'lucide-react';
import { usePWAInstall } from '../hooks/usePWAInstall';

export const ANDROID_BETA_GOOGLE_GROUP_URL = 'https://groups.google.com/g/pokescale-testers';
export const ANDROID_BETA_PLAY_STORE_URL =
  'https://play.google.com/apps/testing/app.pokescale.scanner';
export const ANDROID_BETA_BANNER_DISMISSED_KEY = 'pokescale.androidBetaBannerDismissed.v1';

interface AndroidClosedBetaBannerProps {
  variant?: 'banner' | 'card';
  initialDismissed?: boolean;
  initialCollapsed?: boolean;
}

function readDismissedFlag(): boolean {
  try {
    return localStorage.getItem(ANDROID_BETA_BANNER_DISMISSED_KEY) === '1';
  } catch {
    return false;
  }
}

function writeDismissedFlag(): void {
  try {
    localStorage.setItem(ANDROID_BETA_BANNER_DISMISSED_KEY, '1');
  } catch {
    // Ignore storage quota / privacy mode errors
  }
}

export function AndroidClosedBetaBanner({
  variant = 'banner',
  initialDismissed,
  initialCollapsed,
}: AndroidClosedBetaBannerProps) {
  const { isIOS } = usePWAInstall();
  const isInsideNativeApk =
    typeof window !== 'undefined' && Boolean(window.PokeScaleAndroid?.isNativeApk?.());

  const [dismissed, setDismissed] = useState<boolean>(() =>
    variant === 'banner' ? (initialDismissed ?? readDismissedFlag()) : false
  );
  const [userExpanded, setUserExpanded] = useState<boolean | null>(
    initialCollapsed === undefined ? null : !initialCollapsed
  );

  if (isInsideNativeApk || (variant === 'banner' && dismissed)) {
    return null;
  }

  // Keep iOS mobile/PWA viewports uncrowded by defaulting to a slim 1-line expandable bar.
  const isCollapsed = variant === 'banner' && (userExpanded === null ? isIOS : !userExpanded);

  function handleDismiss() {
    writeDismissedFlag();
    setDismissed(true);
  }

  if (isCollapsed) {
    return (
      <section
        aria-label="Android Closed Beta (Google Play)"
        data-testid="android-closed-beta-banner"
        className="bg-white border border-slate-200 rounded-xl px-3.5 py-2 flex items-center justify-between gap-2 shadow-2xs"
      >
        <button
          type="button"
          onClick={() => setUserExpanded(true)}
          aria-expanded={false}
          data-testid="android-closed-beta-toggle"
          className="flex-1 min-w-0 min-h-[36px] flex items-center gap-2 text-left"
        >
          <span className="w-6 h-6 rounded-lg bg-emerald-50 text-emerald-700 inline-flex items-center justify-center shrink-0">
            <Smartphone className="w-3.5 h-3.5" aria-hidden="true" />
          </span>
          <span className="text-xs font-semibold text-slate-900 truncate">
            Android Closed Beta (Google Play)
          </span>
          <span className="hidden sm:inline text-[11px] text-slate-500 whitespace-nowrap shrink-0">
            · Free, ad-free &amp; offline
          </span>
          <span className="ml-auto inline-flex items-center gap-0.5 text-[11px] font-semibold text-blue-600 whitespace-nowrap shrink-0">
            Steps
            <ChevronDown className="w-3.5 h-3.5" aria-hidden="true" />
          </span>
        </button>
        <button
          type="button"
          onClick={handleDismiss}
          data-testid="dismiss-android-beta-banner"
          aria-label="Dismiss Android Closed Beta banner"
          className="min-w-[36px] min-h-[36px] -mr-1 rounded-lg text-slate-400 hover:text-slate-700 hover:bg-slate-100 inline-flex items-center justify-center transition-colors shrink-0"
        >
          <X className="w-4 h-4" aria-hidden="true" />
        </button>
      </section>
    );
  }

  return (
    <section
      aria-label="Android Closed Beta (Google Play)"
      data-testid={
        variant === 'card' ? 'android-closed-beta-card' : 'android-closed-beta-banner'
      }
      className={`bg-white border rounded-2xl p-3.5 sm:p-4 flex flex-col gap-3 shadow-2xs ${
        variant === 'card' ? 'border-emerald-200' : 'border-slate-200'
      }`}
    >
      {/* Compact Header Row */}
      <div className="flex items-start sm:items-center justify-between gap-2">
        <div className="flex flex-wrap items-center gap-2 min-w-0">
          <span className="w-7 h-7 rounded-lg bg-emerald-50 text-emerald-700 inline-flex items-center justify-center shrink-0">
            <Smartphone className="w-4 h-4" aria-hidden="true" />
          </span>
          <h2 className="text-sm font-bold text-slate-900 leading-tight">
            Android Closed Beta (Google Play)
          </h2>
          <span className="inline-flex items-center px-2 py-0.5 rounded-full bg-emerald-50 text-emerald-700 text-[11px] font-semibold whitespace-nowrap">
            100% Free · Ad-Free · Offline
          </span>
        </div>

        {variant === 'banner' && (
          <div className="flex items-center gap-0.5 shrink-0 -my-1 -mr-1">
            {isIOS && (
              <button
                type="button"
                onClick={() => setUserExpanded(false)}
                aria-expanded={true}
                aria-label="Collapse Android Closed Beta banner"
                data-testid="android-closed-beta-toggle"
                className="min-w-[36px] min-h-[36px] rounded-lg text-slate-400 hover:text-slate-700 hover:bg-slate-100 inline-flex items-center justify-center transition-colors"
              >
                <ChevronUp className="w-4 h-4" aria-hidden="true" />
              </button>
            )}
            <button
              type="button"
              onClick={handleDismiss}
              data-testid="dismiss-android-beta-banner"
              aria-label="Dismiss Android Closed Beta banner"
              className="min-w-[36px] min-h-[36px] rounded-lg text-slate-400 hover:text-slate-700 hover:bg-slate-100 inline-flex items-center justify-center transition-colors"
            >
              <X className="w-4 h-4" aria-hidden="true" />
            </button>
          </div>
        )}
      </div>

      {/* 2-Step Action Buttons */}
      <div className="grid grid-cols-1 sm:grid-cols-2 gap-2.5">
        <a
          href={ANDROID_BETA_GOOGLE_GROUP_URL}
          target="_blank"
          rel="noopener noreferrer"
          data-testid="beta-step-1-group-link"
          className="group min-h-[48px] px-3.5 py-2.5 rounded-xl bg-slate-900 hover:bg-slate-800 text-white flex items-center gap-3 transition-colors"
        >
          <span className="w-6 h-6 rounded-full bg-white/15 text-xs font-bold inline-flex items-center justify-center shrink-0 tabular-nums">
            1
          </span>
          <span className="min-w-0 flex-1">
            <span className="block text-xs font-bold leading-tight">
              Join Open Tester Google Group
            </span>
            <span className="block text-[11px] text-slate-300 leading-tight mt-0.5">
              Member emails hidden
            </span>
          </span>
          <ExternalLink
            className="w-3.5 h-3.5 text-slate-300 group-hover:text-white shrink-0"
            aria-hidden="true"
          />
        </a>

        <a
          href={ANDROID_BETA_PLAY_STORE_URL}
          target="_blank"
          rel="noopener noreferrer"
          data-testid="beta-step-2-play-link"
          className="group min-h-[48px] px-3.5 py-2.5 rounded-xl bg-emerald-600 hover:bg-emerald-700 text-white flex items-center gap-3 transition-colors"
        >
          <span className="w-6 h-6 rounded-full bg-white/20 text-xs font-bold inline-flex items-center justify-center shrink-0 tabular-nums">
            2
          </span>
          <span className="min-w-0 flex-1">
            <span className="block text-xs font-bold leading-tight">
              Opt In &amp; Install on Google Play
            </span>
            <span className="block text-[11px] text-emerald-100 leading-tight mt-0.5">
              app.pokescale.scanner
            </span>
          </span>
          <ExternalLink
            className="w-3.5 h-3.5 text-emerald-100 group-hover:text-white shrink-0"
            aria-hidden="true"
          />
        </a>
      </div>

      {/* 1-Line Reminder */}
      <p className="text-[11px] sm:text-xs text-slate-600 leading-snug">
        Use the same Gmail active in Google Play Store — PokeScale is 100% free, ad-free, and
        offline.
      </p>
    </section>
  );
}
