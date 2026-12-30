import { NextRequest, NextResponse } from 'next/server';
import { backendClient } from '@/api/backendClient';
import { BACKEND_ENDPOINTS } from '@/api/endpoints';
import { PG } from '@/types/pg.types';

type RouteContext = { params: Promise<{ id: string }> };

/**
 * Fetches an isolated accommodation details structure for editing contexts.
 */
export async function GET(request: NextRequest, context: RouteContext) {
  try {
    const { id } = await context.params;
    const property = await backendClient.get<PG>(BACKEND_ENDPOINTS.PGS.BY_ID(id));
    return NextResponse.json(property);
  } catch (error: unknown) {
    const err = error as { status?: number; message?: string };
    return NextResponse.json(
      { status: err.status || 404, message: err.message || 'Accommodation document not found.' },
      { status: err.status || 404 }
    );
  }
}

/**
 * Updates properties of an existing custom accommodation node.
 */
export async function PUT(request: NextRequest, context: RouteContext) {
  try {
    const { id } = await context.params;
    const expectedVersion = request.nextUrl.searchParams.get('expectedVersion');
    const targetUrl =
      expectedVersion !== null
        ? `${BACKEND_ENDPOINTS.PGS.BY_ID(id)}?expectedVersion=${encodeURIComponent(expectedVersion)}`
        : BACKEND_ENDPOINTS.PGS.BY_ID(id);
    const body = await request.json();
    const updatedProperty = await backendClient.put<PG>(targetUrl, body);
    return NextResponse.json(updatedProperty);
  } catch (error: unknown) {
    const err = error as { status?: number; message?: string; errors?: unknown };
    return NextResponse.json(
      { status: err.status || 400, message: err.message || 'Accommodation modification declined.', errors: err.errors },
      { status: err.status || 400 }
    );
  }
}

/**
 * Permanently drops an accommodation document node from the global registers.
 */
export async function DELETE(request: NextRequest, context: RouteContext) {
  try {
    const { id } = await context.params;
    const expectedVersion = request.nextUrl.searchParams.get('expectedVersion');
    const targetUrl =
      expectedVersion !== null
        ? `${BACKEND_ENDPOINTS.PGS.BY_ID(id)}?expectedVersion=${encodeURIComponent(expectedVersion)}`
        : BACKEND_ENDPOINTS.PGS.BY_ID(id);
    const feedback = await backendClient.delete<string | { success?: boolean; message?: string }>(
      targetUrl
    );
    const message =
      typeof feedback === 'string'
        ? feedback
        : feedback?.message || 'PG deleted successfully.';
    return NextResponse.json({ success: true, message });
  } catch (error: unknown) {
    const err = error as { status?: number; message?: string };
    return NextResponse.json(
      { success: false, status: err.status || 400, message: err.message || 'Failed to delete listing.' },
      { status: err.status || 400 }
    );
  }
}