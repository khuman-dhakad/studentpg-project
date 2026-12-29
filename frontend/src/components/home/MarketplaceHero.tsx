'use client';

import { useState, useEffect, useRef } from 'react';
import { useRouter } from 'next/navigation';
import Image from 'next/image';
import {
  MapPin,
  Search,
  Building2,
  SlidersHorizontal,
  Loader2,
  X,
  ShieldCheck,
} from 'lucide-react';
import { useGetSearchSuggestionsQuery } from '@/features/pg-listing/api/pgApi';
import type { PGSuggestion } from '@/types/pg.types';

export function MarketplaceHero() {
  const router = useRouter();
  const [searchQuery, setSearchQuery] = useState('');
  const [debouncedQuery, setDebouncedQuery] = useState('');
  const [showSuggestions, setShowSuggestions] = useState(false);

  const searchContainerRef = useRef<HTMLDivElement>(null);

  // Debounce search query
  useEffect(() => {
    const handler = setTimeout(() => {
      setDebouncedQuery(searchQuery.trim());
    }, 300);
    return () => clearTimeout(handler);
  }, [searchQuery]);

  // Click outside listener for suggestions
  useEffect(() => {
    function handleClickOutside(event: MouseEvent) {
      if (
        searchContainerRef.current &&
        !searchContainerRef.current.contains(event.target as Node)
      ) {
        setShowSuggestions(false);
      }
    }
    document.addEventListener('mousedown', handleClickOutside);
    return () => document.removeEventListener('mousedown', handleClickOutside);
  }, []);

  const { data: suggestions = [], isFetching } = useGetSearchSuggestionsQuery(
    debouncedQuery,
    {
      skip: debouncedQuery.length < 2,
    }
  );

  const handleSearchSubmit = (term?: string) => {
    const q = (term ?? searchQuery).trim();
    const params = new URLSearchParams();

    if (q) {
      params.set('q', q);
    }

    setShowSuggestions(false);
    const queryString = params.toString();
    router.push(queryString ? `/search?${queryString}` : '/search');
  };

  const handleSuggestionClick = (suggestion: PGSuggestion) => {
    setSearchQuery(suggestion.pgName);
    setShowSuggestions(false);
    handleSearchSubmit(suggestion.pgName);
  };

  return (
    <section
      className="relative w-full pt-5 sm:pt-7 pb-6 sm:pb-8 border-b border-[#E2E8F0]/70 overflow-hidden"
      style={{
        background: 'radial-gradient(ellipse 90% 80% at 20% 0%, #F0FDF4 0%, #FFFFFF 68%)',
      }}
    >
      <div className="mx-auto max-w-7xl px-4 sm:px-6 lg:px-8 relative">

        {/* Mobile Upper-Right Student Visual (hidden on ultra-narrow <380px screens to prevent clipping) */}
        <div className="hidden min-[380px]:block absolute top-0 right-0 w-[34%] sm:w-[40%] max-w-[190px] aspect-[1024/682] pointer-events-none opacity-85 sm:opacity-100 lg:hidden z-0 overflow-hidden">
          <Image
            src="/hero-student.png"
            alt="StudentPG Accommodation in Bhopal"
            width={190}
            height={127}
            priority
            sizes="(max-width: 640px) 150px, 190px"
            className="w-full h-auto object-contain object-right-top"
          />
        </div>

        {/* Main Hero Layout */}
        <div className="flex flex-col lg:flex-row lg:items-center justify-between gap-6 lg:gap-8 relative z-10">

          {/* Left Column: Trust Badge, Headline, Subtitle, Search, Quick Filters */}
          <div className="w-full lg:max-w-xl xl:max-w-2xl">

            {/* 1. Factual Trust Badge */}
            <div className="inline-flex items-center gap-1.5 rounded-full bg-[#ECFDF5] border border-emerald-200/80 px-3 py-1 text-[11px] min-[360px]:text-xs font-bold text-[#047857] shadow-2xs mb-3 max-w-full">
              <ShieldCheck className="h-3.5 w-3.5 text-[#059669] shrink-0" />
              <span className="truncate">100% Brokerage-Free • Bhopal</span>
            </div>

            {/* 2. Headline */}
            <h1 className="text-xl min-[360px]:text-2xl sm:text-3xl md:text-4xl lg:text-[42px] font-black text-[#0F172A] tracking-tight leading-[1.16] min-[380px]:max-w-[76%] min-[540px]:max-w-none">
              Find Your Perfect <br />
              <span className="text-[#059669]">Student Accommodation</span>
            </h1>

            {/* 3. Subtitle */}
            <p className="mt-2 sm:mt-2.5 text-xs sm:text-sm font-medium text-[#64748B] leading-relaxed min-[380px]:max-w-[78%] min-[480px]:max-w-[85%] lg:max-w-lg">
              Verified PGs. Real Photos. No Brokerage. <br />
              A Safe, Comfortable &amp; Hassle-Free Stay.
            </p>

            {/* 4. Pill Search Bar */}
            <div
              ref={searchContainerRef}
              className="relative mt-5 w-full rounded-full border border-[#E2E8F0] bg-white p-1.5 shadow-[0_4px_20px_rgba(15,23,42,0.05)] transition-all focus-within:border-[#059669] focus-within:ring-4 focus-within:ring-[#059669]/10"
            >
              <div className="flex items-center gap-2 pl-2.5 sm:pl-3.5">
                <Search className="h-4 w-4 sm:h-5 sm:w-5 text-[#64748B] shrink-0" />
                <input
                  type="text"
                  value={searchQuery}
                  onChange={(e) => {
                    setSearchQuery(e.target.value);
                    setShowSuggestions(e.target.value.trim().length >= 2);
                  }}
                  onFocus={() => {
                    if (searchQuery.trim().length >= 2) setShowSuggestions(true);
                  }}
                  onKeyDown={(e) => {
                    if (e.key === 'Enter') {
                      e.preventDefault();
                      handleSearchSubmit();
                    }
                    if (e.key === 'Escape') {
                      setShowSuggestions(false);
                    }
                  }}
                  placeholder="Search locality, area or landmark..."
                  className="w-full min-w-0 bg-transparent py-2 text-xs sm:text-sm font-medium text-[#0F172A] placeholder:text-[#64748B] outline-none"
                  aria-label="Search locality, area or landmark in Bhopal"
                />

                {searchQuery && (
                  <button
                    type="button"
                    onClick={() => {
                      setSearchQuery('');
                      setShowSuggestions(false);
                    }}
                    className="p-1 rounded-full text-[#64748B] hover:text-[#0F172A] hover:bg-slate-100 mr-0.5 cursor-pointer"
                    aria-label="Clear search query"
                  >
                    <X className="h-4 w-4" />
                  </button>
                )}

                {isFetching && (
                  <Loader2 className="h-4 w-4 animate-spin text-[#059669] shrink-0 mr-1" />
                )}

                <button
                  type="button"
                  onClick={() => handleSearchSubmit()}
                  className="rounded-full bg-[#047857] hover:bg-[#059669] active:scale-[0.98] px-4 min-[360px]:px-6 py-2 min-[360px]:py-2.5 text-xs sm:text-sm font-bold text-white shadow-xs transition-all shrink-0 cursor-pointer"
                >
                  Search
                </button>
              </div>

              {/* Autocomplete Suggestions Dropdown */}
              {showSuggestions && suggestions.length > 0 && (
                <div className="absolute left-0 right-0 top-full mt-2 z-50 rounded-2xl border border-slate-200 bg-white p-2 shadow-2xl overflow-hidden">
                  <div className="px-3 py-1.5 text-[10px] font-black uppercase tracking-wider text-slate-400">
                    Matching PGs &amp; Localities
                  </div>
                  <div className="max-h-64 overflow-y-auto divide-y divide-slate-100">
                    {suggestions.map((item) => (
                      <button
                        key={item._id}
                        type="button"
                        onClick={() => handleSuggestionClick(item)}
                        className="flex w-full items-center gap-3 px-3 py-2 text-left hover:bg-slate-50 rounded-xl transition-colors cursor-pointer group"
                      >
                        <div className="flex h-8 w-8 shrink-0 items-center justify-center rounded-lg bg-emerald-50 text-emerald-600 group-hover:scale-105 transition-transform">
                          {item.pgName.toLowerCase().includes(searchQuery.toLowerCase()) ? (
                            <Building2 className="h-4 w-4" />
                          ) : (
                            <MapPin className="h-4 w-4" />
                          )}
                        </div>
                        <div className="min-w-0 flex-1">
                          <div className="text-xs sm:text-sm font-bold text-slate-900 truncate">
                            {item.pgName}
                          </div>
                          <div className="text-[11px] text-slate-500 truncate">
                            {[item.address, item.city, item.state].filter(Boolean).join(', ')}
                          </div>
                        </div>
                      </button>
                    ))}
                  </div>
                </div>
              )}
            </div>

            {/* 5. Quick Action Filter Pills */}
            <div className="mt-3 flex flex-wrap items-center gap-2 pb-1">
              <button
                type="button"
                onClick={() => {
                  const el = document.getElementById('popular-areas');
                  if (el) el.scrollIntoView({ behavior: 'smooth' });
                  else router.push('/search');
                }}
                className="inline-flex items-center gap-1.5 rounded-full border border-slate-200 bg-white px-3.5 py-1.5 text-xs font-semibold text-slate-700 shadow-2xs hover:border-emerald-300 hover:bg-emerald-50/50 hover:text-emerald-800 transition-all shrink-0 cursor-pointer"
              >
                <Building2 className="h-3.5 w-3.5 text-slate-500" />
                <span>Popular Areas</span>
              </button>

              <button
                type="button"
                onClick={() => router.push('/search')}
                className="inline-flex items-center gap-1.5 rounded-full border border-slate-200 bg-white px-3.5 py-1.5 text-xs font-semibold text-slate-700 shadow-2xs hover:border-emerald-300 hover:bg-emerald-50/50 hover:text-emerald-800 transition-all shrink-0 cursor-pointer"
              >
                <SlidersHorizontal className="h-3.5 w-3.5 text-slate-500" />
                <span>Filters</span>
              </button>
            </div>

          </div>

          {/* Right Column (Desktop): Student Visual */}
          <div className="hidden lg:flex lg:w-[46%] xl:w-[48%] items-center justify-end shrink-0 relative">
            <div className="relative w-full max-w-[540px] aspect-[1024/682]">
              <Image
                src="/hero-student.png"
                alt="StudentPG Accommodation in Bhopal - Better Stay Brighter Tomorrow"
                fill
                sizes="(max-width: 1280px) 480px, 540px"
                priority
                className="object-contain object-right"
              />
            </div>
          </div>

        </div>

      </div>
    </section>
  );
}
