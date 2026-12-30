// @vitest-environment jsdom
import React, { act } from 'react';
import { createRoot, type Root } from 'react-dom/client';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import EditPGPage from '@/app/owner/edit-pg/[id]/page';

(globalThis as unknown as { IS_REACT_ACT_ENVIRONMENT: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
(globalThis as unknown as { React: typeof React }).React = React;

const pushMock = vi.fn();
const mockPgId = '66000000000000000000d001';

vi.mock('next/navigation', () => ({
  useParams: () => ({ id: mockPgId }),
  useRouter: () => ({ push: pushMock, back: vi.fn(), replace: vi.fn(), prefetch: vi.fn() }),
}));

vi.mock('next/image', () => ({
  default: (props: React.ImgHTMLAttributes<HTMLImageElement> & { fill?: boolean }) => {
    const rest = { ...props };
    delete rest.fill;
    // eslint-disable-next-line @next/next/no-img-element
    return <img {...rest} alt={props.alt || ''} />;
  },
}));

vi.mock('next/link', () => ({
  default: ({ href, children, ...rest }: React.AnchorHTMLAttributes<HTMLAnchorElement> & { href: string }) => (
    <a href={href} {...rest}>{children}</a>
  ),
}));

vi.mock('@/lib/cloudinary', () => ({
  uploadImageToCloudinary: vi.fn(),
}));

const legacyImages = [
  { publicId: 'legacy_img_1', url: '/areas/mp-nagar.jpg' },
  { publicId: 'legacy_img_2', url: '/areas/arera-colony.jpg' },
  { publicId: 'legacy_img_3', url: '/areas/kolar-road.jpg' },
];

const makePg = (overrides: Record<string, unknown> = {}) => ({
  id: mockPgId,
  version: null,
  pgName: 'Legacy Boys PG',
  description: 'Verified stay near MP Nagar.',
  gender: 'MALE',
  roomType: 'DOUBLE',
  propertyType: 'PG',
  category: 'BOYS',
  roomPricing: [
    { roomType: 'SINGLE', rent: 9500 },
    { roomType: 'DOUBLE', rent: 7500 },
  ],
  foodAvailable: true,
  wifiAvailable: true,
  parkingAvailable: false,
  laundryAvailable: false,
  acAvailable: false,
  powerBackup: true,
  address: 'Plot 12, Zone 1, MP Nagar',
  city: 'Bhopal',
  state: 'Madhya Pradesh',
  pincode: '462011',
  landmark: 'MP Nagar',
  rent: 7500,
  securityDeposit: 7500,
  noticePeriod: '1 Month',
  images: legacyImages,
  ...overrides,
});

const findButtonByText = (container: HTMLElement, text: string): HTMLButtonElement => {
  const match = Array.from(container.querySelectorAll('button')).find(
    (btn) => btn.textContent?.trim() === text
  );
  if (!match) {
    throw new Error(`Button "${text}" not found`);
  }
  return match;
};

const flush = async () => {
  await act(async () => {
    await Promise.resolve();
    await Promise.resolve();
    await Promise.resolve();
  });
};

describe('EditPGPage wizard button identity and submit guard', () => {
  let container: HTMLDivElement;
  let root: Root;
  let fetchMock: ReturnType<typeof vi.fn>;

  beforeEach(() => {
    vi.useFakeTimers();
    pushMock.mockReset();
    container = document.createElement('div');
    document.body.appendChild(container);
    root = createRoot(container);
    fetchMock = vi.fn();
    vi.stubGlobal('fetch', fetchMock);
  });

  afterEach(async () => {
    await act(async () => {
      root.unmount();
    });
    container.remove();
    vi.unstubAllGlobals();
    vi.useRealTimers();
  });

  it('uses distinct button DOM nodes across Step 5 -> Step 6, prevents Enter/Continue PUTs, and submits once preserving legacy images', async () => {
    fetchMock.mockImplementation(async (_url: string, init?: RequestInit) => {
      if (init?.method === 'PUT') {
        return new Response(JSON.stringify({ message: 'PG updated successfully.' }), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        });
      }
      return new Response(JSON.stringify(makePg()), {
        status: 200,
        headers: { 'Content-Type': 'application/json' },
      });
    });

    await act(async () => {
      root.render(<EditPGPage />);
    });
    await flush();

    // Pressing Enter (form submit) on Step 1 must not trigger PUT
    const form = container.querySelector('form')!;
    await act(async () => {
      form.dispatchEvent(new Event('submit', { bubbles: true, cancelable: true }));
    });
    await flush();
    expect(fetchMock.mock.calls.filter(([, init]) => init?.method === 'PUT')).toHaveLength(0);

    // Advance Steps 1 -> 5
    for (let step = 1; step <= 4; step++) {
      const continueBtn = findButtonByText(container, 'Continue');
      await act(async () => {
        continueBtn.click();
      });
      await flush();
    }

    const step5ContinueBtn = findButtonByText(container, 'Continue');
    expect(step5ContinueBtn.type).toBe('button');

    // Step 5 -> Step 6 must send zero PUT requests and mount a distinct submit button DOM node
    await act(async () => {
      step5ContinueBtn.click();
    });
    await flush();

    expect(fetchMock.mock.calls.filter(([, init]) => init?.method === 'PUT')).toHaveLength(0);
    const step6SaveBtn = findButtonByText(container, 'Save Changes');
    expect(step6SaveBtn.type).toBe('submit');
    expect(step6SaveBtn).not.toBe(step5ContinueBtn);

    // Explicit Save Changes click sends exactly one PUT preserving unchanged legacy images
    await act(async () => {
      step6SaveBtn.click();
    });
    await flush();

    const putCalls = fetchMock.mock.calls.filter(([, init]) => init?.method === 'PUT');
    expect(putCalls).toHaveLength(1);
    expect(String(putCalls[0][0])).toContain('expectedVersion=legacy');
    const sentBody = JSON.parse(String(putCalls[0][1]?.body)) as {
      images: Array<{ publicId: string; url: string }>;
      version?: number;
      roomType?: string;
    };
    expect(sentBody.images).toEqual(legacyImages);
    expect(sentBody.version).toBeUndefined();
    expect(sentBody.roomType).toBe('DOUBLE');
  });

  it('handles 409 stale edit conflict and reloads the latest listing on user action', async () => {
    let getCount = 0;
    fetchMock.mockImplementation(async (_url: string, init?: RequestInit) => {
      if (init?.method === 'PUT') {
        return new Response(JSON.stringify({ message: 'This listing was updated by another request.' }), {
          status: 409,
          headers: { 'Content-Type': 'application/json' },
        });
      }
      getCount += 1;
      const version = getCount === 1 ? 2 : 5;
      const pgName = getCount === 1 ? 'Initial Versioned PG' : 'Reloaded Latest PG';
      return new Response(JSON.stringify(makePg({ version, pgName })), {
        status: 200,
        headers: { 'Content-Type': 'application/json' },
      });
    });

    await act(async () => {
      root.render(<EditPGPage />);
    });
    await flush();

    for (let step = 1; step <= 5; step++) {
      const continueBtn = findButtonByText(container, 'Continue');
      await act(async () => {
        continueBtn.click();
      });
      await flush();
    }

    const saveBtn = findButtonByText(container, 'Save Changes');
    await act(async () => {
      saveBtn.click();
    });
    await flush();

    const putCalls = fetchMock.mock.calls.filter(([, init]) => init?.method === 'PUT');
    expect(putCalls).toHaveLength(1);
    expect(JSON.parse(String(putCalls[0][1]?.body)).version).toBe(2);

    const reloadBtn = findButtonByText(container, 'Reload Latest Listing');
    await act(async () => {
      reloadBtn.click();
    });
    await flush();

    expect(getCount).toBe(2);
    expect(container.textContent).toContain('Reloaded Latest PG');
  });
});
