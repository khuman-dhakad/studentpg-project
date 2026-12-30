import { NextRequest } from 'next/server';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { GET as publicPgsGet } from '@/app/api/public/pgs/route';
import { PUT as ownerPgPut, DELETE as ownerPgDelete } from '@/app/api/owner/pgs/[id]/route';
import { PUT as ownerImagesPut, DELETE as ownerImagesDelete } from '@/app/api/owner/pgs/[id]/images/route';
import { PUT as approvePgPut } from '@/app/api/admin/pgs/[id]/approve/route';
import { POST as rejectPgPost } from '@/app/api/admin/pgs/[id]/reject/route';

const { backendGet, backendPut, backendPost, backendDelete } = vi.hoisted(() => ({
  backendGet: vi.fn(),
  backendPut: vi.fn(),
  backendPost: vi.fn(),
  backendDelete: vi.fn(),
}));

vi.mock('@/api/backendClient', () => ({
  backendClient: {
    get: backendGet,
    put: backendPut,
    post: backendPost,
    patch: vi.fn(),
    delete: backendDelete,
  },
}));

const TEST_CSRF = '0123456789abcdef0123456789abcdef.1900000000.sig';
const csrfHeaders = (extra: Record<string, string> = {}) => ({
  origin: 'http://localhost:3000',
  'sec-fetch-site': 'same-origin',
  cookie: `csrf_token=${TEST_CSRF}`,
  'X-CSRF-Token': TEST_CSRF,
  ...extra,
});

describe('Batch 3 Next.js API proxy forwarding', () => {
  beforeEach(() => {
    backendGet.mockReset();
    backendPut.mockReset();
    backendPost.mockReset();
    backendDelete.mockReset();
  });

  it('forwards q to /api/search while keeping Bhopal filter and forwards expectedVersion across proxies', async () => {
    backendGet.mockResolvedValue({ content: [], totalElements: 2, totalPages: 1 });
    await publicPgsGet(new NextRequest('http://localhost:3000/api/public/pgs?city=Bhopal&q=MP+Nagar&maxRent=8000'));
    expect(backendGet).toHaveBeenCalledWith(expect.stringContaining('/api/search?'));
    expect(backendGet).toHaveBeenCalledWith(expect.stringContaining('city=Bhopal'));
    expect(backendGet).toHaveBeenCalledWith(expect.stringContaining('q=MP+Nagar'));

    backendPut.mockResolvedValue({ message: 'ok' });
    await ownerPgPut(
      new NextRequest('http://localhost:3000/api/owner/pgs/pg-1?expectedVersion=0', {
        method: 'PUT',
        headers: csrfHeaders(),
        body: JSON.stringify({ pgName: 'A' }),
      }),
      { params: Promise.resolve({ id: 'pg-1' }) }
    );
    expect(backendPut).toHaveBeenCalledWith('/api/owner/pgs/pg-1?expectedVersion=0', { pgName: 'A' });

    backendDelete.mockResolvedValue({ message: 'deleted' });
    await ownerPgDelete(
      new NextRequest('http://localhost:3000/api/owner/pgs/pg-1?expectedVersion=legacy', {
        method: 'DELETE',
        headers: csrfHeaders(),
      }),
      { params: Promise.resolve({ id: 'pg-1' }) }
    );
    expect(backendDelete).toHaveBeenCalledWith('/api/owner/pgs/pg-1?expectedVersion=legacy');

    const fd = new FormData();
    fd.append('publicId', 'studentpg/a');
    fd.append('expectedVersion', '0');
    fd.append('image', new Blob(['png'], { type: 'image/png' }), 'a.png');
    await ownerImagesPut(
      new NextRequest('http://localhost:3000/api/owner/pgs/pg-1/images', {
        method: 'PUT',
        headers: csrfHeaders(),
        body: fd,
      }),
      { params: Promise.resolve({ id: 'pg-1' }) }
    );
    expect(backendPut).toHaveBeenCalledWith('/api/owner/pgs/pg-1/images', expect.any(FormData));

    await ownerImagesDelete(
      new NextRequest('http://localhost:3000/api/owner/pgs/pg-1/images?publicId=studentpg%2Fa&expectedVersion=0', {
        method: 'DELETE',
        headers: csrfHeaders(),
      }),
      { params: Promise.resolve({ id: 'pg-1' }) }
    );
    expect(backendDelete).toHaveBeenCalledWith('/api/owner/pgs/pg-1/images?publicId=studentpg%2Fa&expectedVersion=0');

    await approvePgPut(
      new NextRequest('http://localhost:3000/api/admin/pgs/pg-1/approve', {
        method: 'PUT',
        headers: csrfHeaders(),
        body: JSON.stringify({ expectedVersion: 0 }),
      }),
      { params: Promise.resolve({ id: 'pg-1' }) }
    );
    expect(backendPut).toHaveBeenCalledWith('/api/admin/pgs/pg-1/approve', { expectedVersion: 0 });

    backendPost.mockResolvedValue({ message: 'rejected' });
    await rejectPgPost(
      new NextRequest('http://localhost:3000/api/admin/pgs/pg-1/reject', {
        method: 'POST',
        headers: csrfHeaders(),
        body: JSON.stringify({ reason: 'Blurry photos', expectedVersion: 'legacy' }),
      }),
      { params: Promise.resolve({ id: 'pg-1' }) }
    );
    expect(backendPost).toHaveBeenCalledWith('/api/admin/pgs/pg-1/reject', {
      reason: 'Blurry photos',
      expectedVersion: 'legacy',
    });
  });

  it('rejects non-multipart PUT on owner images proxy with 415', async () => {
    const res = await ownerImagesPut(
      new NextRequest('http://localhost:3000/api/owner/pgs/pg-1/images', {
        method: 'PUT',
        headers: csrfHeaders({ 'Content-Type': 'application/json' }),
        body: JSON.stringify({ publicId: 'studentpg/a' }),
      }),
      { params: Promise.resolve({ id: 'pg-1' }) }
    );
    expect(res.status).toBe(415);
    expect(backendPut).not.toHaveBeenCalled();
  });
});
