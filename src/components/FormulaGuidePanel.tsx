import React, { useEffect, useState } from 'react';
import { Check, Copy, Download, QrCode, Smartphone } from 'lucide-react';
import QRCode from 'qrcode';
import { usePWAInstall } from '../hooks/usePWAInstall';

function getRecommendedPhoneUrl(): string {
  if (typeof window === 'undefined') return '';
  const origin = window.location.origin;
  // In AI Studio preview, ais-dev-* requires editor session cookies; ais-pre-* is the public shared app URL
  if (origin.includes('://ais-dev-')) {
    return origin.replace('://ais-dev-', '://ais-pre-');
  }
  return origin;
}

export function FormulaGuidePanel() {
  const { isInstallable, isInstalled, isInIframe, install } = usePWAInstall();
  const [phoneUrl, setPhoneUrl] = useState<string>(getRecommendedPhoneUrl);
  const [qrDataUrl, setQrDataUrl] = useState<string>('');
  const [copiedUrl, setCopiedUrl] = useState(false);

  const isAiStudioDevPreview =
    typeof window !== 'undefined' && window.location.origin.includes('://ais-dev-');

  useEffect(() => {
    let active = true;
    const target = phoneUrl.trim() || window.location.origin;
    QRCode.toDataURL(target, {
      width: 200,
      margin: 1,
      color: { dark: '#0f172a', light: '#ffffff' },
    })
      .then((url) => {
        if (active) setQrDataUrl(url);
      })
      .catch(() => {
        if (active) setQrDataUrl('');
      });
    return () => {
      active = false;
    };
  }, [phoneUrl]);

  async function handleCopyUrl() {
    if (!phoneUrl) return;
    try {
      await navigator.clipboard.writeText(phoneUrl);
    } catch {
      const ta = document.createElement('textarea');
      ta.value = phoneUrl;
      ta.style.position = 'fixed';
      ta.style.opacity = '0';
      document.body.appendChild(ta);
      ta.select();
      document.execCommand('copy');
      document.body.removeChild(ta);
    }
    setCopiedUrl(true);
    window.setTimeout(() => setCopiedUrl(false), 1800);
  }

  return (
    <div className="flex flex-col gap-6">
      {/* Phone PWA Installation & Mobile Scanning Guide */}
      <section
        aria-label="Install PokeScale on Your Phone"
        className="bg-white border border-slate-200 rounded-2xl p-6 flex flex-col gap-6"
      >
        <div className="flex flex-col md:flex-row md:items-start justify-between gap-4">
          <div className="max-w-2xl">
            <div className="flex items-center gap-2">
              <Smartphone className="w-5 h-5 text-blue-600 shrink-0" aria-hidden="true" />
              <h2 className="text-lg font-bold text-slate-900">
                Install PokeScale on Your Phone (Offline-Ready PWA)
              </h2>
            </div>
            <p className="text-sm text-slate-600 mt-1 leading-relaxed">
              PokeScale is a standalone Progressive Web App. Once added to your home screen, it
              launches full-screen like a native utility and runs OCR + Showcase math 100% offline.
            </p>
          </div>

          {isInstallable && !isInIframe && !isInstalled && (
            <button
              type="button"
              onClick={() => void install()}
              className="inline-flex items-center gap-2 min-h-[44px] px-4 py-2.5 rounded-xl bg-blue-600 hover:bg-blue-700 text-sm font-semibold text-white transition-colors whitespace-nowrap shrink-0"
            >
              <Download className="w-4 h-4" aria-hidden="true" />
              Install App Now
            </button>
          )}
        </div>

        <div className="pt-2 border-t border-slate-100 grid grid-cols-1 lg:grid-cols-12 divide-y lg:divide-y-0 lg:divide-x divide-slate-200/80">
          {/* QR Code + Share Link Column */}
          <div className="lg:col-span-5 py-4 lg:py-1 lg:pr-6 flex flex-col justify-between gap-4">
            <div className="flex items-start gap-4">
              <div className="w-28 h-28 rounded-xl bg-slate-50 border border-slate-200 p-2 flex items-center justify-center shrink-0">
                {qrDataUrl ? (
                  <img
                    src={qrDataUrl}
                    alt="QR code to open PokeScale on your phone"
                    className="w-full h-full object-contain"
                  />
                ) : (
                  <QrCode className="w-10 h-10 text-slate-400" aria-hidden="true" />
                )}
              </div>
              <div className="min-w-0 flex-1">
                <p className="text-sm font-bold text-slate-900">1. Open Public Link on Phone</p>
                <p className="text-xs text-slate-600 mt-1 leading-relaxed">
                  {isAiStudioDevPreview
                    ? 'First click Share (top-right of AI Studio) to enable public access, then scan this QR code with your phone camera.'
                    : 'Scan this QR code with your phone camera or copy the URL below into Safari (iOS) or Chrome (Android).'}
                </p>
              </div>
            </div>

            <div className="flex flex-col gap-2">
              <label htmlFor="phone-install-url" className="text-xs font-semibold text-slate-700">
                Phone App URL
              </label>
              <div className="flex items-center gap-2">
                <input
                  id="phone-install-url"
                  type="url"
                  value={phoneUrl}
                  onChange={(e) => setPhoneUrl(e.target.value)}
                  className="flex-1 min-w-0 h-10 px-3 text-xs font-mono text-slate-800 bg-slate-50 border border-slate-300 rounded-lg focus:outline-none focus:bg-white focus:border-blue-600"
                />
                <button
                  type="button"
                  onClick={handleCopyUrl}
                  className="min-h-[40px] px-3.5 rounded-lg bg-slate-900 hover:bg-slate-800 text-white text-xs font-semibold inline-flex items-center gap-1.5 whitespace-nowrap shrink-0"
                >
                  {copiedUrl ? (
                    <>
                      <Check className="w-3.5 h-3.5 text-emerald-400" aria-hidden="true" />
                      Copied
                    </>
                  ) : (
                    <>
                      <Copy className="w-3.5 h-3.5" aria-hidden="true" />
                      Copy URL
                    </>
                  )}
                </button>
              </div>
            </div>
          </div>

          {/* iOS Safari + Android Chrome Platform Steps */}
          <div className="lg:col-span-7 py-4 lg:py-1 lg:pl-6 grid grid-cols-1 sm:grid-cols-2 gap-6">
            <div className="flex flex-col gap-2.5">
              <h3 className="text-sm font-bold text-slate-900">2A. iPhone / iPad (Safari)</h3>
              <ol className="text-xs text-slate-600 space-y-2 list-decimal list-inside leading-relaxed">
                <li>
                  Open the link above in <strong>Safari</strong> (iOS requires Safari for home
                  screen web apps).
                </li>
                <li>
                  Tap the <strong>Share</strong> button (square with upward arrow) in the bottom
                  bar.
                </li>
                <li>
                  Scroll down and tap <strong>Add to Home Screen</strong>, then tap{' '}
                  <strong>Add</strong>.
                </li>
              </ol>
            </div>

            <div className="flex flex-col gap-2.5">
              <h3 className="text-sm font-bold text-slate-900">2B. Android (Chrome)</h3>
              <ol className="text-xs text-slate-600 space-y-2 list-decimal list-inside leading-relaxed">
                <li>
                  Open the link above directly in <strong>Google Chrome</strong> (outside any
                  preview iframe).
                </li>
                <li>
                  Tap the blue <strong>Install App</strong> button inside PokeScale, or tap Chrome&apos;s{' '}
                  <strong>⋮</strong> menu and choose <strong>Add to Home screen / Install app</strong>.
                </li>
                <li>Launch PokeScale from your app drawer in full-screen standalone mode.</li>
              </ol>
            </div>
          </div>
        </div>

        {/* Honest OS Sandbox Explanation + 3 Real Ways to Scroll Through Pokémon GO */}
        <div className="pt-2 border-t border-slate-100 grid grid-cols-1 md:grid-cols-3 gap-6 text-xs text-slate-600">
          <div>
            <p className="text-sm font-bold text-slate-900">
              Why Web Apps Can&apos;t Silently Read Pokémon GO
            </p>
            <p className="mt-1 leading-relaxed">
              Native Android <span className="font-mono">.apk</span> apps like CalcyIV and PokéGenie
              use OS-level <span className="font-mono">MediaProjection</span> +{' '}
              <span className="font-mono">SYSTEM_ALERT_WINDOW</span> permissions. Mobile browsers
              (Android Chrome &amp; iOS Safari) block websites and PWAs from live-capturing other
              apps&apos; screens in the background for security.
            </p>
          </div>

          <div>
            <p className="text-sm font-bold text-slate-900">
              On Phone: Scroll &amp; Record + Floating PiP HUD
            </p>
            <p className="mt-1 leading-relaxed">
              Start your phone&apos;s built-in Screen Recorder, scroll through 10–30 Pokémon in
              Pokémon GO (Summary-only or Summary → Appraise), and load that single clip in{' '}
              <strong>Overlay &amp; Scroll</strong>. PokeScale queues every Pokémon in swipe order
              and pops out a <strong>Floating Picture-in-Picture HUD</strong> on top of Pokémon GO
              with Previous / Next controls!
            </p>
          </div>

          <div>
            <p className="text-sm font-bold text-slate-900">
              Android Pop-Up View &amp; Desktop Mirroring
            </p>
            <p className="mt-1 leading-relaxed">
              On Android, tap <strong>Compact View</strong> and put PokeScale in your phone&apos;s{' '}
              <strong>Open in pop-up view</strong> (floating window) or Split-Screen over Pokémon
              GO. Or mirror your phone to PC/Mac (<span className="font-mono">scrcpy</span> / Phone
              Link) to use <strong>Start Live Screen</strong> + interactive floating HUD in real
              time.
            </p>
          </div>
        </div>
      </section>

      {/* Formula Reference + Naming Breakdown */}
      <div className="grid grid-cols-1 lg:grid-cols-12 gap-6 items-start">
        <section className="lg:col-span-7 bg-white border border-slate-200 rounded-2xl p-6 flex flex-col gap-5">
          <div>
            <h2 className="text-lg font-bold text-slate-900">
              How PokéStop Showcase Scoring Works
            </h2>
            <p className="text-sm text-slate-600 mt-1 leading-relaxed">
              In Biggest-Pokémon Showcases, scores are weighted heavily toward height relative to
              the species Pokédex baseline and Game Master XXL ceiling, with secondary weight, IV,
              and flat XXL bonuses.
            </p>
          </div>

          <div className="divide-y divide-slate-100 text-sm">
            <div className="py-3.5 flex items-baseline justify-between gap-4">
              <div>
                <p className="font-semibold text-slate-900">Height Score (80% base weight)</p>
                <p className="text-xs text-slate-500 mt-0.5">
                  Scales against each species&apos; Game Master XXL ceiling{' '}
                  <span className="font-mono text-slate-700">k</span> (1.55×, 1.75×, or 2.00×
                  Pokédex height): <span className="font-mono text-slate-700">800 × (h / baseH) / k</span>.
                </p>
              </div>
              <span className="font-mono text-sm font-bold text-blue-700 tabular-nums shrink-0">
                0 – 800+
              </span>
            </div>

            <div className="py-3.5 flex items-baseline justify-between gap-4">
              <div>
                <p className="font-semibold text-slate-900">Weight Score (15% base weight)</p>
                <p className="text-xs text-slate-500 mt-0.5">
                  Scales against <span className="font-mono text-slate-700">k + 0.5</span> (2.05×,
                  2.25×, or 2.50× Pokédex weight):{' '}
                  <span className="font-mono text-slate-700">150 × (w / baseW) / (k + 0.5)</span>.
                </p>
              </div>
              <span className="font-mono text-sm font-bold text-sky-700 tabular-nums shrink-0">
                0 – 150+
              </span>
            </div>

            <div className="py-3.5 flex items-baseline justify-between gap-4">
              <div>
                <p className="font-semibold text-slate-900">Appraisal IV Score (5% base weight)</p>
                <p className="text-xs text-slate-500 mt-0.5">
                  Total Attack + Defense + HP out of 45, contributing up to 50 points for a 100% IV
                  Pokémon.
                </p>
              </div>
              <span className="font-mono text-sm font-bold text-emerald-700 tabular-nums shrink-0">
                0 – 50
              </span>
            </div>

            <div className="py-3.5 flex items-baseline justify-between gap-4">
              <div>
                <p className="font-semibold text-slate-900">XXL Classification Bonus</p>
                <p className="text-xs text-slate-500 mt-0.5">
                  Awarded automatically to any Pokémon carrying the XXL tag, creating a decisive
                  gap over XL entries.
                </p>
              </div>
              <span className="font-mono text-sm font-bold text-amber-700 tabular-nums shrink-0">
                +178
              </span>
            </div>
          </div>
        </section>

        <aside className="lg:col-span-5 bg-white border border-slate-200 rounded-2xl p-6 flex flex-col gap-5">
          <div>
            <h3 className="text-base font-bold text-slate-900">
              Why Use the <span className="font-mono">X####Name</span> Convention?
            </h3>
            <p className="text-sm text-slate-600 mt-1 leading-relaxed">
              Pokémon GO limits nicknames to <strong>12 characters</strong>. Leading with a size
              symbol and a 0-padded 4-digit score lets you search{' '}
              <span className="font-mono text-xs">X</span> and sort alphabetically to instantly
              spot your highest-scoring contenders.
            </p>
          </div>

          <div className="divide-y divide-slate-100 text-xs">
            <div className="py-2.5 flex items-center justify-between gap-3">
              <span className="text-slate-600">Standard XXL range</span>
              <span className="font-mono font-semibold text-slate-900 tabular-nums">
                900 – 1,178
              </span>
            </div>
            <div className="py-2.5 flex items-center justify-between gap-3">
              <span className="text-slate-600">Typical XXL contender</span>
              <span className="font-mono font-semibold text-slate-900 tabular-nums">
                ~1,000 ± 100
              </span>
            </div>
            <div className="py-2.5 flex items-center justify-between gap-3">
              <span className="text-slate-600">Rare size outliers</span>
              <span className="font-mono font-semibold text-amber-700 tabular-nums">
                1,180 – 9,999+
              </span>
            </div>
            <div className="py-2.5 flex items-center justify-between gap-3">
              <span className="text-slate-600">Default character split</span>
              <span className="font-mono font-semibold text-slate-900 tabular-nums">
                1 + 4 + 7 = 12
              </span>
            </div>
          </div>
        </aside>
      </div>
    </div>
  );
}
