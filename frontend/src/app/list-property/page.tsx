import type { Metadata } from 'next';
import Link from 'next/link';
import { LogIn, UserPlus, ShieldCheck, ArrowRight, Building2 } from 'lucide-react';
import { ROUTES } from '@/constants/routes';
import { BackButton } from '@/components/common/BackButton';

export const metadata: Metadata = {
  title: 'List Your Property — StudentPG Bhopal',
  description: 'Login or sign up as a PG owner on StudentPG Bhopal to list your property with zero brokerage.',
};

export default function ListPropertyEntryPage() {
  return (
    <main
      className="min-h-[calc(100vh-140px)] px-4 pt-6 pb-24 sm:py-12 antialiased"
      style={{ background: 'radial-gradient(ellipse 90% 60% at 50% 0%, #F0FDF4 0%, #FFFFFF 70%)' }}
    >
      <div className="mx-auto max-w-3xl">
        <div className="mb-6">
          <BackButton fallbackHref="/" />
        </div>
        <div className="text-center">
          <span className="inline-flex items-center gap-1.5 rounded-full border border-emerald-200 bg-emerald-50 px-3 py-1 text-[11px] font-black uppercase tracking-widest text-emerald-700">
            <Building2 className="h-3.5 w-3.5" />
            For Property Owners in Bhopal
          </span>
          <h1 className="mt-4 text-3xl font-black tracking-tight text-slate-900 sm:text-4xl">
            List Your Property on <span className="text-[#059669]">StudentPG</span>
          </h1>
          <p className="mx-auto mt-3 max-w-xl text-sm font-medium text-slate-600">
            Choose an option below to access your owner dashboard, submit your property details in 4 simple steps, and connect directly with students on call or WhatsApp.
          </p>
        </div>

        <div className="mt-10 grid grid-cols-1 gap-5 sm:grid-cols-2">
          <Link
            href={ROUTES.OWNER.LOGIN}
            className="group flex flex-col justify-between rounded-3xl border border-slate-200 bg-white p-7 shadow-xs transition-all hover:-translate-y-0.5 hover:border-emerald-300 hover:shadow-md"
          >
            <div>
              <div className="flex h-12 w-12 items-center justify-center rounded-2xl bg-slate-100 text-slate-800 transition-colors group-hover:bg-emerald-50 group-hover:text-emerald-700">
                <LogIn className="h-6 w-6" />
              </div>
              <h2 className="mt-5 text-xl font-black text-slate-900">
                Login with Email &amp; Password
              </h2>
              <p className="mt-2 text-xs leading-relaxed font-medium text-slate-500">
                Already have an owner account? Sign in to manage your existing listings, check approval status, or add a new property.
              </p>
            </div>
            <span className="mt-6 inline-flex items-center gap-1.5 text-sm font-bold text-slate-900 group-hover:text-[#059669]">
              <span>Continue to Login</span>
              <ArrowRight className="h-4 w-4 transition-transform group-hover:translate-x-0.5" />
            </span>
          </Link>

          <Link
            href={ROUTES.OWNER.REGISTER}
            className="group flex flex-col justify-between rounded-3xl border-2 border-emerald-500/40 bg-emerald-50/40 p-7 shadow-xs transition-all hover:-translate-y-0.5 hover:border-emerald-600 hover:bg-emerald-50/70 hover:shadow-md"
          >
            <div>
              <div className="flex h-12 w-12 items-center justify-center rounded-2xl bg-[#059669] text-white">
                <UserPlus className="h-6 w-6" />
              </div>
              <h2 className="mt-5 text-xl font-black text-slate-900">
                Sign Up
              </h2>
              <p className="mt-2 text-xs leading-relaxed font-medium text-slate-600">
                New owner? Create your account with your business/PG name and email, verify via OTP, and jump straight to your owner dashboard.
              </p>
            </div>
            <span className="mt-6 inline-flex items-center gap-1.5 text-sm font-bold text-[#047857]">
              <span>Create Owner Account</span>
              <ArrowRight className="h-4 w-4 transition-transform group-hover:translate-x-0.5" />
            </span>
          </Link>
        </div>

        <div className="mt-8 flex items-center justify-center gap-2 rounded-2xl border border-slate-200/80 bg-white px-4 py-3 text-xs font-semibold text-slate-600">
          <ShieldCheck className="h-4 w-4 shrink-0 text-emerald-600" />
          <span>Zero brokerage • Verified owner KYC • Listings go live after team verification within 24 hours.</span>
        </div>
      </div>
    </main>
  );
}
