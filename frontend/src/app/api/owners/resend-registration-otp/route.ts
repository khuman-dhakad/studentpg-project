import { NextRequest, NextResponse } from 'next/server';
import { backendClient } from '@/api/backendClient';
import { BACKEND_ENDPOINTS } from '@/api/endpoints';
import {
  NO_STORE_HEADERS,
  proxyErrorResponse,
  validateProxyMutation,
} from '@/lib/proxySecurity';

export async function POST(request: NextRequest) {
  const securityError = validateProxyMutation(request);
  if (securityError) return securityError;

  try {
    const rawBody = await request.text();
    const upstream = await backendClient.requestRaw(
      BACKEND_ENDPOINTS.OWNERS.RESEND_REGISTRATION_OTP,
      {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json',
          Accept: 'application/json',
        },
        body: rawBody,
      }
    );
    const text = await upstream.text();
    const response = new NextResponse(text, {
      status: upstream.status,
      headers: {
        'Content-Type': upstream.headers.get('content-type') || 'application/json',
        ...NO_STORE_HEADERS,
      },
    });
    const retryAfter = upstream.headers.get('retry-after');
    if (retryAfter) {
      response.headers.set('Retry-After', retryAfter);
    }
    return response;
  } catch (error: unknown) {
    return proxyErrorResponse(error, 'Failed to resend verification code.', 400);
  }
}
