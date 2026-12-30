import { NextRequest, NextResponse } from 'next/server';
import { backendClient } from '@/api/backendClient';
import { BACKEND_ENDPOINTS } from '@/api/endpoints';
import { PG } from '@/types/pg.types';

type RouteContext = { params: Promise<{ id: string }> };

export async function GET(_request: NextRequest, context: RouteContext) {
  try {
    const { id } = await context.params;
    const pg = await backendClient.get<PG>(BACKEND_ENDPOINTS.ADMIN.BY_ID(id));
    return NextResponse.json(pg);
  } catch (error: unknown) {
    const err = error as { status?: number; message?: string };
    return NextResponse.json(
      { success: false, status: err.status || 404, message: err.message || 'PG not found.' },
      { status: err.status || 404 }
    );
  }
}

export async function PUT(request: NextRequest, context: RouteContext) {
  try {
    const { id } = await context.params;
    const expectedVersion = request.nextUrl.searchParams.get('expectedVersion');
    const targetUrl =
      expectedVersion !== null
        ? `${BACKEND_ENDPOINTS.ADMIN.BY_ID(id)}?expectedVersion=${encodeURIComponent(expectedVersion)}`
        : BACKEND_ENDPOINTS.ADMIN.BY_ID(id);
    const body = await request.json();
    const updated = await backendClient.put<PG>(targetUrl, body);
    return NextResponse.json(updated);
  } catch (error: unknown) {
    const err = error as { status?: number; message?: string; errors?: unknown };
    return NextResponse.json(
      {
        success: false,
        status: err.status || 400,
        message: err.message || 'Failed to update PG listing.',
        errors: err.errors,
      },
      { status: err.status || 400 }
    );
  }
}

export async function DELETE(request: NextRequest, context: RouteContext) {
  try {
    const { id } = await context.params;
    const expectedVersion = request.nextUrl.searchParams.get('expectedVersion');
    const targetUrl =
      expectedVersion !== null
        ? `${BACKEND_ENDPOINTS.ADMIN.BY_ID(id)}?expectedVersion=${encodeURIComponent(expectedVersion)}`
        : BACKEND_ENDPOINTS.ADMIN.BY_ID(id);
    const result = await backendClient.delete<string | { message?: string }>(
      targetUrl
    );
    const message =
      typeof result === 'string'
        ? result
        : result?.message || 'PG deleted successfully.';
    return NextResponse.json({ success: true, message });
  } catch (error: unknown) {
    const err = error as { status?: number; message?: string };
    return NextResponse.json(
      { success: false, status: err.status || 400, message: err.message || 'Failed to delete PG listing.' },
      { status: err.status || 400 }
    );
  }
}
