import type { PvpCandidateRecord } from '../types/showcase';
import {
  mergePvpCandidateLists,
  pruneExpiredTombstones,
} from './pvpCandidates';

export const GOOGLE_DRIVE_SCOPE = 'https://www.googleapis.com/auth/drive.file';
export const DRIVE_SYNC_FILE_NAME = 'PokeScale_PvP_Scans_v1.json';
export const GOOGLE_DRIVE_CLIENT_ID_KEY = 'pokescale_google_drive_client_id_v1';
export const GOOGLE_DRIVE_LAST_SYNC_KEY = 'pokescale_google_drive_last_sync_v1';
export const GOOGLE_DRIVE_ACCOUNT_EMAIL_KEY = 'pokescale_google_drive_email_v1';
export const DEFAULT_WEB_GOOGLE_DRIVE_CLIENT_ID =
  '236324788978-l7u676kn9nnmf8jvi27jfcfo2b23vpq7.apps.googleusercontent.com';

interface GoogleTokenClient {
  requestAccessToken: (opts?: { prompt?: string }) => void;
}

declare global {
  interface Window {
    google?: {
      accounts?: {
        oauth2?: {
          initTokenClient: (config: {
            client_id: string;
            scope: string;
            callback: (response: {
              access_token?: string;
              expires_in?: number;
              error?: string;
              error_description?: string;
            }) => void;
          }) => GoogleTokenClient;
          revoke?: (token: string, done?: () => void) => void;
        };
      };
    };
  }
}

// OAuth access token is kept strictly in JS memory (never written to localStorage/sessionStorage)
let inMemoryToken: { accessToken: string; expiresAtMs: number } | null = null;
let gisScriptPromise: Promise<void> | null = null;

export function getCustomSavedGoogleDriveClientId(): string {
  try {
    return (localStorage.getItem(GOOGLE_DRIVE_CLIENT_ID_KEY) ?? '').trim();
  } catch {
    return '';
  }
}

export function getConfiguredGoogleDriveClientId(): string {
  const customSaved = getCustomSavedGoogleDriveClientId();
  if (customSaved) return customSaved;
  const envClientId =
    typeof import.meta !== 'undefined' &&
    typeof import.meta.env?.VITE_GOOGLE_DRIVE_CLIENT_ID === 'string'
      ? import.meta.env.VITE_GOOGLE_DRIVE_CLIENT_ID.trim()
      : '';
  if (envClientId) return envClientId;
  return DEFAULT_WEB_GOOGLE_DRIVE_CLIENT_ID;
}

export function saveGoogleDriveClientId(clientId: string): void {
  const clean = clientId.trim();
  try {
    if (clean) {
      localStorage.setItem(GOOGLE_DRIVE_CLIENT_ID_KEY, clean);
    } else {
      localStorage.removeItem(GOOGLE_DRIVE_CLIENT_ID_KEY);
    }
  } catch {
    // Ignore storage errors
  }
  inMemoryToken = null;
}

export function getConnectedGoogleDriveEmail(): string | null {
  try {
    const raw = (localStorage.getItem(GOOGLE_DRIVE_ACCOUNT_EMAIL_KEY) ?? '').trim();
    return raw || null;
  } catch {
    return null;
  }
}

function setConnectedGoogleDriveEmail(email: string | null): void {
  try {
    if (email && email.trim()) {
      localStorage.setItem(GOOGLE_DRIVE_ACCOUNT_EMAIL_KEY, email.trim());
    } else {
      localStorage.removeItem(GOOGLE_DRIVE_ACCOUNT_EMAIL_KEY);
    }
  } catch {
    // Ignore
  }
}

export function getLastGoogleDriveSyncMs(): number | null {
  try {
    const raw = localStorage.getItem(GOOGLE_DRIVE_LAST_SYNC_KEY);
    if (!raw) return null;
    const num = Number(raw);
    return Number.isFinite(num) && num > 0 ? num : null;
  } catch {
    return null;
  }
}

function setLastGoogleDriveSyncMs(ts: number): void {
  try {
    localStorage.setItem(GOOGLE_DRIVE_LAST_SYNC_KEY, String(ts));
  } catch {
    // Ignore
  }
}

export function hasActiveDriveSessionToken(): boolean {
  return Boolean(inMemoryToken && Date.now() < inMemoryToken.expiresAtMs - 15_000);
}

export function clearDriveSessionToken(): void {
  const token = inMemoryToken?.accessToken;
  inMemoryToken = null;
  setConnectedGoogleDriveEmail(null);
  if (token && window.google?.accounts?.oauth2?.revoke) {
    try {
      window.google.accounts.oauth2.revoke(token);
    } catch {
      // Ignore revoke error
    }
  }
}

async function ensureGisScriptLoaded(): Promise<void> {
  if (window.google?.accounts?.oauth2?.initTokenClient) return;
  if (!gisScriptPromise) {
    gisScriptPromise = new Promise<void>((resolve, reject) => {
      const existing = document.querySelector<HTMLScriptElement>(
        'script[src="https://accounts.google.com/gsi/client"]'
      );
      if (existing) {
        existing.addEventListener('load', () => resolve(), { once: true });
        existing.addEventListener(
          'error',
          () => reject(new Error('Failed to load Google Identity Services.')),
          { once: true }
        );
        return;
      }
      const script = document.createElement('script');
      script.src = 'https://accounts.google.com/gsi/client';
      script.async = true;
      script.defer = true;
      script.onload = () => resolve();
      script.onerror = () => {
        gisScriptPromise = null;
        reject(new Error('Failed to load Google Identity Services.'));
      };
      document.head.appendChild(script);
    });
  }
  return gisScriptPromise;
}

export async function requestGoogleDriveAccessToken(interactive = true): Promise<string> {
  if (hasActiveDriveSessionToken() && inMemoryToken) {
    return inMemoryToken.accessToken;
  }

  const clientId = getConfiguredGoogleDriveClientId();
  if (!clientId) {
    throw new Error(
      'Google Drive Client ID is not configured yet. Add VITE_GOOGLE_DRIVE_CLIENT_ID or paste your OAuth Client ID in Drive Options.'
    );
  }

  await ensureGisScriptLoaded();
  const oauth2 = window.google?.accounts?.oauth2;
  if (!oauth2?.initTokenClient) {
    throw new Error('Google Identity OAuth2 client unavailable in this browser.');
  }

  const hasKnownAccount = Boolean(getConnectedGoogleDriveEmail());

  return new Promise<string>((resolve, reject) => {
    const client = oauth2.initTokenClient({
      client_id: clientId,
      scope: GOOGLE_DRIVE_SCOPE,
      callback: (resp) => {
        if (resp.error || !resp.access_token) {
          reject(
            new Error(resp.error_description || resp.error || 'Google Drive authorization cancelled.')
          );
          return;
        }
        const expiresInMs = Math.max(60, Number(resp.expires_in ?? 3600)) * 1000;
        inMemoryToken = {
          accessToken: resp.access_token,
          expiresAtMs: Date.now() + expiresInMs,
        };
        resolve(resp.access_token);
      },
    });
    // Use empty prompt when user previously connected so returning sessions avoid redundant consent prompts
    client.requestAccessToken({ prompt: interactive && !hasKnownAccount ? 'consent' : '' });
  });
}

async function fetchDriveAccountEmail(accessToken: string): Promise<string | null> {
  try {
    const res = await fetch(
      'https://www.googleapis.com/drive/v3/about?fields=user(emailAddress,displayName)',
      {
        headers: { Authorization: `Bearer ${accessToken}` },
      }
    );
    if (!res.ok) return getConnectedGoogleDriveEmail();
    const data = (await res.json()) as {
      user?: { emailAddress?: string; displayName?: string };
    };
    const email = (data.user?.emailAddress ?? data.user?.displayName ?? '').trim();
    if (email) {
      setConnectedGoogleDriveEmail(email);
      return email;
    }
    return getConnectedGoogleDriveEmail();
  } catch {
    return getConnectedGoogleDriveEmail();
  }
}

async function findSyncFileId(accessToken: string): Promise<string | null> {
  const query = encodeURIComponent(
    `name = '${DRIVE_SYNC_FILE_NAME}' and trashed = false`
  );
  const res = await fetch(
    `https://www.googleapis.com/drive/v3/files?q=${query}&spaces=drive&fields=files(id,name,modifiedTime)&pageSize=5`,
    {
      headers: { Authorization: `Bearer ${accessToken}` },
    }
  );
  if (!res.ok) {
    if (res.status === 401) inMemoryToken = null;
    throw new Error(`Google Drive lookup failed (HTTP ${res.status}).`);
  }
  const data = (await res.json()) as { files?: Array<{ id: string }> };
  return data.files?.[0]?.id ?? null;
}

async function downloadSyncFile(
  accessToken: string,
  fileId: string
): Promise<PvpCandidateRecord[]> {
  const res = await fetch(
    `https://www.googleapis.com/drive/v3/files/${encodeURIComponent(fileId)}?alt=media`,
    {
      headers: { Authorization: `Bearer ${accessToken}` },
    }
  );
  if (!res.ok) {
    if (res.status === 401) inMemoryToken = null;
    throw new Error(`Google Drive download failed (HTTP ${res.status}).`);
  }
  const json = (await res.json()) as { candidates?: unknown };
  return Array.isArray(json?.candidates) ? (json.candidates as PvpCandidateRecord[]) : [];
}

async function uploadSyncFile(
  accessToken: string,
  fileId: string | null,
  candidates: PvpCandidateRecord[]
): Promise<void> {
  const bodyJson = JSON.stringify({
    schema: 'pokescale_pvp_v1',
    exportedAt: new Date().toISOString(),
    candidates: pruneExpiredTombstones(candidates),
  });

  if (fileId) {
    const res = await fetch(
      `https://www.googleapis.com/upload/drive/v3/files/${encodeURIComponent(fileId)}?uploadType=media`,
      {
        method: 'PATCH',
        headers: {
          Authorization: `Bearer ${accessToken}`,
          'Content-Type': 'application/json; charset=UTF-8',
        },
        body: bodyJson,
      }
    );
    if (!res.ok) {
      if (res.status === 401) inMemoryToken = null;
      throw new Error(`Google Drive update failed (HTTP ${res.status}).`);
    }
    return;
  }

  const boundary = `pokescale_${Date.now().toString(36)}`;
  const metadata = JSON.stringify({
    name: DRIVE_SYNC_FILE_NAME,
    mimeType: 'application/json',
    appProperties: { app: 'pokescale_pvp_v1' },
  });
  const multipartBody =
    `--${boundary}\r\n` +
    'Content-Type: application/json; charset=UTF-8\r\n\r\n' +
    `${metadata}\r\n` +
    `--${boundary}\r\n` +
    'Content-Type: application/json; charset=UTF-8\r\n\r\n' +
    `${bodyJson}\r\n` +
    `--${boundary}--`;

  const res = await fetch(
    'https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart',
    {
      method: 'POST',
      headers: {
        Authorization: `Bearer ${accessToken}`,
        'Content-Type': `multipart/related; boundary=${boundary}`,
      },
      body: multipartBody,
    }
  );
  if (!res.ok) {
    if (res.status === 401) inMemoryToken = null;
    throw new Error(`Google Drive create failed (HTTP ${res.status}).`);
  }
}

export async function syncPvpCandidatesWithGoogleDrive(
  localCandidates: PvpCandidateRecord[],
  options?: { interactive?: boolean }
): Promise<{
  merged: PvpCandidateRecord[];
  syncedAtMs: number;
  connectedEmail: string | null;
}> {
  const token = await requestGoogleDriveAccessToken(options?.interactive ?? true);
  const [connectedEmail, existingFileId] = await Promise.all([
    fetchDriveAccountEmail(token),
    findSyncFileId(token),
  ]);
  const remoteCandidates = existingFileId
    ? await downloadSyncFile(token, existingFileId)
    : [];

  const nowMs = Date.now();
  const merged = mergePvpCandidateLists(localCandidates, remoteCandidates, nowMs);
  await uploadSyncFile(token, existingFileId, merged);
  setLastGoogleDriveSyncMs(nowMs);
  return { merged, syncedAtMs: nowMs, connectedEmail };
}
