/**
 * Server-Only JWT Session management layer.
 * Keeps auth credentials securely contained inside non-javascript readable httpOnly cookies.
 */

export const AUTH_COOKIE_NAME = process.env.AUTH_COOKIE_NAME || 'access_token';
export const AUTH_COOKIE_MAX_AGE_SECONDS = 60 * 60 * 24;

export type CookieSameSite = 'lax' | 'strict' | 'none';

export interface AuthCookieOptions {
  httpOnly: true;
  secure: boolean;
  sameSite: CookieSameSite;
  path: '/';
  maxAge: number;
  domain?: string;
}

function isServerEnvironment() {
  return typeof window === 'undefined';
}

function parseBooleanEnv(value: string | undefined, fallback: boolean): boolean {
  if (value === undefined || value.trim() === '') {
    return fallback;
  }
  return value.trim().toLowerCase() === 'true';
}

function parseSameSiteEnv(
  value: string | undefined,
  fallback: CookieSameSite
): CookieSameSite {
  const normalized = value?.trim().toLowerCase();
  if (normalized === 'lax' || normalized === 'strict' || normalized === 'none') {
    return normalized;
  }
  return fallback;
}

/**
 * Resolves cookie attributes from runtime environment variables so both
 * cross-origin HTTPS production (Vercel <-> Render) and local HTTP work cleanly.
 */
export function getAuthCookieOptions(
  maxAge: number = AUTH_COOKIE_MAX_AGE_SECONDS
): AuthCookieOptions {
  const isProduction = process.env.NODE_ENV === 'production';
  const secure = parseBooleanEnv(process.env.COOKIE_SECURE, isProduction);
  const sameSite = parseSameSiteEnv(
    process.env.COOKIE_SAME_SITE,
    isProduction ? 'none' : 'lax'
  );
  const domain = process.env.COOKIE_DOMAIN?.trim();

  return {
    httpOnly: true,
    secure,
    sameSite,
    path: '/',
    maxAge,
    ...(domain ? { domain } : {}),
  };
}

/**
 * Safely extracts a cookie value from individual Set-Cookie headers
 * without splitting on commas inside Expires dates.
 */
export function extractCookieValue(
  setCookies: string[],
  cookieName: string
): string | null {
  const prefix = `${cookieName}=`;

  for (const header of setCookies) {
    const trimmed = header.trim();
    if (!trimmed.startsWith(prefix)) {
      continue;
    }

    const firstPair = trimmed.split(';')[0] ?? '';
    const value = firstPair.slice(prefix.length);
    return value.length > 0 ? value : null;
  }

  return null;
}

export async function setAuthCookie(token: string) {
  if (!isServerEnvironment()) {
    return;
  }

  const { cookies } = await import('next/headers');
  const cookieStore = await cookies();
  cookieStore.set({
    name: AUTH_COOKIE_NAME,
    value: token,
    ...getAuthCookieOptions(),
  });
}

export async function getAuthToken(): Promise<string | undefined> {
  if (!isServerEnvironment()) {
    return undefined;
  }

  try {
    const { cookies } = await import('next/headers');
    const cookieStore = await cookies();
    return cookieStore.get(AUTH_COOKIE_NAME)?.value;
  } catch {
    return undefined;
  }
}

export async function clearAuthCookie() {
  if (!isServerEnvironment()) {
    return;
  }

  try {
    const { cookies } = await import('next/headers');
    const cookieStore = await cookies();
    cookieStore.set({
      name: AUTH_COOKIE_NAME,
      value: '',
      ...getAuthCookieOptions(0),
    });
  } catch {
    // Ignore cookie access failures during prerender/static export scenarios.
  }
}
