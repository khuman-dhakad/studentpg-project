import { NextRequest, NextResponse } from 'next/server';
import { backendClient } from '@/api/backendClient';
import {
  NO_STORE_HEADERS,
  proxyErrorResponse,
  validateProxyMutation,
} from '@/lib/proxySecurity';

export async function DELETE(request: NextRequest) {
  const securityError = validateProxyMutation(request);
  if (securityError) return securityError;

  try {
    const publicId = request.nextUrl.searchParams.get('publicId');

    if (!publicId) {
      return NextResponse.json(
        { success: false, message: 'publicId is required.' },
        { status: 400, headers: NO_STORE_HEADERS }
      );
    }

    const response = await backendClient.delete<{ success?: boolean; message?: string }>(
      `/api/owner/pgs/images/unassigned?publicId=${encodeURIComponent(publicId)}`
    );

    return NextResponse.json(response, { headers: NO_STORE_HEADERS });
  } catch (error: unknown) {
    return proxyErrorResponse(error, 'Image cleanup failed.', 400);
  }
}
