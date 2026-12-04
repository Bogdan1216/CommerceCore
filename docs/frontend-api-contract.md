# Frontend API contract

The backend public API is frozen for frontend implementation, subject only to bug fixes or explicitly reviewed contract changes.

This document describes implemented behavior. The React/TypeScript frontend and
browser integration now exist; dated results and limitations are in
[the browser report](full-product-e2e.md). Public deployment is not certified.
Use Gateway (`http://localhost:8087` by default) for customer/admin API calls.
Do not call individual services or `/internal/**` from the browser.

## Wire conventions

- API paths are versioned under `/api/v1`. JSON property names are camelCase.
- UUIDs are strings, not JavaScript numbers. Timestamps are UTC ISO-8601 instants;
  fractional-second precision can differ before/after PostgreSQL persistence.
- Money fields are JSON numbers backed by `BigDecimal` and `NUMERIC(19,4)`.
  Currency is an explicit uppercase three-letter string. Preserve decimal precision
  in the UI; do not use binary floating-point arithmetic for authoritative totals.
  Display rounding does not change the backend amount. No price-format change to
  string/minor units is part of this freeze. JavaScript's default JSON number
  parsing can lose precision at the supported upper range; select decimal-preserving
  parsing/representation during frontend implementation.
- Send JSON mutations with `Content-Type: application/json`. DTO-bound JSON
  rejects unknown fields; send no payload to actions documented without a body.
  Names, slugs and SKUs are not silently trimmed or case-normalized.
  Identity email normalization is the explicit exception described below.
- Authenticated calls use `Authorization: Bearer <accessToken>`. Owner/customer IDs
  come from the verified JWT, never request bodies or identity headers.
- `X-Correlation-Id` may contain 1–64 safe ASCII characters (`A-Za-z0-9._-`, first
  character alphanumeric). Invalid/absent values are replaced and the effective ID
  is returned. It is diagnostic context, not authentication or an idempotency key.
- Gateway permits at most 1 MiB of request body, including chunked input. Incomplete
  body reads expire after 30 seconds; downstream connect/response limits are 3/30
  seconds. These are failure bounds, not latency promises.

## Gateway inventory

There are **34 application method/path contracts** below: 33 business operations
and one JWKS endpoint. Gateway's own `GET /actuator/health` and
`GET /actuator/prometheus` are two additional operational endpoints, not frontend
business APIs. Route predicates may match wider path patterns; that does not create
additional controller operations. Implicit framework HEAD/OPTIONS handling is not
a separate application contract.

Shape names below are documentation aliases, not new backend DTOs: Category,
Product, Cart, Order and PaymentAttempt correspond to their existing `*Response`
records; CategoryInput/ProductInput describe the matching create/update requests.

`Customer` means a valid customer access JWT (USER or ADMIN). `Owner` additionally
requires the resource's customer UUID to equal JWT `sub`; ADMIN has no ownership
bypass. A non-owner receives the same 404 as an absent resource. Catalog reads are
anonymous; Catalog writes and all public Inventory operations require ADMIN.

| Method | Path | Access | Input | Success |
| --- | --- | --- | --- | --- |
| POST | `/api/v1/auth/register` | Anonymous | Credentials | 201 IdentityUser |
| POST | `/api/v1/auth/login` | Anonymous | Credentials | 200 AuthTokens |
| POST | `/api/v1/auth/refresh` | Anonymous, refresh credential required | Refresh | 200 AuthTokens |
| POST | `/api/v1/auth/logout` | Anonymous, refresh credential required | Refresh | 204, no body |
| GET | `/api/v1/auth/me` | Customer | — | 200 IdentityUser |
| GET | `/.well-known/jwks.json` | Anonymous | — | 200 public JWK set |
| GET | `/api/v1/categories` | Anonymous | `page`, `size` | 200 CategoryPage |
| GET | `/api/v1/categories/{id}` | Anonymous | UUID | 200 Category |
| POST | `/api/v1/categories` | ADMIN | CategoryInput | 201 Category |
| PUT | `/api/v1/categories/{id}` | ADMIN | UUID, CategoryInput | 200 Category |
| DELETE | `/api/v1/categories/{id}` | ADMIN | UUID | 204, no body |
| GET | `/api/v1/products` | Anonymous | optional `categoryId`, `page`, `size` | 200 ProductPage |
| GET | `/api/v1/products/{id}` | Anonymous | UUID | 200 Product |
| POST | `/api/v1/products` | ADMIN | ProductInput | 201 Product |
| PUT | `/api/v1/products/{id}` | ADMIN | UUID, ProductInput | 200 Product |
| DELETE | `/api/v1/products/{id}` | ADMIN | UUID | 204, no body |
| POST | `/api/v1/catalog-assistant/messages` | Customer | Message and bounded shopping context | 200 ShoppingReply |
| POST | `/api/v1/carts` | Customer | No body or `{}` | 201 Cart |
| GET | `/api/v1/carts/{cartId}` | Owner | UUID | 200 Cart |
| POST | `/api/v1/carts/{cartId}/items` | Owner | AddCartItem | 200 Cart |
| PUT | `/api/v1/carts/{cartId}/items/{productId}` | Owner | SetCartQuantity | 200 Cart |
| DELETE | `/api/v1/carts/{cartId}/items/{productId}` | Owner | UUIDs | 204, no body |
| POST | `/api/v1/checkouts` | Owner of Cart | CheckoutInput, `Idempotency-Key` header | 201 first completed initiation; 200 pending replay |
| GET | `/api/v1/checkouts/{checkoutId}` | Owner | UUID | 200 Checkout |
| GET | `/api/v1/orders/{orderId}` | Owner | UUID | 200 Order |
| POST | `/api/v1/orders/{orderId}/cancel` | Owner | No body | 200 Order |
| GET | `/api/v1/payments/{paymentId}` | Owner | UUID | 200 PaymentAttempt |
| POST | `/api/v1/inventory-items` | ADMIN | InitializeInventory | 201 InventoryItem |
| GET | `/api/v1/inventory-items/{productId}` | ADMIN | Product UUID | 200 InventoryItem |
| POST | `/api/v1/inventory-items/{productId}/adjustments` | ADMIN | AdjustStock | 200 InventoryItem |
| POST | `/api/v1/inventory-reservations` | ADMIN | ReserveStock | 201 Reservation |
| GET | `/api/v1/inventory-reservations/{reservationId}` | ADMIN | UUID | 200 Reservation |
| POST | `/api/v1/inventory-reservations/{reservationId}/release` | ADMIN | No body | 200 Reservation |
| POST | `/api/v1/inventory-reservations/{reservationId}/commit` | ADMIN | No body | 200 Reservation |

Stripe ingress is deliberately separate: `POST /api/v1/payments/stripe/webhook`
on Payment's direct port (local `18086`). It verifies the signature over the exact
body bytes and is not routed by Gateway. The browser must never call it.
Notification exposes no public business endpoint. `/oauth2/token`, internal
fulfillment/consumption/contact endpoints and machine credentials are not browser
contracts. JWKS contains public keys only.

## Authentication

`Credentials = {email: string, password: string}`. Email must be syntactically valid
and at most 254 characters; Identity trims it and lowercases with a locale-independent
rule. Registration passwords contain 12–128 well-formed Unicode code points, are
not trimmed, and are hashed server-side. Login bounds password length before
hashing; unknown account/wrong password share a generic 401.

`IdentityUser = {id: UUID, email: string, roles: ("USER" | "ADMIN")[], createdAt: Instant}`.
Registration always grants USER and does not log the user in. There is no public
role-assignment endpoint.

`AuthTokens = {accessToken: string, refreshToken: string, tokenType: "Bearer", expiresIn: number}`.
`expiresIn` is access-token lifetime in seconds (default 900). Refresh lifetime is
30 days by default and bounded by the original family expiry. Login and refresh
responses use `Cache-Control: no-store` and `Pragma: no-cache`.

`Refresh = {refreshToken: string}`. Refresh rotates the opaque credential: replace
the old value atomically. Serialize refresh requests, including across tabs;
reusing a rotated token revokes its family and returns 401. Logout revokes that
refresh family and returns 204 even if the syntactically supplied credential is
unknown/already revoked. Existing access JWTs remain valid until expiry. Clear
client credentials on logout; do not mistake logout for instant JWT revocation.
Customer and machine tokens have distinct audiences/discriminators; machine
tokens cannot authenticate a customer session.

Browser token storage, cookies versus bearer storage, CSRF, CORS allowlists and
same-origin/reverse-proxy deployment are **frontend-dependent decisions still to
be reviewed**. The backend currently issues JSON credentials without auth cookies
and has no cross-origin browser policy. Do not assume localStorage or permissive
CORS is approved. Same-origin development can use a frontend dev-server proxy;
the concrete browser configuration belongs to the frontend milestone.

## Catalog and pagination

The read-only AI assistant is an additional authenticated Catalog operation, not an
ADMIN product mutation. See the [assistant contract](shopping-assistant.md#contract)
for its bounded context, product projections, safe AI errors and setup. Gateway
limits this operation to 12 POSTs/minute/connection IP. Empty results are 200;
provider unavailability is explicit and never masquerades as an AI result.
Follow-ups retain constraints and the last displayed recommendation IDs. Two or
three products can be compared. Deleted references return `AI_STALE_CONTEXT` (409),
while a fresh search remains usable. `AI_CATALOG_UNAVAILABLE` distinguishes Catalog
failure from provider unavailability (both 503). Reset clears all preferences.

`CategoryInput = {name: string, slug: string}`: nonblank; HTTP limits 120 and 140
characters respectively. Slug is unique and preserved exactly.

`Category = {id: UUID, name: string, slug: string, createdAt: Instant, updatedAt: Instant}`.

`ProductInput = {categoryId: UUID, sku: string, name: string, slug: string, description: string | null, price: decimal, currency: string}`.
Required SKU/name/slug are nonblank, maximum 64/180/200 characters. Category must
exist; SKU and slug are independently unique. Price is nonnegative; currency
matches `[A-Z]{3}`. Description is nullable without a separate domain length cap;
the request-body limit still applies. Price must fit `NUMERIC(19,4)` exactly:
at most 15 integer digits and four fractional places, ignoring trailing zeros.
Values requiring rounding or exceeding that range return HTTP 400.
Checkout/payment conversion rejects amounts that cannot be charged exactly in
the currency's Stripe charge units. No silent frontend price correction is allowed.

`Product = {id: UUID, categoryId: UUID, sku: string, name: string, slug: string, description: string | null, price: decimal, currency: string, createdAt: Instant, updatedAt: Instant}`.
There are no stock fields in this response. Each Product belongs to one Category;
deleting a Category containing Products is a conflict, never a cascade.

Both list endpoints return `{items: T[], page: number, size: number, totalElements: number, totalPages: number}`.
Defaults: zero-based `page=0`, `size=20`. Valid size: 1–100; page is nonnegative
and `page * size` cannot exceed 2147483647. Invalid bounds or conversion yield 400.
Ordering is database `name ASC, id ASC`, not locale-independent browser sorting.
No sort/search parameter exists. Unknown/existing-empty Category filters return
200 with an empty page; out-of-range pages also contain `items: []`.
This is offset pagination, not a cross-request snapshot under concurrent writes.

## Cart

`AddCartItem = {productId: UUID, quantity: positive integer}` adds to an existing
line's quantity; it is not a replace operation and is not retry-idempotent.
`SetCartQuantity = {quantity: positive integer}` sets the quantity. Quantity arithmetic
rejects integer overflow. Remove the line to represent zero. There are at most
100 distinct products per Cart; changing an existing line is still allowed.

`Cart = {id: UUID, items: {productId: UUID, quantity: integer, revision: UUID}[], createdAt: Instant, updatedAt: Instant}`.
Revision is opaque backend snapshot metadata, not an input to public Cart mutations.
Checkout removes purchased quantities only from unchanged snapshot revisions.
Edited/re-added lines and unrelated products remain untouched; legacy snapshots
without revisions complete without deleting current Cart contents. Edited lines
may retain quantities also present in the paid purchase.
Cart stores references/quantities, not prices or stock promises; adding a reference
does not reserve inventory or validate the live Catalog product. Checkout revalidates
the live commercial snapshot. Cart creation returns a usable Location header;
the client retains its Cart UUID. There is no "current Cart" discovery/list endpoint.

## Checkout, Stripe and status polling

`CheckoutInput = {cartId: UUID}`. Required `Idempotency-Key` is 1–128 characters
matching `[A-Za-z0-9._:-]+`. Generate a fresh unpredictable key per intended checkout
and reuse that exact key/cart on uncertain retries. Never send amount, price,
currency, owner, payment status or a provider PaymentIntent as authoritative input.
Keys are globally unique; reusing one for another customer/Cart yields 409.

The first successful initiation returns 201 and a Location for the Checkout read.
A replay already at PAYMENT_PENDING returns 200 with the same identities. A retry
resuming an earlier durable stage may finish with 201; status alone does not tell
the client whether any earlier side effects occurred. After payment confirmation,
POST replay is rejected: retrieve status instead.

`CheckoutInitiation = {checkoutId: UUID, cartId: UUID, orderId: UUID, paymentAttemptId: UUID, stripePaymentIntentId: string, clientSecret: string, amount: decimal, currency: string, status: CheckoutStatus}`.
The owner receives the client secret from this endpoint with no-store caching;
it is not stored in Checkout tables or returned by status GETs. Treat it as
sensitive: no logs, analytics, screenshots, URLs or durable client persistence.
`stripePaymentIntentId` identifies the exact provider intent, not the application
payment UUID.

The React checkout uses Stripe.js and a publishable **test** key to confirm this
exact PaymentIntent with its client secret. No secret API key or webhook secret
belongs in browser configuration.
Provider confirmation/redirect is not proof that CommerceCore fulfillment finished.
Only verified provider events drive backend payment success, inventory commit,
order paid state and Cart consumption. Never synthesize a webhook or mark an
order paid from the browser.

`Checkout = {checkoutId: UUID, cartId: UUID, orderId: UUID | null, paymentAttemptId: UUID | null, amount: decimal | null, currency: string | null, status: CheckoutStatus, createdAt: Instant, updatedAt: Instant, restartAllowed: boolean}`.
Unplanned/failed-before-plan sessions can lack commercial identities/amounts.
Order/Payment UUIDs are allocated during planning, before downstream creation;
their presence alone does not prove a downstream row or Stripe Intent exists.

An initiation `409 CHECKOUT_CONFLICT` includes `checkoutId` only after the recorded
customer and Cart match the request. Ownership/Cart mismatch conflicts expose no
reference. Retain the same key and retrieve that owned Checkout instead of
repeating a terminal POST. GET `restartAllowed` is true only for `FAILED`, reached
before Order/Payment initialization after rejection or completed reservation
compensation. The UI rechecks GET on explicit recovery, then removes only this
owner's checkout reference. A new key is generated only on the next deliberate
preparation of the current bag. No replacement is allowed for uncertain status,
failed PaymentAttempt, pending payment, compensation or fulfillment recovery.

| CheckoutStatus | UI meaning |
| --- | --- |
| CREATED, PLANNED, INVENTORY_RESERVED, ORDER_CREATED | Initialization in progress; same-key initiation may resume it. |
| PAYMENT_PENDING | Payment initialized/waiting; check PaymentAttempt too. This does not prove provider success. |
| PAYMENT_CONFIRMED, INVENTORY_COMMITTED, ORDER_PAID | Verified payment; fulfillment is progressing. Do not charge again. |
| COMPLETED | Commerce fulfillment completed; notification may still be pending/fail independently. |
| FAILED | Initiation rejected/compensated; do not resume the failed session. |
| COMPENSATION_REQUIRED | Inventory compensation needs recovery. Do not automatically create replacement effects. |
| FULFILLMENT_REQUIRED | Paid but deterministic fulfillment conflict; operator recovery is required. Do not charge again. |

Poll owned Checkout/PaymentAttempt/Order reads with bounded backoff and a stop
condition, not a tight loop. The client must handle intermediate progress and
temporary 5xx without assuming failure or resubmitting a new charge. Polling
interval/UX budgets are frontend decisions, not new server guarantees.

`PaymentAttempt = {id: UUID, orderId: UUID, amount: decimal, currency: string, status: "PENDING" | "SUCCEEDED" | "FAILED", createdAt: Instant, updatedAt: Instant}`.
There is no public Payment create/update/succeed endpoint. FAILED records a declined
confirmation, not an irreversible PaymentIntent outcome. While Checkout remains
PAYMENT_PENDING, resume the same key to retrieve the existing bound Intent and retry
payment details. Verified success can recover FAILED; delayed failures never
downgrade SUCCEEDED. Replacement attempts, cancellation and refunds are not implemented.
Old unlinked attempts beyond Stripe's finite
idempotency window require reconciliation, not a fresh automatic provider create.

## Order

`Order = {id: UUID, status: "CREATED" | "CANCELLED" | "PAID", currency: string, items: OrderItem[], totalAmount: decimal, createdAt: Instant, updatedAt: Instant}`.
`OrderItem = {productId: UUID, productName: string, unitPrice: decimal, quantity: integer, lineTotal: decimal}`.
Items are immutable backend commercial snapshots. No collection/history endpoint
exists; use the Order UUID obtained from Checkout. Only standalone CREATED orders
can be cancelled. Every checkout-linked order rejects local cancellation with 409,
including CREATED. Coordinated checkout/Stripe/Inventory cancellation and refunds
are not implemented. PAID/CANCELLED cancellation also yields 409.

## Inventory administration

`InitializeInventory = {productId: UUID, initialOnHandQuantity: nonnegative integer}`.
`AdjustStock = {delta: nonzero integer}`. Adjustments cannot overflow, go below
zero or go below reserved stock; they are not retry-idempotent.
`InventoryItem = {id: UUID, productId: UUID, onHandQuantity: integer, reservedQuantity: integer, availableQuantity: integer, createdAt: Instant, updatedAt: Instant}`.
The path identifies Product UUID, which differs from the InventoryItem UUID.

`ReserveStock = {productId: UUID, quantity: positive integer}`.
`Reservation = {id: UUID, productId: UUID, quantity: integer, status: "ACTIVE" | "RELEASED" | "COMMITTED", createdAt: Instant, updatedAt: Instant}`.
Public administrative reserve allocates a new identity; repeating it is not an
idempotent checkout retry. Public release/commit accept ACTIVE only. Checkout uses
separate idempotent machine contracts; do not invoke Inventory from customer UI.

## Errors

Expected failures use `application/problem+json` with `type` (normally
`about:blank`), `title`, numeric `status`, safe `detail`, optional `instance`, and
the stable string extension `code`. Use HTTP status and code for behavior;
`title`/`detail` are human text, not programmatic identifiers. Field-level error
lists are not currently promised. Never render raw server payloads as HTML.

| HTTP | Important codes |
| --- | --- |
| 400 | INVALID_REQUEST (conversion, malformed JSON/missing header); INVALID_CATEGORY_INPUT; INVALID_PRODUCT_INPUT; INVALID_PAGINATION; INVALID_CART_INPUT; INVALID_CART_QUANTITY; CART_ITEM_LIMIT_EXCEEDED; INVALID_CHECKOUT_INPUT; INVALID_IDENTITY_INPUT; INVALID_INVENTORY_INPUT |
| 401 | AUTHENTICATION_REQUIRED (missing/invalid customer bearer); AUTHENTICATION_FAILED (login/refresh credential failure) |
| 403 | ACCESS_DENIED |
| 404 | CATEGORY_NOT_FOUND; PRODUCT_NOT_FOUND; CART_NOT_FOUND; CART_ITEM_NOT_FOUND; CHECKOUT_NOT_FOUND; ORDER_NOT_FOUND; PAYMENT_ATTEMPT_NOT_FOUND; INVENTORY_ITEM_NOT_FOUND; RESERVATION_NOT_FOUND |
| 409 | DUPLICATE_CATEGORY_SLUG; CATEGORY_IN_USE; DUPLICATE_PRODUCT_SKU; DUPLICATE_PRODUCT_SLUG; DUPLICATE_EMAIL; CHECKOUT_CONFLICT; INVALID_ORDER_STATE; INVENTORY_ITEM_ALREADY_EXISTS; INVALID_STOCK_ADJUSTMENT; INVALID_STOCK_RESERVATION; INVALID_RESERVATION_STATE |
| 429 | REQUEST_RATE_LIMITED at Gateway for credential POSTs; numeric Retry-After seconds and no-store |
| 405 / 406 / 415 | METHOD_NOT_ALLOWED / NOT_ACCEPTABLE / UNSUPPORTED_MEDIA_TYPE when MVC handles that failure; security may reject unsupported operations earlier. |
| 408 / 413 | REQUEST_TIMEOUT / REQUEST_TOO_LARGE at Gateway |
| 503 | CHECKOUT_UNAVAILABLE; AUTHENTICATION_UNAVAILABLE at Gateway |
| 504 | GATEWAY_TIMEOUT |

Catalog/Cart/Identity DTO validation uses its corresponding input code. Checkout
framework Bean Validation uses INVALID_REQUEST; application validation uses
INVALID_CHECKOUT_INPUT. An empty filter result is 200, never a not-found error.
Unexpected infrastructure/framework failures are not business signals and may lack
a code; fall back safely to HTTP status. Other framework statuses use `HTTP_<status>`
where the service advice handles them. Do not branch on database exception text.
No automatic retry of non-idempotent writes is justified by a 5xx alone.

Gateway credential POST budgets per connection IP are login 30, register 10 and
refresh 60 within independent one-minute windows. Responses above the budget are
not forwarded. Do not automatically replay a write on 429; wait before explicit
retry. The UI shows a fixed safe message. The local Vite proxy shares one peer
address, so its users share those budgets. This is not a distributed/NAT-aware
quota or account lockout; see the nine-gate review for deployment limits.

## Idempotency and local transaction boundaries

No local database transaction spans a remote HTTP/Stripe/SMTP operation.
Checkout orchestration and delivery workers use short durable database steps
around network calls. Each service owns its replay guarantees; no generic shared
outbox or distributed transaction is implied.

| Operation | Stable identity | Identical duplicate | Conflicting replay | Database guarantee |
| --- | --- | --- | --- | --- |
| Checkout initiation | Idempotency-Key + recorded customer/Cart | Reuses durable plan/IDs; resumes supported stage | Different customer/Cart: 409; terminal stage cannot re-initiate | Unique key, locked local transitions |
| Internal Inventory ensure/release/commit | Reservation UUID + product/quantity | Existing consistent reservation; released/committed replay has no extra stock effect | Identity/payload/state mismatch rejected; absent release fences later create | Advisory identity lock, row locks, unique ID and cancellation fence |
| Internal Order creation | Order UUID + Checkout UUID + immutable snapshots/customer | Same Order, no new items | 409 on mismatched immutable request | Checkout uniqueness, advisory locks, PK |
| Internal PaymentAttempt creation | Attempt UUID + Checkout UUID + immutable customer/order/amount/currency | Same attempt/provider link | 409 on mismatched immutable request | Checkout uniqueness, advisory locks, PK |
| Stripe PaymentIntent initialization | Attempt-derived provider idempotency key / stored intent ID | Retrieve linked intent; safe bounded-window creation replay | Reconciliation required for old ambiguous unlinked attempt | Unique provider ID plus finite provider idempotency window |
| Stripe webhook | Provider event ID + payment identity/type | Repeats and distinct valid events cannot repeat success/outbox; delayed failures cannot undo success | Conflicting identity/type/amount/currency rejected | Locked attempt, unique ledger event ID, success/outbox in one local transaction |
| Payment fulfillment event | One success event per attempt; Checkout/Order/Attempt tuple | Forward-resume durable stages or completed no-op | Inconsistent tuple/state rejected | Unique outbox key/attempt, locked Checkout stages; claim-token fenced delivery |
| Internal Cart consumption | Checkout UUID + Cart UUID + purchased quantities/revisions | No second subtraction; edited/missing lines skipped | 409 on conflicting consumption identity or impossible unchanged quantities | Advisory Checkout lock, parent Cart lock, consumption PK/line ledger |
| Checkout completion notification | Checkout UUID reused as event ID + immutable payload | One source event | Invalid completion cannot enqueue | Completion + unique source outbox insert in the same transaction |
| Notification receipt | Event UUID + Checkout UUID + immutable order/customer/time | 202, including SENT/FAILED; does not reset delivery | 409 on identity/payload mismatch | Unique event/Checkout and transactional insert |

Payment outbox has a 60-second claim lease; Checkout notification and Notification
delivery have 120-second leases. All have at most ten claims, bounded backoff and
claim-token guarded acknowledgements. Exhaustion requires operator recovery;
there is no public retry API. Notification acceptance is not SMTP delivery.
SMTP acknowledgement ambiguity can produce duplicate external mail after a crash;
the system does not promise exactly-once email. Notification failure never rolls
back a completed purchase.

## Readiness boundary

The implemented backend supports registration/login, paged Catalog browsing, an
owned Cart, authoritative checkout initialization, Stripe test payment confirmation
and owned status reads, logout and refresh. A frontend must retain its Cart,
Checkout, Order and Payment UUIDs; account history/current-cart discovery, payment
replacement attempts, coordinated cancellation and refunds are outside this API.
No additional backend endpoint is required for that defined first frontend journey.
React and browser/full-product E2E are implemented; the release review distinguishes
historical results from current checks. TLS/ingress, abuse controls, deployment origins, key and
secret rotation, retention/backups and real email delivery need deployment-specific
review. Redis, Kafka and distributed tracing remain conditional requirements.
