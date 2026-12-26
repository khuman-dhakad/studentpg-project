import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { NextRequest } from 'next/server';

const cookieStoreMock = {
  get: vi.fn(),
  set: vi.fn(),
  delete: vi.fn(),
};

vi.mock('next/headers', () => ({
  cookies: vi.fn(async () => cookieStoreMock),
}));

vi.mock('@/api/backendClient', () => ({
  backendClient: {
    post: vi.fn(),
    postWithSetCookie: vi.fn(),
  },
}));

import { backendClient } from '@/api/backendClient';

function jsonPost(path: string, body: Record<string, unknown>) {
  return new NextRequest(`http://localhost:3000${path}`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(body),
  });
}

describe('Login/logout cookie parsing and single Set-Cookie emission (BUG-017)', () => {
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
    const cookiesMod = (await import('../../src/auth/cookies')) as unknown as {
      extractCookieValue?: (headers: string[], name: string) => string | null;
    };

    expect(typeof cookiesMod.extractCookieValue).toBe('function');

    const headers = [
      'other=foo,bar; Path=/; Expires=Fri, 25 Dec 2026 12:00:00 GMT',
      'access_token=jwt.part.one; Path=/; Expires=Sat, 26 Dec 2026 15:53:57 GMT; Max-Age=86400; HttpOnly; SameSite=Lax',
    ];

    expect(cookiesMod.extractCookieValue!(headers, 'access_token')).toBe(
      'jwt.part.one'
    );
    expect(cookiesMod.extractCookieValue!(headers, 'missing')).toBeNull();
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

  it('emits exactly one Set-Cookie header on owner login and zero cookies on role mismatch', async () => {
    process.env = {
      ...originalEnv,
      COOKIE_SECURE: 'false',
      COOKIE_SAME_SITE: 'Lax',
    };
    const { POST: ownerLogin } = await import(
      '../../src/app/api/auth/owner/login/route'
    );

    vi.mocked(backendClient.postWithSetCookie).mockResolvedValueOnce({
      data: { role: 'OWNER', email: 'owner@example.com' },
      setCookies: [
        'access_token=owner-jwt; Path=/; Expires=Sat, 26 Dec 2026 15:53:57 GMT; Max-Age=86400; HttpOnly; SameSite=Lax',
      ],
    } as never);

    const okRes = await ownerLogin(
      jsonPost('/api/auth/owner/login', {
        email: 'owner@example.com',
        password: 'Password123!',
      })
    );
    expect(okRes.status).toBe(200);
    expect(okRes.headers.getSetCookie()).toHaveLength(1);
    expect(okRes.headers.getSetCookie()[0]).toContain('access_token=owner-jwt');
    expect(cookieStoreMock.set).not.toHaveBeenCalled();

    vi.mocked(backendClient.postWithSetCookie).mockResolvedValueOnce({
      data: { role: 'ADMIN', email: 'admin@example.com' },
      setCookies: [
        'access_token=admin-jwt; Path=/; Expires=Sat, 26 Dec 2026 15:53:57 GMT; HttpOnly; SameSite=Lax',
      ],
    } as never);

    const mismatchRes = await ownerLogin(
      jsonPost('/api/auth/owner/login', {
        email: 'admin@example.com',
        password: 'Password123!',
      })
    );
    expect(mismatchRes.status).toBe(403);
    expect(mismatchRes.headers.getSetCookie()).toHaveLength(0);
    expect(cookieStoreMock.set).not.toHaveBeenCalled();
  });

  it('emits exactly one Set-Cookie header on admin login and zero cookies on role mismatch', async () => {
    process.env = {
      ...originalEnv,
      COOKIE_SECURE: 'false',
      COOKIE_SAME_SITE: 'Lax',
    };
    const { POST: adminLogin } = await import(
      '../../src/app/api/auth/admin/login/route'
    );

    vi.mocked(backendClient.postWithSetCookie).mockResolvedValueOnce({
      data: { role: 'ADMIN', email: 'admin@example.com' },
      setCookies: [
        'access_token=admin-jwt; Path=/; Expires=Sat, 26 Dec 2026 15:53:57 GMT; Max-Age=86400; HttpOnly; SameSite=Lax',
      ],
    } as never);

    const okRes = await adminLogin(
      jsonPost('/api/auth/admin/login', {
        email: 'admin@example.com',
        password: 'Password123!',
      })
    );
    expect(okRes.status).toBe(200);
    expect(okRes.headers.getSetCookie()).toHaveLength(1);
    expect(okRes.headers.getSetCookie()[0]).toContain('access_token=admin-jwt');
    expect(cookieStoreMock.set).not.toHaveBeenCalled();

    vi.mocked(backendClient.postWithSetCookie).mockResolvedValueOnce({
      data: { role: 'OWNER', email: 'owner@example.com' },
      setCookies: [
        'access_token=owner-jwt; Path=/; Expires=Sat, 26 Dec 2026 15:53:57 GMT; HttpOnly; SameSite=Lax',
      ],
    } as never);

    const mismatchRes = await adminLogin(
      jsonPost('/api/auth/admin/login', {
        email: 'owner@example.com',
        password: 'Password123!',
      })
    );
    expect(mismatchRes.status).toBe(403);
    expect(mismatchRes.headers.getSetCookie()).toHaveLength(0);
    expect(cookieStoreMock.set).not.toHaveBeenCalled();
  });

  it('clears the auth cookie exactly once on owner logout', async () => {
    process.env = {
      ...originalEnv,
      COOKIE_SECURE: 'false',
      COOKIE_SAME_SITE: 'Lax',
    };
    cookieStoreMock.get.mockReturnValue({ value: 'existing-jwt' });
    vi.mocked(backendClient.post).mockResolvedValueOnce({
      message: 'Logout successful',
    } as never);

    const { POST: ownerLogout } = await import(
      '../../src/app/api/auth/owner/logout/route'
    );
    const res = await ownerLogout();

    expect(res.status).toBe(200);
    expect(res.headers.getSetCookie()).toHaveLength(1);
    expect(res.headers.getSetCookie()[0]).toContain('access_token=');
    expect(res.headers.getSetCookie()[0]).toContain('Max-Age=0');
  });
});
