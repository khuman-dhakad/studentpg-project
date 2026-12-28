import type { Metadata } from 'next';
import Link from 'next/link';
import { notFound, permanentRedirect } from 'next/navigation';
import { ChevronRight, Info, MapPin } from 'lucide-react';
import { backendClient } from '@/api/backendClient';
import { BACKEND_ENDPOINTS } from '@/api/endpoints';
import { PGCard } from '@/components/pg/PGCard';
import { BackButton } from '@/components/common/BackButton';
import {
  getAreaBySlug,
  getAreaSearchQuery,
  getAreaSeoPath,
  POPULAR_AREAS,
} from '@/data/popularAreas';
import type { PagedResponse } from '@/types/api.types';
import type { PG } from '@/types/pg.types';

const SITE_URL = (process.env.NEXT_PUBLIC_SITE_URL || 'https://studentpg.in').replace(/\/+$/, '');

export function generateStaticParams() {
  return POPULAR_AREAS.map((area) => ({ slug: `pg-in-${area.slug}` }));
}

export async function generateMetadata({
  params,
}: {
  params: Promise<{ slug: string }>;
}): Promise<Metadata> {
  const { slug } = await params;
  const area = getAreaBySlug(slug);
  if (!area) {
    return {
      title: 'Area Not Found',
      description: 'The requested Bhopal student accommodation area could not be found.',
    };
  }

  const canonical = `${SITE_URL}${getAreaSeoPath(area)}`;
  const title = `PGs & Student Rooms in ${area.name}, Bhopal`;
  const description = `${area.description} Browse verified PGs, rooms, and flats near ${area.name}, Bhopal with direct owner call and WhatsApp contact.`;

  return {
    title,
    description,
    alternates: { canonical },
    openGraph: {
      title: `${title} | StudentPG`,
      description,
      url: canonical,
      siteName: 'StudentPG',
      type: 'website',
    },
  };
}

async function fetchAreaListings(query: string): Promise<PG[]> {
  try {
    const params = new URLSearchParams({
      q: query,
      city: 'Bhopal',
      page: '0',
      size: '20',
      sortBy: 'rent',
      direction: 'asc',
    });
    const res = await backendClient.get<PagedResponse<PG> | PG[]>(
      `${BACKEND_ENDPOINTS.SEARCH.TEXT}?${params.toString()}`,
      { next: { revalidate: 60, tags: ['public-pgs'] } }
    );
    return Array.isArray(res) ? res : res?.content ?? [];
  } catch {
    return [];
  }
}

export default async function BhopalAreaSeoPage({
  params,
}: {
  params: Promise<{ slug: string }>;
}) {
  const { slug } = await params;
  const area = getAreaBySlug(slug);
  if (!area) {
    notFound();
  }

  const canonicalPath = getAreaSeoPath(area);
  if (`/bhopal/${slug}` !== canonicalPath) {
    permanentRedirect(canonicalPath);
  }

  const query = getAreaSearchQuery(area);
  const listings = await fetchAreaListings(query);

  const breadcrumbJsonLd = {
    '@context': 'https://schema.org',
    '@type': 'BreadcrumbList',
    itemListElement: [
      { '@type': 'ListItem', position: 1, name: 'Home', item: SITE_URL },
      { '@type': 'ListItem', position: 2, name: 'Bhopal Areas', item: `${SITE_URL}/areas` },
      { '@type': 'ListItem', position: 3, name: area.name, item: `${SITE_URL}${canonicalPath}` },
    ],
  };

  return (
    <main className="min-h-screen bg-[#f8fafc] pb-24 antialiased">
      <script
        type="application/ld+json"
        dangerouslySetInnerHTML={{ __html: JSON.stringify(breadcrumbJsonLd).replace(/</g, '\\u003c') }}
      />

      <div className="border-b border-slate-200/80 bg-white">
        <div className="mx-auto max-w-5xl px-4 py-6 sm:px-6 sm:py-7">
          <div className="mb-3">
            <BackButton fallbackHref="/areas" />
          </div>
          <nav aria-label="Breadcrumb" className="mb-3 flex items-center gap-1.5 text-xs font-semibold text-slate-500">
            <Link href="/" className="hover:text-emerald-700">Home</Link>
            <ChevronRight className="h-3.5 w-3.5 text-slate-400" />
            <Link href="/areas" className="hover:text-emerald-700">Bhopal Areas</Link>
            <ChevronRight className="h-3.5 w-3.5 text-slate-400" />
            <span className="font-bold text-slate-900">{area.name}</span>
          </nav>

          <div className="inline-flex items-center gap-1.5 rounded-full border border-emerald-200 bg-emerald-50 px-3 py-1 text-[11px] font-black uppercase tracking-wider text-emerald-800">
            <MapPin className="h-3 w-3" />
            <span>{area.categoryLabel}</span>
          </div>

          <h1 className="mt-3 text-2xl font-black tracking-tight text-slate-900 sm:text-3xl">
            PGs, Hostels &amp; Rooms in {area.name}, Bhopal
          </h1>
          <p className="mt-2 max-w-2xl text-xs font-medium leading-relaxed text-slate-600 sm:text-sm">
            {area.description}
          </p>

          <div className="mt-4 flex flex-wrap gap-2">
            <Link
              href={`/search?q=${encodeURIComponent(query)}`}
              className="rounded-xl bg-[#059669] px-4 py-2 text-xs font-bold text-white hover:bg-[#047857]"
            >
              Filter by Rent &amp; Amenities
            </Link>
            <Link
              href="/areas"
              className="rounded-xl border border-slate-200 bg-white px-4 py-2 text-xs font-bold text-slate-700 hover:bg-slate-50"
            >
              Explore All Bhopal Areas
            </Link>
          </div>
        </div>
      </div>

      <section className="mx-auto max-w-5xl px-4 py-6 sm:px-6 space-y-4">
        <p className="text-xs font-bold text-slate-600">
          {listings.length} verified {listings.length === 1 ? 'listing' : 'listings'} found for {area.name}
        </p>

        {listings.length > 0 ? (
          <div className="space-y-3.5">
            {listings.map((listing) => (
              <PGCard key={listing.id} pg={listing} />
            ))}
          </div>
        ) : (
          <div className="rounded-3xl border border-dashed border-slate-200 bg-white p-10 text-center shadow-xs">
            <Info className="mx-auto mb-3 h-10 w-10 text-slate-300" />
            <h2 className="text-sm font-black text-slate-900">
              No verified listings in {area.name} right now
            </h2>
            <p className="mt-1 text-xs font-medium text-slate-500">
              Browse all verified student PGs across Bhopal or check back soon as new owners verify their listings.
            </p>
            <Link
              href="/search"
              className="mt-4 inline-flex rounded-xl bg-[#059669] px-5 py-2.5 text-xs font-bold text-white hover:bg-[#047857]"
            >
              Browse All Bhopal PGs
            </Link>
          </div>
        )}
      </section>
    </main>
  );
}
