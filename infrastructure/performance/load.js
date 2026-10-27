import http from 'k6/http';
import { check, sleep } from 'k6';
import execution from 'k6/execution';

// Runtime credentials arrive only in the disposable container environment.
const fixture = JSON.parse(__ENV.PERF_FIXTURE);
const scenario = __ENV.PERF_SCENARIO;
const users = Number(__ENV.PERF_VUS);
const iterations = Number(__ENV.PERF_ITERATIONS || 0);

export const options = {
  scenarios: {
    measured: iterations
      ? { executor: 'shared-iterations', vus: users, iterations, maxDuration: '180s' }
      : { executor: 'constant-vus', vus: users, duration: __ENV.PERF_DURATION || '30s' },
  },
  thresholds: { checks: ['rate==1'], http_req_failed: ['rate==0'] },
  summaryTrendStats: ['med', 'p(95)', 'p(99)', 'max'],
  systemTags: ['method', 'status', 'name', 'scenario', 'expected_response'],
};

function parameters(name, authenticated = false) {
  return {
    headers: {
      'Content-Type': 'application/json',
      ...(authenticated ? { Authorization: `Bearer ${fixture.token}` } : {}),
    },
    tags: { name },
    timeout: '45s',
  };
}

export default function () {
  const base = fixture.base;
  if (scenario === 'catalog' || scenario === 'categories') {
    const resource = scenario === 'catalog' ? 'products' : 'categories';
    const response = http.get(`${base}/api/v1/${resource}?size=20`, parameters(`Catalog ${resource} page`));
    check(response, { 'bounded catalog page': r => r.status === 200 && r.json('items').length <= 20 });
    sleep(0.05);
  } else if (scenario === 'login') {
    const response = http.post(`${base}/api/v1/auth/login`, JSON.stringify(fixture.credentials), parameters('Login'));
    check(response, { 'login accepted': r => r.status === 200 });
    sleep(0.2);
  } else if (scenario === 'cart') {
    const created = http.post(`${base}/api/v1/carts`, '{}', parameters('Create Cart', true));
    if (!check(created, { 'Cart created': r => r.status === 201 })) return;
    const cart = `${base}/api/v1/carts/${created.json('id')}`;
    const added = http.post(`${cart}/items`, JSON.stringify({ productId: fixture.productId, quantity: 1 }), parameters('Add item', true));
    check(added, { 'item added': r => r.status === 200 });
    const changed = http.put(`${cart}/items/${fixture.productId}`, JSON.stringify({ quantity: 2 }), parameters('Change quantity', true));
    check(changed, { 'quantity changed': r => r.status === 200 });
    const read = http.get(cart, parameters('Read Cart', true));
    check(read, { 'Cart state correct': r => r.status === 200 && r.json('items.0.quantity') === 2 });
    sleep(0.2);
  } else if (scenario === 'checkout') {
    const planned = fixture.checkouts[execution.scenario.iterationInTest];
    const params = parameters('Checkout initialization', true);
    params.headers['Idempotency-Key'] = planned.key;
    const response = http.post(`${base}/api/v1/checkouts`, JSON.stringify({ cartId: planned.cartId }), params);
    check(response, { 'Checkout initialized': r => r.status === 201 && r.json('status') === 'PAYMENT_PENDING' });
  } else {
    throw new Error('Unknown fixed benchmark scenario');
  }
}

export function handleSummary(summary) {
  return { '/results/summary.json': JSON.stringify(summary) };
}
