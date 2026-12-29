import { NextRequest, NextResponse } from 'next/server';
import { backendClient } from '@/api/backendClient';
import { BACKEND_ENDPOINTS } from '@/api/endpoints';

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
  try {
    const { id } = await context.params;
    const contentType = request.headers.get('content-type') || '';
    if (!contentType.toLowerCase().includes('multipart/form-data')) {
      return NextResponse.json(
        { success: false, status: 415, message: 'Multipart form-data with image files is required.' },
        { status: 415 }
      );
    }

    const formData = await request.formData();
    const feedback = await backendClient.post<BackendMessageResponse | string>(
      BACKEND_ENDPOINTS.PGS.IMAGES(id),
      formData
    );
    return NextResponse.json({
      success: true,
      message: extractMessage(feedback, 'Images uploaded successfully.'),
    });
  } catch (error: unknown) {
    const err = error as { status?: number; message?: string };
    return NextResponse.json(
      { success: false, status: err.status || 400, message: err.message || 'Image upload failed.' },
      { status: err.status || 400 }
    );
  }
}

export async function DELETE(
  request: NextRequest,
  context: RouteContext
) {
  try {
    const { id } = await context.params;
    const publicId = request.nextUrl.searchParams.get('publicId');

    if (!publicId) {
      return NextResponse.json(
        { success: false, status: 400, message: 'publicId is required.' },
        { status: 400 }
      );
    }

    const feedback = await backendClient.delete<BackendMessageResponse | string>(
      `${BACKEND_ENDPOINTS.PGS.IMAGES(id)}?publicId=${encodeURIComponent(publicId)}`
    );

    return NextResponse.json({
      success: true,
      message: extractMessage(feedback, 'Image deleted successfully.'),
    });
  } catch (error: unknown) {
    const err = error as { status?: number; message?: string };
    return NextResponse.json(
      {
        success: false,
        status: err.status || 400,
        message: err.message || 'Image deletion failed.',
      },
      { status: err.status || 400 }
    );
  }
}
