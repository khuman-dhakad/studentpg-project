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

export async function POST(request: NextRequest) {
  const securityError = validateProxyMutation(request, {
    maxBodyBytes: MAX_UPLOAD_REQUEST_BYTES,
  });
  if (securityError) return securityError;

  const parsed = await readBoundedFormData(request, MAX_UPLOAD_REQUEST_BYTES);
  if ('error' in parsed) return parsed.error;

  try {
    const result = await backendClient.post<BackendMessageResponse | string>(
      BACKEND_ENDPOINTS.OWNERS.PROFILE_IMAGE,
      parsed.formData
    );
    return NextResponse.json(
      {
        success: true,
        message: extractMessage(result, 'Profile image updated successfully.'),
      },
      { headers: NO_STORE_HEADERS }
    );
  } catch (error: unknown) {
    return proxyErrorResponse(error, 'Profile image upload failed.', 400);
  }
}

export async function DELETE(request: NextRequest) {
  const securityError = validateProxyMutation(request);
  if (securityError) return securityError;

  try {
    const result = await backendClient.delete<BackendMessageResponse | string>(
      BACKEND_ENDPOINTS.OWNERS.PROFILE_IMAGE
    );
    return NextResponse.json(
      {
        success: true,
        message: extractMessage(result, 'Profile image removed successfully.'),
      },
      { headers: NO_STORE_HEADERS }
    );
  } catch (error: unknown) {
    return proxyErrorResponse(error, 'Failed to remove profile image.', 400);
  }
}
