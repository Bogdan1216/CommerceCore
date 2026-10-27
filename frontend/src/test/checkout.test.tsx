import type { ReactNode } from 'react';
import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { expect, it, vi } from 'vitest';
import { useAuth } from '../auth/AuthProvider';
import { renderApp, response } from './render';
import { cartStorageKey } from '../hooks/useCart';
import { App } from '../App';
import { loadStripe } from '@stripe/stripe-js/pure';

vi.hoisted(() => {
  vi.stubEnv('VITE_STRIPE_PUBLISHABLE_KEY', 'pk_test_component_fixture');
});
vi.mock('@stripe/stripe-js/pure', () => ({ loadStripe: vi.fn(() => Promise.resolve({})) }));
vi.mock('@stripe/react-stripe-js', () => ({
  Elements: ({ children }: { children: ReactNode }) => children,
  PaymentElement: () => <p>Stripe payment boundary</p>,
  useStripe: () => ({ confirmPayment: async () => ({}) }),
  useElements: () => ({}),
}));
import { CheckoutPage } from '../pages/Checkout';

it('does not load the payment provider while browsing the public catalog', async () => {
  vi.mocked(loadStripe).mockClear();
  vi.stubGlobal(
    'fetch',
    vi.fn(async () => response({ items: [], page: 0, size: 12, totalElements: 0, totalPages: 0 })),
  );
  renderApp(<App />);
  await screen.findByRole('heading', { name: 'Room for something new' });
  expect(loadStripe).not.toHaveBeenCalled();
});

function Harness() {
  const { user, login } = useAuth();
  return user ? (
    <CheckoutPage />
  ) : (
    <button onClick={() => void login('customer@example.invalid', 'test-only-password')}>
      Login
    </button>
  );
}

it('reuses the checkout key after an uncertain outcome and does not equate Stripe confirmation with fulfillment', async () => {
  let initiations = 0;
  const checkout = {
    checkoutId: 'checkout',
    cartId: 'cart',
    orderId: 'order',
    paymentAttemptId: 'payment',
    amount: 12.34,
    currency: 'EUR',
    status: 'PAYMENT_PENDING',
  };
  const fetcher = vi.fn(async (path: string, options?: RequestInit) => {
    if (path.endsWith('/login'))
      return response({ accessToken: 'fixture-access', refreshToken: 'fixture-refresh' });
    if (path.endsWith('/me'))
      return response({ id: 'owner', email: 'customer@example.invalid', roles: ['USER'] });
    if (path === '/api/v1/checkouts' && options?.method === 'POST') {
      initiations++;
      return initiations === 1
        ? response({}, 503)
        : response({ ...checkout, clientSecret: 'sensitive-component-fixture' }, 201);
    }
    if (path.includes('/checkouts/')) return response(checkout);
    if (path.includes('/payments/')) return response({ id: 'payment', status: 'PENDING' });
    return response({
      id: 'order',
      status: 'CREATED',
      totalAmount: 12.34,
      currency: 'EUR',
      items: [],
    });
  });
  vi.stubGlobal('fetch', fetcher);
  sessionStorage.setItem(cartStorageKey('owner'), 'cart');
  const { cache } = renderApp(<Harness />);
  await userEvent.click(screen.getByRole('button', { name: 'Login' }));
  await userEvent.click(await screen.findByRole('button', { name: 'Prepare checkout' }));
  expect(await screen.findByRole('alert')).toHaveTextContent('outcome may be unknown');
  await userEvent.click(screen.getByRole('button', { name: 'Resume with the same checkout key' }));
  await userEvent.click(await screen.findByRole('button', { name: 'Confirm test payment' }));
  expect(await screen.findByText(/Waiting for verified backend fulfillment/)).toBeVisible();
  expect(screen.queryByText(/Your purchase is complete/)).not.toBeInTheDocument();
  const posts = fetcher.mock.calls.filter(
    ([path, options]) => path === '/api/v1/checkouts' && options?.method === 'POST',
  );
  expect(posts).toHaveLength(2);
  expect((posts[0]![1]?.headers as Record<string, string>)['Idempotency-Key']).toBe(
    (posts[1]![1]?.headers as Record<string, string>)['Idempotency-Key'],
  );
  expect(posts[0]![1]?.body).toBe('{"cartId":"cart"}');
  expect(JSON.stringify({ ...sessionStorage, ...localStorage })).not.toContain(
    'sensitive-component-fixture',
  );
  expect(
    JSON.stringify(
      cache
        .getQueryCache()
        .getAll()
        .map((query) => query.state.data),
    ),
  ).not.toContain('sensitive-component-fixture');
  await waitFor(() =>
    expect(screen.queryByRole('button', { name: 'Confirm test payment' })).not.toBeInTheDocument(),
  );
});
