import { NextRequest, NextResponse } from 'next/server';
import { backendClient } from '@/api/backendClient';
import { BACKEND_ENDPOINTS } from '@/api/endpoints';
import {
  NO_STORE_HEADERS,
  proxyErrorResponse,
  validateProxyMutation,
} from '@/lib/proxySecurity';

type RouteContext = { params: Promise<{ ownerId: string }> };

export async function PATCH(request: NextRequest, context: RouteContext) {
  const securityError = validateProxyMutation(request);
  if (securityError) return securityError;

  try {
    const { ownerId } = await context.params;
    const trimmedId = ownerId?.trim();
    if (!trimmedId) {
      return NextResponse.json(
        { success: false, status: 400, message: 'Owner ID is required.' },
        { status: 400, headers: NO_STORE_HEADERS }
      );
    }

    const rawBody = await request.text();
    const upstream = await backendClient.requestRaw(
      BACKEND_ENDPOINTS.ADMIN.APPROVE_OWNER_VERIFICATION(trimmedId),
      {
        method: 'PATCH',
        headers: {
          'Content-Type': 'application/json',
          Accept: 'application/json, text/plain',
        },
        body: rawBody,
      }
    );
    const text = await upstream.text();
    return new NextResponse(text, {
      status: upstream.status,
      headers: {
        'Content-Type': upstream.headers.get('content-type') || 'text/plain; charset=utf-8',
        ...NO_STORE_HEADERS,
      },
    });
  } catch (error: unknown) {
    return proxyErrorResponse(error, 'Failed to approve owner verification.', 400);
  }
}
