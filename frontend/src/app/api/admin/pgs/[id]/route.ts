import { NextRequest, NextResponse } from 'next/server';
import { backendClient } from '@/api/backendClient';
import { BACKEND_ENDPOINTS } from '@/api/endpoints';
import { PG } from '@/types/pg.types';
import {
  NO_STORE_HEADERS,
  proxyErrorResponse,
  validateProxyMutation,
} from '@/lib/proxySecurity';

type RouteContext = { params: Promise<{ id: string }> };

export async function GET(_request: NextRequest, context: RouteContext) {
  try {
    const { id } = await context.params;
    const pg = await backendClient.get<PG>(BACKEND_ENDPOINTS.ADMIN.BY_ID(id));
    return NextResponse.json(pg, { headers: NO_STORE_HEADERS });
  } catch (error: unknown) {
    return proxyErrorResponse(error, 'PG not found.', 404);
  }
}

export async function PUT(request: NextRequest, context: RouteContext) {
  const securityError = validateProxyMutation(request);
  if (securityError) return securityError;

  try {
    const { id } = await context.params;
    const expectedVersion = request.nextUrl.searchParams.get('expectedVersion');
    const targetUrl =
      expectedVersion !== null
        ? `${BACKEND_ENDPOINTS.ADMIN.BY_ID(id)}?expectedVersion=${encodeURIComponent(expectedVersion)}`
        : BACKEND_ENDPOINTS.ADMIN.BY_ID(id);
    const body = await request.json();
    const updated = await backendClient.put<PG>(targetUrl, body);
    return NextResponse.json(updated, { headers: NO_STORE_HEADERS });
  } catch (error: unknown) {
    return proxyErrorResponse(error, 'Failed to update PG listing.', 400);
  }
}

export async function DELETE(request: NextRequest, context: RouteContext) {
  const securityError = validateProxyMutation(request);
  if (securityError) return securityError;

  try {
    const { id } = await context.params;
    const expectedVersion = request.nextUrl.searchParams.get('expectedVersion');
    const targetUrl =
      expectedVersion !== null
        ? `${BACKEND_ENDPOINTS.ADMIN.BY_ID(id)}?expectedVersion=${encodeURIComponent(expectedVersion)}`
        : BACKEND_ENDPOINTS.ADMIN.BY_ID(id);
    const result = await backendClient.delete<string | { message?: string }>(targetUrl);
    const message =
      typeof result === 'string'
        ? result
        : result?.message || 'PG deleted successfully.';
    return NextResponse.json({ success: true, message }, { headers: NO_STORE_HEADERS });
  } catch (error: unknown) {
    return proxyErrorResponse(error, 'Failed to delete PG listing.', 400);
  }
}
