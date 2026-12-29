import { NextRequest, NextResponse } from 'next/server';
import { backendClient } from '@/api/backendClient';
import { BACKEND_ENDPOINTS } from '@/api/endpoints';
import { PG } from '@/types/pg.types';

type RouteContext = { params: Promise<{ id: string }> };

export async function PATCH(request: NextRequest, context: RouteContext) {
  try {
    const { id } = await context.params;
    const body = await request.json();
    const updated = await backendClient.patch<PG>(BACKEND_ENDPOINTS.ADMIN.FEATURED_PG(id), body);
    return NextResponse.json(updated);
  } catch (error: unknown) {
    const err = error as { status?: number; message?: string };
    return NextResponse.json(
      { success: false, status: err.status || 409, message: err.message || 'Failed to update featured status.' },
      { status: err.status || 409 }
    );
  }
}
