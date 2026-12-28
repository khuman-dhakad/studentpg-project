import { afterEach, describe, expect, it, vi } from 'vitest';
import { backendClient } from '@/api/backendClient';

describe('backendClient response parsing regression', () => {
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('returns plain-text body on HTTP 200 even if content-type claims JSON', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue(
        new Response('PG listing approved successfully.', {
          status: 200,
          headers: { 'content-type': 'application/json' },
        })
      )
    );

    const result = await backendClient.put<string>('/api/admin/pgs/abc/approve', {});
    expect(result).toBe('PG listing approved successfully.');
  });

  it('parses valid JSON message objects normally', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue(
        new Response(JSON.stringify({ message: 'PG listing approved successfully.' }), {
          status: 200,
          headers: { 'content-type': 'application/json' },
        })
      )
    );

    const result = await backendClient.put<{ message: string }>('/api/admin/pgs/abc/approve', {});
    expect(result.message).toBe('PG listing approved successfully.');
  });
});
