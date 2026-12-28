import { NextRequest, NextResponse } from 'next/server';
import { backendClient } from '@/api/backendClient';
import { BACKEND_ENDPOINTS } from '@/api/endpoints';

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
  try {
    const contentType = request.headers.get('content-type') || '';
    if (!contentType.toLowerCase().includes('multipart/form-data')) {
      return NextResponse.json(
        { success: false, status: 415, message: 'Multipart form-data with image file is required.' },
        { status: 415 }
      );
    }

    const formData = await request.formData();
    const result = await backendClient.post<BackendMessageResponse | string>(
      BACKEND_ENDPOINTS.OWNERS.PROFILE_IMAGE,
      formData
    );
    return NextResponse.json({
      success: true,
      message: extractMessage(result, 'Profile image updated successfully.'),
    });
  } catch (error: unknown) {
    const err = error as { status?: number; message?: string };
    return NextResponse.json(
      { success: false, status: err.status || 400, message: err.message || 'Profile image upload failed.' },
      { status: err.status || 400 }
    );
  }
}
