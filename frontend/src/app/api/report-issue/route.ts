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

export async function POST(request: NextRequest) {
  const securityError = validateProxyMutation(request, {
    maxBodyBytes: MAX_UPLOAD_REQUEST_BYTES,
  });
  if (securityError) return securityError;

  const parsed = await readBoundedFormData(request, MAX_UPLOAD_REQUEST_BYTES);
  if ('error' in parsed) return parsed.error;

  try {
    const upstream = await backendClient.requestRaw(BACKEND_ENDPOINTS.APP_API.REPORT_ISSUE, {
      method: 'POST',
      headers: { Accept: 'application/json' },
      body: parsed.formData,
    });
    const text = await upstream.text();
    const response = new NextResponse(text, {
      status: upstream.status,
      headers: {
        'Content-Type': upstream.headers.get('content-type') || 'application/json',
        ...NO_STORE_HEADERS,
      },
    });
    const retryAfter = upstream.headers.get('retry-after');
    if (retryAfter) {
      response.headers.set('Retry-After', retryAfter);
    }
    return response;
  } catch (error: unknown) {
    return proxyErrorResponse(error, 'Failed to submit issue report.', 500);
  }
}
