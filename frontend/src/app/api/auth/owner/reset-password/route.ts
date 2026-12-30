import { NextRequest, NextResponse } from 'next/server';
import { backendClient } from '@/api/backendClient';
import { BACKEND_ENDPOINTS } from '@/api/endpoints';
import {
  NO_STORE_HEADERS,
  proxyErrorResponse,
  validateProxyMutation,
} from '@/lib/proxySecurity';

export async function POST(request: NextRequest) {
  const securityError = validateProxyMutation(request);
  if (securityError) return securityError;

  try {
    const body = await request.json();
    const response = await backendClient.post<unknown>(
      BACKEND_ENDPOINTS.OWNERS.RESET_PASSWORD,
      body
    );
    return NextResponse.json(response, { headers: NO_STORE_HEADERS });
  } catch (error: unknown) {
    return proxyErrorResponse(error, 'Password reset configuration rejected.', 400);
  }
}
