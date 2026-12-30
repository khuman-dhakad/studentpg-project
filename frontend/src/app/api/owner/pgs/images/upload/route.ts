import { NextRequest, NextResponse } from 'next/server';
import { backendClient } from '@/api/backendClient';
import { BACKEND_ENDPOINTS } from '@/api/endpoints';
import { PGImage } from '@/types/pg.types';
import {
  MAX_UPLOAD_REQUEST_BYTES,
  NO_STORE_HEADERS,
  proxyErrorResponse,
  readBoundedFormData,
  validateProxyMutation,
} from '@/lib/proxySecurity';

export async function POST(request: NextRequest) {
  const securityError = validateProxyMutation(request, {
    maxBodyBytes: MAX_UPLOAD_REQUEST_BYTES,
  });
  if (securityError) return securityError;

  const parsed = await readBoundedFormData(request, MAX_UPLOAD_REQUEST_BYTES);
  if ('error' in parsed) return parsed.error;

  try {
    const result = await backendClient.post<PGImage>(
      BACKEND_ENDPOINTS.PGS.UPLOAD_IMAGE,
      parsed.formData
    );
    return NextResponse.json(result, { headers: NO_STORE_HEADERS });
  } catch (error: unknown) {
    return proxyErrorResponse(error, 'Image upload failed.', 400);
  }
}
