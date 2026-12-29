import React from 'react';
import type { Metadata } from 'next';
import { AdminLoginForm } from '@/features/auth/components/AdminLoginForm';
import { BackButton } from '@/components/common/BackButton';
import { StudentPGLogo } from '@/components/common/StudentPGLogo';

export const metadata: Metadata = {
  title: 'Admin Portal Login',
  description: 'Authorized personnel access terminal for StudentPG administration.',
  robots: {
    index: false,
    follow: false,
  },
};

export default function AdminLoginPage() {
  return (
    <div className="min-h-[100dvh] bg-white flex flex-col antialiased">
      <header className="sticky top-0 z-30 border-b border-[#E2E8F0] bg-white/95 backdrop-blur-md">
        <div className="mx-auto flex h-14 max-w-5xl items-center justify-between px-4 md:px-8">
          <BackButton fallbackHref="/" />
          <StudentPGLogo className="h-8" showTagline={false} />
        </div>
      </header>
      <div className="flex flex-1 flex-col items-center justify-center px-4 py-10">
        <AdminLoginForm />
        
        <p className="mt-6 text-center text-[10px] font-bold text-slate-400 uppercase tracking-widest">
          SECURE TERMINAL — UNAUTHORIZED ACCESS ATTEMPTS ARE LOGGED SYSTEMICALLY
        </p>
      </div>
    </div>
  );
}