import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { expect, it, vi } from 'vitest';
import { AdminCatalog } from '../pages/AdminCatalog';
import { AdminInventory } from '../pages/AdminInventory';
import { App } from '../App';
import { renderApp, response, category, page } from './render';

it('requires sign-in before exposing admin routes', async () => {
  vi.stubGlobal(
    'fetch',
    vi.fn(async () => response(page([]))),
  );
  renderApp(<App />, '/admin/products');
  expect(await screen.findByRole('heading', { name: 'Good to see you again.' })).toBeVisible();
  expect(screen.queryByRole('button', { name: /Add product/ })).not.toBeInTheDocument();
});
it('explains category-in-use conflicts and keeps the delete confirmation open', async () => {
  const fetcher = vi.fn(async (_path: string, options?: RequestInit) =>
    options?.method === 'DELETE'
      ? response({ code: 'CATEGORY_IN_USE' }, 409)
      : response(page([category])),
  );
  vi.stubGlobal('fetch', fetcher);
  renderApp(<AdminCatalog kind="categories" />);
  await userEvent.click(await screen.findByRole('button', { name: /Delete.*Objects/ }));
  expect(screen.getByRole('dialog')).toBeVisible();
  await userEvent.click(screen.getByRole('button', { name: 'Delete permanently' }));
  expect(await screen.findByRole('alert')).toHaveTextContent('contains products');
  expect(screen.getByRole('dialog')).toBeVisible();
});
it('sends a product price without precision loss and preserves entered strings', async () => {
  const fetcher = vi.fn(async (path: string, options?: RequestInit) =>
    options?.method === 'POST'
      ? response({ id: 'created' }, 201)
      : response(path.includes('categories') ? page([category]) : page([])),
  );
  vi.stubGlobal('fetch', fetcher);
  renderApp(<AdminCatalog kind="products" />);
  await userEvent.click(screen.getByRole('button', { name: /Add product/ }));
  await within(screen.getByRole('dialog')).findByRole('option', { name: category.name });
  await userEvent.selectOptions(
    within(screen.getByRole('dialog')).getByLabelText('Category'),
    category.id,
  );
  await userEvent.type(screen.getByLabelText('Name'), ' Preserved Name ');
  await userEvent.type(screen.getByLabelText(/Slug/), 'Preserved-Slug');
  await userEvent.type(screen.getByLabelText('SKU'), 'SKU-1');
  await userEvent.type(screen.getByLabelText(/Price/), '999999999999999.9999');
  await userEvent.type(screen.getByLabelText(/Currency/), 'EUR');
  await userEvent.click(screen.getByRole('button', { name: 'Save changes' }));
  await waitFor(() =>
    expect(fetcher.mock.calls.some(([, options]) => options?.method === 'POST')).toBe(true),
  );
  const body = fetcher.mock.calls.find(([, options]) => options?.method === 'POST')?.[1]?.body;
  expect(body).toContain('"price":999999999999999.9999');
  expect(body).toContain('"name":" Preserved Name "');
});
it('initializes only a genuinely missing inventory record and rejects zero adjustments', async () => {
  let initialized = false;
  const inventory = {
    id: 'inventory',
    productId: category.id,
    onHandQuantity: 5,
    reservedQuantity: 1,
    availableQuantity: 4,
    updatedAt: '2026-01-01T00:00:00Z',
  };
  const fetcher = vi.fn(async (_path: string, options?: RequestInit) => {
    if (options?.method === 'POST') {
      initialized = true;
      return response(inventory, 201);
    }
    return initialized ? response(inventory) : response({ code: 'INVENTORY_ITEM_NOT_FOUND' }, 404);
  });
  vi.stubGlobal('fetch', fetcher);
  renderApp(<AdminInventory />, `/admin/inventory?productId=${category.id}`);
  await userEvent.type(await screen.findByLabelText('Initial on-hand quantity'), '5');
  await userEvent.click(screen.getByRole('button', { name: 'Initialize inventory' }));
  await userEvent.type(await screen.findByLabelText('Adjustment delta'), '0');
  await userEvent.click(screen.getByRole('button', { name: 'Apply adjustment' }));
  expect(await screen.findByRole('alert')).toHaveTextContent('nonzero');
  expect(fetcher.mock.calls.filter(([, options]) => options?.method === 'POST')).toHaveLength(1);
});
