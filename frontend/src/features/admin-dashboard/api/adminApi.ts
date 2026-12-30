import { baseApi } from '@/api/baseApi';
import { PG } from '@/types/pg.types';
import { AdminStats, AdminSuggestion, AdminDashboardOverview } from '@/types/admin.types';
import { BACKEND_ENDPOINTS } from '@/api/endpoints';
import { CACHE_TAGS } from '@/api/tagTypes';

export const adminApi = baseApi.injectEndpoints({
  endpoints: (builder) => ({
    getAdminStats: builder.query<AdminStats, void>({
      query: () => ({
        url: BACKEND_ENDPOINTS.ADMIN.STATS,
        method: 'GET',
      }),
      providesTags: [CACHE_TAGS.ADMIN_STATS],
    }),
    getDashboardOverview: builder.query<AdminDashboardOverview, void>({
      query: () => ({
        url: BACKEND_ENDPOINTS.ADMIN.DASHBOARD_OVERVIEW,
        method: 'GET',
      }),
      providesTags: [CACHE_TAGS.ADMIN_STATS, CACHE_TAGS.ADMIN_PENDING],
    }),
    getPendingPgs: builder.query<PG[], void>({
      query: () => ({
        url: `${BACKEND_ENDPOINTS.ADMIN.PENDING_PGS}?size=100`,
        method: 'GET',
      }),
      transformResponse: (response: PG[] | { content?: PG[] }) =>
        Array.isArray(response) ? response : response?.content ?? [],
      providesTags: [CACHE_TAGS.ADMIN_PENDING],
    }),
    getAllPgsAdmin: builder.query<PG[], void>({
      query: () => ({
        url: `${BACKEND_ENDPOINTS.ADMIN.PGS}?size=100`,
        method: 'GET',
      }),
      transformResponse: (response: PG[] | { content?: PG[] }) =>
        Array.isArray(response) ? response : response?.content ?? [],
      providesTags: [CACHE_TAGS.ADMIN_PENDING, CACHE_TAGS.ADMIN_STATS],
    }),
    approvePg: builder.mutation<{ message: string }, { id: string; expectedVersion: number | 'legacy' }>({
      query: ({ id, expectedVersion }) => ({
        url: BACKEND_ENDPOINTS.ADMIN.APPROVE_PG(id),
        method: 'PATCH',
        body: { expectedVersion },
      }),
      invalidatesTags: [
        CACHE_TAGS.ADMIN_PENDING,
        CACHE_TAGS.ADMIN_STATS,
        CACHE_TAGS.PUBLIC_PGS,
      ],
    }),
    rejectPg: builder.mutation<{ message: string }, { id: string; reason: string; expectedVersion: number | 'legacy' }>({
      query: ({ id, reason, expectedVersion }) => ({
        url: BACKEND_ENDPOINTS.ADMIN.REJECT_PG(id),
        method: 'PATCH',
        body: { reason, expectedVersion },
      }),
      invalidatesTags: [
        CACHE_TAGS.ADMIN_PENDING,
        CACHE_TAGS.ADMIN_STATS,
        CACHE_TAGS.PUBLIC_PGS,
      ],
    }),
    getAdminSuggestions: builder.query<AdminSuggestion[], void>({
      query: () => ({
        url: BACKEND_ENDPOINTS.ADMIN.SUGGESTIONS,
        method: 'GET',
      }),
    }),
  }),
});

export const {
  useGetAdminStatsQuery,
  useGetDashboardOverviewQuery,
  useGetPendingPgsQuery,
  useGetAllPgsAdminQuery,
  useApprovePgMutation,
  useRejectPgMutation,
  useGetAdminSuggestionsQuery,
} = adminApi;