// @vitest-environment jsdom
import React, { act } from 'react';
import { createRoot, type Root } from 'react-dom/client';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { toExpectedVersion, toJsonExpectedVersion, appendExpectedVersion } from '@/lib/pgVersion';
import { AdminPGList } from '@/components/pg/AdminPGList';
import FilterPage from '@/app/(public)/filter/page';
import OwnerDashboardPage from '@/app/owner/dashboard/page';
import type { PG } from '@/types/pg.types';

(globalThis as unknown as { IS_REACT_ACT_ENVIRONMENT: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
(globalThis as unknown as { React: typeof React }).React = React;

const pushMock = vi.fn();
let currentSearchParams = new URLSearchParams();

vi.mock('next/navigation', () => ({
  useRouter: () => ({ push: pushMock, back: vi.fn(), replace: vi.fn(), prefetch: vi.fn() }),
  useSearchParams: () => currentSearchParams,
  useParams: () => ({}),
}));

vi.mock('next/link', () => ({
  default: ({ href, children, ...rest }: React.AnchorHTMLAttributes<HTMLAnchorElement> & { href: string }) => (
    <a href={href} {...rest}>{children}</a>
  ),
}));

vi.mock('next/image', () => ({
  default: (props: React.ImgHTMLAttributes<HTMLImageElement> & { fill?: boolean }) => {
    const rest = { ...props };
    delete rest.fill;
    // eslint-disable-next-line @next/next/no-img-element
    return <img {...rest} alt={props.alt || ''} />;
  },
}));

vi.mock('@/features/auth/api/authApi', () => ({
  useSessionQuery: () => ({
    data: { isAuthenticated: true, user: { role: 'OWNER', email: 'owner@example.com' }, profile: { name: 'QA Owner' } },
  }),
}));

const { backendGet, backendPut, backendPost, backendDelete } = vi.hoisted(() => ({
  backendGet: vi.fn(),
  backendPut: vi.fn(),
  backendPost: vi.fn(),
  backendDelete: vi.fn(),
}));

vi.mock('@/api/backendClient', () => ({
  backendClient: {
    get: backendGet,
    put: backendPut,
    post: backendPost,
    patch: vi.fn(),
    delete: backendDelete,
  },
}));

const flush = async () => {
  await act(async () => {
    await Promise.resolve();
    await Promise.resolve();
    await Promise.resolve();
  });
};

const makePg = (overrides: Partial<PG> = {}): PG => ({
  id: 'pg-1',
  ownerId: 'owner-1',
  version: 0,
  pgName: 'MP Nagar Stay',
  description: 'Nice stay',
  address: 'Zone 1',
  landmark: 'MP Nagar',
  city: 'Bhopal',
  state: 'MP',
  pincode: '462011',
  rent: 6000,
  securityDeposit: 6000,
  noticePeriod: '1 Month',
  category: 'BOYS',
  gender: 'MALE',
  roomType: 'DOUBLE',
  propertyType: 'PG',
  foodAvailable: true,
  wifiAvailable: true,
  parkingAvailable: false,
  laundryAvailable: false,
  acAvailable: false,
  powerBackup: false,
  approvalStatus: 'APPROVED',
  published: true,
  isFeatured: false,
  ownerVerificationStatus: 'VERIFIED',
  images: [],
  ...overrides,
});

describe('Batch 3 helpers, API proxies, locality filter, and 409 conflict UI', () => {
  let container: HTMLDivElement;
  let root: Root;

  beforeEach(() => {
    backendGet.mockReset();
    backendPut.mockReset();
    backendPost.mockReset();
    backendDelete.mockReset();
    pushMock.mockReset();
    currentSearchParams = new URLSearchParams();
    container = document.createElement('div');
    document.body.appendChild(container);
    root = createRoot(container);
  });

  afterEach(async () => {
    await act(async () => {
      root.unmount();
    });
    container.remove();
    vi.unstubAllGlobals();
    vi.useRealTimers();
  });

  it('encodes numeric version 0 and legacy sentinel explicitly without falsy bugs', () => {
    expect(toExpectedVersion(0)).toBe('0');
    expect(toExpectedVersion(5)).toBe('5');
    expect(toExpectedVersion(null)).toBe('legacy');
    expect(toExpectedVersion(undefined)).toBe('legacy');
    expect(toJsonExpectedVersion(0)).toBe(0);
    expect(toJsonExpectedVersion(null)).toBe('legacy');
    expect(appendExpectedVersion('/api/owner/pgs/pg-1', 0)).toBe('/api/owner/pgs/pg-1?expectedVersion=0');
    expect(appendExpectedVersion('/api/owner/pgs/pg-1', null)).toBe('/api/owner/pgs/pg-1?expectedVersion=legacy');
  });

  it('sends q instead of city on /filter locality chips, clears properly, and ignores stale count responses', async () => {
    const resolvers: Array<(value: Response) => void> = [];
    const fetchMock = vi.fn().mockImplementation(
      () =>
        new Promise<Response>((resolve) => {
          resolvers.push(resolve);
        })
    );
    vi.stubGlobal('fetch', fetchMock);

    await act(async () => {
      root.render(<FilterPage />);
    });
    await flush();

    // Click MP Nagar locality chip
    const mpChip = Array.from(container.querySelectorAll('button')).find(
      (b) => b.textContent?.trim() === 'MP Nagar'
    )!;
    await act(async () => {
      mpChip.click();
    });
    await flush();

    expect(String(fetchMock.mock.calls[1][0])).toContain('city=Bhopal');
    expect(String(fetchMock.mock.calls[1][0])).toContain('q=MP+Nagar');

    // Resolve newer request (MP Nagar -> 3) first, then stale initial request (-> 99)
    await act(async () => {
      resolvers[1](new Response(JSON.stringify({ totalElements: 3 }), { status: 200 }));
    });
    await flush();
    expect(container.textContent).toContain('3 PGs found');

    await act(async () => {
      resolvers[0](new Response(JSON.stringify({ totalElements: 99 }), { status: 200 }));
    });
    await flush();
    expect(container.textContent).toContain('3 PGs found');

    // Apply pushes /search?city=Bhopal&q=MP+Nagar
    const applyBtn = Array.from(container.querySelectorAll('button')).find((b) =>
      b.textContent?.includes('Apply Filters')
    )!;
    await act(async () => {
      applyBtn.click();
    });
    expect(pushMock).toHaveBeenCalledWith('/search?city=Bhopal&q=MP+Nagar');
  });

  it('AdminPGList sends expectedVersion=0, disables ineligible Feature button, and does not auto-retry on 409', async () => {
    const onCompleted = vi.fn();
    const fetchMock = vi.fn().mockResolvedValue(
      new Response(JSON.stringify({ message: 'This listing was updated by another request.' }), { status: 409 })
    );
    vi.stubGlobal('fetch', fetchMock);
    document.cookie = 'csrf_token=test-csrf-token-for-ui-regression; path=/';

    await act(async () => {
      root.render(
        <AdminPGList
          initialItems={[
            makePg({ id: 'pg-pending', approvalStatus: 'PENDING', version: 0 }),
            makePg({ id: 'pg-unver', approvalStatus: 'APPROVED', ownerVerificationStatus: 'PENDING', version: 2 }),
          ]}
          totalFeaturedCount={2}
          status="ALL"
          onActionCompleted={onCompleted}
        />
      );
    });
    await flush();

    // Feature button on ineligible PG must be disabled
    const featureButtons = Array.from(container.querySelectorAll('button')).filter(
      (b) => b.textContent?.trim() === 'Feature'
    ) as HTMLButtonElement[];
    expect(featureButtons.every((b) => b.disabled)).toBe(true);

    // Approve sends expectedVersion=0, shows conflict, reloads data, and never retries
    const approveBtn = Array.from(container.querySelectorAll('button')).find(
      (b) => b.textContent?.trim() === 'Approve'
    ) as HTMLButtonElement;
    await act(async () => {
      approveBtn.click();
    });
    await flush();

    expect(fetchMock).toHaveBeenCalledTimes(1);
    expect(JSON.parse(String(fetchMock.mock.calls[0][1]?.body)).expectedVersion).toBe(0);
    expect(onCompleted).toHaveBeenCalledTimes(1);
    expect(container.textContent).toContain('updated by another request');
  });

  it('OwnerDashboard sends expectedVersion on delete and refreshes inline without alert or auto-retry on 409', async () => {
    vi.stubGlobal('confirm', () => true);
    const alertSpy = vi.fn();
    vi.stubGlobal('alert', alertSpy);

    const fetchMock = vi.fn().mockImplementation(async (_url: string, init?: RequestInit) => {
      if (init?.method === 'DELETE') {
        return new Response(JSON.stringify({ message: 'This listing was updated by another request.' }), {
          status: 409,
        });
      }
      return new Response(JSON.stringify({ content: [makePg({ id: 'pg-del', version: 3 })] }), { status: 200 });
    });
    vi.stubGlobal('fetch', fetchMock);
    document.cookie = 'csrf_token=test-csrf-token-for-ui-regression; path=/';

    await act(async () => {
      root.render(<OwnerDashboardPage />);
    });
    await flush();

    const deleteBtn = Array.from(container.querySelectorAll('button')).find(
      (b) => b.textContent?.trim() === 'Delete'
    ) as HTMLButtonElement;
    await act(async () => {
      deleteBtn.click();
    });
    await flush();

    const deleteCalls = fetchMock.mock.calls.filter(([, init]) => init?.method === 'DELETE');
    expect(deleteCalls).toHaveLength(1);
    expect(String(deleteCalls[0][0])).toContain('expectedVersion=3');
    expect(alertSpy).not.toHaveBeenCalled();
    expect(container.textContent).toContain('refreshed');
  });
});
