export interface GithubReleaseCheckResult {
  repoSlug: string;
  tagName: string;
  releaseTitle: string;
  releaseNotes: string;
  htmlUrl: string;
  apkDownloadUrl: string | null;
  apkFileName: string | null;
  apkSizeBytes: number | null;
  publishedAt: string | null;
  remoteVersionName: string;
  remoteVersionCode: number | null;
  isUpdateAvailable: boolean;
}

const REPO_SLUG_REGEX = /^[A-Za-z0-9_.-]+\/[A-Za-z0-9_.-]+$/;

const TRUSTED_DOWNLOAD_HOST_SUFFIXES = [
  'github.com',
  'githubusercontent.com',
];

/**
 * Normalizes a GitHub repository input such as:
 * - "owner/repo"
 * - "https://github.com/owner/repo"
 * - "https://github.com/owner/repo/releases/latest"
 * - "git@github.com:owner/repo.git"
 * Returns "" if the input is not a valid "owner/repo" slug.
 */
export function normalizeGithubRepoSlug(rawInput: string): string {
  const trimmed = rawInput.trim();
  if (!trimmed) return '';

  let candidate = trimmed
    .replace(/^git@github\.com:/i, '')
    .replace(/^https?:\/\/(?:www\.)?github\.com\//i, '')
    .replace(/\.git$/i, '')
    .replace(/^\/+|\/+$/g, '');

  const parts = candidate.split('/').filter(Boolean);
  if (parts.length >= 2) {
    candidate = `${parts[0]}/${parts[1]}`;
  }

  return REPO_SLUG_REGEX.test(candidate) ? candidate : '';
}

export function buildDirectLatestApkUrl(rawInput: string): string {
  const slug = normalizeGithubRepoSlug(rawInput);
  if (!slug) return '';
  return `https://github.com/${slug}/releases/latest/download/PokeScale.apk`;
}

export function buildReleasesPageUrl(rawInput: string): string {
  const slug = normalizeGithubRepoSlug(rawInput);
  if (!slug) return '';
  return `https://github.com/${slug}/releases/latest`;
}

export function isTrustedGithubDownloadUrl(rawUrl: string): boolean {
  try {
    const parsed = new URL(rawUrl);
    if (parsed.protocol !== 'https:') return false;
    const host = parsed.hostname.toLowerCase();
    return TRUSTED_DOWNLOAD_HOST_SUFFIXES.some(
      (suffix) => host === suffix || host.endsWith(`.${suffix}`)
    );
  } catch {
    return false;
  }
}

export function parseReleaseTagMetadata(
  tagName: string,
  fallbackText = ''
): { versionName: string; versionCode: number | null } {
  const combined = `${tagName} ${fallbackText}`;
  const semverMatch = /\bv?(\d+\.\d+\.\d+)\b/i.exec(combined);
  const versionName = semverMatch ? semverMatch[1] : tagName.replace(/^v/i, '').trim() || '0.0.0';

  const buildCodeMatch = /(?:-b|build\s*#?)(\d{5,10})\b/i.exec(combined);
  const parsedCode = buildCodeMatch ? Number.parseInt(buildCodeMatch[1], 10) : Number.NaN;
  const versionCode = Number.isFinite(parsedCode) && parsedCode > 0 ? parsedCode : null;

  return { versionName, versionCode };
}

export function compareSemverStrings(a: string, b: string): number {
  const cleanA = (/\d+\.\d+\.\d+/.exec(a)?.[0] ?? '0.0.0')
    .split('.')
    .map((n) => Number.parseInt(n, 10) || 0);
  const cleanB = (/\d+\.\d+\.\d+/.exec(b)?.[0] ?? '0.0.0')
    .split('.')
    .map((n) => Number.parseInt(n, 10) || 0);

  for (let i = 0; i < 3; i++) {
    const diff = (cleanA[i] ?? 0) - (cleanB[i] ?? 0);
    if (diff !== 0) return diff > 0 ? 1 : -1;
  }
  return 0;
}

interface RawGithubAsset {
  name?: unknown;
  browser_download_url?: unknown;
  size?: unknown;
}

export function evaluateGithubReleaseJson(
  repoSlug: string,
  payload: Record<string, unknown>,
  installedVersionName: string,
  installedVersionCode?: number | null
): GithubReleaseCheckResult {
  const tagName = typeof payload.tag_name === 'string' ? payload.tag_name.trim() : '';
  const releaseTitle =
    typeof payload.name === 'string' && payload.name.trim()
      ? payload.name.trim()
      : tagName || 'Latest Release';
  const releaseNotes = typeof payload.body === 'string' ? payload.body.trim() : '';
  const htmlUrl =
    typeof payload.html_url === 'string' && payload.html_url.startsWith('https://github.com/')
      ? payload.html_url
      : `https://github.com/${repoSlug}/releases`;
  const publishedAt = typeof payload.published_at === 'string' ? payload.published_at : null;

  const rawAssets = Array.isArray(payload.assets) ? (payload.assets as RawGithubAsset[]) : [];
  const apkAssets = rawAssets
    .map((asset) => {
      const name = typeof asset?.name === 'string' ? asset.name : '';
      const url =
        typeof asset?.browser_download_url === 'string' ? asset.browser_download_url : '';
      const size = typeof asset?.size === 'number' ? asset.size : null;
      return { name, url, size };
    })
    .filter(
      (a) => a.name.toLowerCase().endsWith('.apk') && isTrustedGithubDownloadUrl(a.url)
    );

  // Prefer canonical "PokeScale.apk" first, otherwise first signed .apk asset
  const chosenApk =
    apkAssets.find((a) => a.name.toLowerCase() === 'pokescale.apk') ?? apkAssets[0] ?? null;

  const { versionName: remoteVersionName, versionCode: remoteVersionCode } =
    parseReleaseTagMetadata(tagName, `${releaseTitle} ${chosenApk?.name ?? ''}`);

  let isUpdateAvailable = false;
  if (
    remoteVersionCode !== null &&
    typeof installedVersionCode === 'number' &&
    installedVersionCode > 0
  ) {
    isUpdateAvailable = remoteVersionCode > installedVersionCode;
  } else {
    isUpdateAvailable = compareSemverStrings(remoteVersionName, installedVersionName) > 0;
  }

  return {
    repoSlug,
    tagName,
    releaseTitle,
    releaseNotes,
    htmlUrl,
    apkDownloadUrl: chosenApk?.url ?? null,
    apkFileName: chosenApk?.name ?? null,
    apkSizeBytes: chosenApk?.size ?? null,
    publishedAt,
    remoteVersionName,
    remoteVersionCode,
    isUpdateAvailable,
  };
}

export async function checkGithubLatestRelease(
  rawRepoInput: string,
  currentVersionName = '1.2.15',
  currentVersionCode?: number | null
): Promise<GithubReleaseCheckResult> {
  const repoSlug = normalizeGithubRepoSlug(rawRepoInput);
  if (!repoSlug) {
    throw new Error('Enter a valid GitHub repository in "owner/repo" format.');
  }

  const response = await fetch(`https://api.github.com/repos/${repoSlug}/releases/latest`, {
    method: 'GET',
    headers: {
      Accept: 'application/vnd.github+json',
    },
  });

  if (response.status === 404) {
    throw new Error(
      `No public GitHub Release found for "${repoSlug}". Push to GitHub so Actions publishes a Release (or if your repo is private, open github.com/${repoSlug}/releases directly).`
    );
  }
  if (!response.ok) {
    throw new Error(`GitHub API returned HTTP ${response.status}. Try again in a moment.`);
  }

  const json = (await response.json()) as Record<string, unknown>;
  return evaluateGithubReleaseJson(repoSlug, json, currentVersionName, currentVersionCode);
}
