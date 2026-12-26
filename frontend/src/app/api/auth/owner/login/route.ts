import { NextRequest, NextResponse } from 'next/server';
import { backendClient } from '@/api/backendClient';
import { BACKEND_ENDPOINTS } from '@/api/endpoints';
import { readJsonObject } from '@/api/readJsonObject';
import {
  AUTH_COOKIE_NAME,
  extractCookieValue,
  getAuthCookieOptions,
} from '@/auth/cookies';
import { BaseLoginResponse } from '@/types/api.types';

/**
 * Handles security boundary validation for Owner authentications.
 * Emits a single clean HttpOnly cookie only after role verification passes.
 */
export async function POST(request: NextRequest) {
  try {
    const body = await readJsonObject(request);
    if (!body) {
      return NextResponse.json(
        { status: 400, message: 'Invalid request body.' },
        { status: 400 }
      );
    }

    const { data: responseData, setCookies } =
      await backendClient.postWithSetCookie<BaseLoginResponse>(
        BACKEND_ENDPOINTS.AUTH.LOGIN,
        body
      );

    const accessToken = extractCookieValue(setCookies, AUTH_COOKIE_NAME);

    if (!accessToken) {
      return NextResponse.json(
        {
          status: 400,
          message: responseData.message || 'Invalid credentials or account locked.',
        },
        { status: 400 }
      );
    }

    if (responseData.role !== 'OWNER') {
      return NextResponse.json(
        { status: 403, message: 'This account is not an owner account.' },
        { status: 403 }
      );
    }

    const response = NextResponse.json(
      {
        message: 'Authentication successful',
        role: 'OWNER',
        email: responseData.email,
      },
      { status: 200 }
    );

    response.cookies.set({
      name: AUTH_COOKIE_NAME,
      value: accessToken,
      ...getAuthCookieOptions(),
    });

    return response;
  } catch (error: unknown) {
    const err = error as { status?: number; message?: string };
    return NextResponse.json(
      {
        status: err.status || 500,
        message: err.message || 'An unexpected error occurred during authentication.',
      },
      { status: err.status || 500 }
    );
  }
}
