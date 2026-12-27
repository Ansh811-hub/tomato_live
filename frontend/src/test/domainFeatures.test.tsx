import { afterEach, describe, expect, it, vi } from 'vitest';
import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { MemoryRouter } from 'react-router-dom';
import type { ReactNode } from 'react';
import { AuthContext, type AuthContextValue } from '../auth/authContext';
import { ToastProvider } from '../components/Toast';
import {
  formatCurrency,
  generateIdempotencyKey,
  isValidUuid,
} from '../utils/format';
import { getAllowedTransitionsForRole } from '../utils/orderTransitions';
import { CustomerOrdersPage } from '../pages/customer/CustomerOrdersPage';
import { CustomerSupportPage } from '../pages/customer/CustomerSupportPage';
import { RestaurantOrdersPage } from '../pages/restaurant/RestaurantOrdersPage';
import { RiderLocationPage } from '../pages/rider/RiderLocationPage';
import { RiderOffersPage } from '../pages/rider/RiderOffersPage';
import type { UserProfileResponse } from '../api/types';

function makeAuth(role: UserProfileResponse['role'], id: string): AuthContextValue {
  const user: UserProfileResponse = {
    id,
    email: `${role.toLowerCase()}@tomato.test`,
    fullName: `Test ${role}`,
    role,
    enabled: true,
    createdAt: '2026-12-01T10:00:00Z',
  };
  return {
    user,
    isAuthenticated: true,
    isLoading: false,
    login: vi.fn(),
    register: vi.fn(),
    logout: vi.fn(),
    hasRole: (roles) => roles.includes(role),
  };
}

function renderWithProviders(
  ui: ReactNode,
  {
    role = 'CUSTOMER',
    userId = '11111111-1111-4111-8111-111111111111',
    route = '/',
  }: { role?: UserProfileResponse['role']; userId?: string; route?: string } = {},
) {
  const queryClient = new QueryClient({
    defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
  });
  return render(
    <QueryClientProvider client={queryClient}>
      <AuthContext.Provider value={makeAuth(role, userId)}>
        <ToastProvider>
          <MemoryRouter initialEntries={[route]}>{ui}</MemoryRouter>
        </ToastProvider>
      </AuthContext.Provider>
    </QueryClientProvider>,
  );
}

function jsonResponse(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  });
}

afterEach(() => {
  vi.restoreAllMocks();
});

describe('format utils and order transition matrix', () => {
  it('validates UUIDs, formats INR currency, and creates unique idempotency keys', () => {
    expect(isValidUuid('11111111-1111-4111-8111-111111111111')).toBe(true);
    expect(isValidUuid('not-a-uuid')).toBe(false);
    expect(formatCurrency(499)).toContain('499.00');
    const a = generateIdempotencyKey('order');
    const b = generateIdempotencyKey('order');
    expect(a.startsWith('order-')).toBe(true);
    expect(a).not.toBe(b);
  });

  it('enforces exact role-specific OrderStatus transitions and blocks READY -> CANCELLED', () => {
    expect(getAllowedTransitionsForRole('PLACED', 'CUSTOMER')).toEqual(['CANCELLED']);
    expect(getAllowedTransitionsForRole('ACCEPTED', 'CUSTOMER')).toEqual(['CANCELLED']);
    expect(getAllowedTransitionsForRole('READY', 'CUSTOMER')).toEqual([]);

    expect(getAllowedTransitionsForRole('PLACED', 'RESTAURANT')).toEqual(['ACCEPTED', 'CANCELLED']);
    expect(getAllowedTransitionsForRole('ACCEPTED', 'RESTAURANT')).toEqual(['READY', 'CANCELLED']);
    expect(getAllowedTransitionsForRole('READY', 'RESTAURANT')).toEqual([]);

    expect(getAllowedTransitionsForRole('READY', 'RIDER')).toEqual(['PICKED_UP']);
    expect(getAllowedTransitionsForRole('PICKED_UP', 'RIDER')).toEqual(['DELIVERED']);
    expect(getAllowedTransitionsForRole('ACCEPTED', 'RIDER')).toEqual([]);

    expect(getAllowedTransitionsForRole('PLACED', 'ADMIN')).toEqual(['ACCEPTED', 'CANCELLED']);
    expect(getAllowedTransitionsForRole('DELIVERED', 'ADMIN')).toEqual([]);
    expect(getAllowedTransitionsForRole('CANCELLED', 'ADMIN')).toEqual([]);
  });
});

describe('CustomerOrdersPage', () => {
  it('reuses the exact same Idempotency-Key when retrying a failed order creation', async () => {
    const user = userEvent.setup();
    const capturedKeys: string[] = [];

    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input, init) => {
      const url = String(input);
      if (url.includes('/api/orders?')) {
        return jsonResponse([]);
      }
      if (url.endsWith('/api/orders') && init?.method === 'POST') {
        const headers = new Headers(init.headers);
        capturedKeys.push(headers.get('Idempotency-Key') ?? '');
        if (capturedKeys.length === 1) {
          return jsonResponse({ status: 503, error: 'Service Unavailable', message: 'Retry' }, 503);
        }
        return jsonResponse(
          {
            id: '22222222-2222-4222-8222-222222222222',
            customerId: '11111111-1111-4111-8111-111111111111',
            restaurantId: '33333333-3333-4333-8333-333333333333',
            riderId: null,
            total: 250,
            status: 'PLACED',
            deliveryAddress: 'Sector 62, Noida',
            createdAt: '2026-12-27T10:00:00Z',
            updatedAt: '2026-12-27T10:00:00Z',
          },
          201,
        );
      }
      if (url.includes('/api/orders/22222222')) {
        return jsonResponse({
          id: '22222222-2222-4222-8222-222222222222',
          customerId: '11111111-1111-4111-8111-111111111111',
          restaurantId: '33333333-3333-4333-8333-333333333333',
          riderId: null,
          total: 250,
          status: 'PLACED',
          deliveryAddress: 'Sector 62, Noida',
          createdAt: '2026-12-27T10:00:00Z',
          updatedAt: '2026-12-27T10:00:00Z',
        });
      }
      return jsonResponse({
        orderId: '22222222-2222-4222-8222-222222222222',
        status: 'PLACED',
        paymentStatus: 'UNPAID',
        assignedRiderId: null,
        riderOnline: null,
        riderAvailable: null,
        latitude: null,
        longitude: null,
        lastLocationUpdateAt: null,
        eta: null,
        snapshotAt: '2026-12-27T10:00:00Z',
      });
    });

    renderWithProviders(<CustomerOrdersPage />);

    await user.type(screen.getByLabelText(/Restaurant ID/i), '33333333-3333-4333-8333-333333333333');
    await user.type(screen.getByLabelText(/Order total/i), '250');
    await user.type(screen.getByLabelText(/Delivery address/i), 'Sector 62, Noida');

    await user.click(screen.getByRole('button', { name: /Place order/i }));
    await waitFor(() => expect(capturedKeys).toHaveLength(1));

    await user.click(screen.getByRole('button', { name: /Place order/i }));
    await waitFor(() => expect(capturedKeys).toHaveLength(2));

    expect(capturedKeys[0]).toMatch(/^order-/);
    expect(capturedKeys[1]).toBe(capturedKeys[0]);
  });
});

describe('RestaurantOrdersPage', () => {
  it('warns when an ACCEPTED order is still UNPAID before marking READY', async () => {
    const orderId = '44444444-4444-4444-8444-444444444444';
    const order = {
      id: orderId,
      customerId: '11111111-1111-4111-8111-111111111111',
      restaurantId: '33333333-3333-4333-8333-333333333333',
      riderId: null,
      total: 350,
      status: 'ACCEPTED',
      deliveryAddress: 'Sector 18, Noida',
      createdAt: '2026-12-27T10:00:00Z',
      updatedAt: '2026-12-27T10:01:00Z',
    };

    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input) => {
      const url = String(input);
      if (url.includes('/api/orders?')) {
        return jsonResponse([order]);
      }
      if (url.includes('/tracking')) {
        return jsonResponse({
          orderId,
          status: 'ACCEPTED',
          paymentStatus: 'UNPAID',
          assignedRiderId: null,
          riderOnline: null,
          riderAvailable: null,
          latitude: null,
          longitude: null,
          lastLocationUpdateAt: null,
          eta: null,
          snapshotAt: '2026-12-27T10:01:00Z',
        });
      }
      return jsonResponse(order);
    });

    renderWithProviders(<RestaurantOrdersPage />, {
      role: 'RESTAURANT',
      userId: '33333333-3333-4333-8333-333333333333',
      route: `/restaurant/orders?orderId=${orderId}`,
    });

    await waitFor(() => {
      expect(screen.getByRole('alert')).toHaveTextContent(/Payment is UNPAID/i);
    });
  });
});

describe('RiderLocationPage and RiderOffersPage', () => {
  it('omits `available` on routine single GPS ping and sends boolean on explicit Go online', async () => {
    const user = userEvent.setup();
    const sentBodies: Array<Record<string, unknown>> = [];

    vi.spyOn(globalThis, 'fetch').mockImplementation(async (_input, init) => {
      sentBodies.push(JSON.parse(String(init?.body)) as Record<string, unknown>);
      return jsonResponse({
        riderId: '55555555-5555-4555-8555-555555555555',
        latitude: 28.6279,
        longitude: 77.3649,
        available: true,
        online: true,
        updatedAt: '2026-12-27T10:02:00Z',
      });
    });

    renderWithProviders(<RiderLocationPage />, {
      role: 'RIDER',
      userId: '55555555-5555-4555-8555-555555555555',
    });

    await user.click(screen.getByRole('button', { name: /Send single ping/i }));
    await waitFor(() => expect(sentBodies).toHaveLength(1));
    expect('available' in (sentBodies[0] ?? {})).toBe(false);

    await user.click(screen.getByRole('button', { name: /Go online/i }));
    await waitFor(() => expect(sentBodies).toHaveLength(2));
    expect(sentBodies[1]?.available).toBe(true);
  });

  it('displays conflict error cleanly when accepting an expired/stale offer returns 409', async () => {
    const user = userEvent.setup();
    const riderId = '55555555-5555-4555-8555-555555555555';
    const offerId = '66666666-6666-4666-8666-666666666666';

    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input, init) => {
      const url = String(input);
      if (init?.method === 'POST' && url.endsWith('/accept')) {
        return jsonResponse(
          { status: 409, error: 'Conflict', message: 'Offer is no longer pending.' },
          409,
        );
      }
      return jsonResponse([
        {
          id: offerId,
          orderId: '77777777-7777-4777-8777-777777777777',
          riderId,
          status: 'PENDING',
          distanceKm: 1.42,
          createdAt: new Date().toISOString(),
          expiresAt: new Date(Date.now() + 25_000).toISOString(),
          respondedAt: null,
        },
      ]);
    });

    renderWithProviders(<RiderOffersPage />, { role: 'RIDER', userId: riderId });

    const acceptBtn = await screen.findByRole('button', { name: /Accept/i });
    await user.click(acceptBtn);

    await waitFor(() => {
      expect(screen.getByRole('alert')).toHaveTextContent(/Offer is no longer pending/i);
    });
  });
});

describe('CustomerSupportPage', () => {
  it('renders 503 disabled error and escapes HTML replies as plain text', async () => {
    const user = userEvent.setup();
    let chatCall = 0;

    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input) => {
      const url = String(input);
      if (url.includes('/api/orders?')) {
        return jsonResponse([]);
      }
      chatCall += 1;
      if (chatCall === 1) {
        return jsonResponse(
          { status: 503, error: 'Service Unavailable', message: 'Support LLM is disabled.' },
          503,
        );
      }
      return jsonResponse({
        conversationId: '88888888-8888-4888-8888-888888888888',
        answer: '<img src=x onerror="window.__xss=1">Safe plain text reply',
        reply: '<img src=x onerror="window.__xss=1">Safe plain text reply',
        toolsUsed: ['get_order_status'],
        timestamp: '2026-12-27T10:05:00Z',
      });
    });

    renderWithProviders(<CustomerSupportPage />);

    const input = screen.getByPlaceholderText(/Ask about your order status or ETA/i);
    await user.type(input, 'Where is my order?');
    await user.click(screen.getByRole('button', { name: /Send/i }));

    await waitFor(() => {
      expect(screen.getByRole('alert')).toHaveTextContent(/Support LLM is disabled/i);
    });

    await user.type(input, 'Check again');
    await user.click(screen.getByRole('button', { name: /Send/i }));

    await waitFor(() => {
      expect(screen.getByText(/Safe plain text reply/)).toBeInTheDocument();
    });
    expect(document.querySelector('img')).toBeNull();
  });
});
