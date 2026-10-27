import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { expect, it, vi } from 'vitest';
import { configureSession, json, request } from '../api/client';
import { useAuth } from '../auth/AuthProvider';
import { renderApp, response, product, category, page } from './render';
import { Storefront } from '../pages/Storefront';
import { RequireUser } from '../components/layouts';
import { Route, Routes, useNavigate } from 'react-router-dom';

function AdminBoundary() {
  const navigate = useNavigate();
  return (
    <>
      <Session />
      <button onClick={() => navigate('/admin')}>Open administration</button>
      <Routes>
        <Route element={<RequireUser admin />}>
          <Route path="/admin" element={<button>Privileged action</button>} />
        </Route>
        <Route path="*" element={null} />
      </Routes>
    </>
  );
}

it('keeps USER accounts outside administrative functionality', async () => {
  vi.stubGlobal(
    'fetch',
    vi.fn(async (path) =>
      path.endsWith('/login')
        ? response({ accessToken: 'synthetic-access', refreshToken: 'synthetic-refresh' })
        : response({ id: 'synthetic', email: 'synthetic@example.invalid', roles: ['USER'] }),
    ),
  );
  renderApp(<AdminBoundary />);
  await userEvent.click(screen.getByText('Login'));
  await screen.findByText('synthetic@example.invalid');
  await userEvent.click(screen.getByText('Open administration'));
  expect(await screen.findByRole('heading', { name: 'Access restricted' })).toBeVisible();
  expect(screen.queryByText('Privileged action')).not.toBeInTheDocument();
});

it('does not reuse a previous user’s pending refresh for a new session', async () => {
  let resolveOldRefresh!: (value: Response) => void;
  let rotations = 0;
  vi.stubGlobal(
    'fetch',
    vi.fn(async (path: string) => {
      if (path.endsWith('/login'))
        return response({ accessToken: 'synthetic-access', refreshToken: 'synthetic-refresh' });
      if (path.endsWith('/me'))
        return response({ id: 'synthetic', email: 'synthetic@example.invalid', roles: ['USER'] });
      if (path.endsWith('/refresh')) {
        rotations++;
        if (rotations === 1)
          return new Promise<Response>((resolve) => {
            resolveOldRefresh = resolve;
          });
        return response({}, 401);
      }
      return response({}, 401);
    }),
  );
  renderApp(<Session />);
  await userEvent.click(screen.getByText('Login'));
  await screen.findByText('synthetic@example.invalid');
  await userEvent.click(screen.getByText('Read private'));
  await waitFor(() => expect(rotations).toBe(1));
  await userEvent.click(screen.getByText('Logout'));
  await screen.findByText('Signed out');
  await userEvent.click(screen.getByText('Login'));
  await screen.findByText('synthetic@example.invalid');
  await userEvent.click(screen.getByText('Read private'));
  await waitFor(() => expect(rotations).toBe(2));
  resolveOldRefresh(
    response({ accessToken: 'synthetic-old-access', refreshToken: 'synthetic-old-refresh' }),
  );
  await screen.findByText('Signed out');
});

function Session() {
  const { user, login, logout } = useAuth();
  return (
    <>
      <span>{user?.email ?? 'Signed out'}</span>
      <button
        onClick={() =>
          void login('synthetic@example.invalid', 'synthetic-password').catch(() => {})
        }
      >
        Login
      </button>
      <button onClick={() => void request('/carts/synthetic').catch(() => {})}>Read private</button>
      <button onClick={() => void logout().catch(() => {})}>Logout</button>
    </>
  );
}

it('discards a previous session’s private response after logout or user switching', async () => {
  let releaseBody!: (body: string) => void;
  vi.stubGlobal(
    'fetch',
    vi.fn(async () => ({
      ok: true,
      status: 200,
      text: () =>
        new Promise<string>((resolve) => {
          releaseBody = resolve;
        }),
    })),
  );
  configureSession('synthetic-first-user', null);
  const pending = request('/carts/synthetic');
  await waitFor(() => expect(releaseBody).toBeDefined());
  configureSession(null, null);
  configureSession('synthetic-next-user', null);
  releaseBody('{"private":"synthetic-first-user-data"}');
  await expect(pending).rejects.toMatchObject({ status: 401 });
});

it('clears authentication immediately during a hung refresh and ignores its late result', async () => {
  let resolveRefresh!: (value: Response) => void;
  const fetcher = vi.fn(async (path: string) => {
    if (path.endsWith('/login'))
      return response({ accessToken: 'synthetic-access', refreshToken: 'synthetic-refresh' });
    if (path.endsWith('/me'))
      return response({ id: 'synthetic', email: 'synthetic@example.invalid', roles: ['USER'] });
    if (path.endsWith('/refresh'))
      return new Promise<Response>((resolve) => {
        resolveRefresh = resolve;
      });
    if (path.endsWith('/logout')) return new Response(null, { status: 204 });
    return response({}, 401);
  });
  vi.stubGlobal('fetch', fetcher);
  renderApp(<Session />);
  await userEvent.click(screen.getByText('Login'));
  await screen.findByText('synthetic@example.invalid');
  await userEvent.click(screen.getByText('Read private'));
  await waitFor(() => expect(resolveRefresh).toBeDefined());
  await userEvent.click(screen.getByText('Logout'));
  await screen.findByText('Signed out');
  resolveRefresh(
    response({ accessToken: 'synthetic-late-access', refreshToken: 'synthetic-late-refresh' }),
  );
  await userEvent.click(screen.getByText('Read private'));
  expect(screen.getByText('Signed out')).toBeVisible();
  expect(fetcher.mock.calls.filter(([path]) => path.endsWith('/refresh'))).toHaveLength(1);
  expect(localStorage.length).toBe(0);
  expect(sessionStorage.length).toBe(0);
});

it.each(['login', 'me'])(
  'does not restore authentication after logout while %s is pending',
  async (pendingPath) => {
    let resolvePending!: (value: Response) => void;
    const tokens = { accessToken: 'synthetic-access', refreshToken: 'synthetic-refresh' };
    const identity = { id: 'synthetic', email: 'synthetic@example.invalid', roles: ['USER'] };
    const fetcher = vi.fn(async (path: string) => {
      if (path.endsWith(`/${pendingPath}`))
        return new Promise<Response>((resolve) => {
          resolvePending = resolve;
        });
      if (path.endsWith('/login')) return response(tokens);
      if (path.endsWith('/me')) return response(identity);
      return new Response(null, { status: 204 });
    });
    vi.stubGlobal('fetch', fetcher);
    renderApp(<Session />);
    await userEvent.click(screen.getByText('Login'));
    await waitFor(() => expect(resolvePending).toBeDefined());
    await userEvent.click(screen.getByText('Logout'));
    resolvePending(response(pendingPath === 'login' ? tokens : identity));
    await userEvent.click(screen.getByText('Read private'));
    expect(screen.getByText('Signed out')).toBeVisible();
  },
);

it('clears authentication on refresh rejection without persisting credentials', async () => {
  vi.stubGlobal(
    'fetch',
    vi.fn(async (path: string) => {
      if (path.endsWith('/login'))
        return response({ accessToken: 'synthetic-access', refreshToken: 'synthetic-refresh' });
      if (path.endsWith('/me'))
        return response({ id: 'synthetic', email: 'synthetic@example.invalid', roles: ['USER'] });
      return response({}, 401);
    }),
  );
  renderApp(<Session />);
  await userEvent.click(screen.getByText('Login'));
  await screen.findByText('synthetic@example.invalid');
  await userEvent.click(screen.getByText('Read private'));
  await screen.findByText('Signed out');
  expect(localStorage.length).toBe(0);
  expect(sessionStorage.length).toBe(0);
});

it('renders hostile catalog strings as text rather than HTML or scripts', async () => {
  const hostile = '<img src=x onerror="alert(1)">';
  vi.stubGlobal(
    'fetch',
    vi.fn(async (path: string) =>
      response(
        path.includes('/categories')
          ? page([{ ...category, name: hostile }])
          : page([{ ...product, name: hostile }]),
      ),
    ),
  );
  const { container } = renderApp(<Storefront />);
  expect(await screen.findByRole('heading', { name: hostile })).toBeVisible();
  expect(container.querySelector('img,script')).toBeNull();
});

it('forbids redirects and strips caller-supplied authorization from anonymous requests', async () => {
  const fetcher = vi.fn(async (_path: string, _options?: RequestInit) => response({}));
  vi.stubGlobal('fetch', fetcher);
  configureSession('synthetic-access', null);
  await request(
    '/auth/login',
    {
      ...json('POST', { password: 'synthetic-password' }),
      redirect: 'follow',
      headers: { Authorization: 'Bearer synthetic-other' },
    },
    false,
  );
  const options = fetcher.mock.calls[0]![1] as RequestInit;
  expect(options.redirect).toBe('error');
  expect((options.headers as Headers).has('Authorization')).toBe(false);
});

it.each([
  'https://untrusted.invalid',
  '//untrusted.invalid',
  '/../internal/secret',
  '/../../oauth2/token',
  '/%2e%2e/%2e%2e/private',
  '/\\untrusted.invalid',
])('rejects untrusted or escaped API path %s before sending', async (path) => {
  const fetcher = vi.fn();
  vi.stubGlobal('fetch', fetcher);
  await expect(request(path)).rejects.toMatchObject({ status: 400 });
  expect(fetcher).not.toHaveBeenCalled();
});
