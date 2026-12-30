import { NextResponse } from 'next/server';
import { backendClient } from '@/api/backendClient';
import { BACKEND_ENDPOINTS } from '@/api/endpoints';
import { AdminDashboardOverview } from '@/types/admin.types';
import { NO_STORE_HEADERS, proxyErrorResponse } from '@/lib/proxySecurity';

export async function GET() {
  try {
    const overview = await backendClient.get<AdminDashboardOverview>(
      BACKEND_ENDPOINTS.ADMIN.DASHBOARD_OVERVIEW
    );
    return NextResponse.json(overview, { headers: NO_STORE_HEADERS });
  } catch (error: unknown) {
    return proxyErrorResponse(error, 'Failed to compute dashboard metrics.', 500);
  }
}
