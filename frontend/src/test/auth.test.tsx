import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { expect, it, vi } from 'vitest';
import { useAuth } from '../auth/AuthProvider';
import { request } from '../api/client';
import { renderApp, response } from './render';

function SessionHarness() {
  const { user, login, logout } = useAuth();
  return (
    <>
      <span>{user?.email ?? 'Signed out'}</span>
      <button onClick={() => void login('customer@example.invalid', 'test-only-password')}>
        Login
      </button>
      <button onClick={() => void Promise.all([request('/carts/one'), request('/carts/two')])}>
        Concurrent reads
      </button>
      <button onClick={() => void logout()}>Logout</button>
    </>
  );
}
it('keeps credentials out of persistent storage and serializes refresh rotation', async () => {
  let refreshed = false;
  const fetcher = vi.fn(async (path: string) => {
    if (path.endsWith('/login'))
      return response({ accessToken: 'access-one', refreshToken: 'refresh-one' });
    if (path.endsWith('/me'))
      return response({ id: 'user', email: 'customer@example.invalid', roles: ['USER'] });
    if (path.endsWith('/refresh')) {
      refreshed = true;
      return response({ accessToken: 'access-two', refreshToken: 'refresh-two' });
    }
    if (path.endsWith('/logout')) return new Response(null, { status: 204 });
    return refreshed ? response({}) : response({}, 401);
  });
  vi.stubGlobal('fetch', fetcher);
  renderApp(<SessionHarness />);
  await userEvent.click(screen.getByText('Login'));
  await screen.findByText('customer@example.invalid');
  expect(localStorage.length).toBe(0);
  expect(sessionStorage.length).toBe(0);
  await userEvent.click(screen.getByText('Concurrent reads'));
  await waitFor(() =>
    expect(fetcher.mock.calls.filter(([path]) => path.endsWith('/refresh'))).toHaveLength(1),
  );
  await userEvent.click(screen.getByText('Logout'));
  await screen.findByText('Signed out');
  const logout = fetcher.mock.calls.find(([path]) => path.endsWith('/logout'));
  expect(logout).toBeDefined();
});
