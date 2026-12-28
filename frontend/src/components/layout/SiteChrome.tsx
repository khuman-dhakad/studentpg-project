'use client';

import type React from 'react';
import { usePathname } from 'next/navigation';
import { SiteHeader } from '@/components/layout/SiteHeader';
import { SiteFooter } from '@/components/layout/SiteFooter';
import { BottomNav } from '@/components/layout/BottomNav';

export function SiteChrome({ children }: { children: React.ReactNode }) {
  const pathname = usePathname();
  const isFilterPage = pathname === '/filter';
  const isPgDetails = pathname?.startsWith('/pg/');
  const isAuthPage =
    pathname === '/owner/login' ||
    pathname === '/owner/register' ||
    pathname === '/owner/forgot-password' ||
    pathname === '/admin/login';
  const isOwnerPanelRoute =
    pathname === '/owner/dashboard' ||
    pathname === '/owner/add-pg' ||
    pathname?.startsWith('/owner/add-pg/') ||
    pathname?.startsWith('/owner/edit-pg') ||
    pathname === '/owner/settings' ||
    pathname === '/owner/profile';
  const isAdminPanelRoute = pathname?.startsWith('/admin') && pathname !== '/admin/login';
  const showBottomNav = !isOwnerPanelRoute && !isAdminPanelRoute && pathname !== '/admin/login';

  if (isOwnerPanelRoute || isAdminPanelRoute || pathname === '/admin/login') {
    return <>{children}</>;
  }

  if (isAuthPage || isFilterPage) {
    return (
      <>
        {children}
        {showBottomNav && <BottomNav />}
      </>
    );
  }

  if (isPgDetails) {
    return (
      <>
        {children}
        <SiteFooter />
        <BottomNav />
      </>
    );
  }

  return (
    <>
      <SiteHeader />
      {children}
      <SiteFooter />
      <BottomNav />
    </>
  );
}
