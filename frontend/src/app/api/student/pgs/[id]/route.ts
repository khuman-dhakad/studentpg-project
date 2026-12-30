import { NextRequest, NextResponse } from 'next/server';
import { backendClient } from '@/api/backendClient';
import { BACKEND_ENDPOINTS } from '@/api/endpoints';
import { proxyErrorResponse } from '@/lib/proxySecurity';

type RouteContext = { params: Promise<{ id: string }> };

export async function GET(_request: NextRequest, context: RouteContext) {
  try {
    const { id } = await context.params;
    const trimmedId = id?.trim();
    if (!trimmedId) {
      return NextResponse.json({ success: false, status: 400, message: 'PG ID is required.' }, { status: 400 });
    }
    const data = await backendClient.get<unknown>(BACKEND_ENDPOINTS.STUDENT.BY_ID(trimmedId));
    return NextResponse.json(data);
  } catch (error: unknown) {
    return proxyErrorResponse(error, 'Listing not found.', 404);
  }
}
