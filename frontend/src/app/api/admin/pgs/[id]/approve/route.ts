import { NextRequest, NextResponse } from 'next/server';

import { backendClient } from '@/api/backendClient';
import { BACKEND_ENDPOINTS } from '@/api/endpoints';

interface AdminActionResponse {
  message?: string;
}

interface BackendError {
  status?: number;
  message?: string;
}

async function handleApprove(
  request: NextRequest,
  context: {
    params: Promise<{ id: string }>;
  }
) {
  try {
    const { id: rawId } = await context.params;
    const id = rawId?.trim();

    if (!id) {
      return NextResponse.json(
        {
          message: 'PG ID is required.',
        },
        {
          status: 400,
        }
      );
    }

    const forwardBody: Record<string, unknown> = {};
    const rawBody = await request.text().catch(() => '');
    if (rawBody.trim()) {
      let parsed: Record<string, unknown>;
      try {
        parsed = JSON.parse(rawBody) as Record<string, unknown>;
      } catch {
        return NextResponse.json({ message: 'Invalid JSON request body.' }, { status: 400 });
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

    return NextResponse.json(
      {
        message,
      },
      {
        status: 200,
      }
    );
  } catch (error: unknown) {
    console.error('Admin approve PG error:', error);

    const status =
      typeof error === 'object' &&
      error !== null &&
      'status' in error &&
      typeof (error as BackendError).status === 'number'
        ? (error as BackendError).status!
        : 500;

    const message =
      typeof error === 'object' &&
      error !== null &&
      'message' in error &&
      typeof (error as BackendError).message === 'string'
        ? (error as BackendError).message!
        : 'Failed to approve PG.';

    return NextResponse.json(
      {
        message,
      },
      {
        status,
      }
    );
  }
}

export async function PUT(
  request: NextRequest,
  context: {
    params: Promise<{ id: string }>;
  }
) {
  return handleApprove(request, context);
}

export async function PATCH(
  request: NextRequest,
  context: {
    params: Promise<{ id: string }>;
  }
) {
  return handleApprove(request, context);
}