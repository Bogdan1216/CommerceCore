import { createRequire } from 'node:module';
import { test, expect, login, ids } from './controlled-fixture';

test('catalog preserves pagination, server order and category filtering', async ({
  page,
  model,
}) => {
  await page.goto('/');
  await expect(page.getByRole('heading', { name: 'Object 01', exact: true })).toBeVisible();
  await expect(page.locator('.product-card')).toHaveCount(12);
  await page.getByRole('button', { name: 'Next', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Object 15', exact: true })).toBeVisible();
  await page.getByRole('button', { name: 'Other collection', exact: true }).click();
  await expect(page.locator('.product-card')).toHaveCount(2);
  await expect(
    page.getByRole('heading', { name: model.products[13]!.name, exact: true }),
  ).toBeVisible();
  await expect(page.getByText('EUR 155.75')).toHaveCount(0);
  await expect(page.locator('.product-caption').first()).toContainText('EUR 25.75');
});

test('empty catalog is honest and does not expose unsupported shopping features', async ({
  page,
  model,
}) => {
  model.products = [];
  await page.goto('/');
  await expect(page.getByRole('heading', { name: 'Room for something new' })).toBeVisible();
  await expect(page.getByText(/reviews|wishlist|discount|shipping guarantee/i)).toHaveCount(0);
});

test('product detail and long names remain readable without fake photography', async ({
  page,
  model,
}) => {
  model.products[0]!.name = 'A'.repeat(180);
  await page.goto(`/products/${model.products[0]!.id}`);
  await expect(page.getByRole('heading', { name: model.products[0]!.name })).toBeVisible();
  await expect(page.getByText('A controlled catalog description.')).toBeVisible();
  await expect(page.getByText('EUR 25.75', { exact: true })).toBeVisible();
  await expect(page.locator('img')).toHaveCount(0);
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
});

test('missing product renders a safe not-found message', async ({ page }) => {
  await page.goto('/products/00000000-0000-4000-8000-000000000099');
  await expect(page.getByRole('alert')).toContainText('could not be found');
});

test('hostile catalog content remains inert text in the browser', async ({ page, model }) => {
  const payload = '<img src=x onerror="document.documentElement.dataset.xssProbe=1">';
  model.products[0]!.name = payload;
  model.products[0]!.description = payload;
  await page.goto(`/products/${model.products[0]!.id}`);
  await expect(page.getByRole('heading', { name: payload, exact: true })).toBeVisible();
  await expect(page.getByText(payload, { exact: true })).toHaveCount(2);
  await expect(page.locator('main img, main script')).toHaveCount(0);
  expect(await page.evaluate(() => document.documentElement.dataset.xssProbe)).toBeUndefined();
});

for (const status of [400, 401, 403, 408, 409, 429, 503, 504]) {
  test(`HTTP ${status} has safe error feedback`, async ({ page, model }) => {
    model.failStatus = status;
    await page.goto('/');
    await expect(page.getByRole('alert').first()).toBeVisible();
    await expect(page.getByText(/Synthetic SQL|private details|Exception|stack trace/)).toHaveCount(
      0,
    );
  });
}

test('network failure remains visible without invented fallback products', async ({ page }) => {
  await page.route('**/api/v1/products?**', (route) => route.abort());
  await page.goto('/');
  await expect(page.getByRole('alert')).toContainText('service is unavailable');
  await expect(page.locator('.product-card')).toHaveCount(0);
});

test('malformed API JSON has safe error feedback', async ({ page, model }) => {
  model.malformed = true;
  await page.goto('/');
  await expect(page.getByRole('alert').first()).toBeVisible();
  await expect(page.getByRole('alert').first()).not.toContainText(
    /position|SyntaxError|JSON value/,
  );
});

test('unexpected API page shape has safe error feedback', async ({ page, model }) => {
  model.unexpected = true;
  await page.goto('/');
  await expect(page.getByRole('alert').first()).toContainText('service is unavailable');
});

test('login, protected navigation, logout and reload respect memory-only sessions', async ({
  page,
}) => {
  await page.goto('/cart');
  await expect(page.getByRole('heading', { name: 'Good to see you again.' })).toBeVisible();
  await login(page);
  await page.getByRole('link', { name: 'My account', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Welcome back.' })).toBeVisible();
  await page.getByRole('button', { name: 'Sign out', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Good to see you again.' })).toBeVisible();
  await login(page);
  await page.reload();
  await expect(page.getByRole('link', { name: 'Sign in', exact: true })).toBeVisible();
  expect(
    await page.evaluate(() =>
      [...Object.values(localStorage), ...Object.values(sessionStorage)].some((value) =>
        /synthetic-browser-access|synthetic-browser-refresh/.test(value),
      ),
    ),
  ).toBe(false);
});

test('USER does not gain administrative functionality', async ({ page }) => {
  await login(page);
  await page.goto('/admin/products');
  await expect(page.getByRole('heading', { name: 'Good to see you again.' })).toBeVisible();
  await login(page);
  await page.getByRole('link', { name: 'My account', exact: true }).click();
  await expect(page.getByRole('link', { name: 'Open Studio' })).toHaveCount(0);
});

test('cart add, replace and remove issue one mutation and preserve returned state', async ({
  page,
  model,
}) => {
  await login(page);
  await page.getByRole('link', { name: /Object 01.*FIXTURE-0/ }).click();
  await page.getByRole('button', { name: 'Add to shopping bag' }).dblclick();
  await expect(page.getByRole('status')).toContainText('Added to your bag');
  expect(model.additions).toBe(1);
  await page.getByRole('link', { name: 'View bag' }).click();
  await expect(page).toHaveURL(/\/cart$/);
  await expect(page.locator('main')).toBeFocused();
  const quantity = page.getByRole('spinbutton', { name: 'Quantity for Object 01' });
  await quantity.press('ArrowUp');
  await expect.poll(() => model.items[0]?.quantity).toBe(2);
  await expect(quantity).toBeEnabled();
  await quantity.press('ArrowUp');
  await expect(quantity).toHaveValue('3');
  await expect.poll(() => model.items[0]?.quantity).toBe(3);
  await page.getByRole('button', { name: 'Remove', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'A little room for discovery' })).toBeVisible();
  expect(model.items).toHaveLength(0);
});

test('late private response cannot restore the logged-out session', async ({ page, model }) => {
  await login(page);
  let release!: () => void;
  model.holdCart = new Promise((resolve) => {
    release = resolve;
  });
  await page.getByRole('link', { name: 'My account', exact: true }).click();
  await page.evaluate(({ key, value }) => sessionStorage.setItem(key, value), {
    key: `commercecore.cart.${ids.user}`,
    value: ids.cart,
  });
  await page.getByRole('link', { name: 'Open shopping bag' }).click();
  await expect(page.getByRole('status')).toContainText('Loading your bag');
  await page.getByRole('link', { name: 'My account', exact: true }).click();
  await page.getByRole('button', { name: 'Sign out', exact: true }).click();
  release();
  await expect(page.getByRole('heading', { name: 'Good to see you again.' })).toBeVisible();
  await expect(page.getByRole('link', { name: 'My account', exact: true })).toHaveCount(0);
});

test('controlled provider confirmation waits for backend completion and survives status failure', async ({
  page,
  model,
}) => {
  await login(page);
  await page.evaluate(
    ({ user, cart }) => sessionStorage.setItem(`commercecore.cart.${user}`, cart),
    { user: ids.user, cart: ids.cart },
  );
  await page.getByRole('link', { name: 'Shopping bag', exact: true }).click();
  model.items = [{ productId: model.products[0]!.id, quantity: 1 }];
  await page.goto('/account');
  await login(page);
  await page.getByRole('link', { name: 'Shopping bag', exact: true }).click();
  await page.getByRole('link', { name: /Continue to checkout/ }).click();
  await page.getByRole('button', { name: 'Prepare checkout', exact: true }).click();
  await expect(page.getByText('Controlled payment provider fixture')).toBeVisible();
  await page.getByRole('button', { name: 'Confirm test payment', exact: true }).click();
  await expect(page.getByRole('status')).toContainText('Waiting for verified backend fulfillment');
  expect(model.confirmed).toBe(true);
  model.failStatus = 503;
  await page.getByRole('button', { name: 'Refresh status' }).click();
  await expect(page.getByRole('alert').first()).toBeVisible();
  model.failStatus = 0;
  model.status = 'COMPLETED';
  model.paymentStatus = 'SUCCEEDED';
  await page.getByRole('button', { name: 'Refresh status' }).click();
  await expect(page.getByRole('status')).toContainText('Your purchase is complete');
  expect(new Set(model.checkoutKeys).size).toBe(1);
  expect(
    await page.evaluate(() =>
      Object.values(sessionStorage).some((value) => value.includes('_secret_')),
    ),
  ).toBe(false);
});

test('ADMIN fixture dialog preserves focus and explains category-in-use conflict', async ({
  page,
  model,
}) => {
  model.admin = true;
  await login(page);
  await page.getByRole('link', { name: /^Studio/ }).click();
  await expect(page.getByRole('heading', { name: 'Products', exact: true })).toBeVisible();
  if (page.viewportSize()!.width <= 900)
    await page.getByRole('button', { name: 'Menu', exact: true }).click();
  await page.getByRole('link', { name: /Categories/, exact: false }).click();
  const addCategory = page.getByRole('button', { name: 'Add category', exact: false });
  await addCategory.focus();
  await addCategory.press('Enter');
  await expect(page.getByRole('dialog')).toBeVisible();
  await page.keyboard.press('Escape');
  await expect(page.getByRole('dialog')).toHaveCount(0);
  await expect(page.getByRole('button', { name: 'Add category', exact: false })).toBeFocused();
  await page.getByRole('button', { name: /Delete.*Objects/ }).click();
  await page.getByRole('button', { name: 'Delete permanently' }).click();
  await expect(page.getByRole('alert')).toContainText('contains products');
  await expect(page.getByRole('dialog')).toBeVisible();
});

test('keyboard labels, reduced motion and document width remain usable', async ({
  page,
  model,
}) => {
  await page.emulateMedia({ reducedMotion: 'reduce' });
  await page.goto('/account');
  await expect(page.getByLabel('Email', { exact: true })).toBeVisible();
  await expect(page.getByLabel('Password', { exact: true })).toBeVisible();
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  await page.getByRole('link', { name: 'Collection', exact: true }).click();
  await expect(page.locator('.product-card')).toHaveCount(12);
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  model.admin = false;
});

async function checkout(
  page: import('@playwright/test').Page,
  model: import('./controlled-fixture').ControlledApi,
) {
  model.items = [{ productId: model.products[0]!.id, quantity: 1 }];
  await login(page);
  await page.evaluate(
    ({ user, cart }) => sessionStorage.setItem(`commercecore.cart.${user}`, cart),
    { user: ids.user, cart: ids.cart },
  );
  await page.getByRole('link', { name: 'Shopping bag', exact: true }).click();
  await page.getByRole('link', { name: /Continue to checkout/ }).click();
  await page.getByRole('button', { name: 'Prepare checkout', exact: true }).click();
  await expect(page.getByText('Controlled payment provider fixture')).toBeVisible();
}

for (const failed of [false, true]) {
  test(`concurrent private reads share one refresh and ${failed ? 'failure clears the session' : 'recover together'}`, async ({
    page,
    model,
  }) => {
    await checkout(page, model);
    let release!: () => void;
    model.holdRefresh = new Promise((resolve) => {
      release = resolve;
    });
    model.challengePrivate = true;
    model.refreshFailed = failed;
    await page.getByRole('button', { name: 'Refresh status' }).click();
    await expect.poll(() => model.refreshes).toBe(1);
    release();
    if (failed)
      await expect(page.getByRole('heading', { name: 'Good to see you again.' })).toBeVisible();
    else await expect(page.getByText('PAYMENT PENDING', { exact: true })).toBeVisible();
    expect(model.refreshes).toBe(1);
  });
}

for (const state of ['FAILED', 'FULFILLMENT_REQUIRED', 'COMPENSATION_REQUIRED']) {
  test(`checkout ${state} does not advertise completion or retry a charge`, async ({
    page,
    model,
  }) => {
    await checkout(page, model);
    model.status = state;
    if (state === 'FAILED') model.paymentStatus = 'FAILED';
    await page.getByRole('button', { name: 'Refresh status' }).click();
    await expect(page.getByRole('alert').last()).toContainText('requires attention');
    await expect(page.getByText('Your purchase is complete', { exact: false })).toHaveCount(0);
    await expect(
      page.getByRole('button', { name: 'Confirm test payment', exact: true }),
    ).toHaveCount(0);
    expect(model.checkoutKeys).toHaveLength(1);
  });
}

test('rendered storefront and auth satisfy automated accessibility rules', async ({ page }) => {
  const require = createRequire(import.meta.url);
  for (const path of ['/', '/account']) {
    await page.goto(path);
    if (path === '/') await expect(page.locator('.product-card')).toHaveCount(12);
    else await expect(page.getByLabel('Email', { exact: true })).toBeVisible();
    await page.addScriptTag({ path: require.resolve('axe-core/axe.min.js') });
    const violations = await page.evaluate(async () => {
      const axe = (
        window as unknown as {
          axe: {
            run: (context: { exclude: string[][] }) => Promise<{
              violations: {
                id: string;
                impact: string;
                nodes: { target: string[]; failureSummary: string }[];
              }[];
            }>;
          };
        }
      ).axe;
      // The aria-hidden brand flourish is decorative; WCAG text contrast does not apply.
      return (await axe.run({ exclude: [['.auth-mark']] })).violations.map(
        ({ id, impact, nodes }) => ({
          id,
          impact,
          nodes: nodes.map(({ target, failureSummary }) => ({ target, failureSummary })),
        }),
      );
    });
    expect(violations).toEqual([]);
  }
});
