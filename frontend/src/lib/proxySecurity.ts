import { timingSafeEqual } from 'node:crypto';
import { NextRequest, NextResponse } from 'next/server';

export const CSRF_COOKIE_NAME = 'csrf_token';
export const CSRF_HEADER_NAME = 'X-CSRF-Token';
export const INTERNAL_PROXY_SECRET_HEADER = 'X-Internal-Proxy-Secret';
export const VERIFIED_CLIENT_IP_HEADER = 'X-Client-IP';

export const MAX_JSON_BODY_BYTES = 1 * 1024 * 1024; // 1 MB
export const MAX_UPLOAD_REQUEST_BYTES = 4 * 1024 * 1024; // 4 MB total multipart request body
export const MAX_UPLOAD_FILE_BYTES = 3_900_000; // ~3.72 MB (matches backend ImageValidator/KYC cap)

const MIN_PROXY_SECRET_BYTES = 32;
const DEFAULT_DEV_ORIGINS = [
  'http://localhost:3000',
  'http://127.0.0.1:3000',
  'http://localhost:3001',
  'http://127.0.0.1:3001',
];

export const NO_STORE_HEADERS: Record<string, string> = {
  'Cache-Control': 'no-store',
  Pragma: 'no-cache',
  'X-Content-Type-Options': 'nosniff',
};

export function normalizeOrigin(raw: string | null | undefined): string | null {
  if (!raw || typeof raw !== 'string') {
    return null;
  }
  const trimmed = raw.trim();
  if (!trimmed || trimmed.toLowerCase() === 'null') {
    return null;
  }
  try {
    const parsed = new URL(trimmed);
    if (parsed.protocol !== 'http:' && parsed.protocol !== 'https:') {
      return null;
    }
    if (parsed.username || parsed.password) {
      return null;
    }
    // Strict Origin header must not carry a path, query, or fragment.
    if (
      (parsed.pathname && parsed.pathname !== '/') ||
      parsed.search ||
      parsed.hash
    ) {
      return null;
    }
    if (trimmed.endsWith('/')) {
      return null;
    }
    return parsed.origin.toLowerCase();
  } catch {
    return null;
  }
}

export function extractOriginFromReferer(raw: string | null | undefined): string | null {
  if (!raw || typeof raw !== 'string') {
    return null;
  }
  const trimmed = raw.trim();
  if (!trimmed) {
    return null;
  }
  try {
    const parsed = new URL(trimmed);
    if (parsed.protocol !== 'http:' && parsed.protocol !== 'https:') {
      return null;
    }
    if (parsed.username || parsed.password) {
      return null;
    }
    return parsed.origin.toLowerCase();
  } catch {
    return null;
  }
}

function getAllowedOrigins(): Set<string> {
  const configured =
    process.env.APP_ALLOWED_ORIGINS ||
    process.env.CORS_ALLOWED_ORIGINS ||
    '';

  const result = new Set<string>();
  const addRaw = (value: string | undefined) => {
    if (!value) return;
    for (const part of value.split(',')) {
      const cleaned = part.trim().replace(/\/+$/, '');
      const normalized = normalizeOrigin(cleaned);
      if (normalized) {
        result.add(normalized);
      }
    }
  };

  addRaw(configured);
  addRaw(process.env.NEXT_PUBLIC_SITE_URL);

  if (result.size === 0) {
    for (const origin of DEFAULT_DEV_ORIGINS) {
      result.add(origin);
    }
  } else if (process.env.NODE_ENV !== 'production') {
    for (const origin of DEFAULT_DEV_ORIGINS) {
      result.add(origin);
    }
  }

  return result;
}

function timingSafeStringEqual(a: string, b: string): boolean {
  const bufA = Buffer.from(a, 'utf8');
  const bufB = Buffer.from(b, 'utf8');
  if (bufA.length !== bufB.length) {
    return false;
  }
  return timingSafeEqual(bufA, bufB);
}

/**
 * Pure strict IPv4/IPv6 literal validation (zero DNS lookups).
 * Mirrors ClientIpResolver semantics so Next.js proxies never forward malformed or spoofed values.
 */
export function isValidIpLiteral(raw: string | null | undefined): string | null {
  if (!raw || typeof raw !== 'string') {
    return null;
  }
  let s = raw.trim();
  if (!s || s.length > 64 || s.includes(',')) {
    return null;
  }
  if (s.startsWith('[') && s.endsWith(']')) {
    s = s.slice(1, -1);
  }
  const zoneIdx = s.indexOf('%');
  if (zoneIdx >= 0) {
    if (!s.includes(':')) return null;
    s = s.slice(0, zoneIdx);
  }
  if (!s.includes(':')) {
    const parts = s.split('.');
    if (parts.length !== 4) return null;
    for (const part of parts) {
      if (!part || part.length > 3) return null;
      if (part.length > 1 && part.startsWith('0')) return null;
      if (!/^[0-9]+$/.test(part)) return null;
      const num = Number(part);
      if (num < 0 || num > 255) return null;
    }
    return s;
  }
  // IPv6 literal check (no hostname characters allowed).
  if (!/^[0-9a-fA-F:.]+$/.test(s)) {
    return null;
  }
  try {
    const u = new URL(`http://[${s}]/`);
    const h = u.hostname;
    if (h.startsWith('[') && h.endsWith(']')) {
      return h.slice(1, -1);
    }
    return null;
  } catch {
    return null;
  }
}

export function resolveTrustedIncomingClientIp(incomingHeaders: Headers): string | null {
  // Vercel edge overwrites x-vercel-forwarded-for with the authentic client IP.
  if (process.env.VERCEL === '1') {
    const raw = incomingHeaders.get('x-vercel-forwarded-for');
    if (raw) {
      const parts = raw
        .split(',')
        .map((p) => p.trim())
        .filter(Boolean);
      const rightmost = parts[parts.length - 1];
      return isValidIpLiteral(rightmost);
    }
    return null;
  }

  // Self-hosted Docker/Nginx explicitly sets X-Real-IP $remote_addr and strips spoofed values.
  if (process.env.TRUST_X_REAL_IP === 'true') {
    return isValidIpLiteral(incomingHeaders.get('x-real-ip'));
  }

  return null;
}

export function applyTrustedProxyHeaders(
  incomingHeaders: Headers,
  outgoingHeaders: Headers
): void {
  const internalSecret = process.env.INTERNAL_PROXY_SECRET?.trim();
  if (
    internalSecret &&
    Buffer.byteLength(internalSecret, 'utf8') >= MIN_PROXY_SECRET_BYTES
  ) {
    outgoingHeaders.set(INTERNAL_PROXY_SECRET_HEADER, internalSecret);
    const clientIp = resolveTrustedIncomingClientIp(incomingHeaders);
    if (clientIp) {
      outgoingHeaders.set(VERIFIED_CLIENT_IP_HEADER, clientIp);
    }
  }

  // Forward browser security context so the backend enforces CSRF independently.
  const passthroughNames = [
    'cookie',
    'origin',
    'referer',
    'sec-fetch-site',
    'x-csrf-token',
  ];
  for (const name of passthroughNames) {
    if (!outgoingHeaders.has(name)) {
      const value = incomingHeaders.get(name);
      if (value) {
        outgoingHeaders.set(name, value);
      }
    }
  }
}

export function applyNoStore(response: NextResponse): NextResponse {
  response.headers.set('Cache-Control', 'no-store');
  response.headers.set('Pragma', 'no-cache');
  response.headers.set('X-Content-Type-Options', 'nosniff');
  return response;
}

export function forwardSetCookies(
  response: NextResponse,
  setCookies: string[] | undefined
): NextResponse {
  if (!setCookies || setCookies.length === 0) {
    return response;
  }
  for (const cookieHeader of setCookies) {
    if (cookieHeader && cookieHeader.trim()) {
      response.headers.append('set-cookie', cookieHeader);
    }
  }
  return response;
}

export function proxyErrorResponse(
  error: unknown,
  fallbackMessage: string,
  fallbackStatus = 400
): NextResponse {
  const err = error as {
    status?: number;
    message?: string;
    errors?: unknown;
    retryAfter?: string;
  };
  const status = typeof err?.status === 'number' ? err.status : fallbackStatus;
  const message =
    typeof err?.message === 'string' && err.message.trim()
      ? err.message
      : fallbackMessage;

  const body: Record<string, unknown> = {
    success: false,
    status,
    message,
  };
  if (err?.errors !== undefined) {
    body.errors = err.errors;
  }

  const response = NextResponse.json(body, {
    status,
    headers: NO_STORE_HEADERS,
  });
  if (typeof err?.retryAfter === 'string' && err.retryAfter.trim()) {
    response.headers.set('Retry-After', err.retryAfter.trim());
  }
  return response;
}

export function validateContentLength(
  request: NextRequest,
  maxBytes: number
): NextResponse | null {
  const rawLength = request.headers.get('content-length');
  if (!rawLength) {
    return null;
  }
  const parsed = Number(rawLength);
  if (!Number.isFinite(parsed) || parsed < 0) {
    return NextResponse.json(
      { success: false, status: 400, message: 'Invalid Content-Length header.' },
      { status: 400, headers: NO_STORE_HEADERS }
    );
  }
  if (parsed > maxBytes) {
    return NextResponse.json(
      {
        success: false,
        status: 413,
        message:
          maxBytes === MAX_UPLOAD_REQUEST_BYTES
            ? 'Request body exceeds the 4 MB upload limit.'
            : 'Request payload is too large.',
      },
      { status: 413, headers: NO_STORE_HEADERS }
    );
  }
  return null;
}

/**
 * Validates Sec-Fetch-Site, exact Origin (or strict Referer fallback),
 * CSRF cookie/header match, and upfront Content-Length cap for state-changing requests.
 */
export function validateProxyMutation(
  request: NextRequest,
  options: { maxBodyBytes?: number } = {}
): NextResponse | null {
  const maxBodyBytes = options.maxBodyBytes ?? MAX_JSON_BODY_BYTES;
  const sizeError = validateContentLength(request, maxBodyBytes);
  if (sizeError) {
    return sizeError;
  }

  const fetchSite = request.headers.get('sec-fetch-site');
  if (fetchSite && fetchSite.trim() && fetchSite.trim().toLowerCase() !== 'same-origin') {
    return NextResponse.json(
      { success: false, status: 403, message: 'Request rejected by security policy.' },
      { status: 403, headers: NO_STORE_HEADERS }
    );
  }

  const allowedOrigins = getAllowedOrigins();
  const originHeader = request.headers.get('origin');
  let resolvedOrigin: string | null = null;

  if (originHeader !== null && originHeader.trim() !== '') {
    resolvedOrigin = normalizeOrigin(originHeader);
  } else {
    resolvedOrigin = extractOriginFromReferer(request.headers.get('referer'));
  }

  if (!resolvedOrigin || !allowedOrigins.has(resolvedOrigin)) {
    return NextResponse.json(
      { success: false, status: 403, message: 'Request rejected by security policy.' },
      { status: 403, headers: NO_STORE_HEADERS }
    );
  }

  const cookieToken = request.cookies.get(CSRF_COOKIE_NAME)?.value?.trim() || '';
  const headerToken = request.headers.get(CSRF_HEADER_NAME)?.trim() || '';
  if (
    !cookieToken ||
    !headerToken ||
    cookieToken.length > 200 ||
    headerToken.length > 200 ||
    !timingSafeStringEqual(cookieToken, headerToken)
  ) {
    return NextResponse.json(
      { success: false, status: 403, message: 'Invalid or missing CSRF token.' },
      { status: 403, headers: NO_STORE_HEADERS }
    );
  }

  return null;
}

/**
 * Reads multipart FormData while strictly enforcing a byte cap BEFORE forwarding,
 * preventing chunked requests without Content-Length from bypassing the 4 MB proxy limit.
 */
export async function readBoundedFormData(
  request: NextRequest,
  maxBytes: number = MAX_UPLOAD_REQUEST_BYTES
): Promise<{ formData: FormData } | { error: NextResponse }> {
  const contentType = request.headers.get('content-type') || '';
  if (!contentType.toLowerCase().includes('multipart/form-data')) {
    return {
      error: NextResponse.json(
        {
          success: false,
          status: 415,
          message: 'Multipart form-data request is required.',
        },
        { status: 415, headers: NO_STORE_HEADERS }
      ),
    };
  }

  const sizeError = validateContentLength(request, maxBytes);
  if (sizeError) {
    return { error: sizeError };
  }

  if (!request.body) {
    return {
      error: NextResponse.json(
        { success: false, status: 400, message: 'Empty upload request body.' },
        { status: 400, headers: NO_STORE_HEADERS }
      ),
    };
  }

  const reader = request.body.getReader();
  const chunks: Uint8Array[] = [];
  let total = 0;

  try {
    while (true) {
      const { done, value } = await reader.read();
      if (done) break;
      if (value) {
        total += value.byteLength;
        if (total > maxBytes) {
          await reader.cancel();
          return {
            error: NextResponse.json(
              {
                success: false,
                status: 413,
                message: 'Request body exceeds the 4 MB upload limit.',
              },
              { status: 413, headers: NO_STORE_HEADERS }
            ),
          };
        }
        chunks.push(value);
      }
    }
  } catch {
    return {
      error: NextResponse.json(
        { success: false, status: 400, message: 'Failed to read upload body.' },
        { status: 400, headers: NO_STORE_HEADERS }
      ),
    };
  }

  const combined = new Uint8Array(total);
  let offset = 0;
  for (const chunk of chunks) {
    combined.set(chunk, offset);
    offset += chunk.byteLength;
  }

  let formData: FormData;
  try {
    const parserRequest = new Request('http://internal.studentpg/upload', {
      method: 'POST',
      headers: { 'content-type': contentType },
      body: combined,
    });
    formData = await parserRequest.formData();
  } catch {
    return {
      error: NextResponse.json(
        { success: false, status: 400, message: 'Malformed multipart form-data payload.' },
        { status: 400, headers: NO_STORE_HEADERS }
      ),
    };
  }

  // Enforce per-file and aggregate file byte cap matching backend limits.
  let aggregateFileBytes = 0;
  for (const [, value] of formData.entries()) {
    if (typeof File !== 'undefined' && value instanceof File && value.size > 0) {
      if (value.size > MAX_UPLOAD_FILE_BYTES) {
        return {
          error: NextResponse.json(
            {
              success: false,
              status: 413,
              message: 'Each file must be 3.7 MB or smaller.',
            },
            { status: 413, headers: NO_STORE_HEADERS }
          ),
        };
      }
      aggregateFileBytes += value.size;
      if (aggregateFileBytes > MAX_UPLOAD_FILE_BYTES) {
        return {
          error: NextResponse.json(
            {
              success: false,
              status: 413,
              message: 'Total uploaded files must be 3.7 MB or smaller per request.',
            },
            { status: 413, headers: NO_STORE_HEADERS }
          ),
        };
      }
    }
  }

  return { formData };
}
