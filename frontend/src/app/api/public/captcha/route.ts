import { NextResponse } from 'next/server';
import { backendClient } from '@/api/backendClient';
import { BACKEND_ENDPOINTS } from '@/api/endpoints';
import { NO_STORE_HEADERS, proxyErrorResponse } from '@/lib/proxySecurity';

export async function GET() {
  try {
    const upstream = await backendClient.requestRaw(BACKEND_ENDPOINTS.APP_API.CAPTCHA, {
      method: 'GET',
      headers: { Accept: 'application/json' },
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
    return response;
  } catch (error: unknown) {
    return proxyErrorResponse(error, 'Failed to load CAPTCHA.', 503);
  }
}
