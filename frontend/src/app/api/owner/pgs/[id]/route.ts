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
    const property = await backendClient.get<PG>(BACKEND_ENDPOINTS.PGS.BY_ID(id));
    return NextResponse.json(property, { headers: NO_STORE_HEADERS });
  } catch (error: unknown) {
    return proxyErrorResponse(error, 'Accommodation document not found.', 404);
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
        ? `${BACKEND_ENDPOINTS.PGS.BY_ID(id)}?expectedVersion=${encodeURIComponent(expectedVersion)}`
        : BACKEND_ENDPOINTS.PGS.BY_ID(id);
    const body = await request.json();
    const updatedProperty = await backendClient.put<PG>(targetUrl, body);
    return NextResponse.json(updatedProperty, { headers: NO_STORE_HEADERS });
  } catch (error: unknown) {
    return proxyErrorResponse(error, 'Accommodation modification declined.', 400);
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
        ? `${BACKEND_ENDPOINTS.PGS.BY_ID(id)}?expectedVersion=${encodeURIComponent(expectedVersion)}`
        : BACKEND_ENDPOINTS.PGS.BY_ID(id);
    const feedback = await backendClient.delete<string | { success?: boolean; message?: string }>(
      targetUrl
    );
    const message =
      typeof feedback === 'string'
        ? feedback
        : feedback?.message || 'PG deleted successfully.';
    return NextResponse.json({ success: true, message }, { headers: NO_STORE_HEADERS });
  } catch (error: unknown) {
    return proxyErrorResponse(error, 'Failed to delete listing.', 400);
  }
}
