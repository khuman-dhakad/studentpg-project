import { NextRequest, NextResponse } from 'next/server';
import { backendClient } from '@/api/backendClient';
import { BACKEND_ENDPOINTS } from '@/api/endpoints';
import { readJsonObject } from '@/api/readJsonObject';
import {
  NO_STORE_HEADERS,
  proxyErrorResponse,
  validateProxyMutation,
} from '@/lib/proxySecurity';

export async function POST(request: NextRequest) {
  const securityError = validateProxyMutation(request);
  if (securityError) return securityError;

  try {
    const body = await readJsonObject(request);
    if (!body) {
      return NextResponse.json(
        { success: false, message: 'Invalid request body' },
        { status: 400, headers: NO_STORE_HEADERS }
      );
    }

    const email = typeof body.email === 'string' ? body.email.trim().toLowerCase() : '';
    if (!email) {
      return NextResponse.json(
        { success: false, message: 'Email is required' },
        { status: 400, headers: NO_STORE_HEADERS }
      );
    }

    const response = await backendClient.post<{ success?: boolean; message?: string }>(
      BACKEND_ENDPOINTS.OWNERS.FORGOT_PASSWORD,
      { email }
    );

    return NextResponse.json(
      {
        success: true,
        message: response?.message || 'If an account exists with this email, a reset code has been sent.',
      },
      { headers: NO_STORE_HEADERS }
    );
  } catch (error: unknown) {
    return proxyErrorResponse(error, 'Failed to send OTP', 500);
  }
}
