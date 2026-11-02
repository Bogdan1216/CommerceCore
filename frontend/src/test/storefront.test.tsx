import { screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { expect, it, vi } from 'vitest';
import { Storefront } from '../pages/Storefront';
import { renderApp, response, category, product, page } from './render';

it('renders real-response products without fabricated images, reviews or availability', async () => {
  vi.stubGlobal(
    'fetch',
    vi.fn(async (path: string) =>
      response(path.includes('/categories') ? page([category]) : page([product])),
    ),
  );
  renderApp(<Storefront />);
  expect(await screen.findByRole('heading', { name: product.name })).toBeVisible();
  expect(screen.getByText('EUR 25.75')).toBeVisible();
  expect(screen.getByLabelText(`No product image available for ${product.name}`)).toBeVisible();
  expect(screen.queryByAltText(product.name)).not.toBeInTheDocument();
  expect(screen.queryByText(/in stock|reviews|discount/i)).not.toBeInTheDocument();
});
it('delegates category filtering to the API and preserves server ordering', async () => {
  const fetcher = vi.fn(async (path: string) =>
    response(
      path.includes('/categories')
        ? page([category])
        : page([
            { ...product, id: '2', name: 'Z from server' },
            { ...product, id: '1', name: 'A from server' },
          ]),
    ),
  );
  vi.stubGlobal('fetch', fetcher);
  renderApp(<Storefront />);
  await userEvent.click(await screen.findByRole('button', { name: category.name }));
  expect(fetcher.mock.calls.some(([path]) => path.includes(`categoryId=${category.id}`))).toBe(
    true,
  );
  expect(
    screen.getAllByRole('heading', { level: 2 }).map((heading) => heading.textContent),
  ).toEqual(['Z from server', 'A from server']);
});
it('shows an honest empty catalog', async () => {
  vi.stubGlobal(
    'fetch',
    vi.fn(async () => response(page([]))),
  );
  renderApp(<Storefront />);
  expect(await screen.findByRole('heading', { name: 'Room for something new' })).toBeVisible();
});
it('shows a safe service error without invented fallback products', async () => {
  vi.stubGlobal(
    'fetch',
    vi.fn(async () => response({}, 503)),
  );
  renderApp(<Storefront />);
  expect((await screen.findAllByRole('alert'))[0]).toHaveTextContent('service is unavailable');
  expect(screen.queryByRole('heading', { name: product.name })).not.toBeInTheDocument();
});
