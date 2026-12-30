import {
  createApi,
  fetchBaseQuery,
} from '@reduxjs/toolkit/query/react';

import type {
  BaseQueryFn,
  FetchArgs,
  FetchBaseQueryError,
} from '@reduxjs/toolkit/query';

import { CACHE_TAGS_LIST } from '@/api/tagTypes';
import {
  CSRF_HEADER_NAME,
  clearCsrfCache,
  getCsrfToken,
} from '@/lib/csrfClient';

const MUTATION_METHODS = new Set(['POST', 'PUT', 'PATCH', 'DELETE']);
const CSRF_ROTATING_ENDPOINTS = new Set([
  '/api/auth/login',
  '/api/auth/logout',
  '/api/owners/verify-registration',
  '/api/owners/verify-email-change',
  '/api/owners/change-password',
]);

/* =========================================================
 * RAW BASE QUERY (Option B: same-origin Next.js /api/* proxy)
 * ========================================================= */

const rawBaseQuery = fetchBaseQuery({
  baseUrl: '',
  credentials: 'same-origin',
  prepareHeaders: (headers) => {
    headers.set('Accept', 'application/json');
    return headers;
  },
});

/* =========================================================
 * AUTH + CSRF-AWARE BASE QUERY
 * ========================================================= */

const baseQueryWithAuthHandling: BaseQueryFn<
  string | FetchArgs,
  unknown,
  FetchBaseQueryError
> = async (args, api, extraOptions) => {
  const fetchArgs: FetchArgs =
    typeof args === 'string' ? { url: args, method: 'GET' } : { ...args };
  const method = (fetchArgs.method || 'GET').toUpperCase();

  if (MUTATION_METHODS.has(method)) {
    try {
      const csrfToken = await getCsrfToken();
      const headers = new Headers(fetchArgs.headers as HeadersInit | undefined);
      headers.set(CSRF_HEADER_NAME, csrfToken);
      fetchArgs.headers = headers;
    } catch {
      return {
        error: {
          status: 403,
          data: { message: 'Unable to verify request security token. Please refresh and try again.' },
        },
      };
    }
  }

  const result = await rawBaseQuery(fetchArgs, api, extraOptions);

  if (result.error?.status === 401) {
    console.warn('Authentication required. Session cookie missing or expired.');
  }

  if (!result.error && CSRF_ROTATING_ENDPOINTS.has(fetchArgs.url.split('?')[0] || '')) {
    clearCsrfCache();
  }

  return result;
};

/* =========================================================
 * BASE API
 * ========================================================= */

export const baseApi = createApi({
  reducerPath: 'baseApi',

  baseQuery: baseQueryWithAuthHandling,

  tagTypes: CACHE_TAGS_LIST,

  endpoints: () => ({}),
});