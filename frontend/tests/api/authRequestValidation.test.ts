import { beforeEach, describe, expect, it, vi } from 'vitest';
import { NextRequest } from 'next/server';

vi.mock('@/api/backendClient', () => ({
  backendClient: {
    post: vi.fn(),
  },
}));

import { backendClient } from '@/api/backendClient';
import { POST as ownerForgotPassword } from '../../src/app/api/auth/owner/forgot-password/route';

const TEST_CSRF = '0123456789abcdef0123456789abcdef.1900000000.sig';

function requestWithBody(path: string, body: string) {
  return new NextRequest(`http://localhost:3000${path}`, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      origin: 'http://localhost:3000',
      'sec-fetch-site': 'same-origin',
      cookie: `csrf_token=${TEST_CSRF}`,
      'X-CSRF-Token': TEST_CSRF,
    },
    body,
  });
}

describe('Authentication request validation', () => {
  beforeEach(() => {
    vi.clearAllMocks();
  });

  it.each([
    '{invalid json',
    'null',
    '[]',
    JSON.stringify({ email: 123 }),
    JSON.stringify({ email: null }),
  ])('rejects invalid forgot-password request bodies without calling the backend: %s', async (body) => {
    const response = await ownerForgotPassword(requestWithBody('/api/auth/owner/forgot-password', body));

    expect(response.status).toBe(400);
    expect(backendClient.post).not.toHaveBeenCalled();
  });
});
