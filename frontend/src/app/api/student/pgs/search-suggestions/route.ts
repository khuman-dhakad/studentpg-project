import { NextRequest, NextResponse } from 'next/server';
import { backendClient } from '@/api/backendClient';
import { BACKEND_ENDPOINTS } from '@/api/endpoints';
import { proxyErrorResponse } from '@/lib/proxySecurity';

export async function GET(request: NextRequest) {
  try {
    const q = request.nextUrl.searchParams.get('q') || '';
    const data = await backendClient.get<unknown>(
      `${BACKEND_ENDPOINTS.STUDENT.SEARCH_SUGGESTIONS}?q=${encodeURIComponent(q)}`
    );
    return NextResponse.json(data);
  } catch (error: unknown) {
    return proxyErrorResponse(error, 'Failed to fetch search suggestions.', 500);
  }
}
