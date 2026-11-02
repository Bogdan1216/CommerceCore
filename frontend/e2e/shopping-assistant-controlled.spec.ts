import { createRequire } from 'node:module';
import { test, expect, login } from './controlled-fixture';

test('assistant preserves conversation, grounds product links and stays usable on mobile and keyboard', async ({
  page,
  model,
}) => {
  let calls = 0;
  const contexts: unknown[] = [];
  const product = model.products[0]!;
  await page.route('**/api/v1/catalog-assistant/messages', async (route) => {
    calls++;
    expect(route.request().headers().authorization).toBeTruthy();
    contexts.push(route.request().postDataJSON().context);
    await route.fulfill({
      json: {
        status: calls === 1 ? 'RESULTS' : 'DETAILS',
        reply: 'Verified controlled Catalog facts.',
        clarification: null,
        comparison: null,
        products: [{ ...product, categoryName: 'Objects' }],
        context: {
          language: 'ro',
          filters: {
            terms: [['object']],
            exclusions: [],
            minPrice: null,
            maxPrice: 100,
            currency: 'EUR',
          },
          productIds: [product.id],
          turns: calls,
        },
      },
    });
  });
  await login(page);
  await page.getByRole('link', { name: 'Collection', exact: true }).click();
  await page.getByRole('button', { name: /shopping assistant/i }).click();
  const panel = page.getByRole('complementary', { name: 'Find something considered.' });
  await expect(page.getByLabel('Your shopping question')).toBeFocused();
  await page.getByLabel('Your shopping question').fill('Caut un obiect sub 100 EUR');
  await page.getByRole('button', { name: 'Send', exact: true }).click();
  await expect(panel.getByRole('link', { name: product.name })).toHaveAttribute(
    'href',
    `/products/${product.id}`,
  );
  await expect(panel).toContainText('EUR 25.75');
  await page.getByLabel('Your shopping question').fill('Are Bluetooth?');
  await page.getByRole('button', { name: 'Send', exact: true }).click();
  await expect(panel.getByText('Verified controlled Catalog facts.')).toHaveCount(2);
  expect(contexts[0]).toBeNull();
  expect(contexts[1]).toMatchObject({ turns: 1, productIds: [product.id] });
  expect(calls).toBe(2);
  expect(model.items).toEqual([]);
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  const bounds = await panel.boundingBox();
  expect(bounds!.x).toBeGreaterThanOrEqual(0);
  expect(bounds!.y).toBeGreaterThanOrEqual(0);
  expect(bounds!.width).toBeLessThanOrEqual(page.viewportSize()!.width);

  await page.addScriptTag({ path: createRequire(import.meta.url).resolve('axe-core/axe.min.js') });
  const violations = await page.evaluate(async () => {
    const axe = (
      window as unknown as {
        axe: { run: (element: Element, options: object) => Promise<{ violations: unknown[] }> };
      }
    ).axe;
    return (
      await axe.run(document.querySelector('#shopping-assistant-panel')!, {
        runOnly: { type: 'tag', values: ['wcag2a', 'wcag2aa', 'wcag21aa'] },
      })
    ).violations;
  });
  expect(violations).toEqual([]);
  await page.getByRole('button', { name: 'Reset conversation' }).click();
  await expect(panel.getByText('Verified controlled Catalog facts.')).toHaveCount(0);
  await page.getByLabel('Your shopping question').press('Escape');
  await expect(panel).not.toBeVisible();
  await expect(page.getByRole('button', { name: /shopping assistant/i })).toBeFocused();
});

test('assistant unavailable feedback leaves ordinary catalog browsing usable and never retries', async ({
  page,
}) => {
  let calls = 0;
  await page.route('**/api/v1/catalog-assistant/messages', async (route) => {
    calls++;
    await route.fulfill({
      status: 503,
      contentType: 'application/problem+json',
      body: JSON.stringify({
        code: 'AI_UNAVAILABLE',
        detail: 'Never display private provider error text',
      }),
    });
  });
  await login(page);
  await page.getByRole('link', { name: 'Collection', exact: true }).click();
  await page.getByRole('button', { name: /shopping assistant/i }).click();
  await page.getByLabel('Your shopping question').fill('Find a mouse');
  await page.getByRole('button', { name: 'Send', exact: true }).click();
  await expect(page.getByRole('alert')).toContainText('continue browsing');
  await expect(page.getByText('Never display private provider error text')).toHaveCount(0);
  expect(calls).toBe(1);
  await page.getByRole('button', { name: 'Close shopping assistant' }).click();
  await expect(page.locator('.product-card')).toHaveCount(12);
});
