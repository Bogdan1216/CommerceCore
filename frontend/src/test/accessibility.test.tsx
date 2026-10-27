import axe from 'axe-core';
import { screen } from '@testing-library/react';
import { expect, it, vi } from 'vitest';
import { App } from '../App';
import { AdminCatalog } from '../pages/AdminCatalog';
import { renderApp, response, page, product, category } from './render';

it('has accessible product placeholders and table controls in administration', async () => {
  vi.stubGlobal(
    'fetch',
    vi.fn(async (path: string) =>
      response(path.includes('/categories') ? page([category]) : page([product])),
    ),
  );
  renderApp(<AdminCatalog kind="products" />);
  await screen.findByRole('button', { name: /Edit.*Desk object/ });
  const report = await axe.run(document.body, {
    rules: { 'color-contrast': { enabled: false }, region: { enabled: false } },
  });
  expect(report.violations.map((violation) => violation.id)).toEqual([]);
});

it.each(['/', '/account'])(
  'has no detectable structural accessibility violations on %s',
  async (route) => {
    vi.stubGlobal(
      'fetch',
      vi.fn(async (path: string) =>
        response(path.includes('/categories') ? page([category]) : page([product])),
      ),
    );
    renderApp(<App />, route);
    if (route === '/') await screen.findByRole('heading', { name: product.name });
    const report = await axe.run(document.body, {
      rules: { 'color-contrast': { enabled: false } },
    });
    expect(
      report.violations.map((violation) => ({
        id: violation.id,
        nodes: violation.nodes.map((node) => node.target),
      })),
    ).toEqual([]);
  },
);
