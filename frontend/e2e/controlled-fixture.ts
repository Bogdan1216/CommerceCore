import { test as base, expect, type Page, type Route } from '@playwright/test';
import { providerFixture } from './provider-fixture';

export const ids = {
  user: '10000000-0000-4000-8000-000000000001',
  category: '20000000-0000-4000-8000-000000000001',
  otherCategory: '20000000-0000-4000-8000-000000000002',
  cart: '30000000-0000-4000-8000-000000000001',
  checkout: '40000000-0000-4000-8000-000000000001',
  order: '50000000-0000-4000-8000-000000000001',
  payment: '60000000-0000-4000-8000-000000000001',
};
const time = '2026-01-01T00:00:00Z';
const tokens = {
  accessToken: 'synthetic-browser-access',
  refreshToken: 'synthetic-browser-refresh',
  expiresIn: 900,
};
export class ControlledApi {
  categories = [
    { id: ids.category, name: 'Objects', slug: 'objects', createdAt: time, updatedAt: time },
    {
      id: ids.otherCategory,
      name: 'Other collection',
      slug: 'other',
      createdAt: time,
      updatedAt: time,
    },
  ];
  products = Array.from({ length: 15 }, (_, index) => ({
    id: `70000000-0000-4000-8000-${String(index + 1).padStart(12, '0')}`,
    categoryId: index < 13 ? ids.category : ids.otherCategory,
    sku: `FIXTURE-${index}`,
    name: `Object ${String(index + 1).padStart(2, '0')}`,
    slug: `object-${index}`,
    description: 'A controlled catalog description.',
    price: 25.75,
    currency: 'EUR',
    createdAt: time,
    updatedAt: time,
  }));
  items: { productId: string; quantity: number }[] = [];
  admin = false;
  status = 'PAYMENT_PENDING';
  paymentStatus = 'PENDING';
  confirmed = false;
  failStatus = 0;
  malformed = false;
  unexpected = false;
  refreshes = 0;
  challengePrivate = false;
  refreshFailed = false;
  additions = 0;
  checkoutKeys: string[] = [];
  holdCart: Promise<void> | null = null;
  holdRefresh: Promise<void> | null = null;
  cart() {
    return { id: ids.cart, items: this.items, createdAt: time, updatedAt: time };
  }
  checkout() {
    return {
      checkoutId: ids.checkout,
      cartId: ids.cart,
      orderId: ids.order,
      paymentAttemptId: ids.payment,
      amount: 25.75,
      currency: 'EUR',
      status: this.status,
      createdAt: time,
      updatedAt: time,
    };
  }
  async install(page: Page) {
    await page.route('https://**/*', (route) => route.abort());
    await providerFixture(page, () => {
      this.confirmed = true;
    });
    await page.route('**/api/v1/**', (route) => this.respond(route));
  }
  private async respond(route: Route) {
    const request = route.request();
    const url = new URL(request.url());
    const path = url.pathname.replace('/api/v1', '');
    const method = request.method();
    const input = request.postDataJSON() as Record<string, string | number> | null;
    const send = (json: unknown, status = 200) =>
      route.fulfill({ status, json, headers: { 'Cache-Control': 'no-store' } });
    const problem = (status: number, code = 'INVALID_REQUEST') =>
      route.fulfill({
        status,
        contentType: 'application/problem+json',
        body: JSON.stringify({
          status,
          code,
          title: 'Controlled failure',
          detail: 'Synthetic SQL and private details must not be shown.',
        }),
      });
    if (path === '/auth/register') return send({ id: ids.user }, 201);
    if (path === '/auth/login')
      return input?.password === 'invalid-password'
        ? problem(401, 'AUTHENTICATION_FAILED')
        : send(tokens);
    if (path === '/auth/me')
      return send({
        id: ids.user,
        email: 'browser@example.invalid',
        roles: [this.admin ? 'ADMIN' : 'USER'],
        createdAt: time,
      });
    if (path === '/auth/refresh') {
      this.refreshes++;
      if (this.holdRefresh) await this.holdRefresh;
      if (this.refreshFailed) return problem(401, 'AUTHENTICATION_REQUIRED');
      this.challengePrivate = false;
      return send(tokens);
    }
    if (path === '/auth/logout') return route.fulfill({ status: 204 });
    if (this.challengePrivate && /^\/(checkouts|payments|orders)\//.test(path))
      return problem(401, 'AUTHENTICATION_REQUIRED');
    if (this.failStatus) return problem(this.failStatus);
    if (this.unexpected) return send({});
    if (this.malformed) return route.fulfill({ contentType: 'application/json', body: '{invalid' });
    if (path === '/categories' && method === 'GET')
      return send({
        items: this.categories,
        page: 0,
        size: 100,
        totalElements: this.categories.length,
        totalPages: 1,
      });
    if (path.startsWith('/categories/') && method === 'DELETE')
      return problem(409, 'CATEGORY_IN_USE');
    if (path.startsWith('/categories/')) return send(this.categories[0]);
    if (path === '/products' && method === 'GET') {
      const items = this.products.filter(
        (product) =>
          !url.searchParams.get('categoryId') ||
          product.categoryId === url.searchParams.get('categoryId'),
      );
      const page = Number(url.searchParams.get('page') ?? 0);
      return send({
        items: items.slice(page * 12, page * 12 + 12),
        page,
        size: 12,
        totalElements: items.length,
        totalPages: Math.ceil(items.length / 12),
      });
    }
    if (path.startsWith('/products/')) {
      const product = this.products.find((product) => product.id === path.split('/').pop());
      return product ? send(product) : problem(404, 'PRODUCT_NOT_FOUND');
    }
    if (path === '/carts') return send(this.cart(), 201);
    if (path.startsWith('/carts/')) {
      if (method === 'GET') {
        if (this.holdCart) await this.holdCart;
        return send(this.cart());
      }
      const productId = String(input?.productId ?? path.split('/').pop());
      if (method === 'DELETE')
        this.items = this.items.filter((item) => item.productId !== productId);
      else {
        const item = this.items.find((item) => item.productId === productId);
        if (method === 'POST') this.additions++;
        if (item)
          item.quantity =
            method === 'POST' ? item.quantity + Number(input?.quantity) : Number(input?.quantity);
        else this.items.push({ productId, quantity: Number(input?.quantity) });
      }
      return method === 'DELETE' ? route.fulfill({ status: 204 }) : send(this.cart());
    }
    if (path === '/checkouts') {
      this.checkoutKeys.push(request.headers()['idempotency-key'] ?? '');
      return send(
        {
          ...this.checkout(),
          clientSecret: 'pi_synthetic_secret_componentfixture',
          stripePaymentIntentId: 'pi_synthetic',
        },
        201,
      );
    }
    if (path.startsWith('/checkouts/')) return send(this.checkout());
    if (path.startsWith('/payments/')) return send({ id: ids.payment, status: this.paymentStatus });
    if (path.startsWith('/orders/'))
      return send({
        id: ids.order,
        status: this.status === 'COMPLETED' ? 'PAID' : 'CREATED',
        totalAmount: 25.75,
        currency: 'EUR',
        items: [],
      });
    if (path.startsWith('/inventory-items/'))
      return send({
        id: ids.cart,
        productId: this.products[0]!.id,
        onHandQuantity: 10,
        reservedQuantity: 2,
        availableQuantity: 8,
        updatedAt: time,
      });
    return problem(404);
  }
}

export const test = base.extend<{ model: ControlledApi }>({
  model: [
    async ({ page }, use) => {
      const model = new ControlledApi();
      await model.install(page);
      await use(model);
    },
    { auto: true },
  ],
});
export { expect };
export async function login(page: Page) {
  await page.goto('/account');
  await expect(page.locator('main')).toBeFocused();
  await page.getByLabel('Email', { exact: true }).fill('browser@example.invalid');
  await expect(page.getByLabel('Email', { exact: true })).toHaveValue('browser@example.invalid');
  await page.getByLabel('Password', { exact: true }).fill('synthetic-browser-password');
  await page.getByRole('button', { name: 'Sign in', exact: true }).click();
  await expect(page.getByRole('link', { name: 'My account' })).toBeVisible();
}
