# CommerceCore frontend

Original React/TypeScript interface inspired by the two supplied visual references:
an editorial storefront and a quiet, structured administrative workspace. No React
Bits Pro, premium template, copied branding, remote product photography or demo
business data is included in the application.

## Run

Use Node 22.12+ (verified with Node 24). Start the existing backend Compose stack
following [local runtime](../docs/local-runtime.md), then:

```powershell
cd frontend
npm.cmd ci
npm.cmd run dev
```

On Unix use `npm` instead of `npm.cmd`. Open `http://127.0.0.1:5173`.
The development server binds loopback and proxies `/api` to Gateway on port 8087.
Do not expose the dev server publicly. The browser never calls individual services.

For sandbox payment UI, copy `.env.example` to ignored `.env.local`, set only the
public `VITE_STRIPE_PUBLISHABLE_KEY` to your Stripe **test publishable** key, and
restart Vite. Keys starting with `pk_live_` do not enable payment. Secret API keys,
webhook secrets, signing keys and machine credentials must never enter Vite env
variables, frontend files or browser storage. Stripe webhook forwarding and the
backend must be configured separately; the frontend cannot replace them.

Vite rejects confidential/live keys and unapproved `VITE_*` variables before building,
without printing their values. Stripe.js loads through the official `pure` loader
only when Checkout mounts with a test publishable key. This limits pre-checkout
third-party exposure; it also reduces Stripe's site-wide fraud-signal coverage.

## Implemented screens

| Route               | Integration                                                                                           |
| ------------------- | ----------------------------------------------------------------------------------------------------- |
| `/`                 | Anonymous Catalog pagination and category selection                                                   |
| `/products/:id`     | Catalog detail, authenticated add-to-cart                                                             |
| `/account`          | Register, login, `/auth/me`, logout                                                                   |
| `/cart`             | Owned Cart read, add, set quantity and remove                                                         |
| `/checkout`         | Same-key initiation/resumption, Stripe Elements test confirmation, owned Checkout/Payment/Order reads |
| `/admin/products`   | ADMIN Product CRUD, category filter, pagination                                                       |
| `/admin/categories` | ADMIN Category CRUD, pagination, category-in-use conflict                                             |
| `/admin/inventory`  | ADMIN lookup by Product UUID, initialization, signed stock adjustment                                 |

There is no public role-assignment API. Use an existing operator-provisioned ADMIN
account; the UI does not elevate users. Navigation guards are UX, not authorization:
Gateway and services continue enforcing roles and ownership.

## Browser security and money decisions

- Access and rotating refresh credentials exist only in a provider's memory. A
  reload/new tab requires login. No auth cookies, localStorage or sessionStorage
  tokens are introduced. Each tab has its own login/refresh family; refreshes in
  that tab share one in-flight promise, avoiding reuse of rotated credentials.
- Logout clears credentials and query cache before its remote result. Existing
  JWTs remain valid until expiry per the backend contract. If revocation fails,
  credentials are still cleared locally; server family revocation is not assured.
- Only owner-keyed Cart UUIDs and Checkout UUID/idempotency-key references are
  retained in sessionStorage for same-tab recovery. These are not authorization.
  Stripe client secrets remain component-local memory, outside Query cache/storage.
  Redirect secret parameters are removed before React renders; no analytics exist.
- `lossless-json` parses monetary wire numbers into decimal strings and serializes
  submitted prices back to exact JSON numbers. Display preserves significant
  fractional digits without binary arithmetic. Forms reject unrepresentable prices
  rather than round them. Cart has no authoritative total; Checkout/Order do.
- Reads are same-origin via development proxy. No backend CORS/CSRF/security changes
  were made. Production hosting must serve assets and `/api/v1` through the same
  trusted HTTPS origin, with SPA fallback for frontend routes only. Vite preview
  serves assets; it is not that production reverse proxy.
- Production deployment still requires reviewed CSP (including Stripe frame/script
  origins), TLS, ingress/cache/log redaction and normal XSS defenses. In-memory
  tokens reduce persistence; they do not make injected JavaScript harmless.

Checkout writes never auto-retry on network/5xx failures. An uncertain initiation
keeps the same key/cart. Confirmation is not commerce completion: the UI polls
owned backend status with a bounded, increasing interval for up to two minutes,
then offers manual refresh. Failed payments and recovery-required states do not
offer new charges. A reloaded pending checkout can explicitly resume the same key
to reacquire its secret. No payment retry, refund or coordinated cancellation is
invented. An initiation whose response is lost before a Checkout UUID is known can
only be recovered using the same-key behavior available from the current backend.

## Visual system and accessibility

System sans-serif (`Segoe UI`/Helvetica/Arial) for UI and a local serif stack
(`Iowan Old Style`/Palatino/Georgia) for storefront headings; no third-party font
requests. White/warm-neutral surfaces, charcoal text, olive placeholder artwork
and restrained violet admin actions. Shared tokens live in `src/styles.css`.
The product artwork is deliberately labeled **Image not available**.

Three/two/one-column catalog breakpoints, mobile stacked admin rows, a collapsible
sidebar, visible keyboard focus, skip links, native labeled controls, live status
and error regions, native modal dialog focus containment/restoration and reduced
motion are implemented. No reviews, variants, revenue metrics, shipping promises,
wishlist, fake global search, bulk actions or customer-visible stock are included.
Inventory administration currently covers item lookup/initialization/adjustments;
manual reservation administration is not presented as a customer checkout feature.

## Verification

```powershell
npm.cmd run typecheck
npm.cmd run format:check
npm.cmd test
npm.cmd run test:security
npm.cmd run build
npm.cmd run smoke
```

Vitest/Testing Library tests use controlled HTTP/Stripe boundary responses to
verify presentation, validation, money preservation, refresh serialization,
safe errors, category conflicts, inventory adjustment bounds and same-key checkout
recovery. They are **not** real PostgreSQL or Stripe E2E tests. `run smoke` checks
the real dev-server/Gateway proxy without writes or secrets; start both first.

Full authenticated browser E2E, a real ADMIN workflow and a browser Stripe sandbox
purchase still require configured local credentials, representative real Catalog
data, stock and a public test publishable key. Do not claim those flows are
verified merely because component tests pass. The backend remains unchanged.

The [frontend security audit](../docs/frontend-security-audit.md) records scope,
confirmed findings, remediations and remaining deployment requirements. The security
script builds with synthetic sentinels, verifies they stay out of delivered assets,
and checks unsafe public environment configuration fails without value disclosure.
Logout clears the local session immediately; late login/refresh/private responses
cannot restore or populate a subsequent session. Non-authorizing Cart/Checkout
references remain in sessionStorage for owner recovery, so shared-device privacy
and browser storage access still require care.
