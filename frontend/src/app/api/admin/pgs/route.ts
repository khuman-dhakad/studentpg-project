import { NextRequest, NextResponse } from 'next/server';
import { backendClient } from '@/api/backendClient';
import { BACKEND_ENDPOINTS } from '@/api/endpoints';
import { PG } from '@/types/pg.types';
import {
  NO_STORE_HEADERS,
  proxyErrorResponse,
  validateProxyMutation,
} from '@/lib/proxySecurity';

export async function GET(request: NextRequest) {
  try {
    const queryString = request.nextUrl.searchParams.toString();
    const endpoint = queryString
      ? `${BACKEND_ENDPOINTS.ADMIN.PGS}?${queryString}`
      : `${BACKEND_ENDPOINTS.ADMIN.PGS}?size=100`;

    const properties = await backendClient.get<PG[] | { content?: PG[] }>(endpoint);
    return NextResponse.json(properties, { headers: NO_STORE_HEADERS });
  } catch (error: unknown) {
    return proxyErrorResponse(error, 'Failed to retrieve administrative listings.', 500);
  }
}

export async function POST(request: NextRequest) {
  const securityError = validateProxyMutation(request);
  if (securityError) return securityError;

  try {
    const body = await request.json();
    const created = await backendClient.post<PG>(BACKEND_ENDPOINTS.ADMIN.PGS, body);
    return NextResponse.json(created, { status: 201, headers: NO_STORE_HEADERS });
  } catch (error: unknown) {
    return proxyErrorResponse(error, 'Failed to create PG listing.', 400);
  }
}
