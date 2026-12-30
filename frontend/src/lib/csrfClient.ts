'use client';

export const CSRF_COOKIE_NAME = 'csrf_token';
export const CSRF_HEADER_NAME = 'X-CSRF-Token';

let inflightTokenPromise: Promise<string> | null = null;
let cachedToken: string | null = null;

function readCsrfCookie(): string | null {
  if (typeof document === 'undefined') {
    return null;
  }
  const cookies = document.cookie ? document.cookie.split(';') : [];
  const prefix = `${CSRF_COOKIE_NAME}=`;
  for (const raw of cookies) {
    const entry = raw.trim();
    if (entry.startsWith(prefix)) {
      const value = entry.slice(prefix.length).trim();
      if (value) {
        return decodeURIComponent(value);
      }
    }
  }
  return null;
}

export function clearCsrfCache(): void {
  cachedToken = null;
  inflightTokenPromise = null;
}

/**
 * Resolves the active session-bound CSRF token from the readable csrf_token cookie,
 * or fetches a fresh token via GET /api/auth/csrf (single-flight deduplicated).
 */
export async function getCsrfToken(forceRefresh = false): Promise<string> {
  if (!forceRefresh) {
    const cookieValue = readCsrfCookie();
    if (cookieValue) {
      cachedToken = cookieValue;
      return cookieValue;
    }
    if (cachedToken) {
      return cachedToken;
    }
  }

  if (inflightTokenPromise) {
    return inflightTokenPromise;
  }

  inflightTokenPromise = (async () => {
    try {
      const response = await fetch('/api/auth/csrf', {
        method: 'GET',
        credentials: 'same-origin',
        cache: 'no-store',
        headers: { Accept: 'application/json' },
      });
      if (!response.ok) {
        throw new Error('Unable to obtain CSRF token.');
      }
      const data = (await response.json()) as { csrfToken?: string };
      const cookieAfter = readCsrfCookie();
      const token = cookieAfter || data?.csrfToken || '';
      if (!token) {
        throw new Error('CSRF token missing from response.');
      }
      cachedToken = token;
      return token;
    } finally {
      inflightTokenPromise = null;
    }
  })();

  return inflightTokenPromise;
}

export async function csrfHeaders(
  baseHeaders?: HeadersInit,
  forceRefresh = false
): Promise<Headers> {
  const headers = new Headers(baseHeaders);
  const token = await getCsrfToken(forceRefresh);
  headers.set(CSRF_HEADER_NAME, token);
  return headers;
}

const MUTATION_METHODS = new Set(['POST', 'PUT', 'PATCH', 'DELETE']);

/**
 * Browser fetch wrapper for same-origin API routes that attaches credentials
 * and X-CSRF-Token on all state-changing methods (JSON and FormData safe).
 */
export async function fetchWithCsrf(
  input: string,
  init: RequestInit = {}
): Promise<Response> {
  const method = (init.method || 'GET').toUpperCase();
  const headers = MUTATION_METHODS.has(method)
    ? await csrfHeaders(init.headers)
    : new Headers(init.headers);

  return fetch(input, {
    ...init,
    method,
    headers,
    credentials: 'same-origin',
  });
}
