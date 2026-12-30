import { NextResponse } from 'next/server';
import { backendClient } from '@/api/backendClient';
import { BACKEND_ENDPOINTS } from '@/api/endpoints';
import { PG } from '@/types/pg.types';
import { NO_STORE_HEADERS, proxyErrorResponse } from '@/lib/proxySecurity';

export async function GET() {
  try {
    const pendingProperties = await backendClient.get<PG[]>(BACKEND_ENDPOINTS.ADMIN.PENDING_PGS);
    return NextResponse.json(pendingProperties, { headers: NO_STORE_HEADERS });
  } catch (error: unknown) {
    return proxyErrorResponse(error, 'Failed to sync unapproved accommodations.', 500);
  }
}
