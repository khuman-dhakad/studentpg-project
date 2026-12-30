import { NextRequest, NextResponse } from 'next/server';
import { backendClient } from '@/api/backendClient';
import { BACKEND_ENDPOINTS } from '@/api/endpoints';
import {
  MAX_UPLOAD_REQUEST_BYTES,
  NO_STORE_HEADERS,
  proxyErrorResponse,
  readBoundedFormData,
  validateProxyMutation,
} from '@/lib/proxySecurity';

type RouteContext = { params: Promise<{ id: string }> };

interface BackendMessageResponse {
  success?: boolean;
  message?: string;
}

function extractMessage(result: unknown, fallback: string): string {
  if (typeof result === 'string' && result.trim()) return result;
  if (result && typeof result === 'object' && 'message' in result) {
    const msg = (result as BackendMessageResponse).message;
    if (typeof msg === 'string' && msg.trim()) return msg;
  }
  return fallback;
}

export async function POST(request: NextRequest, context: RouteContext) {
  const securityError = validateProxyMutation(request, {
    maxBodyBytes: MAX_UPLOAD_REQUEST_BYTES,
  });
  if (securityError) return securityError;

  const parsed = await readBoundedFormData(request, MAX_UPLOAD_REQUEST_BYTES);
  if ('error' in parsed) return parsed.error;

  try {
    const { id } = await context.params;
    const queryExpectedVersion = request.nextUrl.searchParams.get('expectedVersion');
    if (!parsed.formData.has('expectedVersion') && queryExpectedVersion !== null) {
      parsed.formData.append('expectedVersion', queryExpectedVersion);
    }
    const feedback = await backendClient.post<BackendMessageResponse | string>(
      BACKEND_ENDPOINTS.PGS.IMAGES(id),
      parsed.formData
    );
    return NextResponse.json(
      {
        success: true,
        message: extractMessage(feedback, 'Images uploaded successfully.'),
      },
      { headers: NO_STORE_HEADERS }
    );
  } catch (error: unknown) {
    return proxyErrorResponse(error, 'Image upload failed.', 400);
  }
}

export async function PUT(request: NextRequest, context: RouteContext) {
  const securityError = validateProxyMutation(request, {
    maxBodyBytes: MAX_UPLOAD_REQUEST_BYTES,
  });
  if (securityError) return securityError;

  const parsed = await readBoundedFormData(request, MAX_UPLOAD_REQUEST_BYTES);
  if ('error' in parsed) return parsed.error;

  try {
    const { id } = await context.params;
    const queryPublicId = request.nextUrl.searchParams.get('publicId');
    if (!parsed.formData.has('publicId') && queryPublicId !== null) {
      parsed.formData.append('publicId', queryPublicId);
    }
    const queryExpectedVersion = request.nextUrl.searchParams.get('expectedVersion');
    if (!parsed.formData.has('expectedVersion') && queryExpectedVersion !== null) {
      parsed.formData.append('expectedVersion', queryExpectedVersion);
    }
    const feedback = await backendClient.put<BackendMessageResponse | string>(
      BACKEND_ENDPOINTS.PGS.IMAGES(id),
      parsed.formData
    );
    return NextResponse.json(
      {
        success: true,
        message: extractMessage(feedback, 'Image replaced successfully.'),
      },
      { headers: NO_STORE_HEADERS }
    );
  } catch (error: unknown) {
    return proxyErrorResponse(error, 'Image replacement failed.', 400);
  }
}

export async function DELETE(request: NextRequest, context: RouteContext) {
  const securityError = validateProxyMutation(request);
  if (securityError) return securityError;

  try {
    const { id } = await context.params;
    const publicId = request.nextUrl.searchParams.get('publicId');
    const expectedVersion = request.nextUrl.searchParams.get('expectedVersion');

    if (!publicId) {
      return NextResponse.json(
        { success: false, status: 400, message: 'publicId is required.' },
        { status: 400, headers: NO_STORE_HEADERS }
      );
    }

    const params = new URLSearchParams({ publicId });
    if (expectedVersion !== null) {
      params.set('expectedVersion', expectedVersion);
    }
    const feedback = await backendClient.delete<BackendMessageResponse | string>(
      `${BACKEND_ENDPOINTS.PGS.IMAGES(id)}?${params.toString()}`
    );

    return NextResponse.json(
      {
        success: true,
        message: extractMessage(feedback, 'Image deleted successfully.'),
      },
      { headers: NO_STORE_HEADERS }
    );
  } catch (error: unknown) {
    return proxyErrorResponse(error, 'Image deletion failed.', 400);
  }
}
