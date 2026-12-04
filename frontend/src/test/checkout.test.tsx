import { useEffect, type ReactNode } from 'react';
import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, expect, it, vi } from 'vitest';
import { useAuth } from '../auth/AuthProvider';
import { renderApp, response } from './render';
import { cartStorageKey } from '../hooks/useCart';
import { App } from '../App';
import { loadStripe } from '@stripe/stripe-js/pure';

vi.hoisted(() => {
  vi.stubEnv('VITE_STRIPE_PUBLISHABLE_KEY', 'pk_test_component_fixture');
});
vi.mock('@stripe/stripe-js/pure', () => ({ loadStripe: vi.fn(() => Promise.resolve({})) }));
const provider = vi.hoisted(() => ({ submit: vi.fn(), confirm: vi.fn() }));
beforeEach(() => {
  provider.submit.mockReset().mockResolvedValue({});
  provider.confirm.mockReset().mockResolvedValue({});
});
vi.mock('@stripe/react-stripe-js', () => ({
  Elements: ({ children }: { children: ReactNode }) => children,
  PaymentElement: ({ onReady }: { onReady: () => void }) => {
    useEffect(onReady, []);
    return <p>Stripe payment boundary</p>;
  },
  useStripe: () => ({ confirmPayment: provider.confirm }),
  useElements: () => ({ submit: provider.submit }),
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

it('resumes a declined PaymentIntent using the existing checkout key without claiming completion', async () => {
  const checkout = {
    checkoutId: 'checkout',
    cartId: 'cart',
    orderId: null,
    paymentAttemptId: 'payment',
    status: 'PAYMENT_PENDING',
    amount: 12.34,
    currency: 'RON',
  };
  const fetcher = vi.fn(async (path: string, options?: RequestInit) => {
    if (path.endsWith('/login'))
      return response({ accessToken: 'fixture-access', refreshToken: 'fixture-refresh' });
    if (path.endsWith('/me')) return response({ id: 'owner', roles: ['USER'] });
    if (path === '/api/v1/checkouts' && options?.method === 'POST')
      return response({ ...checkout, clientSecret: 'component-only-secret' }, 200);
    if (path.includes('/checkouts/')) return response(checkout);
    if (path.includes('/payments/')) return response({ id: 'payment', status: 'FAILED' });
    throw new Error('Unexpected request');
  });
  vi.stubGlobal('fetch', fetcher);
  sessionStorage.setItem(
    'commercecore.checkout.owner',
    JSON.stringify({ cartId: 'cart', key: 'original-key', checkoutId: 'checkout' }),
  );
  renderApp(<Harness />);
  await userEvent.click(screen.getByRole('button', { name: 'Login' }));
  await userEvent.click(
    await screen.findByRole('button', { name: 'Resume payment setup with the same key' }),
  );
  await userEvent.click(await screen.findByRole('button', { name: 'Confirm test payment' }));
  const posts = fetcher.mock.calls.filter(
    ([path, options]) => path === '/api/v1/checkouts' && options?.method === 'POST',
  );
  expect(posts).toHaveLength(1);
  expect(new Headers(posts[0]![1]?.headers).get('Idempotency-Key')).toBe('original-key');
  expect(screen.queryByText(/Your purchase is complete/)).not.toBeInTheDocument();
});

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
  const firstKey = new Headers(posts[0]![1]?.headers).get('Idempotency-Key');
  expect(firstKey).toBeTruthy();
  expect(new Headers(posts[1]![1]?.headers).get('Idempotency-Key')).toBe(firstKey);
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

it.each(['FAILED', 'PAYMENT_PENDING', 'COMPENSATION_REQUIRED', 'FULFILLMENT_REQUIRED'])(
  'resolves an owned conflict and only permits a verified pre-payment FAILED restart: %s',
  async (state) => {
    const id = 'f2451714-5ed4-40f0-a824-cf990ac1dfad';
    let posts = 0;
    const keys: string[] = [];
    const fetcher = vi.fn(async (path: string, options?: RequestInit) => {
      if (path.endsWith('/login'))
        return response({ accessToken: 'fixture-access', refreshToken: 'fixture-refresh' });
      if (path.endsWith('/me')) return response({ id: 'owner', roles: ['USER'] });
      if (path === '/api/v1/checkouts' && options?.method === 'POST') {
        posts++;
        keys.push(new Headers(options.headers).get('Idempotency-Key')!);
        return response({ code: 'CHECKOUT_CONFLICT', checkoutId: id }, 409);
      }
      if (path === `/api/v1/checkouts/${id}`)
        return response({
          checkoutId: id,
          cartId: 'cart',
          status: state,
          restartAllowed: state === 'FAILED',
          paymentAttemptId: null,
          orderId: null,
          amount: null,
          currency: null,
        });
      throw new Error('Unexpected request');
    });
    vi.stubGlobal('fetch', fetcher);
    sessionStorage.setItem(cartStorageKey('owner'), 'cart');
    renderApp(<Harness />);
    await userEvent.click(screen.getByRole('button', { name: 'Login' }));
    await userEvent.click(await screen.findByRole('button', { name: 'Prepare checkout' }));
    await screen.findByText(state.replaceAll('_', ' '), { selector: 'strong' });
    expect(
      screen.queryByRole('button', { name: 'Resume with the same checkout key' }),
    ).not.toBeInTheDocument();
    if (state === 'FAILED') {
      await userEvent.click(
        await screen.findByRole('button', { name: 'Review and start a new checkout' }),
      );
      expect(sessionStorage.getItem('commercecore.checkout.owner')).toBeNull();
      expect(sessionStorage.getItem(cartStorageKey('owner'))).toBe('cart');
      await userEvent.click(await screen.findByRole('button', { name: 'Prepare checkout' }));
      await waitFor(() => expect(posts).toBe(2));
      expect(keys[0]).not.toBe(keys[1]);
    } else {
      expect(
        screen.queryByRole('button', { name: 'Review and start a new checkout' }),
      ).not.toBeInTheDocument();
      expect(posts).toBe(1);
      expect(sessionStorage.getItem('commercecore.checkout.owner')).toContain(id);
    }
  },
);

it.each([503, 200])(
  'retains the failed reference when recovery recheck is unavailable or no longer safe: %s',
  async (httpStatus) => {
    const id = 'b293db50-c091-44d9-98c9-07abaf8f3e92';
    let reads = 0;
    vi.stubGlobal(
      'fetch',
      vi.fn(async (path: string) => {
        if (path.endsWith('/login'))
          return response({ accessToken: 'fixture-access', refreshToken: 'fixture-refresh' });
        if (path.endsWith('/me')) return response({ id: 'owner', roles: ['USER'] });
        if (path === `/api/v1/checkouts/${id}`) {
          reads++;
          return response(
            {
              checkoutId: id,
              cartId: 'cart',
              status: reads === 1 ? 'FAILED' : 'PAYMENT_PENDING',
              restartAllowed: reads === 1,
              orderId: null,
              paymentAttemptId: null,
              amount: null,
              currency: null,
            },
            reads === 1 ? 200 : httpStatus,
          );
        }
        throw new Error('Unexpected write or request');
      }),
    );
    const saved = JSON.stringify({ cartId: 'cart', key: 'retained-key', checkoutId: id });
    sessionStorage.setItem('commercecore.checkout.owner', saved);
    renderApp(<Harness />);
    await userEvent.click(screen.getByRole('button', { name: 'Login' }));
    await userEvent.click(
      await screen.findByRole('button', { name: 'Review and start a new checkout' }),
    );
    await waitFor(() => expect(reads).toBe(2));
    expect(sessionStorage.getItem('commercecore.checkout.owner')).toBe(saved);
    expect(screen.queryByRole('button', { name: 'Prepare checkout' })).not.toBeInTheDocument();
  },
);

it('does not confirm or reinitiate when Stripe rejects payment details before confirmation', async () => {
  provider.submit.mockResolvedValue({ error: { type: 'validation_error' } });
  const checkout = {
    checkoutId: 'checkout',
    cartId: 'cart',
    orderId: null,
    paymentAttemptId: 'payment',
    status: 'PAYMENT_PENDING',
    amount: 12.34,
    currency: 'RON',
  };
  const fetcher = vi.fn(async (path: string, options?: RequestInit) => {
    if (path.endsWith('/login'))
      return response({ accessToken: 'fixture-access', refreshToken: 'fixture-refresh' });
    if (path.endsWith('/me')) return response({ id: 'owner', roles: ['USER'] });
    if (path === '/api/v1/checkouts' && options?.method === 'POST')
      return response({ ...checkout, clientSecret: 'component-only-secret' }, 201);
    if (path.includes('/checkouts/')) return response(checkout);
    if (path.includes('/payments/')) return response({ id: 'payment', status: 'PENDING' });
    throw new Error('Unexpected request');
  });
  vi.stubGlobal('fetch', fetcher);
  sessionStorage.setItem(cartStorageKey('owner'), 'cart');
  renderApp(<Harness />);
  await userEvent.click(screen.getByRole('button', { name: 'Login' }));
  await userEvent.click(await screen.findByRole('button', { name: 'Prepare checkout' }));
  await userEvent.click(await screen.findByRole('button', { name: 'Confirm test payment' }));
  expect(await screen.findByRole('alert')).toHaveTextContent(
    'Check the payment details before confirming.',
  );
  expect(provider.confirm).not.toHaveBeenCalled();
  expect(
    fetcher.mock.calls.filter(
      ([path, options]) => path === '/api/v1/checkouts' && options?.method === 'POST',
    ),
  ).toHaveLength(1);
  expect(sessionStorage.getItem('commercecore.checkout.owner')).toContain('checkout');
});
