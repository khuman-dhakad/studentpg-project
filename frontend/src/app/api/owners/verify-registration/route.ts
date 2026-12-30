import { NextRequest, NextResponse } from 'next/server';
import { backendClient } from '@/api/backendClient';
import { BACKEND_ENDPOINTS } from '@/api/endpoints';
import {
  NO_STORE_HEADERS,
  forwardSetCookies,
  proxyErrorResponse,
  validateProxyMutation,
} from '@/lib/proxySecurity';

export async function POST(request: NextRequest) {
  const securityError = validateProxyMutation(request);
  if (securityError) return securityError;

  try {
    const rawBody = await request.text();
    let setCookies: string[] = [];
    const upstream = await backendClient.requestRaw(BACKEND_ENDPOINTS.OWNERS.VERIFY_REGISTRATION, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        Accept: 'application/json',
      },
      body: rawBody,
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
    const retryAfter = upstream.headers.get('retry-after');
    if (retryAfter) {
      response.headers.set('Retry-After', retryAfter);
    }
    return forwardSetCookies(response, setCookies);
  } catch (error: unknown) {
    return proxyErrorResponse(error, 'Verification failed.', 400);
  }
}
