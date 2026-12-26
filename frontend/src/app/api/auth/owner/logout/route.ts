import { NextResponse } from 'next/server';
import {
  AUTH_COOKIE_NAME,
  getAuthCookieOptions,
  getAuthToken,
} from '@/auth/cookies';
import { backendClient } from '@/api/backendClient';
import { BACKEND_ENDPOINTS } from '@/api/endpoints';

/**
 * Fully evicts the local session and notifies the backend when a token is available.
 * Emits a single matching Set-Cookie deletion header without global mutable state.
 */
export async function POST() {
  const token = await getAuthToken();

  try {
    if (token) {
      await backendClient.post<{ message: string }>(
        BACKEND_ENDPOINTS.AUTH.LOGOUT,
        {},
        {
          token,
          headers: {
            'Refresh-Token': token,
          },
        }
      );
    }
  } catch (error) {
    console.warn('Backend logout notification failed; clearing client session anyway.', error);
  }

  const response = NextResponse.json(
    { message: 'Session successfully invalidated' },
    { status: 200 }
  );

  response.cookies.set({
    name: AUTH_COOKIE_NAME,
    value: '',
    ...getAuthCookieOptions(0),
  });

  return response;
}
