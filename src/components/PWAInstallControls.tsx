import React from 'react';
import { CheckCircle2, Download, Smartphone, WifiOff } from 'lucide-react';
import { useOnlineStatus, usePWAInstall } from '../hooks/usePWAInstall';

interface PWAInstallButtonProps {
  isOnGuideTab?: boolean;
  onOpenPhoneGuide: () => void;
}

export function PWAInstallButton({ isOnGuideTab, onOpenPhoneGuide }: PWAInstallButtonProps) {
  const { isInstallable, isInstalled, isIOS, isInIframe, install } = usePWAInstall();

  if (isInstalled) {
    return (
      <span className="inline-flex items-center gap-1.5 text-xs font-medium text-emerald-700 whitespace-nowrap shrink-0">
        <CheckCircle2 className="w-4 h-4 shrink-0" aria-hidden="true" />
        Installed on Device
      </span>
    );
  }

  if (isInstallable && !isInIframe) {
    return (
      <button
        type="button"
        onClick={() => void install()}
        className="inline-flex items-center gap-2 min-h-[40px] px-3.5 py-2 rounded-xl bg-blue-600 hover:bg-blue-700 text-xs font-semibold text-white transition-colors whitespace-nowrap shrink-0"
      >
        <Download className="w-4 h-4 shrink-0" aria-hidden="true" />
        Install App
      </button>
    );
  }

  if (isOnGuideTab) {
    return null;
  }

  return (
    <button
      type="button"
      onClick={onOpenPhoneGuide}
      className="inline-flex items-center gap-2 min-h-[40px] px-3.5 py-2 rounded-xl bg-white hover:bg-slate-50 border border-slate-300 text-xs font-semibold text-slate-800 transition-colors whitespace-nowrap shrink-0"
    >
      <Smartphone className="w-4 h-4 text-blue-600 shrink-0" aria-hidden="true" />
      {isIOS ? 'Install on iPhone' : 'Install on Phone'}
    </button>
  );
}

export function OfflineIndicator() {
  const isOnline = useOnlineStatus();

  if (isOnline) return null;

  return (
    <div
      role="status"
      className="fixed bottom-16 md:bottom-4 left-4 z-50 flex items-center gap-2 rounded-xl bg-slate-900 px-3.5 py-2 text-xs font-medium text-white shadow-lg"
    >
      <WifiOff className="w-3.5 h-3.5 text-amber-400 shrink-0" aria-hidden="true" />
      <span>Offline Mode — Local OCR &amp; 1,148-species DB active.</span>
    </div>
  );
}
