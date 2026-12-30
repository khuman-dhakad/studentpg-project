import { NextResponse } from 'next/server';
import { backendClient } from '@/api/backendClient';
import { BACKEND_ENDPOINTS } from '@/api/endpoints';
import { AdminSuggestion } from '@/types/admin.types';
import { NO_STORE_HEADERS, proxyErrorResponse } from '@/lib/proxySecurity';

export async function GET() {
  try {
    const recommendations = await backendClient.get<AdminSuggestion[]>(BACKEND_ENDPOINTS.ADMIN.SUGGESTIONS);
    return NextResponse.json(recommendations, { headers: NO_STORE_HEADERS });
  } catch (error: unknown) {
    return proxyErrorResponse(error, 'Failed to compile index lookups.', 500);
  }
}
