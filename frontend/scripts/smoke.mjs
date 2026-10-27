// Read/denial checks only: does not create accounts, mutate catalog or initiate payments.
const base = process.env.FRONTEND_SMOKE_BASE_URL ?? 'http://127.0.0.1:5173';
const checks = [
    ['/api/v1/products?page=0&size=12', 200],
    ['/api/v1/categories?page=0&size=100', 200],
    ['/api/v1/products?categoryId=00000000-0000-4000-8000-000000000001', 200],
    ['/api/v1/products?categoryId=not-a-uuid', 400],
    ['/api/v1/products?page=-1', 400],
    ['/api/v1/products/00000000-0000-4000-8000-000000000001', 404],
    ['/api/v1/auth/me', 401],
    ['/api/v1/inventory-items/00000000-0000-4000-8000-000000000001', 401],
];
let failed = 0;
for (const [path, expected] of checks) {
    try {
        const response = await fetch(new URL(path, base), { signal: AbortSignal.timeout(10_000) });
        const body = await response.json();
        const shape =
            expected === 200
                ? Array.isArray(body.items) && Number.isInteger(body.totalElements)
                : response.headers.get('content-type')?.includes('application/problem+json');
        const success = response.status === expected && shape;
        if (!success) failed++;
        console.log(`${success ? 'PASS' : 'FAIL'} ${path}: ${response.status}`);
    } catch {
        failed++;
        console.log(`FAIL ${path}: local Gateway/proxy unavailable`);
    }
}
console.log(`${checks.length - failed}/${checks.length} real Gateway checks passed`);
process.exitCode = failed ? 1 : 0;
