// Real Gateway/Catalog/PostgreSQL; only Identity issuance and model interpretation are fixtures.
import { chromium } from '@playwright/test';
import { readFile, writeFile } from 'node:fs/promises';
import assert from 'node:assert/strict';
import { performance } from 'node:perf_hooks';

const base = process.env.AI_BROWSER_URL;
const gateway = 'http://127.0.0.1:8087';
const dataset = JSON.parse(
    await readFile(
        '../services/catalog-service/src/test/resources/ai/shopping-evaluation.json',
        'utf8',
    ),
);
const evidence = { provenance: dataset.provenance, viewports: [], messages: [] };
async function api(path, method = 'GET', body, admin = true) {
    const response = await fetch(gateway + '/api/v1' + path, {
        method,
        headers: {
            Authorization: `Bearer ${admin ? process.env.AI_ADMIN_JWT : process.env.AI_CUSTOMER_JWT}`,
            'Content-Type': 'application/json',
        },
        ...(body === undefined ? {} : { body: JSON.stringify(body) }),
    });
    assert.ok(response.ok, `Fixture API ${method} ${path} returned ${response.status}`);
    return response.status === 204 ? null : response.json();
}
const category = await api('/categories', 'POST', {
    name: 'Browser accessories',
    slug: 'browser-accessories',
});
const products = [];
for (const product of dataset.products)
    products.push(await api('/products', 'POST', { ...product, categoryId: category.id }));
const browser = await chromium.launch();
try {
    for (const width of [1440, 768, 375]) {
        const context = await browser.newContext({
            viewport: { width, height: 900 },
            reducedMotion: 'reduce',
        });
        const page = await context.newPage();
        // These endpoints issue fixture JWTs; real Gateway and Catalog still validate their signatures/claims.
        await page.route('**/api/v1/auth/login', (route) =>
            route.fulfill({
                json: {
                    accessToken: process.env.AI_CUSTOMER_JWT,
                    refreshToken: 'fixture-only-not-a-real-refresh-token',
                },
            }),
        );
        await page.route('**/api/v1/auth/me', (route) =>
            route.fulfill({
                json: {
                    id: '20000000-0000-0000-0000-000000000002',
                    email: 'browser@example.invalid',
                    roles: ['USER'],
                },
            }),
        );
        const forbidden = [];
        page.on('request', (request) => {
            if (
                /\/api\/v1\/(carts|checkouts|payments|orders|inventory)/.test(request.url()) &&
                request.method() !== 'GET'
            )
                forbidden.push(request.method());
        });
        await page.goto(base + '/account');
        await page.getByLabel('Email', { exact: true }).fill('browser@example.invalid');
        await page.getByLabel('Password', { exact: true }).fill('fixture-only-password');
        await page.getByRole('button', { name: 'Sign in', exact: true }).click();
        await page.getByRole('link', { name: 'Collection', exact: true }).click();
        await page.getByRole('button', { name: /shopping assistant/i }).click();
        const turns = width === 1440 ? dataset.conversation : [dataset.independent[0]];
        for (const [index, turn] of turns.entries()) {
            await page.getByLabel('Your shopping question').fill(turn.message);
            const received = page.waitForResponse((response) =>
                response.url().endsWith('/catalog-assistant/messages'),
            );
            const started = performance.now();
            await page.getByLabel('Your shopping question').press('Enter');
            const response = await received;
            assert.equal(response.status(), 200, `Assistant status for turn ${index + 1}`);
            const reply = await response.json();
            const responseObservedMs = Math.round(performance.now() - started);
            assert.equal(reply.status, turn.expectedStatus);
            for (const candidate of reply.products) {
                const actual = await api('/products/' + candidate.id);
                assert.equal(candidate.name, actual.name);
                assert.equal(candidate.price, actual.price);
                assert.equal(candidate.currency, actual.currency);
                assert.ok(products.some((product) => product.id === candidate.id));
            }
            if (
                reply.status === 'RESULTS' &&
                reply.context.filters.currency === 'RON' &&
                index !== 7
            ) {
                assert.equal(reply.products.length, 2);
                assert.ok(
                    reply.products.every(
                        (product) =>
                            product.currency === 'RON' &&
                            product.price <= 150 &&
                            product.name.startsWith('Wireless mouse'),
                    ),
                );
            }
            if (reply.comparison) assert.equal(reply.comparison.cheaperProductId, products[1].id);
            if (reply.status === 'DETAILS') assert.match(reply.reply, /nu sunt verificate separat/);
            if (index === 7) {
                assert.equal(reply.products[0].id, products[4].id);
                assert.equal(reply.context.filters.maxPrice, 100);
            }
            try {
                await page.locator('.assistant-turn').nth(index).waitFor({ timeout: 8000 });
                assert.ok(
                    (await page.locator('.assistant-turn').nth(index).textContent()).includes(
                        reply.reply,
                    ),
                );
            } catch (failure) {
                await writeFile(
                    '../.local/ai-polish/browser-dom.txt',
                    await page.locator('body').innerText(),
                );
                throw failure;
            }
            evidence.messages.push({
                width,
                turn: index + 1,
                status: reply.status,
                productIds: reply.products.map((p) => p.id),
                responseObservedMs,
                responsePayloadBytes: (await response.body()).length,
                contextBytes: Buffer.byteLength(JSON.stringify(reply.context)),
                elapsedMs: Math.round(performance.now() - started),
            });
        }
        const panel = page.getByRole('complementary', { name: 'Find something considered.' });
        const rectangle = await panel.boundingBox();
        assert.ok(rectangle.x >= 0 && rectangle.y >= 0 && rectangle.width <= width);
        assert.equal(
            await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth),
            true,
        );
        const lastCard = panel.locator('.assistant-product a').last();
        await lastCard.click();
        assert.ok(new URL(page.url()).pathname.startsWith('/products/'));
        await page.getByRole('button', { name: 'Reset conversation' }).click();
        assert.equal(await page.getByRole('log').locator('.assistant-turn').count(), 0);
        assert.equal(forbidden.length, 0);
        evidence.viewports.push({ width, status: 'PASS' });
        await context.close();
    }
    assert.equal((await api('/products?size=100')).totalElements, products.length);
    await writeFile('../.local/ai-polish/browser-evidence.json', JSON.stringify(evidence, null, 2));
    console.log(
        'PASS: real Gateway/Catalog/PostgreSQL conversation; 10 controlled model turns; 375/768/1440px; current product truth; no commercial mutations.',
    );
} finally {
    await browser.close();
}
