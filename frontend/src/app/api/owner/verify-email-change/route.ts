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
 * Verifies the owner's pending email-change OTP.
 * Propagates cookie expiration because the backend increments tokenVersion.
 */
export async function POST(request: NextRequest) {
  const securityError = validateProxyMutation(request);
  if (securityError) return securityError;

  try {
    const body = await request.json();
    let setCookies: string[] = [];
    const result = await backendClient.post<{ success?: boolean; message?: string }>(
      BACKEND_ENDPOINTS.OWNERS.VERIFY_EMAIL_CHANGE,
      body,
      {
        onSetCookies: (values) => {
          setCookies = values;
        },
      }
    );

    const response = NextResponse.json(
      {
        success: result?.success !== false,
        message: result?.message || 'Email address updated and verified successfully. Please log in again.',
      },
      { status: 200, headers: NO_STORE_HEADERS }
    );

    if (setCookies.length > 0) {
      return forwardSetCookies(response, setCookies);
    }
    const clearOpts = getAuthCookieOptions(0);
    response.cookies.set(AUTH_COOKIE_NAME, '', clearOpts);
    response.cookies.set(CSRF_COOKIE_NAME, '', { ...clearOpts, httpOnly: false });
    return response;
  } catch (error: unknown) {
    return proxyErrorResponse(error, 'Invalid or expired verification code.', 400);
  }
}
