import { NextRequest, NextResponse } from 'next/server';
import { backendClient } from '@/api/backendClient';
import { BACKEND_ENDPOINTS } from '@/api/endpoints';
import { proxyErrorResponse } from '@/lib/proxySecurity';

export async function GET(request: NextRequest) {
  try {
    const query = request.nextUrl.searchParams.toString();
    const endpoint = query
      ? `${BACKEND_ENDPOINTS.SEARCH.TEXT}?${query}`
      : BACKEND_ENDPOINTS.SEARCH.TEXT;
    const data = await backendClient.get<unknown>(endpoint);
    return NextResponse.json(data);
  } catch (error: unknown) {
    return proxyErrorResponse(error, 'Search failed.', 500);
  }
}
