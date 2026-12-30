import { NextRequest, NextResponse } from 'next/server';
import { backendClient } from '@/api/backendClient';
import { BACKEND_ENDPOINTS } from '@/api/endpoints';
import { OwnerProfile } from '@/types/owner.types';
import {
  NO_STORE_HEADERS,
  proxyErrorResponse,
  validateProxyMutation,
} from '@/lib/proxySecurity';

export async function GET() {
  try {
    const profile = await backendClient.get<OwnerProfile>(BACKEND_ENDPOINTS.OWNERS.PROFILE);
    return NextResponse.json(profile, { headers: NO_STORE_HEADERS });
  } catch (error: unknown) {
    return proxyErrorResponse(error, 'Failed to fetch owner profile.', 500);
  }
}

export async function PUT(request: NextRequest) {
  const securityError = validateProxyMutation(request);
  if (securityError) return securityError;

  try {
    const body = await request.json();
    const result = await backendClient.put<string | { success?: boolean; message?: string }>(
      BACKEND_ENDPOINTS.OWNERS.PROFILE,
      body
    );
    const message =
      typeof result === 'string'
        ? result
        : result?.message || 'Profile updated successfully.';
    return NextResponse.json({ success: true, message }, { headers: NO_STORE_HEADERS });
  } catch (error: unknown) {
    return proxyErrorResponse(error, 'Profile modification rejected.', 400);
  }
}
