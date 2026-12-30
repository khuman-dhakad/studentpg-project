import { NextRequest, NextResponse } from 'next/server';
import { backendClient } from '@/api/backendClient';
import { BACKEND_ENDPOINTS } from '@/api/endpoints';
import { AUTH_COOKIE_NAME, getAuthCookieOptions } from '@/auth/cookies';
import {
  CSRF_COOKIE_NAME,
  NO_STORE_HEADERS,
  forwardSetCookies,
  proxyErrorResponse,
  validateProxyMutation,
} from '@/lib/proxySecurity';

export async function POST(request: NextRequest) {
  const securityError = validateProxyMutation(request);
  if (securityError) return securityError;

  try {
    let setCookies: string[] = [];
    const upstream = await backendClient.requestRaw(BACKEND_ENDPOINTS.AUTH.LOGOUT, {
      method: 'POST',
      headers: { Accept: 'application/json' },
      onSetCookies: (values) => {
        setCookies = values;
      },
    });

    const text = await upstream.text();
    const response = new NextResponse(text, {
      status: upstream.status,
      headers: {
        'Content-Type': upstream.headers.get('content-type') || 'application/json',
        ...NO_STORE_HEADERS,
      },
    });
    if (setCookies.length > 0) {
      return forwardSetCookies(response, setCookies);
    }
    const clearOpts = getAuthCookieOptions(0);
    response.cookies.set(AUTH_COOKIE_NAME, '', clearOpts);
    response.cookies.set(CSRF_COOKIE_NAME, '', { ...clearOpts, httpOnly: false });
    return response;
  } catch (error: unknown) {
    return proxyErrorResponse(error, 'Logout failed.', 500);
  }
}
