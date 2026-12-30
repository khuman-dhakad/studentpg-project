import { NextRequest } from 'next/server';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { POST as loginPost } from '@/app/api/auth/login/route';
import { POST as logoutPost } from '@/app/api/auth/logout/route';
import { GET as csrfGet } from '@/app/api/auth/csrf/route';
import { GET as kycDocGet } from '@/app/api/admin/owner-verifications/[ownerId]/document/route';
import { PUT as ownerPasswordPut } from '@/app/api/owner/password/route';
import { POST as reportIssuePost } from '@/app/api/report-issue/route';
import { POST as uploadImagePost } from '@/app/api/owner/pgs/images/upload/route';
import { PATCH as rejectPgPatch } from '@/app/api/admin/pgs/[id]/reject/route';
import {
  CSRF_COOKIE_NAME,
  CSRF_HEADER_NAME,
  INTERNAL_PROXY_SECRET_HEADER,
  MAX_UPLOAD_REQUEST_BYTES,
  VERIFIED_CLIENT_IP_HEADER,
  applyTrustedProxyHeaders,
  isValidIpLiteral,
  validateProxyMutation,
} from '@/lib/proxySecurity';

const { requestRawMock, putMock, postMock } = vi.hoisted(() => ({
  requestRawMock: vi.fn(),
  putMock: vi.fn(),
  postMock: vi.fn(),
}));

vi.mock('@/api/backendClient', () => ({
  backendClient: {
    get: vi.fn(),
    put: putMock,
    post: postMock,
    patch: vi.fn(),
    delete: vi.fn(),
    requestRaw: requestRawMock,
  },
}));

const VALID_TOKEN = '0123456789abcdef0123456789abcdef.1900000000.sig';
const VALID_PROXY_SECRET = 'batch4-frontend-test-internal-proxy-secret-32-bytes-2026';

function csrfHeaders(extra: Record<string, string> = {}) {
  return {
    origin: 'http://localhost:3000',
    'sec-fetch-site': 'same-origin',
    cookie: `${CSRF_COOKIE_NAME}=${VALID_TOKEN}`,
    [CSRF_HEADER_NAME]: VALID_TOKEN,
    ...extra,
  };
}

describe('Batch 4 Option B proxy security, CSRF, trusted IP, cookies & 4 MB caps', () => {
  const originalEnv = process.env;

  beforeEach(() => {
    vi.clearAllMocks();
    process.env = {
      ...originalEnv,
      APP_ALLOWED_ORIGINS: 'http://localhost:3000,https://studentpg.in',
      INTERNAL_PROXY_SECRET: VALID_PROXY_SECRET,
      TRUST_X_REAL_IP: 'false',
      VERCEL: '',
    };
  });

  afterEach(() => {
    process.env = originalEnv;
  });

  it('rejects cross-origin, null origin, missing origin/referer, bad Sec-Fetch-Site, and mismatched CSRF token', () => {
    const cross = new NextRequest('http://localhost:3000/api/auth/login', {
      method: 'POST',
      headers: csrfHeaders({ origin: 'https://evil.example.com' }),
      body: '{}',
    });
    expect(validateProxyMutation(cross)?.status).toBe(403);

    const nullOrigin = new NextRequest('http://localhost:3000/api/auth/login', {
      method: 'POST',
      headers: csrfHeaders({ origin: 'null' }),
      body: '{}',
    });
    expect(validateProxyMutation(nullOrigin)?.status).toBe(403);

    const missingBoth = new NextRequest('http://localhost:3000/api/auth/login', {
      method: 'POST',
      headers: {
        cookie: `${CSRF_COOKIE_NAME}=${VALID_TOKEN}`,
        [CSRF_HEADER_NAME]: VALID_TOKEN,
      },
      body: '{}',
    });
    expect(validateProxyMutation(missingBoth)?.status).toBe(403);

    const crossSiteFetch = new NextRequest('http://localhost:3000/api/auth/login', {
      method: 'POST',
      headers: csrfHeaders({ 'sec-fetch-site': 'cross-site' }),
      body: '{}',
    });
    expect(validateProxyMutation(crossSiteFetch)?.status).toBe(403);

    const badToken = new NextRequest('http://localhost:3000/api/auth/login', {
      method: 'POST',
      headers: csrfHeaders({ [CSRF_HEADER_NAME]: 'wrong-token' }),
      body: '{}',
    });
    expect(validateProxyMutation(badToken)?.status).toBe(403);

    // Valid Referer fallback when Origin is absent succeeds
    const refererOk = new NextRequest('http://localhost:3000/api/auth/login', {
      method: 'POST',
      headers: {
        referer: 'https://studentpg.in/owner/login',
        'sec-fetch-site': 'same-origin',
        cookie: `${CSRF_COOKIE_NAME}=${VALID_TOKEN}`,
        [CSRF_HEADER_NAME]: VALID_TOKEN,
      },
      body: '{}',
    });
    expect(validateProxyMutation(refererOk)).toBeNull();
  });

  it('validates IP literals without DNS and attaches INTERNAL_PROXY_SECRET + X-Client-IP strictly', () => {
    expect(isValidIpLiteral('203.0.113.42')).toBe('203.0.113.42');
    expect(isValidIpLiteral('[2001:db8::1]')).toBe('2001:db8::1');
    expect(isValidIpLiteral('evil.example.com')).toBeNull();
    expect(isValidIpLiteral('203.0.113.1, 203.0.113.2')).toBeNull();
    expect(isValidIpLiteral('01.02.03.04')).toBeNull();

    // Local dev (VERCEL unset, TRUST_X_REAL_IP false): never blindly relays spoofed XFF/X-Real-IP
    const incomingLocal = new Headers({
      'x-forwarded-for': '198.51.100.77',
      'x-real-ip': '198.51.100.88',
      origin: 'http://localhost:3000',
      'x-csrf-token': VALID_TOKEN,
      cookie: `${CSRF_COOKIE_NAME}=${VALID_TOKEN}`,
    });
    const outLocal = new Headers();
    applyTrustedProxyHeaders(incomingLocal, outLocal);
    expect(outLocal.get(INTERNAL_PROXY_SECRET_HEADER)).toBe(VALID_PROXY_SECRET);
    expect(outLocal.get(VERIFIED_CLIENT_IP_HEADER)).toBeNull();
    expect(outLocal.get('x-forwarded-for')).toBeNull();
    expect(outLocal.get('x-real-ip')).toBeNull();
    expect(outLocal.get('origin')).toBe('http://localhost:3000');

    // Vercel mode trusts x-vercel-forwarded-for rightmost IP literal
    process.env.VERCEL = '1';
    const incomingVercel = new Headers({
      'x-vercel-forwarded-for': '192.0.2.1, 203.0.113.19',
      'x-forwarded-for': '198.51.100.1',
    });
    const outVercel = new Headers();
    applyTrustedProxyHeaders(incomingVercel, outVercel);
    expect(outVercel.get(VERIFIED_CLIENT_IP_HEADER)).toBe('203.0.113.19');
    expect(outVercel.get('x-forwarded-for')).toBeNull();

    // Self-hosted Nginx mode trusts x-real-ip
    process.env.VERCEL = '';
    process.env.TRUST_X_REAL_IP = 'true';
    const incomingNginx = new Headers({ 'x-real-ip': '198.51.100.55' });
    const outNginx = new Headers();
    applyTrustedProxyHeaders(incomingNginx, outNginx);
    expect(outNginx.get(VERIFIED_CLIENT_IP_HEADER)).toBe('198.51.100.55');
  });

  it('forwards multiple Set-Cookie headers, Retry-After on 429, and no-store on auth/CSRF/KYC proxies', async () => {
    requestRawMock.mockImplementationOnce(async (_url, opts) => {
      opts?.onSetCookies?.([
        'access_token=jwt.val; Path=/; HttpOnly; SameSite=Lax',
        `csrf_token=${VALID_TOKEN}; Path=/; SameSite=Lax`,
      ]);
      return new Response(JSON.stringify({ message: 'Login successful', role: 'OWNER' }), {
        status: 200,
        headers: { 'content-type': 'application/json' },
      });
    });

    const loginRes = await loginPost(
      new NextRequest('http://localhost:3000/api/auth/login', {
        method: 'POST',
        headers: csrfHeaders({ 'content-type': 'application/json' }),
        body: JSON.stringify({ email: 'a@example.com', password: 'pw' }),
      })
    );
    expect(loginRes.status).toBe(200);
    expect(loginRes.headers.get('cache-control')).toBe('no-store');
    expect(loginRes.headers.getSetCookie()).toHaveLength(2);
    expect(loginRes.headers.getSetCookie().join('\n')).not.toContain('Domain=');

    // 429 + Retry-After preservation
    requestRawMock.mockResolvedValueOnce(
      new Response(JSON.stringify({ message: 'Too many requests.' }), {
        status: 429,
        headers: { 'content-type': 'application/json', 'retry-after': '45' },
      })
    );
    const rateRes = await loginPost(
      new NextRequest('http://localhost:3000/api/auth/login', {
        method: 'POST',
        headers: csrfHeaders({ 'content-type': 'application/json' }),
        body: JSON.stringify({ email: 'a@example.com', password: 'pw' }),
      })
    );
    expect(rateRes.status).toBe(429);
    expect(rateRes.headers.get('retry-after')).toBe('45');

    // GET /api/auth/csrf
    requestRawMock.mockImplementationOnce(async (_url, opts) => {
      opts?.onSetCookies?.([`csrf_token=${VALID_TOKEN}; Path=/; SameSite=Lax`]);
      return new Response(JSON.stringify({ csrfToken: VALID_TOKEN }), {
        status: 200,
        headers: { 'content-type': 'application/json' },
      });
    });
    const csrfRes = await csrfGet();
    expect(csrfRes.status).toBe(200);
    expect(csrfRes.headers.get('cache-control')).toBe('no-store');
    expect(csrfRes.headers.getSetCookie()).toHaveLength(1);

    // Logout forwards both cookie deletions
    requestRawMock.mockImplementationOnce(async (_url, opts) => {
      opts?.onSetCookies?.([
        'access_token=; Path=/; Max-Age=0; HttpOnly; SameSite=Lax',
        'csrf_token=; Path=/; Max-Age=0; SameSite=Lax',
      ]);
      return new Response(JSON.stringify({ message: 'Logout successful' }), {
        status: 200,
        headers: { 'content-type': 'application/json' },
      });
    });
    const logoutRes = await logoutPost(
      new NextRequest('http://localhost:3000/api/auth/logout', {
        method: 'POST',
        headers: csrfHeaders(),
      })
    );
    expect(logoutRes.status).toBe(200);
    expect(logoutRes.headers.getSetCookie()).toHaveLength(2);

    // Change-password forwards cookie clear
    putMock.mockImplementationOnce(async (_url, _body, opts) => {
      opts?.onSetCookies?.([
        'access_token=; Path=/; Max-Age=0; HttpOnly; SameSite=Lax',
        'csrf_token=; Path=/; Max-Age=0; SameSite=Lax',
      ]);
      return 'Password updated.';
    });
    const pwRes = await ownerPasswordPut(
      new NextRequest('http://localhost:3000/api/owner/password', {
        method: 'PUT',
        headers: csrfHeaders({ 'content-type': 'application/json' }),
        body: JSON.stringify({ oldPassword: 'old', newPassword: 'new' }),
      })
    );
    expect(pwRes.status).toBe(200);
    expect(pwRes.headers.get('cache-control')).toBe('no-store');
    expect(pwRes.headers.getSetCookie()).toHaveLength(2);

    // Binary KYC document streaming preserves X-Document-Ref + Content-Type + no-store + nosniff
    requestRawMock.mockResolvedValueOnce(
      new Response(new Uint8Array([37, 80, 68, 70]), {
        status: 200,
        headers: {
          'content-type': 'application/pdf',
          'content-disposition': 'inline; filename="kyc.pdf"',
          'x-document-ref': 'opaque-ref-123',
        },
      })
    );
    const kycRes = await kycDocGet(
      new NextRequest('http://localhost:3000/api/admin/owner-verifications/o1/document?documentRef=opaque-ref-123'),
      { params: Promise.resolve({ ownerId: 'o1' }) }
    );
    expect(kycRes.status).toBe(200);
    expect(kycRes.headers.get('cache-control')).toBe('no-store');
    expect(kycRes.headers.get('x-content-type-options')).toBe('nosniff');
    expect(kycRes.headers.get('x-document-ref')).toBe('opaque-ref-123');
    expect(kycRes.headers.get('content-type')).toBe('application/pdf');
    expect(new Uint8Array(await kycRes.arrayBuffer())).toEqual(new Uint8Array([37, 80, 68, 70]));
  });

  it('rejects oversized multipart uploads with 413 BEFORE forwarding and supports PATCH on reject PG proxy', async () => {
    // Content-Length > 4 MB rejected immediately
    const overCl = await uploadImagePost(
      new NextRequest('http://localhost:3000/api/owner/pgs/images/upload', {
        method: 'POST',
        headers: csrfHeaders({
          'content-type': 'multipart/form-data; boundary=abc',
          'content-length': String(MAX_UPLOAD_REQUEST_BYTES + 1),
        }),
        body: 'tiny',
      })
    );
    expect(overCl.status).toBe(413);
    expect(postMock).not.toHaveBeenCalled();

    // Aggregate files > 3.7 MB (3,900,000 bytes) rejected with 413 even when Content-Length omitted
    const fd = new FormData();
    fd.append('title', 'Bug');
    fd.append('detail', 'Two large files');
    fd.append('images', new File([new Uint8Array(2_100_000)], 'a.png', { type: 'image/png' }));
    fd.append('images', new File([new Uint8Array(2_100_000)], 'b.png', { type: 'image/png' }));
    const overAgg = await reportIssuePost(
      new NextRequest('http://localhost:3000/api/report-issue', {
        method: 'POST',
        headers: csrfHeaders(),
        body: fd,
      })
    );
    expect(overAgg.status).toBe(413);
    expect(requestRawMock).not.toHaveBeenCalled();

    // PATCH support on /api/admin/pgs/[id]/reject
    postMock.mockResolvedValueOnce({ message: 'Rejected.' });
    const patchRejectRes = await rejectPgPatch(
      new NextRequest('http://localhost:3000/api/admin/pgs/pg-1/reject', {
        method: 'PATCH',
        headers: csrfHeaders({ 'content-type': 'application/json' }),
        body: JSON.stringify({ reason: 'Incomplete photos', expectedVersion: 2 }),
      }),
      { params: Promise.resolve({ id: 'pg-1' }) }
    );
    expect(patchRejectRes.status).toBe(200);
    expect(postMock).toHaveBeenCalledWith('/api/admin/pgs/pg-1/reject', {
      reason: 'Incomplete photos',
      expectedVersion: 2,
    });
  });
});
