import { NextRequest, NextResponse } from 'next/server';
import { backendClient } from '@/api/backendClient';
import { BACKEND_ENDPOINTS } from '@/api/endpoints';
import {
  NO_STORE_HEADERS,
  proxyErrorResponse,
  validateProxyMutation,
} from '@/lib/proxySecurity';

interface RejectRequestBody {
  reason?: unknown;
  expectedVersion?: unknown;
}

interface AdminActionResponse {
  message?: string;
}

const MAX_REJECTION_REASON_LENGTH = 1000;

async function handleReject(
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

    let body: RejectRequestBody;
    try {
      body = (await request.json()) as RejectRequestBody;
    } catch {
      return NextResponse.json(
        { message: 'Invalid JSON request body.' },
        { status: 400, headers: NO_STORE_HEADERS }
      );
    }

    const reason = typeof body.reason === 'string' ? body.reason.trim() : '';
    if (!reason) {
      return NextResponse.json(
        { message: 'Rejection reason is required.' },
        { status: 400, headers: NO_STORE_HEADERS }
      );
    }
    if (reason.length > MAX_REJECTION_REASON_LENGTH) {
      return NextResponse.json(
        { message: `Rejection reason cannot exceed ${MAX_REJECTION_REASON_LENGTH} characters.` },
        { status: 400, headers: NO_STORE_HEADERS }
      );
    }

    const forwardBody: { reason: string; expectedVersion?: unknown } = { reason };
    if ('expectedVersion' in body) {
      forwardBody.expectedVersion = body.expectedVersion;
    }

    const response = await backendClient.post<AdminActionResponse | string>(
      BACKEND_ENDPOINTS.ADMIN.REJECT_PG(id),
      forwardBody
    );

    const message =
      typeof response === 'string' && response.trim()
        ? response.trim()
        : typeof response === 'object' && response?.message
          ? response.message
          : 'PG rejected successfully.';

    return NextResponse.json({ message }, { status: 200, headers: NO_STORE_HEADERS });
  } catch (error: unknown) {
    return proxyErrorResponse(error, 'Failed to reject PG.', 500);
  }
}

export async function POST(request: NextRequest, context: { params: Promise<{ id: string }> }) {
  return handleReject(request, context);
}

export async function PATCH(request: NextRequest, context: { params: Promise<{ id: string }> }) {
  return handleReject(request, context);
}
