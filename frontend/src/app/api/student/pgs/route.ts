import { NextRequest, NextResponse } from 'next/server';
import { backendClient } from '@/api/backendClient';
import { BACKEND_ENDPOINTS } from '@/api/endpoints';
import { proxyErrorResponse } from '@/lib/proxySecurity';

export async function GET(request: NextRequest) {
  try {
    const query = request.nextUrl.searchParams.toString();
    const endpoint = query
      ? `${BACKEND_ENDPOINTS.STUDENT.PGS}?${query}`
      : BACKEND_ENDPOINTS.STUDENT.PGS;
    const data = await backendClient.get<unknown>(endpoint);
    return NextResponse.json(data);
  } catch (error: unknown) {
    return proxyErrorResponse(error, 'Failed to fetch listings.', 500);
  }
}
