import { NextRequest, NextResponse } from 'next/server';
import { backendClient } from '@/api/backendClient';
import { BACKEND_ENDPOINTS } from '@/api/endpoints';
import { PG } from '@/types/pg.types';

export async function GET(request: NextRequest) {
  try {
    const queryString = request.nextUrl.searchParams.toString();
    const endpoint = queryString
      ? `${BACKEND_ENDPOINTS.ADMIN.PGS}?${queryString}`
      : `${BACKEND_ENDPOINTS.ADMIN.PGS}?size=100`;

    const properties = await backendClient.get<PG[] | { content?: PG[] }>(endpoint);
    return NextResponse.json(properties);
  } catch (error: unknown) {
    const err = error as { status?: number; message?: string };
    return NextResponse.json(
      {
        success: false,
        status: err.status || 500,
        message: err.message || 'Failed to retrieve administrative listings.',
      },
      { status: err.status || 500 }
    );
  }
}

export async function POST(request: NextRequest) {
  try {
    const body = await request.json();
    const created = await backendClient.post<PG>(BACKEND_ENDPOINTS.ADMIN.PGS, body);
    return NextResponse.json(created, { status: 201 });
  } catch (error: unknown) {
    const err = error as { status?: number; message?: string; errors?: unknown };
    return NextResponse.json(
      {
        success: false,
        status: err.status || 400,
        message: err.message || 'Failed to create PG listing.',
        errors: err.errors,
      },
      { status: err.status || 400 }
    );
  }
}
