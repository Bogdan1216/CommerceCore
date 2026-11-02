import type { ReactNode } from 'react';
import { render } from '@testing-library/react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { MemoryRouter } from 'react-router-dom';
import { AuthProvider } from '../auth/AuthProvider';

export function renderApp(children: ReactNode, route = '/') {
  const cache = new QueryClient({
    defaultOptions: { queries: { retry: false, gcTime: 0 }, mutations: { retry: false } },
  });
  const view = render(
    <QueryClientProvider client={cache}>
      <MemoryRouter initialEntries={[route]}>
        <AuthProvider>{children}</AuthProvider>
      </MemoryRouter>
    </QueryClientProvider>,
  );
  return { ...view, cache };
}
export function response(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  });
}
export const category = {
  id: 'd6cc7c19-454d-4775-a15f-b07a85511e45',
  name: 'Objects',
  slug: 'objects',
  createdAt: '2026-01-01T00:00:00Z',
  updatedAt: '2026-01-01T00:00:00Z',
};
export const product = {
  ...category,
  id: 'c9fb9f40-85c7-41c3-8011-dd81039c36dc',
  categoryId: category.id,
  name: 'Desk object',
  slug: 'desk-object',
  sku: 'OBJECT-1',
  description: null,
  price: 25.75,
  currency: 'EUR',
};
export const page = <T,>(items: T[]) => ({
  items,
  page: 0,
  size: 12,
  totalElements: items.length,
  totalPages: items.length ? 1 : 0,
});
