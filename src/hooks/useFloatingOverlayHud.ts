import { useCallback, useEffect, useRef, useState } from 'react';

export interface HudDisplayData {
  nickname: string;
  speciesName: string;
  sizeClass: string;
  totalScore: number;
  showScore: boolean;
  heightM: number;
  weightKg: number;
  ivLabel: string;
  linkBadge: string;
  queuePositionLabel: string;
  isLiveStreaming: boolean;
}

interface DocumentPictureInPictureApi {
  requestWindow: (options?: { width?: number; height?: number }) => Promise<Window>;
  window: Window | null;
}

declare global {
  interface Window {
    documentPictureInPicture?: DocumentPictureInPictureApi;
  }
}

export type ActiveOverlayType = 'none' | 'doc-pip' | 'video-pip' | 'in-page-dock';

interface UseFloatingOverlayHudOptions {
  hudData: HudDisplayData;
  onPrevQueue: () => void;
  onNextQueue: () => void;
}

function drawHudCanvas(canvas: HTMLCanvasElement, data: HudDisplayData) {
  const w = 520;
  const h = 292;
  if (canvas.width !== w) canvas.width = w;
  if (canvas.height !== h) canvas.height = h;

  const ctx = canvas.getContext('2d');
  if (!ctx) return;

  // Deep high-contrast slate background for outdoor Pokémon GO legibility
  ctx.fillStyle = '#0f172a';
  ctx.fillRect(0, 0, w, h);

  // Subtle top bar
  ctx.fillStyle = '#1e293b';
  ctx.fillRect(0, 0, w, 52);

  ctx.fillStyle = '#94a3b8';
  ctx.font = '600 18px system-ui, -apple-system, sans-serif';
  ctx.textAlign = 'left';
  ctx.fillText(`PokeScale HUD · ${data.queuePositionLabel}`, 24, 33);

  ctx.fillStyle = data.isLiveStreaming ? '#38bdf8' : '#cbd5e1';
  ctx.textAlign = 'right';
  ctx.font = '600 17px system-ui, -apple-system, sans-serif';
  ctx.fillText(data.linkBadge, w - 24, 33);

  // Nickname string (focal anchor)
  ctx.textAlign = 'left';
  ctx.fillStyle = '#ffffff';
  ctx.font = '700 46px ui-monospace, SFMono-Regular, Menlo, monospace';
  ctx.fillText(data.nickname || '—', 24, 122);

  // Score badge on right (only when showcase score is eligible)
  if (data.showScore) {
    ctx.textAlign = 'right';
    ctx.fillStyle = '#fbbf24';
    ctx.font = '700 36px ui-monospace, SFMono-Regular, Menlo, monospace';
    ctx.fillText(`${data.totalScore.toLocaleString()} pts`, w - 24, 120);
  }

  // Species + Measurements line
  ctx.textAlign = 'left';
  ctx.fillStyle = '#e2e8f0';
  ctx.font = '600 22px system-ui, -apple-system, sans-serif';
  const summaryLine = `${data.speciesName || 'Pokémon'} (${data.sizeClass}) · ${data.heightM.toFixed(
    2
  )} m · ${data.weightKg.toFixed(2)} kg`;
  ctx.fillText(summaryLine, 24, 176);

  // IV status line
  ctx.fillStyle = '#94a3b8';
  ctx.font = '500 19px ui-monospace, SFMono-Regular, Menlo, monospace';
  ctx.fillText(data.ivLabel, 24, 214);

  // Bottom divider & MediaSession PiP control hint
  ctx.fillStyle = '#1e293b';
  ctx.fillRect(24, 238, w - 48, 2);

  ctx.fillStyle = '#64748b';
  ctx.font = '500 16px system-ui, -apple-system, sans-serif';
  ctx.fillText('Use PiP Previous / Next buttons to cycle scrolled Pokémon', 24, 268);
}

export function useFloatingOverlayHud({
  hudData,
  onPrevQueue,
  onNextQueue,
}: UseFloatingOverlayHudOptions) {
  const [overlayType, setOverlayType] = useState<ActiveOverlayType>('none');
  const [docPipWindow, setDocPipWindow] = useState<Window | null>(null);
  const [overlayNotice, setOverlayNotice] = useState<string | null>(null);

  const canvasRef = useRef<HTMLCanvasElement | null>(null);
  const videoRef = useRef<HTMLVideoElement | null>(null);
  const streamRef = useRef<MediaStream | null>(null);

  const prevFnRef = useRef(onPrevQueue);
  prevFnRef.current = onPrevQueue;
  const nextFnRef = useRef(onNextQueue);
  nextFnRef.current = onNextQueue;

  const isInIframe =
    typeof window !== 'undefined' &&
    (() => {
      try {
        return window.self !== window.top;
      } catch {
        return true;
      }
    })();

  const supportsDocPip =
    typeof window !== 'undefined' && Boolean(window.documentPictureInPicture);

  const supportsVideoPip =
    typeof document !== 'undefined' &&
    Boolean(document.pictureInPictureEnabled) &&
    typeof HTMLVideoElement !== 'undefined' &&
    typeof HTMLVideoElement.prototype.requestPictureInPicture === 'function';

  // Redraw offscreen HUD canvas whenever active Pokémon or queue state changes
  useEffect(() => {
    if (canvasRef.current) {
      drawHudCanvas(canvasRef.current, hudData);
    }
    if (typeof navigator !== 'undefined' && 'mediaSession' in navigator && overlayType === 'video-pip') {
      try {
        navigator.mediaSession.metadata = new MediaMetadata({
          title: hudData.showScore
            ? `${hudData.nickname} (${hudData.totalScore} pts)`
            : hudData.nickname,
          artist: `${hudData.speciesName} · ${hudData.heightM.toFixed(2)}m · ${hudData.ivLabel}`,
          album: `PokeScale ${hudData.queuePositionLabel}`,
        });
      } catch {
        // Ignore MediaMetadata errors on unsupported browsers
      }
    }
  }, [hudData, overlayType]);

  // Bind PiP hardware/overlay Previous & Next track controls
  useEffect(() => {
    if (typeof navigator === 'undefined' || !('mediaSession' in navigator)) return;
    try {
      navigator.mediaSession.setActionHandler('previoustrack', () => prevFnRef.current());
      navigator.mediaSession.setActionHandler('nexttrack', () => nextFnRef.current());
    } catch {
      // Ignore unsupported mediaSession actions
    }
    return () => {
      try {
        navigator.mediaSession.setActionHandler('previoustrack', null);
        navigator.mediaSession.setActionHandler('nexttrack', null);
      } catch {
        // Ignore cleanup errors
      }
    };
  }, []);

  const closeOverlay = useCallback(() => {
    if (docPipWindow && !docPipWindow.closed) {
      docPipWindow.close();
    }
    setDocPipWindow(null);

    if (typeof document !== 'undefined' && document.pictureInPictureElement) {
      void document.exitPictureInPicture().catch(() => {});
    }
    if (streamRef.current) {
      for (const t of streamRef.current.getTracks()) t.stop();
      streamRef.current = null;
    }
    setOverlayType('none');
  }, [docPipWindow]);

  useEffect(() => {
    return () => {
      if (docPipWindow && !docPipWindow.closed) {
        docPipWindow.close();
      }
      if (streamRef.current) {
        for (const t of streamRef.current.getTracks()) t.stop();
      }
    };
  }, [docPipWindow]);

  const openOverlay = useCallback(async () => {
    setOverlayNotice(null);

    // 1. Prefer interactive Document Picture-in-Picture window on Desktop Chrome / Edge (outside iframe)
    if (!isInIframe && window.documentPictureInPicture) {
      try {
        const pipWin = await window.documentPictureInPicture.requestWindow({
          width: 368,
          height: 278,
        });

        // Clone active stylesheets so Tailwind utilities render cleanly inside the floating window
        for (const sheet of Array.from(document.styleSheets)) {
          try {
            const cssRules = Array.from(sheet.cssRules)
              .map((r) => r.cssText)
              .join('\n');
            const styleEl = pipWin.document.createElement('style');
            styleEl.textContent = cssRules;
            pipWin.document.head.appendChild(styleEl);
          } catch {
            if (sheet.href) {
              const linkEl = pipWin.document.createElement('link');
              linkEl.rel = 'stylesheet';
              linkEl.href = sheet.href;
              pipWin.document.head.appendChild(linkEl);
            }
          }
        }
        pipWin.document.title = 'PokeScale Overlay HUD';
        pipWin.document.body.className = 'bg-slate-950 text-white m-0 p-0 overflow-hidden';

        pipWin.addEventListener('pagehide', () => {
          setDocPipWindow(null);
          setOverlayType('none');
        });

        setDocPipWindow(pipWin);
        setOverlayType('doc-pip');
        return;
      } catch {
        // Fall through to Video Canvas Picture-in-Picture
      }
    }

    // 2. Fallback to Canvas-Streamed Video Picture-in-Picture (Android Chrome & iOS Safari standalone)
    if (!isInIframe && supportsVideoPip) {
      try {
        if (!canvasRef.current) {
          canvasRef.current = document.createElement('canvas');
        }
        drawHudCanvas(canvasRef.current, hudData);

        if (!videoRef.current) {
          const v = document.createElement('video');
          v.muted = true;
          v.playsInline = true;
          v.style.position = 'fixed';
          v.style.width = '1px';
          v.style.height = '1px';
          v.style.opacity = '0';
          v.style.pointerEvents = 'none';
          document.body.appendChild(v);
          v.addEventListener('leavepictureinpicture', () => {
            setOverlayType((prev) => (prev === 'video-pip' ? 'none' : prev));
          });
          videoRef.current = v;
        }

        const stream = canvasRef.current.captureStream(5);
        streamRef.current = stream;
        videoRef.current.srcObject = stream;

        await new Promise<void>((resolve) => {
          if (!videoRef.current) return resolve();
          if (videoRef.current.readyState >= 1) return resolve();
          videoRef.current.onloadedmetadata = () => resolve();
        });

        await videoRef.current.play();
        await videoRef.current.requestPictureInPicture();
        setOverlayType('video-pip');
        setOverlayNotice(
          'Floating PiP HUD active! Switch to Pokémon GO — use the PiP Previous / Next buttons to cycle your scrolled Pokémon.'
        );
        return;
      } catch {
        // Fall through to in-page floating preview dock
      }
    }

    // 3. Inside an embedded preview iframe or browser without PiP -> show In-Page Floating HUD Dock
    setOverlayType('in-page-dock');
    setOverlayNotice(
      isInIframe
        ? 'Showing floating HUD preview inside AI Studio. Open PokeScale in your installed phone app or standalone browser tab to float Picture-in-Picture on top of Pokémon GO.'
        : 'Picture-in-Picture is restricted on this browser; showing docked overlay HUD. On Android, you can also use OS "Open in pop-up view" with Compact View.'
    );
  }, [hudData, isInIframe, supportsVideoPip]);

  return {
    overlayType,
    docPipWindow,
    overlayNotice,
    supportsDocPip,
    supportsVideoPip,
    isInIframe,
    openOverlay,
    closeOverlay,
  };
}
