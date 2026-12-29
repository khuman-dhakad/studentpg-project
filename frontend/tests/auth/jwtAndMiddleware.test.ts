import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { existsSync } from 'node:fs';
import { resolve } from 'node:path';
import { SignJWT } from 'jose';
import { NextRequest } from 'next/server';

const SECRET_64 =
  'test-secret-key-for-hs512-unit-tests-that-is-at-least-64-bytes-long-2026';
const SECRET_SHORT = 'too-short-secret-for-hs512';

async function signToken(
  alg: 'HS512' | 'HS256',
  secret: string,
  sub = 'owner@example.com',
  expiresIn = '1h'
) {
  return new SignJWT({ tokenVersion: 0 })
    .setProtectedHeader({ alg })
    .setSubject(sub)
    .setIssuer('StudentPG')
    .setIssuedAt()
    .setExpirationTime(expiresIn)
    .sign(new TextEncoder().encode(secret));
}

describe('JWT HS512 alignment and src/middleware.ts guard (BUG-001/002/003)', () => {
  const originalEnv = process.env;

  beforeEach(() => {
    process.env = { ...originalEnv, JWT_SECRET: SECRET_64 };
  });

  afterEach(() => {
    process.env = originalEnv;
  });

  it('places Next.js middleware at frontend/src/middleware.ts (not frontend/middleware.ts)', () => {
    const srcMiddlewarePath = resolve(process.cwd(), 'src/middleware.ts');
    const rootMiddlewarePath = resolve(process.cwd(), 'middleware.ts');

    expect(existsSync(srcMiddlewarePath)).toBe(true);
    expect(existsSync(rootMiddlewarePath)).toBe(false);
  });

  it('accepts valid HS512 tokens signed with shared 64+ byte JWT_SECRET', async () => {
    const { decodeAndVerifyTokenLifecycle } = await import('../../src/auth/jwt');
    const token = await signToken('HS512', SECRET_64, 'Owner@Example.com');

    await expect(decodeAndVerifyTokenLifecycle(token)).resolves.toEqual({
      email: 'owner@example.com',
      isExpired: false,
    });
  });

  it('rejects HS256 tokens even when signed with the same secret', async () => {
    const { decodeAndVerifyTokenLifecycle } = await import('../../src/auth/jwt');
    const token = await signToken('HS256', SECRET_64);

    await expect(decodeAndVerifyTokenLifecycle(token)).resolves.toEqual({
      email: null,
      isExpired: true,
    });
  });

  it('fails closed when JWT_SECRET is shorter than 64 bytes', async () => {
    process.env.JWT_SECRET = SECRET_SHORT;
    const { decodeAndVerifyTokenLifecycle } = await import('../../src/auth/jwt');
    const token = await signToken('HS512', SECRET_64);

    await expect(decodeAndVerifyTokenLifecycle(token)).resolves.toEqual({
      email: null,
      isExpired: true,
    });
  });

  it('redirects unauthenticated /admin and /owner/dashboard requests before SSR', async () => {
    const { middleware } = await import('../../src/middleware');

    const adminRes = await middleware(new NextRequest('http://localhost:3000/admin'));
    expect(adminRes.status).toBe(307);
    expect(adminRes.headers.get('location')).toBe('http://localhost:3000/admin/login');

    const ownerRes = await middleware(
      new NextRequest('http://localhost:3000/owner/dashboard')
    );
    expect(ownerRes.status).toBe(307);
    expect(ownerRes.headers.get('location')).toBe('http://localhost:3000/owner/login');
  });

  it('allows public auth routes and authenticated HS512 requests, and clears invalid cookies', async () => {
    const { middleware } = await import('../../src/middleware');

    const loginRes = await middleware(
      new NextRequest('http://localhost:3000/owner/login')
    );
    expect(loginRes.status).toBe(200);

    const validToken = await signToken('HS512', SECRET_64);
    const validReq = new NextRequest('http://localhost:3000/owner/dashboard', {
      headers: { cookie: `access_token=${validToken}` },
    });
    const validRes = await middleware(validReq);
    expect(validRes.status).toBe(200);

    const badToken = await signToken('HS256', SECRET_64);
    const badReq = new NextRequest('http://localhost:3000/admin', {
      headers: { cookie: `access_token=${badToken}` },
    });
    const badRes = await middleware(badReq);
    expect(badRes.status).toBe(307);
    expect(badRes.headers.get('location')).toBe('http://localhost:3000/admin/login');
    expect(badRes.headers.get('set-cookie')).toContain('access_token=');
  });
});
