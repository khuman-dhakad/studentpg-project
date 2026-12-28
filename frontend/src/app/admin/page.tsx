'use client';

import React, { useState } from 'react';
import { AdminSidebar, AdminActiveView } from '@/components/admin/AdminSidebar';
import { AdminHeader } from '@/components/admin/AdminHeader';
import { AdminDashboardView } from '@/components/admin/AdminDashboardView';
import { AdminPGList } from '@/components/pg/AdminPGList';
import { OwnerVerificationQueue } from '@/components/admin/OwnerVerificationQueue';
import {
  useGetDashboardOverviewQuery,
  useGetAllPgsAdminQuery,
} from '@/features/admin-dashboard/api/adminApi';
import { useSessionQuery } from '@/features/auth/api/authApi';
import { ArrowLeft } from 'lucide-react';

export default function AdminDashboardPage() {
  const [activeView, setActiveView] = useState<AdminActiveView>('dashboard');
  const [mobileMenuOpen, setMobileMenuOpen] = useState(false);
  const [selectedStatus, setSelectedStatus] = useState<
    'ALL' | 'PENDING' | 'APPROVED' | 'REJECTED'
  >('ALL');

  const { data: overview, refetch: refetchOverview } = useGetDashboardOverviewQuery();
  const { data: session } = useSessionQuery();
  const { data: allPgs = [], refetch: refetchAllPgs } = useGetAllPgsAdminQuery();

  const pendingApprovalsCount =
    overview?.pendingApprovals ??
    allPgs.filter((p) => p.approvalStatus === 'PENDING').length;
  const rejectedCount =
    overview?.rejectedPgs ??
    allPgs.filter((p) => p.approvalStatus === 'REJECTED').length;
  const totalFeaturedCount = allPgs.filter((p) => p.isFeatured).length;

  const adminName =
    session?.profile?.name ||
    (session?.user?.email ? session.user.email.split('@')[0] : 'Admin');
  const adminRole = 'Administrator';

  const currentStatus: 'ALL' | 'PENDING' | 'APPROVED' | 'REJECTED' =
    activeView === 'approvals'
      ? 'PENDING'
      : activeView === 'rejected'
        ? 'REJECTED'
        : selectedStatus;

  const pgsToDisplay =
    currentStatus === 'ALL'
      ? allPgs
      : allPgs.filter((p) => p.approvalStatus === currentStatus);

  const handleViewChange = (view: AdminActiveView) => {
    setActiveView(view);
    if (view === 'approvals') setSelectedStatus('PENDING');
    else if (view === 'rejected') setSelectedStatus('REJECTED');
    else if (view === 'pg-listings') setSelectedStatus('ALL');
  };

  return (
    <div className="flex min-h-screen bg-[#f8fafc] text-slate-900 antialiased">
      <AdminSidebar
        activeView={activeView}
        onViewChange={handleViewChange}
        pendingApprovalsCount={pendingApprovalsCount}
        rejectedCount={rejectedCount}
        isOpenMobile={mobileMenuOpen}
        onCloseMobile={() => setMobileMenuOpen(false)}
      />

      <div className="flex flex-1 flex-col min-w-0">
        <AdminHeader
          onOpenMobileMenu={() => setMobileMenuOpen(true)}
          adminName={adminName}
          adminRole={adminRole}
          selectedCity="Bhopal"
        />

        <main className="flex-1 p-4 sm:p-6 lg:p-8 max-w-[1600px] w-full mx-auto">
          {activeView === 'dashboard' && (
            <AdminDashboardView
              onViewAllApprovals={() => handleViewChange('approvals')}
              onViewAllLocalities={() => handleViewChange('pg-listings')}
              onViewAllActivity={() => handleViewChange('pg-listings')}
            />
          )}

          {(activeView === 'pg-listings' || activeView === 'approvals' || activeView === 'rejected') && (
            <div className="flex flex-col gap-6">
              <div className="flex flex-wrap items-center justify-between gap-4 rounded-2xl border border-slate-200/80 bg-white p-6 shadow-xs">
                <div>
                  <button
                    type="button"
                    onClick={() => setActiveView('dashboard')}
                    className="inline-flex items-center gap-1.5 text-xs font-bold text-emerald-700 hover:text-emerald-800 mb-2 cursor-pointer"
                  >
                    <ArrowLeft className="h-3.5 w-3.5" />
                    <span>Back to Dashboard</span>
                  </button>
                  <h2 className="text-xl font-black text-slate-900 tracking-tight">
                    {activeView === 'approvals'
                      ? 'Pending PG Approvals Queue'
                      : activeView === 'rejected'
                        ? 'Rejected PG Listings'
                        : 'Total Listings (Full CRUD)'}
                  </h2>
                  <p className="text-xs text-slate-500 font-medium mt-1">
                    Review full details including masked Aadhaar, approve/reject with mandatory reason, toggle Publish/Unpublish, and manage up to 6 Featured PGs.
                  </p>
                </div>

                {activeView === 'pg-listings' && (
                  <div className="flex flex-wrap items-center gap-2">
                    {(['ALL', 'PENDING', 'APPROVED', 'REJECTED'] as const).map((st) => (
                      <button
                        key={st}
                        type="button"
                        onClick={() => setSelectedStatus(st)}
                        className={`rounded-xl px-3.5 py-1.5 text-xs font-bold transition-all cursor-pointer ${
                          selectedStatus === st
                            ? 'bg-emerald-700 text-white shadow-xs'
                            : 'bg-slate-100 text-slate-600 hover:bg-slate-200'
                        }`}
                      >
                        {st}
                      </button>
                    ))}
                  </div>
                )}
              </div>

              <div className="rounded-2xl border border-slate-200/80 bg-white p-6 shadow-xs">
                <AdminPGList
                  initialItems={pgsToDisplay}
                  totalFeaturedCount={totalFeaturedCount}
                  status={currentStatus}
                  onActionCompleted={() => {
                    refetchOverview();
                    refetchAllPgs();
                  }}
                />
              </div>
            </div>
          )}

          {activeView === 'owners' && (
            <div className="flex flex-col gap-6">
              <div className="rounded-2xl border border-slate-200/80 bg-white p-6 shadow-xs">
                <button
                  type="button"
                  onClick={() => setActiveView('dashboard')}
                  className="inline-flex items-center gap-1.5 text-xs font-bold text-emerald-700 hover:text-emerald-800 mb-2 cursor-pointer"
                >
                  <ArrowLeft className="h-3.5 w-3.5" />
                  <span>Back to Dashboard</span>
                </button>
                <h2 className="text-xl font-black text-slate-900 tracking-tight">
                  Property Owner Verification Queue
                </h2>
                <p className="text-xs text-slate-500 font-medium mt-1">
                  Audit legal identity documents (masked Aadhaar), verification status, and contact details for registered PG hosts.
                </p>
              </div>

              <OwnerVerificationQueue />
            </div>
          )}
        </main>
      </div>
    </div>
  );
}
