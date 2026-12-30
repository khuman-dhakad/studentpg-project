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

/**
 * Updates account access credentials and propagates auth/CSRF cookie expiration.
 */
export async function PUT(request: NextRequest) {
  const securityError = validateProxyMutation(request);
  if (securityError) return securityError;

  try {
    const body = await request.json();
    let setCookies: string[] = [];
    const result = await backendClient.put<string | { message?: string }>(
      BACKEND_ENDPOINTS.OWNERS.CHANGE_PASSWORD,
      body,
      {
        onSetCookies: (values) => {
          setCookies = values;
        },
      }
    );
    const message = typeof result === 'string' ? result : result?.message || 'Password updated successfully.';
    const response = NextResponse.json({ success: true, message }, { headers: NO_STORE_HEADERS });
    if (setCookies.length > 0) {
      return forwardSetCookies(response, setCookies);
    }
    const clearOpts = getAuthCookieOptions(0);
    response.cookies.set(AUTH_COOKIE_NAME, '', clearOpts);
    response.cookies.set(CSRF_COOKIE_NAME, '', { ...clearOpts, httpOnly: false });
    return response;
  } catch (error: unknown) {
    return proxyErrorResponse(error, 'Credential alteration rejected.', 400);
  }
}
