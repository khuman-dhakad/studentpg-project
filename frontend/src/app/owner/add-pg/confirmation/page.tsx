import type { Metadata } from 'next';
import Link from 'next/link';
import { CheckCircle2, ArrowRight, PlusCircle, ShieldCheck } from 'lucide-react';
import { ROUTES } from '@/constants/routes';
import { BackButton } from '@/components/common/BackButton';

export const metadata: Metadata = {
  title: 'Property Submitted',
  description: 'Your property submission has been received and is pending verification.',
};

export default function AddPgConfirmationPage() {
  return (
    <div className="flex min-h-[calc(100vh-140px)] flex-col items-center justify-center bg-white px-4 py-8 antialiased">
      <div className="mb-4 w-full max-w-xl">
        <BackButton fallbackHref={ROUTES.OWNER.DASHBOARD} label="Back to Dashboard" />
      </div>
      <section
        className="w-full max-w-xl rounded-2xl border border-emerald-100 p-8 text-center shadow-xs sm:p-10"
        style={{ background: 'linear-gradient(180deg, #F0FDF4 0%, #FFFFFF 38%)' }}
      >
        <div className="mx-auto flex h-16 w-16 items-center justify-center rounded-full bg-emerald-50 text-[#059669]">
          <CheckCircle2 className="h-9 w-9" />
        </div>

        <h1 className="mt-5 text-2xl font-black tracking-tight text-slate-900 sm:text-3xl">
          Thank You for Submitting!
        </h1>

        <p className="mt-3 text-sm font-semibold leading-relaxed text-slate-700">
          Thank you for registering your property. Our team will verify and update your details within 24 hours.
        </p>

        <div className="mt-6 flex items-start gap-2.5 rounded-2xl border border-emerald-100 bg-emerald-50/70 p-4 text-left text-xs font-medium text-emerald-900">
          <ShieldCheck className="mt-0.5 h-4 w-4 shrink-0 text-[#059669]" />
          <span>
            Your property is currently listed under <strong>Pending Listings</strong> on your dashboard. Once our team approves both your owner verification and listing details, it will appear under <strong>Approved</strong> and become visible publicly to students in Bhopal.
          </span>
        </div>

        <div className="mt-7 flex flex-col gap-3 sm:flex-row sm:justify-center">
          <Link
            href={ROUTES.OWNER.DASHBOARD}
            className="inline-flex items-center justify-center gap-1.5 rounded-xl bg-[#059669] px-6 py-3 text-xs font-black text-white shadow-xs transition hover:bg-[#047857]"
          >
            <span>Go to Owner Dashboard</span>
            <ArrowRight className="h-4 w-4" />
          </Link>
          <Link
            href={ROUTES.OWNER.ADD_PG}
            className="inline-flex items-center justify-center gap-1.5 rounded-xl border border-slate-200 bg-white px-6 py-3 text-xs font-bold text-slate-700 transition hover:bg-slate-50"
          >
            <PlusCircle className="h-4 w-4" />
            <span>Add Another Listing</span>
          </Link>
        </div>
      </section>
    </div>
  );
}
