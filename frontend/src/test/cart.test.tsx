import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { expect, it, vi } from 'vitest';
import { useAuth } from '../auth/AuthProvider';
import { CartPage } from '../pages/Cart';
import { renderApp, response, product } from './render';
import { cartStorageKey } from '../hooks/useCart';

function Harness() {
  const { user, login } = useAuth();
  return user ? (
    <CartPage />
  ) : (
    <button onClick={() => void login('customer@example.invalid', 'test-only-password')}>
      Login
    </button>
  );
}
it('removes an owned line, reloads the cart and never invents a total', async () => {
  let removed = false;
  const fetcher = vi.fn(async (path: string, options?: RequestInit) => {
    if (path.endsWith('/login'))
      return response({ accessToken: 'fixture-access', refreshToken: 'fixture-refresh' });
    if (path.endsWith('/me'))
      return response({ id: 'owner', email: 'customer@example.invalid', roles: ['USER'] });
    if (path.includes('/products/')) return response(product);
    if (options?.method === 'DELETE') {
      removed = true;
      return new Response(null, { status: 204 });
    }
    return response({ id: 'cart', items: removed ? [] : [{ productId: product.id, quantity: 2 }] });
  });
  vi.stubGlobal('fetch', fetcher);
  sessionStorage.setItem(cartStorageKey('owner'), 'cart');
  renderApp(<Harness />);
  await userEvent.click(screen.getByText('Login'));
  expect(await screen.findByRole('link', { name: product.name })).toBeVisible();
  expect(screen.queryByText('EUR 51.50')).not.toBeInTheDocument();
  await userEvent.click(screen.getByRole('button', { name: 'Remove' }));
  expect(await screen.findByRole('heading', { name: 'A little room for discovery' })).toBeVisible();
  await waitFor(() =>
    expect(
      fetcher.mock.calls.some(
        ([path, options]) => path.endsWith(`/items/${product.id}`) && options?.method === 'DELETE',
      ),
    ).toBe(true),
  );
});
