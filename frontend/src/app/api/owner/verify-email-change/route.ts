import { NextRequest, NextResponse } from 'next/server';
import { backendClient } from '@/api/backendClient';
import { BACKEND_ENDPOINTS } from '@/api/endpoints';
import { getAuthCookieOptions } from '@/auth/cookies';

/**
 * Verifies the owner's pending email-change OTP.
 * Clears the local auth cookie on success because the backend increments tokenVersion.
 */
export async function POST(request: NextRequest) {
  try {
    const body = await request.json();
    const result = await backendClient.post<{ success?: boolean; message?: string }>(
      BACKEND_ENDPOINTS.OWNERS.VERIFY_EMAIL_CHANGE,
      body
    );

    const response = NextResponse.json(
      {
        success: result?.success !== false,
        message: result?.message || 'Email address updated and verified successfully. Please log in again.',
      },
      { status: 200, headers: { 'Cache-Control': 'no-store' } }
    );

    const cookieName = process.env.AUTH_COOKIE_NAME || 'access_token';
    response.cookies.set(cookieName, '', {
      ...getAuthCookieOptions(),
      maxAge: 0,
    });
    return response;
  } catch (error: unknown) {
    const err = error as { status?: number; message?: string };
    return NextResponse.json(
      {
        success: false,
        status: err.status || 400,
        message: err.message || 'Invalid or expired verification code.',
      },
      { status: err.status || 400, headers: { 'Cache-Control': 'no-store' } }
    );
  }
}
