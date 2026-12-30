import { NextRequest, NextResponse } from 'next/server';
import { backendClient } from '@/api/backendClient';
import { BACKEND_ENDPOINTS } from '@/api/endpoints';
import { PG } from '@/types/pg.types';
import {
  NO_STORE_HEADERS,
  proxyErrorResponse,
  validateProxyMutation,
} from '@/lib/proxySecurity';

export async function GET(_request: NextRequest) {
  try {
    const properties = await backendClient.get<PG[]>(BACKEND_ENDPOINTS.PGS.OWNER_LISTINGS);
    return NextResponse.json(properties, { headers: NO_STORE_HEADERS });
  } catch (error: unknown) {
    return proxyErrorResponse(error, 'Failed to sync owner accommodation records.', 500);
  }
}

export async function POST(request: NextRequest) {
  const securityError = validateProxyMutation(request);
  if (securityError) return securityError;

  try {
    const body = await request.json();
    const createdProperty = await backendClient.post<{ success: boolean; message: string }>(
      BACKEND_ENDPOINTS.PGS.OWNER_LISTINGS,
      body
    );
    return NextResponse.json(createdProperty, { headers: NO_STORE_HEADERS });
  } catch (error: unknown) {
    return proxyErrorResponse(error, 'Accommodation creation rejected.', 400);
  }
}
