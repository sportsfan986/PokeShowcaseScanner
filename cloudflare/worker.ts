interface AssetsFetcher {
  fetch(input: Request | string, init?: RequestInit): Promise<Response>;
}

interface Env {
  ASSETS: AssetsFetcher;
}

const BASE_PREFIX = '/pokescale';

function stripBasePrefix(pathname: string): string {
  if (pathname === BASE_PREFIX || pathname === `${BASE_PREFIX}/`) {
    return '/';
  }
  if (pathname.startsWith(`${BASE_PREFIX}/`)) {
    return pathname.slice(BASE_PREFIX.length);
  }
  return pathname;
}

function resolveAssetPath(strippedPath: string): string {
  if (strippedPath === '/' || strippedPath === '') return '/index.html';
  if (strippedPath === '/privacy' || strippedPath === '/privacy/') return '/privacy.html';
  if (strippedPath === '/terms' || strippedPath === '/terms/') return '/terms.html';
  return strippedPath;
}

export default {
  async fetch(request: Request, env: Env): Promise<Response> {
    const url = new URL(request.url);

    // Canonical trailing slash for /pokescale so relative ./ links and PWA scope work cleanly
    if (url.pathname === BASE_PREFIX) {
      return Response.redirect(`${url.origin}${BASE_PREFIX}/${url.search}`, 301);
    }

    const strippedPath = stripBasePrefix(url.pathname);
    const assetPath = resolveAssetPath(strippedPath);

    const fetchAsset = async (path: string): Promise<Response> => {
      const assetUrl = new URL(url.toString());
      assetUrl.pathname = path;
      return env.ASSETS.fetch(new Request(assetUrl.toString(), request));
    };

    let response = await fetchAsset(assetPath);

    // SPA fallback for extensionless routes under /pokescale/
    if (response.status === 404 && !assetPath.includes('.')) {
      response = await fetchAsset('/index.html');
    }

    const headers = new Headers(response.headers);
    if (assetPath === '/sw.js') {
      headers.set('Service-Worker-Allowed', `${BASE_PREFIX}/`);
      headers.set('Cache-Control', 'no-cache');
    } else if (
      assetPath === '/index.html' ||
      assetPath === '/manifest.webmanifest' ||
      assetPath === '/privacy.html' ||
      assetPath === '/terms.html'
    ) {
      headers.set('Cache-Control', 'no-store, must-revalidate');
      headers.set('CDN-Cache-Control', 'no-store');
    }

    return new Response(response.body, {
      status: response.status,
      statusText: response.statusText,
      headers,
    });
  },
};
