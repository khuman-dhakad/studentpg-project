import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

const cookieStoreMock = {
  get: vi.fn(),
  set: vi.fn(),
  delete: vi.fn(),
};

vi.mock('next/headers', () => ({
  cookies: vi.fn(async () => cookieStoreMock),
}));

describe('Auth cookie parsing and environment flags (BUG-017)', () => {
  const originalEnv = process.env;

  beforeEach(() => {
    vi.clearAllMocks();
    vi.resetModules();
    process.env = { ...originalEnv };
    cookieStoreMock.get.mockReturnValue(undefined);
  });

  afterEach(() => {
    process.env = originalEnv;
  });

  it('extracts access_token without splitting on commas inside Expires dates', async () => {
    const { extractCookieValue } = await import('../../src/auth/cookies');

    const headers = [
      'other=foo,bar; Path=/; Expires=Fri, 25 Dec 2026 12:00:00 GMT',
      'access_token=jwt.part.one; Path=/; Expires=Sat, 26 Dec 2026 15:53:57 GMT; Max-Age=86400; HttpOnly; SameSite=Lax',
    ];

    expect(extractCookieValue(headers, 'access_token')).toBe('jwt.part.one');
    expect(extractCookieValue(headers, 'missing')).toBeNull();
  });

  it('respects COOKIE_SECURE=false and COOKIE_SAME_SITE=Lax even when NODE_ENV=production', async () => {
    process.env = {
      ...originalEnv,
      NODE_ENV: 'production',
      COOKIE_SECURE: 'false',
      COOKIE_SAME_SITE: 'Lax',
      COOKIE_DOMAIN: '',
    };

    const { setAuthCookie } = await import('../../src/auth/cookies');
    await setAuthCookie('local-prod-build-token');

    expect(cookieStoreMock.set).toHaveBeenCalledWith(
      expect.objectContaining({
        name: 'access_token',
        value: 'local-prod-build-token',
        httpOnly: true,
        secure: false,
        sameSite: 'lax',
        path: '/',
      })
    );
  });
});
