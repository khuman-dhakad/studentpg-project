import { NextRequest, NextResponse } from 'next/server';
import { backendClient } from '@/api/backendClient';
import { BACKEND_ENDPOINTS } from '@/api/endpoints';
import { NO_STORE_HEADERS, proxyErrorResponse } from '@/lib/proxySecurity';

export async function GET(request: NextRequest) {
  try {
    const status = request.nextUrl.searchParams.get('status') || 'PENDING';
    const query = `?status=${encodeURIComponent(status)}`;
    const upstream = await backendClient.requestRaw(
      `${BACKEND_ENDPOINTS.ADMIN.OWNER_VERIFICATIONS}${query}`,
      { method: 'GET', headers: { Accept: 'application/json' } }
    );
    const text = await upstream.text();
    const response = new NextResponse(text, {
      status: upstream.status,
      headers: {
        'Content-Type': upstream.headers.get('content-type') || 'application/json',
        ...NO_STORE_HEADERS,
      },
    });
    return response;
  } catch (error: unknown) {
    return proxyErrorResponse(error, 'Failed to fetch owner verifications.', 500);
  }
}
