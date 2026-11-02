import { test, expect, type APIRequestContext, type Page } from '@playwright/test';
import { randomBytes, randomUUID } from 'node:crypto';
import { execFileSync } from 'node:child_process';
import { existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { providerFixture } from './provider-fixture';
import { decodeJson } from '../src/api/codec';
import type { Category } from '../src/api/types';

const runId = process.env.E2E_RUN_ID ?? randomUUID().replaceAll('-', '');
const owned: {
  users: string[];
  carts: string[];
  categories: string[];
  products: string[];
  actors: string[];
  skus: string[];
  categorySlugs: string[];
  keys: string[];
} = {
  users: [],
  carts: [],
  categories: [],
  products: [],
  actors: [],
  skus: [],
  categorySlugs: [],
  keys: [],
};
const refreshTokens = new Set<string>();
const networkOrigins = new Set<string>();
let boundaryViolations: string[] = [];
let networkChecks: Promise<void>[] = [];
const directory = resolve('../.local/full-product-e2e');
function journal() {
  mkdirSync(directory, { recursive: true });
  const file = resolve(directory, `fixtures-${runId}.json`);
  if (existsSync(file)) {
    const previous = JSON.parse(readFileSync(file, 'utf8'));
    if (previous.runId !== runId) throw new Error('Fixture journal run mismatch');
    for (const field of Object.keys(owned) as (keyof typeof owned)[]) {
      owned[field] = [...new Set([...owned[field], ...(previous[field] ?? [])])];
    }
  }
  writeFileSync(file, JSON.stringify({ runId, ...owned }, null, 2));
}
function phase(name: string) {
  test.info().annotations.push({ type: 'phase', description: name });
}

async function api(
  request: APIRequestContext,
  path: string,
  method = 'GET',
  data?: unknown,
  token?: string,
  status = 200,
) {
  const response = await request
    .fetch(`/api/v1${path}`, {
      method,
      data,
      headers: token ? { Authorization: `Bearer ${token}` } : {},
      failOnStatusCode: false,
    })
    .catch(() => {
      throw new Error('Real Gateway request failed; private diagnostics withheld.');
    });
  if (response.status() !== status)
    throw new Error(
      `Real Gateway status mismatch: expected ${status}, received ${response.status()}.`,
    );
  const result = status === 204 ? null : await response.json();
  return result;
}
async function account(request: APIRequestContext) {
  const label = `browser-${randomUUID().replaceAll('-', '').slice(0, 12)}`;
  owned.actors.push(label);
  journal();
  const email = `e2e-${runId}-${label}@example.test`;
  const password = randomBytes(24).toString('base64url');
  const user = await api(request, '/auth/register', 'POST', { email, password }, undefined, 201);
  owned.users.push(user.id);
  journal();
  const tokens = await api(request, '/auth/login', 'POST', { email, password });
  refreshTokens.add(tokens.refreshToken);
  return { id: user.id as string, email, password, token: tokens.accessToken as string };
}
async function fillLogin(page: Page, actor: { email: string; password: string }) {
  await page
    .getByLabel('Email', { exact: true })
    .fill(actor.email)
    .catch(() => {
      throw new Error('Could not fill local test identity.');
    });
  await page
    .getByLabel('Password', { exact: true })
    .fill(actor.password)
    .catch(() => {
      throw new Error('Could not fill local test credential.');
    });
  await page.getByRole('button', { name: 'Sign in', exact: true }).click();
}
test.beforeEach(async ({ page }) => {
  boundaryViolations = [];
  networkChecks = [];
  page.on('request', (request) => {
    networkChecks.push(
      (async () => {
        const url = new URL(request.url());
        networkOrigins.add(url.origin);
        if (url.pathname === '/api/v1/checkouts' && request.method() === 'POST') {
          const key = request.headers()['idempotency-key'];
          if (key?.startsWith(`e2e-${runId}-browser-`)) {
            owned.keys.push(key);
            journal();
          }
        }
        // Reload may dispose local module requests before header metadata exists.
        // Bearer inspection concerns application API and external requests, not static assets.
        if (url.origin === 'http://127.0.0.1:5175' && !url.pathname.startsWith('/api/')) return;
        const authorization = (await request.allHeaders())['authorization'];
        const publicStripeAuthentication =
          ['https://api.stripe.com', 'https://merchant-ui-api.stripe.com'].includes(url.origin) &&
          authorization === `Bearer ${process.env.VITE_STRIPE_PUBLISHABLE_KEY}`;
        if (authorization && url.origin !== 'http://127.0.0.1:5175' && !publicStripeAuthentication)
          boundaryViolations.push('Unexpected Authorization left the frontend origin');
        if (
          url.pathname.startsWith('/api/') &&
          [...url.searchParams.keys()].some((name) => /token|password|secret/i.test(name))
        )
          boundaryViolations.push('Credential query parameter on application API');
      })(),
    );
  });

  page.on('response', async (response) => {
    if (
      /\/api\/v1\/auth\/(login|refresh)$/.test(new URL(response.url()).pathname) &&
      response.status() === 200
    ) {
      try {
        refreshTokens.add((await response.json()).refreshToken);
      } catch {
        /* A closed page may cancel response observation. */
      }
    }
  });
});
test.afterEach(async ({ page }) => {
  await Promise.all(networkChecks);
  if (test.info().status !== test.info().expectedStatus) {
    const diagnostics = {
      path: new URL(page.url()).pathname,
      dialogs: await page.getByRole('dialog').count(),
      paymentFrames: await page.locator('iframe[title="Secure payment input frame"]').count(),
      authorizationBoundaryViolations: boundaryViolations.length,
      alerts: await page.getByRole('alert').count(),
      productsLink: await page.getByRole('link', { name: /Products$/ }).count(),
      serviceFailure: await page
        .getByRole('alert')
        .filter({ hasText: 'The service is unavailable' })
        .count(),
      login: await page.getByRole('button', { name: 'Sign in', exact: true }).count(),
      confirmationPending: await page.getByRole('button', { name: 'Confirming…' }).count(),
    };
    test.info().annotations.push({ type: 'diagnostic', description: JSON.stringify(diagnostics) });
  }
  expect(boundaryViolations).toEqual([]);
});

test.afterAll(async ({ request }) => {
  for (const token of refreshTokens)
    await api(request, '/auth/logout', 'POST', { refreshToken: token }, undefined, 204);
  writeFileSync(
    resolve(directory, `network-origins-${runId}.json`),
    JSON.stringify([...networkOrigins]),
  );
  // Public contracts have no user/cart delete operation; never modify domain tables for cleanup.
  journal();
});

test('real anonymous catalog matches Gateway data and protected routes require login', async ({
  page,
  request,
}) => {
  const catalog = await api(request, '/products?page=0&size=12');
  await page.goto('/');
  if (catalog.totalElements === 0)
    await expect(page.getByRole('heading', { name: 'Room for something new' })).toBeVisible();
  else await expect(page.locator('.product-card')).toHaveCount(catalog.items.length);
  await page.goto('/cart');
  await expect(page.getByRole('heading', { name: 'Good to see you again.' })).toBeVisible();
});

test('real registration, login, logout, re-login and reload follow the memory-session contract', async ({
  page,
  request,
}) => {
  const label = `browser-${randomUUID().replaceAll('-', '').slice(0, 12)}`;
  owned.actors.push(label);
  journal();
  const actor = {
    email: `e2e-${runId}-${label}@example.test`,
    password: randomBytes(24).toString('base64url'),
  };
  const registration = page.waitForResponse((response) =>
    new URL(response.url()).pathname.endsWith('/auth/register'),
  );
  await page.goto('/account');
  await page.getByRole('button', { name: 'New here? Create an account' }).click();
  await page.getByLabel('Email', { exact: true }).fill(actor.email);
  await page.getByLabel('Password', { exact: false }).fill(actor.password);
  await page.getByRole('button', { name: 'Create account', exact: true }).click();
  const created = await registration;
  if (created.status() !== 201)
    throw new Error('Registration failed; sensitive response withheld.');
  owned.users.push((await created.json()).id);
  journal();
  await expect(page.getByRole('status')).toContainText('Your account is ready');
  await fillLogin(page, actor);
  await expect(page.getByRole('link', { name: 'My account', exact: true })).toBeVisible();
  await page.getByRole('link', { name: 'My account', exact: true }).click();
  await page.getByRole('button', { name: 'Sign out', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Good to see you again.' })).toBeVisible();
  await fillLogin(page, actor);
  await expect(page.getByRole('link', { name: 'My account', exact: true })).toBeVisible();
  await page.reload();
  await expect(page.getByRole('link', { name: 'Sign in', exact: true })).toBeVisible();
  const invalid = await request.get('/api/v1/auth/me', {
    headers: { Authorization: 'Bearer invalid-synthetic-token' },
  });
  expect(invalid.status()).toBe(401);
});

test('real invalid login remains generic and does not authenticate', async ({ page }) => {
  await page.goto('/account');
  await fillLogin(page, {
    email: `absent-${randomUUID()}@example.invalid`,
    password: randomBytes(24).toString('base64url'),
  });
  await expect(page.getByRole('alert')).toBeVisible();
  await expect(page.getByRole('link', { name: 'My account', exact: true })).toHaveCount(0);
});

test('real USER cannot enter ADMIN or mutate Catalog and Inventory', async ({ page, request }) => {
  const actor = await account(request);
  await page.goto('/admin/products');
  await fillLogin(page, actor);
  await expect(page.getByRole('heading', { name: 'Access restricted' })).toBeVisible();
  await api(
    request,
    '/categories',
    'POST',
    { name: 'Denied', slug: `denied-${runId}` },
    actor.token,
    403,
  );
  await api(request, `/inventory-items/${randomUUID()}`, 'GET', undefined, actor.token, 403);
});

test('real cart ownership, quantity persistence and 100-line bound hold', async ({
  page,
  request,
}) => {
  const owner = await account(request);
  const other = await account(request);
  const cart = await api(request, '/carts', 'POST', undefined, owner.token, 201);
  owned.carts.push(cart.id);
  journal();
  const productId = randomUUID();
  await api(request, `/carts/${cart.id}/items`, 'POST', { productId, quantity: 1 }, owner.token);
  await api(request, `/carts/${cart.id}`, 'GET', undefined, other.token, 404);
  await page.goto('/account');
  await fillLogin(page, owner);
  await expect(page.getByRole('link', { name: 'My account', exact: true })).toBeVisible();
  await page.evaluate(
    ({ id, cartId }) => sessionStorage.setItem(`commercecore.cart.${id}`, cartId),
    { id: owner.id, cartId: cart.id },
  );
  await page.getByRole('link', { name: 'Shopping bag', exact: true }).click();
  const quantity = page.getByRole('spinbutton');
  await expect(quantity).toHaveValue('1');
  await quantity.fill('3');
  await expect
    .poll(
      async () =>
        (await api(request, `/carts/${cart.id}`, 'GET', undefined, owner.token)).items[0]?.quantity,
    )
    .toBe(3);
  await page.getByRole('button', { name: 'Remove', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'A little room for discovery' })).toBeVisible();
  for (let index = 0; index < 100; index++)
    await api(
      request,
      `/carts/${cart.id}/items`,
      'POST',
      { productId: randomUUID(), quantity: 1 },
      owner.token,
    );
  await api(
    request,
    `/carts/${cart.id}/items`,
    'POST',
    { productId: randomUUID(), quantity: 1 },
    owner.token,
    400,
  );
  const persisted = await api(request, `/carts/${cart.id}`, 'GET', undefined, owner.token);
  expect(persisted.items.length).toBe(100);
  for (const item of persisted.items)
    await api(
      request,
      `/carts/${cart.id}/items/${item.productId}`,
      'DELETE',
      undefined,
      owner.token,
      204,
    );
});

test('real refresh rotation recovers from a controlled expired-access challenge', async ({
  page,
  request,
}) => {
  const actor = await account(request);
  const cart = await api(request, '/carts', 'POST', undefined, actor.token, 201);
  owned.carts.push(cart.id);
  journal();
  await page.goto('/account');
  await fillLogin(page, actor);
  await expect(page.getByRole('link', { name: 'My account', exact: true })).toBeVisible();
  await page.evaluate(
    ({ id, cartId }) => sessionStorage.setItem(`commercecore.cart.${id}`, cartId),
    { id: actor.id, cartId: cart.id },
  );
  let challenge = true;
  let refreshes = 0;
  page.on('request', (request) => {
    if (new URL(request.url()).pathname.endsWith('/auth/refresh')) refreshes++;
  });
  await page.route(`**/api/v1/carts/${cart.id}`, async (route) => {
    if (challenge) {
      challenge = false;
      await route.fulfill({ status: 401, json: { status: 401, code: 'AUTHENTICATION_REQUIRED' } });
    } else await route.continue();
  });
  await page.getByRole('link', { name: 'Shopping bag', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'A little room for discovery' })).toBeVisible();
  expect(refreshes).toBe(1);
});

test('real ADMIN CRUD and category-in-use browser journey', async ({ page, request }) => {
  test.skip(
    !process.env.E2E_ADMIN_EMAIL || !process.env.E2E_ADMIN_PASSWORD,
    'BLOCKED: operator-provisioned ADMIN credentials absent',
  );
  const actor = { email: process.env.E2E_ADMIN_EMAIL!, password: process.env.E2E_ADMIN_PASSWORD! };
  const tokens = await api(request, '/auth/login', 'POST', actor);
  refreshTokens.add(tokens.refreshToken);
  const identity = await api(request, '/auth/me', 'GET', undefined, tokens.accessToken);
  expect(identity.roles.includes('ADMIN')).toBe(true);
  phase('admin login verified');
  await page.goto('/admin/categories');
  await fillLogin(page, actor);
  await page.getByRole('button', { name: 'Add category', exact: false }).click();
  await page.getByLabel('Name', { exact: true }).fill(`Browser ${runId}`);
  owned.categorySlugs.push(`e2e-${runId}-browser-admin`);
  journal();
  await page.getByLabel('Slug', { exact: false }).fill(`e2e-${runId}-browser-admin`);
  const saved = page.waitForResponse(
    (response) =>
      new URL(response.url()).pathname.endsWith('/categories') &&
      response.request().method() === 'POST',
  );
  await page.getByRole('button', { name: 'Save changes' }).click();
  const savedResponse = await saved;
  expect(savedResponse.status()).toBe(201);
  const category = decodeJson(await savedResponse.text()) as Category;
  owned.categories.push(category.id);
  journal();
  try {
    phase('category response received');
    await expect(page.getByRole('dialog')).toHaveCount(0, { timeout: 15_000 });
    phase('category dialog closed');
    await page.getByRole('link', { name: /Products$/ }).click();
    await page.getByRole('button', { name: 'Add product', exact: false }).click();
    phase('product form opened');
    const dialog = page.getByRole('dialog');
    await dialog.getByRole('combobox', { name: /Category/ }).selectOption(category.id);
    phase('product category selected');
    await dialog.getByLabel('Name', { exact: true }).fill(`Browser product ${runId}`);
    await dialog.getByLabel('Slug', { exact: false }).fill(`e2e-${runId}-browser-admin`);
    await dialog.getByLabel('SKU', { exact: true }).fill(`E2E-${runId}-browser-admin`);
    owned.skus.push(`E2E-${runId}-browser-admin`);
    journal();
    phase('product fields entered');
    await dialog.getByLabel('Price', { exact: false }).fill('-1');
    await dialog.getByLabel('Currency', { exact: false }).fill('EUR');
    await dialog.getByRole('button', { name: 'Save changes' }).click();
    await expect(dialog.getByRole('alert')).toContainText('nonnegative decimal');
    await dialog.getByLabel('Price', { exact: false }).fill('12.3400');
    const created = page.waitForResponse(
      (r) => new URL(r.url()).pathname.endsWith('/products') && r.request().method() === 'POST',
    );
    await dialog.getByRole('button', { name: 'Save changes' }).click();
    const response = await created;
    expect(response.status()).toBe(201);
    phase('product saved');
    const product = await response.json();
    owned.products.push(product.id);
    journal();
    let row = page.getByRole('row').filter({ hasText: `E2E-${runId}-browser-admin` });
    await row.getByRole('button', { name: /Edit/ }).click();
    await dialog.getByLabel('Name', { exact: true }).fill(`Edited ${runId}`);
    await dialog.getByRole('button', { name: 'Save changes' }).click();
    await expect(row).toContainText(`Edited ${runId}`);
    expect((await api(request, `/products/${product.id}`)).name).toBe(`Edited ${runId}`);
    if (process.env.E2E_PRODUCT_ID) {
      await page.getByRole('link', { name: /Inventory$/ }).click();
      await page.getByLabel('Product UUID', { exact: false }).fill(process.env.E2E_PRODUCT_ID);
      await page.getByRole('button', { name: 'Look up inventory' }).click();
      await expect(page.getByRole('heading', { name: 'Adjust on-hand quantity' })).toBeVisible();
      const before = await api(
        request,
        `/inventory-items/${process.env.E2E_PRODUCT_ID}`,
        'GET',
        undefined,
        tokens.accessToken,
      );
      await page.getByLabel('Adjustment delta').fill('2');
      await page.getByRole('button', { name: 'Apply adjustment' }).click();
      await expect
        .poll(
          async () =>
            (
              await api(
                request,
                `/inventory-items/${process.env.E2E_PRODUCT_ID}`,
                'GET',
                undefined,
                tokens.accessToken,
              )
            ).onHandQuantity,
        )
        .toBe(before.onHandQuantity + 2);
    }
    await page.getByRole('link', { name: /Categories$/ }).click();
    const categoryRow = page.getByRole('row').filter({ hasText: `Browser ${runId}` });
    await categoryRow.getByRole('button', { name: /Delete/ }).click();
    await page.getByRole('button', { name: 'Delete permanently' }).click();
    await expect(page.getByRole('alert')).toContainText('contains products');
    await page.getByRole('button', { name: 'Keep category' }).click();
    await page.getByRole('link', { name: /Products$/ }).click();
    row = page.getByRole('row').filter({ hasText: `E2E-${runId}-browser-admin` });
    await row.getByRole('button', { name: /Delete/ }).click();
    await page.getByRole('button', { name: 'Delete permanently' }).click();
    await expect(row).toHaveCount(0);
    owned.products = owned.products.filter((id) => id !== product.id);
    // Inventory has no public delete API; the isolated harness cleans only this run's exact IDs.
  } finally {
    await api(request, `/categories/${category.id}`, 'DELETE', undefined, tokens.accessToken, 204);
    owned.categories = owned.categories.filter((id) => id !== category.id);
    journal();
  }
});

async function preparePurchase(page: Page, request: APIRequestContext) {
  const actor = await account(request);
  await page.goto(`/products/${process.env.E2E_PRODUCT_ID}`);
  await page.getByRole('link', { name: /Sign in to add/ }).click();
  await fillLogin(page, actor);
  await page.getByRole('button', { name: 'Add to shopping bag' }).click();
  await page.getByRole('link', { name: 'View bag' }).click();
  // Seed only the opaque recovery key; never alter the UUID API used by Stripe.js.
  await page.evaluate(
    ({ owner, run }) => {
      const cartId = sessionStorage.getItem(`commercecore.cart.${owner}`);
      if (!cartId) throw new Error('Owned checkout fixture has no cart reference.');
      sessionStorage.setItem(
        `commercecore.checkout.${owner}`,
        JSON.stringify({ cartId, key: `e2e-${run}-browser-${crypto.randomUUID()}` }),
      );
    },
    { owner: actor.id, run: runId },
  );
  await page.getByRole('link', { name: /Continue to checkout/ }).click();
  return actor;
}

test('real stock rejection resolves the owned checkout and permits explicit verified recovery', async ({
  page,
  request,
}) => {
  await providerFixture(page, () => {
    throw new Error('A rejected checkout must not confirm payment.');
  });
  test.skip(
    !process.env.E2E_PRODUCT_ID || !process.env.E2E_ADMIN_EMAIL || !process.env.E2E_ADMIN_PASSWORD,
    'BLOCKED: isolated stocked fixture and operator ADMIN required',
  );
  const tokens = await api(request, '/auth/login', 'POST', {
    email: process.env.E2E_ADMIN_EMAIL,
    password: process.env.E2E_ADMIN_PASSWORD,
  });
  refreshTokens.add(tokens.refreshToken);
  const path = `/inventory-items/${process.env.E2E_PRODUCT_ID}`;
  const before = await api(request, path, 'GET', undefined, tokens.accessToken);
  expect(before.reservedQuantity).toBe(0);
  await api(
    request,
    `${path}/adjustments`,
    'POST',
    { delta: -before.onHandQuantity },
    tokens.accessToken,
  );
  try {
    const actor = await preparePurchase(page, request);
    const rejected = page.waitForResponse(
      (r) => new URL(r.url()).pathname === '/api/v1/checkouts' && r.request().method() === 'POST',
    );
    await page.getByRole('button', { name: 'Resume with the same checkout key' }).click();
    expect((await rejected).status()).toBe(409);
    await expect(page.getByText('FAILED', { exact: true })).toBeVisible();
    const old = await page.evaluate(
      (id) => JSON.parse(sessionStorage.getItem(`commercecore.checkout.${id}`)!),
      actor.id,
    );
    expect(old.checkoutId).toBeTruthy();
    const state = await api(request, `/checkouts/${old.checkoutId}`, 'GET', undefined, actor.token);
    expect(state.restartAllowed).toBe(true);
    await page.reload();
    await fillLogin(page, actor);
    await expect(
      page.getByRole('button', { name: 'Review and start a new checkout' }),
    ).toBeVisible();
    await expect(
      page.getByRole('button', { name: 'Resume with the same checkout key' }),
    ).toHaveCount(0);
    await page.getByRole('button', { name: 'Review and start a new checkout' }).click();
    await expect(page.getByRole('button', { name: 'Prepare checkout' })).toBeVisible();
    expect(
      await page.evaluate((id) => sessionStorage.getItem(`commercecore.checkout.${id}`), actor.id),
    ).toBeNull();
    expect(
      await page.evaluate((id) => sessionStorage.getItem(`commercecore.cart.${id}`), actor.id),
    ).toBe(state.cartId);
  } finally {
    await api(
      request,
      `${path}/adjustments`,
      'POST',
      { delta: before.onHandQuantity },
      tokens.accessToken,
    );
  }
});

test('real backend browser purchase with explicitly simulated provider, lost response and duplicate webhook', async ({
  page,
  request,
}) => {
  test.setTimeout(240_000);
  test.skip(
    !process.env.E2E_CONTROL_URL,
    'BLOCKED: run the isolated browser harness for simulated-provider verification',
  );
  const control = new URL(process.env.E2E_CONTROL_URL!);
  if (
    control.protocol !== 'http:' ||
    control.hostname !== '127.0.0.1' ||
    control.username ||
    control.password ||
    control.pathname !== '/' ||
    control.search ||
    control.hash ||
    !process.env.E2E_CONTROL_TOKEN
  )
    throw new Error('Operator control must be an authenticated bare loopback HTTP origin.');
  let confirmed = false;
  await providerFixture(page, () => {
    confirmed = true;
  });
  const actor = await preparePurchase(page, request);
  const keys: string[] = [];
  const ids: string[] = [];
  let interrupt = true;
  await page.route('**/api/v1/checkouts', async (route) => {
    if (route.request().method() !== 'POST') return route.continue();
    const key = route.request().headers()['idempotency-key']!;
    keys.push(key);
    owned.keys.push(key);
    journal();
    const response = await route.fetch();
    if (response.status() !== 200 && response.status() !== 201)
      throw new Error(`Checkout returned ${response.status()}`);
    const result = await response.json();
    ids.push(result.checkoutId);
    if (interrupt) {
      interrupt = false;
      await route.abort();
    } else await route.fulfill({ response });
  });
  await page
    .getByRole('button', { name: /Prepare checkout|Resume with the same checkout key/ })
    .click();
  await expect(page.getByRole('alert')).toBeVisible();
  await page
    .getByRole('button', { name: 'Resume with the same checkout key', exact: true })
    .click();
  await expect(page.getByText('Controlled payment provider fixture')).toBeVisible();
  expect(new Set(keys).size).toBe(1);
  expect(new Set(ids).size).toBe(1);
  const checkout = await api(request, `/checkouts/${ids[0]}`, 'GET', undefined, actor.token);
  owned.carts.push(checkout.cartId);
  journal();
  expect(checkout.amount).toBe(12.34);
  expect(checkout.currency).toBe('RON');
  await page.getByRole('button', { name: 'Confirm test payment', exact: true }).click();
  await expect(page.getByRole('status')).toContainText('Waiting for verified backend fulfillment');
  expect(confirmed).toBe(true);
  await page.reload();
  await fillLogin(page, actor);
  await expect(page.getByText('PAYMENT PENDING', { exact: true })).toBeVisible();
  const verified = await request.post(control.origin + '/complete', {
    headers: { Authorization: `Bearer ${process.env.E2E_CONTROL_TOKEN}` },
    data: { checkoutId: ids[0], actor: { accessToken: actor.token, email: actor.email } },
    timeout: 180_000,
  });
  expect(verified.status()).toBe(200);
  expect((await verified.json()).mailCount).toBe(1);
  await page.getByRole('button', { name: 'Refresh status' }).click();
  await expect(page.getByRole('status')).toContainText('Your purchase is complete');
  expect(
    (await api(request, `/orders/${checkout.orderId}`, 'GET', undefined, actor.token)).status,
  ).toBe('PAID');
  expect(
    (await api(request, `/payments/${checkout.paymentAttemptId}`, 'GET', undefined, actor.token))
      .status,
  ).toBe('SUCCEEDED');
  expect(
    await page.evaluate(() =>
      Object.values(sessionStorage).some((value) => value.includes('_secret_')),
    ),
  ).toBe(false);
});

test('real Stripe browser sandbox purchase', async ({ page, request }) => {
  test.setTimeout(300_000);
  test.skip(
    process.env.E2E_STRIPE_ENABLED !== 'true',
    'NOT EXECUTED: real Stripe requires the explicit external sandbox run',
  );
  if (
    !process.env.VITE_STRIPE_PUBLISHABLE_KEY?.startsWith('pk_test_') ||
    !process.env.E2E_PRODUCT_ID
  )
    throw new Error(
      'Sandbox requires a publishable test key and an operator-owned stocked Product ID.',
    );
  // Node-only preflight: inspect the running backend without disclosing its environment.
  const backendContainer = process.env.E2E_BACKEND_CONTAINER ?? 'commercecore-payment-service-1';
  if (
    !['commercecore-payment-service-1', 'commercecore-system-stripe-payment-service-1'].includes(
      backendContainer,
    )
  )
    throw new Error('Unapproved sandbox backend container.');
  let sandbox = false;
  try {
    const entries: string[] = JSON.parse(
      execFileSync('docker', ['inspect', '--format', '{{json .Config.Env}}', backendContainer], {
        encoding: 'utf8',
        stdio: ['ignore', 'pipe', 'pipe'],
        timeout: 10_000,
      }),
    );
    const key = entries
      .find((value) => value.startsWith('STRIPE_SECRET_KEY='))
      ?.slice('STRIPE_SECRET_KEY='.length);
    sandbox = !!key && /^sk_test_[A-Za-z0-9]+$/.test(key) && !key.startsWith('sk_test_system_');
  } catch {
    throw new Error('Could not verify running sandbox backend; payment was not initiated.');
  }
  if (!sandbox)
    throw new Error(
      'Running backend must have a real sandbox secret; absent/live keys are rejected before checkout.',
    );
  const actor = await preparePurchase(page, request);
  await page
    .getByRole('button', { name: /Prepare checkout|Resume with the same checkout key/ })
    .click();
  const frame = page.frameLocator('iframe[title="Secure payment input frame"]:visible');
  phase('Stripe card input');
  await frame.getByRole('button', { name: /^Card\b/i }).click();
  await frame.getByRole('textbox', { name: /Card number/ }).fill('4242424242424242');
  await frame.getByRole('textbox', { name: /Expiration/ }).fill('1230');
  await frame.getByRole('textbox', { name: /Security code/ }).fill('123');
  const country = frame.getByRole('combobox', { name: 'Country', exact: true });
  if (await country.count()) await country.selectOption('RO');
  const postal = frame.getByRole('textbox', { name: /Postal|ZIP/ });
  if (await postal.count()) await postal.fill('010101');
  phase('Stripe confirmation');
  await page.getByRole('button', { name: 'Confirm test payment', exact: true }).click();
  phase('Verified backend fulfillment');
  await expect(page.getByRole('status')).toContainText('Your purchase is complete', {
    timeout: 120_000,
  });
  const stored = await page.evaluate(
    (id) => JSON.parse(sessionStorage.getItem(`commercecore.checkout.${id}`)!),
    actor.id,
  );
  const checkout = await api(
    request,
    `/checkouts/${stored.checkoutId}`,
    'GET',
    undefined,
    actor.token,
  );
  expect(
    (await api(request, `/orders/${checkout.orderId}`, 'GET', undefined, actor.token)).status,
  ).toBe('PAID');
  expect(
    (await api(request, `/payments/${checkout.paymentAttemptId}`, 'GET', undefined, actor.token))
      .status,
  ).toBe('SUCCEEDED');
  owned.keys.push(stored.key);
  owned.carts.push(checkout.cartId);
  journal();
  if (process.env.E2E_CONTROL_URL) {
    const control = new URL(process.env.E2E_CONTROL_URL);
    if (
      control.protocol !== 'http:' ||
      control.hostname !== '127.0.0.1' ||
      control.pathname !== '/' ||
      control.username ||
      control.password ||
      control.search ||
      control.hash
    )
      throw new Error('Sandbox verification requires loopback operator control.');
    const verified = await request.post(control.origin + '/verify', {
      headers: { Authorization: `Bearer ${process.env.E2E_CONTROL_TOKEN}` },
      data: {
        checkoutId: stored.checkoutId,
        actor: { accessToken: actor.token, email: actor.email },
      },
      timeout: 180_000,
    });
    expect(verified.status()).toBe(200);
    expect((await verified.json()).mailCount).toBe(1);
  }
});
