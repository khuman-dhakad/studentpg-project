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

export async function PATCH(request: NextRequest, context: RouteContext) {
  const securityError = validateProxyMutation(request);
  if (securityError) return securityError;

  try {
    const { id } = await context.params;
    const body = await request.json();
    const updated = await backendClient.patch<PG>(BACKEND_ENDPOINTS.ADMIN.FEATURED_PG(id), body);
    return NextResponse.json(updated, { headers: NO_STORE_HEADERS });
  } catch (error: unknown) {
    return proxyErrorResponse(error, 'Failed to update featured status.', 409);
  }
}
