import React from 'react';

export default function AuthLayout({
  children,
}: {
  children: React.ReactNode;
}) {
  return (
    <main
      className="min-h-screen antialiased"
      style={{ background: 'radial-gradient(ellipse 90% 60% at 50% 0%, #F0FDF4 0%, #FFFFFF 65%)' }}
    >
      {children}
    </main>
  );
}