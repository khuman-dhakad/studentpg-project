import { NextRequest, NextResponse } from 'next/server';
import { backendClient } from '@/api/backendClient';
import { BACKEND_ENDPOINTS } from '@/api/endpoints';
import {
  NO_STORE_HEADERS,
  proxyErrorResponse,
  validateProxyMutation,
} from '@/lib/proxySecurity';

interface AdminActionResponse {
  message?: string;
}

async function handleApprove(
  request: NextRequest,
  context: { params: Promise<{ id: string }> }
) {
  const securityError = validateProxyMutation(request);
  if (securityError) return securityError;

  try {
    const { id: rawId } = await context.params;
    const id = rawId?.trim();
    if (!id) {
      return NextResponse.json(
        { message: 'PG ID is required.' },
        { status: 400, headers: NO_STORE_HEADERS }
      );
    }

    const forwardBody: Record<string, unknown> = {};
    const rawBody = await request.text().catch(() => '');
    if (rawBody.trim()) {
      let parsed: Record<string, unknown>;
      try {
        parsed = JSON.parse(rawBody) as Record<string, unknown>;
      } catch {
        return NextResponse.json(
          { message: 'Invalid JSON request body.' },
          { status: 400, headers: NO_STORE_HEADERS }
        );
      }
      if (parsed && typeof parsed === 'object' && 'expectedVersion' in parsed) {
        forwardBody.expectedVersion = parsed.expectedVersion;
      }
    }

    const response = await backendClient.put<AdminActionResponse | string>(
      BACKEND_ENDPOINTS.ADMIN.APPROVE_PG(id),
      forwardBody
    );

    const message =
      typeof response === 'string' && response.trim()
        ? response.trim()
        : typeof response === 'object' && response?.message
          ? response.message
          : 'PG approved successfully.';

    return NextResponse.json({ message }, { status: 200, headers: NO_STORE_HEADERS });
  } catch (error: unknown) {
    return proxyErrorResponse(error, 'Failed to approve PG.', 500);
  }
}

export async function PUT(request: NextRequest, context: { params: Promise<{ id: string }> }) {
  return handleApprove(request, context);
}

export async function PATCH(request: NextRequest, context: { params: Promise<{ id: string }> }) {
  return handleApprove(request, context);
}
