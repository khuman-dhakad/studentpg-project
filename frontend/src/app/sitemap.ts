import type { MetadataRoute } from 'next';
import { backendClient } from '@/api/backendClient';
import { BACKEND_ENDPOINTS } from '@/api/endpoints';
import { getAreaSeoPath, POPULAR_AREAS } from '@/data/popularAreas';
import type { PagedResponse } from '@/types/api.types';
import type { PG } from '@/types/pg.types';

export const dynamic = 'force-dynamic';

const SITE_URL = (process.env.NEXT_PUBLIC_SITE_URL || 'https://studentpg.in').replace(/\/+$/, '');

export default async function sitemap(): Promise<MetadataRoute.Sitemap> {
  const staticRoutes: MetadataRoute.Sitemap = [
    '',
    '/areas',
    '/search',
    '/about',
    '/contact',
    '/how-it-works',
    '/privacy-policy',
    '/terms-of-owner',
    '/support',
    '/list-property',
  ].map((path) => ({
    url: `${SITE_URL}${path}`,
    changeFrequency: path === '' || path === '/search' ? 'daily' : 'weekly',
    priority: path === '' ? 1.0 : path === '/areas' || path === '/search' ? 0.9 : 0.6,
  }));

  const areaRoutes: MetadataRoute.Sitemap = POPULAR_AREAS.map((area) => ({
    url: `${SITE_URL}${getAreaSeoPath(area)}`,
    changeFrequency: 'daily',
    priority: area.featured ? 0.9 : 0.8,
  }));

  let listingRoutes: MetadataRoute.Sitemap = [];
  try {
    const res = await backendClient.get<PagedResponse<PG> | PG[]>(
      `${BACKEND_ENDPOINTS.STUDENT.PGS}?page=0&size=200`,
      { cache: 'no-store' }
    );
    const items = Array.isArray(res) ? res : res?.content ?? [];
    listingRoutes = items
      .filter((pg) => pg?.id && pg.approvalStatus === 'APPROVED' && pg.published !== false)
      .map((pg) => ({
        url: `${SITE_URL}/pg/${encodeURIComponent(pg.id)}`,
        changeFrequency: 'daily' as const,
        priority: 0.85,
      }));
  } catch {
    // Graceful fallback when backend API is unreachable at build time
    listingRoutes = [];
  }

  return [...staticRoutes, ...areaRoutes, ...listingRoutes];
}
