import { NextResponse } from 'next/server';
import { backendClient } from '@/api/backendClient';
import { BACKEND_ENDPOINTS } from '@/api/endpoints';
import { AdminStats } from '@/types/admin.types';
import { NO_STORE_HEADERS, proxyErrorResponse } from '@/lib/proxySecurity';

export async function GET() {
  try {
    const analyticalStats = await backendClient.get<AdminStats>(BACKEND_ENDPOINTS.ADMIN.STATS);
    return NextResponse.json(analyticalStats, { headers: NO_STORE_HEADERS });
  } catch (error: unknown) {
    return proxyErrorResponse(error, 'Failed to compute backend metrics.', 500);
  }
}
