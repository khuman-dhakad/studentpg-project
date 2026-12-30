import { NextRequest, NextResponse } from 'next/server';
import { backendClient } from '@/api/backendClient';
import { BACKEND_ENDPOINTS } from '@/api/endpoints';
import { NO_STORE_HEADERS, proxyErrorResponse } from '@/lib/proxySecurity';

type RouteContext = { params: Promise<{ ownerId: string }> };

export async function GET(request: NextRequest, context: RouteContext) {
  try {
    const { ownerId } = await context.params;
    const trimmedId = ownerId?.trim();
    if (!trimmedId) {
      return NextResponse.json(
        { success: false, status: 400, message: 'Owner ID is required.' },
        { status: 400, headers: NO_STORE_HEADERS }
      );
    }

    const documentRef = request.nextUrl.searchParams.get('documentRef');
    const query = documentRef ? `?documentRef=${encodeURIComponent(documentRef)}` : '';
    const upstream = await backendClient.requestRaw(
      `${BACKEND_ENDPOINTS.ADMIN.OWNER_VERIFICATION_DOCUMENT(trimmedId)}${query}`,
      { method: 'GET' }
    );

    const bytes = await upstream.arrayBuffer();
    const headers = new Headers();
    headers.set('Content-Type', upstream.headers.get('content-type') || 'application/octet-stream');
    const contentDisposition = upstream.headers.get('content-disposition');
    if (contentDisposition) {
      headers.set('Content-Disposition', contentDisposition);
    }
    const upstreamDocRef = upstream.headers.get('x-document-ref');
    if (upstreamDocRef) {
      headers.set('X-Document-Ref', upstreamDocRef);
    }
    for (const [k, v] of Object.entries(NO_STORE_HEADERS)) {
      headers.set(k, v);
    }

    return new NextResponse(bytes, { status: upstream.status, headers });
  } catch (error: unknown) {
    return proxyErrorResponse(error, 'Failed to fetch verification document.', 500);
  }
}
