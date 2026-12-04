# CommerceCore Architecture

## Current state and scope

CommerceCore contains a Java 21 / Spring Boot 4.1.2 Maven reactor with Catalog,
Inventory, Cart, Order, Payment, Checkout, Identity, Notification, and API Gateway
services. Each of the eight business services owns PostgreSQL
persistence and Flyway migrations, with real PostgreSQL Testcontainers tests.
Checkout, Identity and Notification use explicit JDBC transactions; Catalog,
Inventory, Cart, Order and Payment use JPA. Gateway has no database.
Root Compose provisions the backend locally; a React/TypeScript frontend runs
separately through Vite. Public production deployment remains future work. The sections
below distinguish implemented capabilities from planned architecture and constraints.

The architecture supports the project's portfolio and learning objective of
demonstrating distributed-systems engineering. Accepted decisions are recorded in
[ADR 0001](decisions/0001-microservice-boundaries.md),
[ADR 0002](decisions/0002-database-per-service.md), [ADR 0003](decisions/0003-incremental-infrastructure.md), and
[ADR 0004](decisions/0004-inventory-pessimistic-locking.md), and
[ADR 0005](decisions/0005-stripe-idempotency-and-webhooks.md), and
[ADR 0006](decisions/0006-checkout-initiation.md), and
[ADR 0007](decisions/0007-reliable-payment-success-fulfillment.md), and
[ADR 0008](decisions/0008-identity-jwt-and-refresh-security.md),
[ADR 0009](decisions/0009-versioned-catalog-and-service-error-contracts.md),
[ADR 0010](decisions/0010-gateway-jwt-and-customer-ownership.md),
[ADR 0011](decisions/0011-internal-service-oauth2.md), and
[ADR 0012](decisions/0012-reliable-order-confirmations.md), and
[ADR 0013](decisions/0013-payment-order-and-cart-recovery.md).

## Implemented components

### Browser frontend

`frontend/` implements storefront, account, owned Cart/Checkout and ADMIN Catalog
and Inventory screens. Its same-origin `/api/v1` client uses the local Vite proxy
to Gateway; it never accesses service databases or internal service endpoints.
Production hosting needs a reviewed HTTPS asset/API origin, not a public Vite server.

Access/refresh credentials live in memory; reload requires login. Owner-keyed
sessionStorage contains only Cart/Checkout references for recovery, not tokens
or Stripe client secrets. Server-side role and ownership checks remain authoritative.
Lossless decimal handling preserves backend prices; the browser never supplies
authoritative purchase totals. Original CSS placeholders avoid invented product imagery.

Checkout uses one persisted initiation key, then Stripe Elements for confirmation.
The UI polls owned Checkout/Payment/Order reads with bounded backoff; confirmation
submission is not completion. An owned failed-initiation conflict can expose a
reference for lookup, but replacement requires explicit, freshly verified
`restartAllowed` permission. Unknown payment outcomes retain their existing key.
See the [frontend contract](frontend-api-contract.md),
[browser evidence](full-product-e2e.md) and [frontend README](../frontend/README.md).

### API Gateway

`api-gateway` is the public Spring Cloud Gateway Server WebFlux edge. Its isolated
Spring Cloud BOM is 2025.1.2 (Gateway 5.0.2), compatible with Boot 4.1.2. Static URL
routes expose Identity, Catalog, Cart, Checkout, Order, Payment GET and Inventory
management; there is no catch-all or service discovery. Internal APIs are never
routed. Stripe webhooks use direct signature-verified Payment ingress.

Gateway and every public resource service validate RS256 signature, issuer,
audience, required expiration/not-before, UUID subject and USER/ADMIN roles using
Identity JWKS and Nimbus caching. No private key leaves Identity and no per-request
Identity user lookup is added. Original bearer credentials are forwarded, not
converted to spoofable user headers or replacement tokens. Gateway strips the four
unsupported identity headers. Stateless bearer APIs disable CSRF because no ambient
authentication cookies are used; form login, HTTP Basic and wildcard CORS are absent.

Catalog reads are public and writes require ADMIN. Public Inventory management
requires ADMIN. Cart/Checkout/Order/Payment require JWT plus durable ownership in
application operations; even ADMIN cannot impersonate another customer. Missing or
not-owned resources consistently return 404. Public input cannot choose ownership.
Gateway does no domain ownership queries. See
[ADR 0010](decisions/0010-gateway-jwt-and-customer-ownership.md).

### Identity Service

`identity-service` implements local registration, login, refresh rotation, logout,
and bearer-authenticated `/api/v1/auth/me`. Its own `identity` schema contains
users with canonical email, USER/ADMIN roles, refresh families, and digest-only
refresh-token history. Public registration grants USER only; profiles and role
administration are not implemented. No cross-service database access exists.

Spring Security delegates adaptive password encoding and RS256 JWT signing and
validation to framework implementations. Identity loads one external private/public
RSA pair and publishes only public verification material at `/.well-known/jwks.json`.
Validation explicitly checks algorithm, signature, issuer, audience, timestamps,
key ID, UUID subject, and role shape. Access tokens expire after 15 minutes by
default and remain valid until expiry after logout; no blacklist exists.

Refresh tokens are 256-bit opaque credentials with SHA-256 digests in PostgreSQL.
Family-first row locking serializes rotation, replay revocation, and logout.
Rotation changes old/new rows atomically; expected replay denial is returned only
after family revocation commits. A family's default absolute lifetime is 30 days.
Real PostgreSQL/security-chain tests cover persistence, rollback, expiry, JWKS,
forged tokens, and registration/refresh races. See ADR 0008 for details.

Email verification, password reset, MFA and external/social identity remain deferred.
Gateway now limits credential POSTs per connection peer and operation in one local
process; distributed/trusted-ingress abuse protection remains deployment work.
Identity signing and refresh behavior are unchanged. See the
[nine-gate review](performance-security.md#nine-gate-pre-deployment-review-2026-11-02).

### Catalog Service

Catalog also owns the optional, authenticated shopping-assistant message endpoint.
One Google Gemini structured-intent call precedes a bounded read-only Catalog query;
Java owns price/currency enforcement and factual replies. Provider HTTP never runs
inside a database transaction. A session-memory storefront panel sends bounded
untrusted preferences, not private customer records or full transcripts. Gateway
routes the endpoint and applies its own 12/minute peer budget; no new service,
database migration or dependency is introduced. See [behavior, limits and current
verification gaps](shopping-assistant.md).

`catalog-service` owns products, categories, product names, descriptions,
metadata, and prices. It must not own physical stock quantities.

Public CRUD routes are `/api/v1/products` and `/api/v1/categories`, including
UUID subresources; unversioned routes are removed. Their list responses expose
`items`, zero-based `page`, `size`, `totalElements`, and `totalPages`, with defaults
0/20 and maximum size 100. Invalid bounds or offsets beyond JPA's integer range
produce 400 ProblemDetail. Spring Data applies database pagination/counting with
fixed `name ASC, id ASC` ordering. Product Category filtering remains a query:
unknown Category UUID yields an empty page. No unrestricted sort input is exposed.

Inventory expected business errors expose service-owned ProblemDetail `code`
extensions. Checkout's reservation client recognizes only the documented status/code
pairs, independently of title/detail wording; unknown or unreadable rejections
remain integration failures. Contracts migrate together under the current
coordinated-deployment assumption, without a shared error module or legacy fallback.
See [ADR 0009](decisions/0009-versioned-catalog-and-service-error-contracts.md).

### Inventory Service

`services/inventory-service` now contains an independent Spring Boot application
with Web MVC, Actuator health checking, and PostgreSQL/JPA/Flyway infrastructure.
V1 creates only the service-owned `inventory` schema, with Flyway history in
`public`. PostgreSQL Testcontainers verify the infrastructure; HTTP smoke tests
remain independent of the database. V2 adds `inventory_items` and its JPA model
and repository. Product references are UUID values without cross-service foreign
keys. A transactional stock adjustment use case now changes on-hand quantity
without changing reserved stock. Stock mutations now use PostgreSQL row-level
pessimistic locking. The `/api/v1/inventory-items` API exposes initialization,
retrieval by Product UUID, and stock adjustment. Initialization accepts arbitrary
Product UUIDs without contacting Catalog. V3 adds reservations associated by
Product UUID through application invariants, without a database FK or JPA
association. Only reservation-ID lookups are exposed, so no Product index is added.

The reservation lifecycle is ACTIVE -> RELEASED or ACTIVE -> COMMITTED. Terminal
states reject further release/commit operations. Reserve increases reserved stock;
release decreases reserved stock without increasing on-hand stock; commit decreases
both equally. Item and reservation changes share one local transaction. The
`/api/v1/inventory-reservations` API exposes creation, retrieval, release, and commit.
Adjust and reserve lock the InventoryItem before evaluating its quantities.
Release and commit lock the reservation first, then the InventoryItem, in one
transaction. Mutations serialize per item; terminal transitions cannot apply twice.
GET queries remain ordinary reads, and initialization still relies on UNIQUE for
product identity. There is no JVM-global lock, so unrelated products remain
independent. Real PostgreSQL concurrent tests verify anti-overselling, duplicate
transition prevention, and adjustment races. This strategy was selected for
correctness and simplicity in the current design; see
[ADR 0004](decisions/0004-inventory-pessimistic-locking.md).

`inventory-service` owns stock quantities, availability, stock reservations,
reservation release, inventory commit, and stock adjustments.

Catalog represents product information and relatively stable commercial data.
Inventory represents highly mutable operational state with concurrency
requirements. Keeping them separate makes stock invariants an explicit service
responsibility. Simultaneous purchases must never oversell stock.

### Cart Service

`cart-service` owns shopping carts, cart items, and temporary shopping state.
Its `cart` schema contains carts and owned cart items. A line stores only product
UUID and positive quantity, with UNIQUE(cart_id, product_id) and a local foreign
key using ON DELETE CASCADE. There is no cross-service foreign key, product
snapshot, price, currency, or stock data. Catalog remains the product/price
authority; Inventory remains the stock authority.

The `/api/v1/carts` API creates and retrieves carts, adds/increments products,
replaces quantities, and removes items. Any non-null product UUID is accepted
without Catalog/Inventory calls. Zero is rejected rather than interpreted as
deletion. Missing carts/items produce explicit 404 ProblemDetail; invalid input
or quantity overflow produces 400. POST cart returns 201 with a usable Location;
POST item and PUT quantity return 200 with the updated cart; DELETE item returns
204 without a body.

Each mutation uses one local transaction. GET uses a read-only transaction with
an explicit left fetch join of the owned items, avoiding N+1 queries and lazy
loading after the transaction. Collection mapping remains lazy; Open EntityManager
in View and Hibernate DDL are disabled. Responses order items by createdAt, then
UUID in canonical textual order, matching PostgreSQL UUID ordering. Flyway V1
creates the schema and V2 its tables; history remains in `public`.

Cart mutations now lock the parent Cart row before fetching/mutating items, so
checkout consumption cannot overwrite concurrent additions. Internal PUT
`/internal/v1/carts/{cartId}/consumptions/{checkoutId}` atomically records a
consumption and subtracts only purchased quantities. Identical replay is a no-op;
conflicting consumption identities return 409. Cart V5 adds opaque per-line revisions,
persisted with the Checkout snapshot by Checkout V5. Edited/missing lines are skipped;
only an unchanged line can be consumed. An impossible quantity on an unchanged
revision conflicts. Legacy snapshots without provenance preserve current contents.
This conservative cleanup may leave an edited line's purchased quantities in Cart.
Cart V3 owns the immutable consumption records and lines. Cart now persists immutable
owner_user_id and enforces JWT-subject ownership;
it has no prices or totals and remains distinct
from an Order; Checkout still obtains authoritative Catalog prices.

### Order Service

`order-service` owns order creation, state, lifecycle, history, and commercial
snapshots needed to preserve historical order data. An existing order's recorded
product name or price must not change when Catalog changes later.

`services/order-service` implements an internal transactional create-order use
case, aggregate retrieval, and cancellation. There is deliberately no public
POST `/api/v1/orders` route: Checkout retrieves authoritative backend Catalog data
before invoking the authenticated internal Order creation contract.
Frontend-submitted prices are not an authoritative creation contract. Order itself
makes no calls to Catalog, Cart, Inventory or Payment; Checkout orchestrates through
its internal contracts.

Flyway V1 creates `orders`; V2 creates `orders.orders` and `orders.order_items`.
The order stores UUID, CREATED/CANCELLED/PAID status, currency, and timestamps. Each
owned item snapshots product UUID/name (up to 180 characters), unit price, positive
quantity, and creation timestamp. Items cannot be edited through domain methods;
JPA columns are non-updatable. UNIQUE(order_id, product_id) rejects duplicate
products, and a local FK uses ON DELETE CASCADE. No cross-service FK or extra
index is needed; the unique index supports aggregate item lookup.

One uppercase three-letter currency applies to every line. BigDecimal prices
must fit NUMERIC(19,4) exactly; values requiring rounding or exceeding its range
are rejected before persistence. Adding/removing trailing zeroes does not change
the value. Line total is unitPrice * quantity; order total sums line totals.
Those calculations belong to the snapshot model and are reused by API mapping.
No totals, prices from Cart, or speculative Catalog fields are persisted.

The lifecycle is CREATED -> CANCELLED for standalone orders, or CREATED -> PAID
for checkout-linked orders. Local cancellation of any checkout-linked order returns
409; coordinated payment cancellation is not implemented. Cancellation changes order status
and updatedAt only; snapshot values and createdAt remain unchanged. A cancelled
order is terminal. Cancellation locks the Order row before checking its state
and uses the explicit aggregate fetch query for its response in the same local
transaction. Two competing cancellations cannot both succeed. There is no
refund, inventory release, retry, or distributed side effect inside Order.
V4 permits PAID; internal PUT `/internal/v1/orders/{id}/paid` validates checkout
association and locks the order. Repeating PAID is a successful no-op; CANCELLED
conflicts. A PAID order cannot be cancelled.

GET `/api/v1/orders/{orderId}` and POST `/{orderId}/cancel` return explicit
OrderResponse DTOs with snapshots and derived totals, excluding internal item
IDs. Missing orders return 404 ProblemDetail; invalid identifiers/input return
400; invalid cancellation state returns 409. GET runs read-only with one explicit
left fetch join, leaving the collection lazy by default. Items are returned by
createdAt, then canonical UUID order, consistent with Cart. Hibernate DDL and
Open EntityManager in View remain disabled. PostgreSQL Testcontainers verify
migrations, constraints, exact money, snapshot persistence, cancellation, query
count, competing cancellations, and absence of public creation. Smoke tests
remain Docker-free. Order persists immutable customer_id propagated from Checkout;
public read/cancel checks JWT-subject ownership, including for ADMIN.
the internal creation contract itself is not an authorization
mechanism and must only be invoked by a trusted backend caller.

### Payment Service

`payment-service` owns payment attempts, payment state, and Stripe integration.
It does not own the Order lifecycle and stores no raw card details.

`services/payment-service` now owns durable PaymentAttempt records in
`payment.payment_attempts`, created by Flyway V1 (schema) and V2 (table). Each
attempt stores UUID, external order UUID, BigDecimal amount, currency, status,
and creation/update timestamps. Order identity and monetary values cannot be
changed through domain operations and are mapped as non-updatable columns.
There is no FK to Order and no UNIQUE(order_id): an order may have multiple
independent attempts. Only primary-key lookups are currently required, so no
additional index is introduced.

Internal creation accepts trusted backend Order amounts/currency without querying
Order yet. An amount must be positive and fit NUMERIC(19,4) exactly; currency is
exactly three uppercase ASCII letters. As in Order, monetary validation rejects
values requiring rounding or exceeding the supported range. Trailing zeroes may
differ in scale after persistence without changing the value. Database NOT NULL
and CHECK constraints protect required fields, amount, currency, and status.

Strict local commands permit PENDING -> SUCCEEDED or PENDING -> FAILED.
Verified Stripe events additionally recover FAILED -> SUCCEEDED and acknowledge
repeated outcomes. SUCCEEDED is absorbing: delayed failures cannot undo it.
Declined bound Intents can be retrieved through the same Checkout key, never replaced.
Each mutation locks its PaymentAttempt row with JPA PESSIMISTIC_WRITE before
checking state, in one local transaction. GET uses an ordinary read-only lookup.
Creation also uses one local transaction; no remote calls or automatic retries
are involved. Real PostgreSQL tests force competing success/failure operations
to contend and verify one winner plus an invalid-state rejection.

GET `/api/v1/payments/{paymentId}` returns an explicit DTO with
id, orderId, amount, currency, status, createdAt, and updatedAt. Missing attempts
return 404 ProblemDetail; malformed identifiers return 400. Local advice also
maps invalid input to 400 and invalid transitions to 409. Direct creation and manual
terminal-state endpoints are absent, so frontend amounts are not a payment
creation contract. Checkout supplies its durable authoritative commercial snapshot
through the authenticated internal contract; a Java type alone is not authorization.

Stripe PaymentIntent creation is an internal capability backed by the official
Java SDK 34.0.0 and one StripePaymentGateway boundary. It accepts only a local
payment UUID and uses persisted amount/currency/order identity. A deterministic
`commercecore-payment-attempt-{UUID}` key and metadata identify the remote operation.
API credentials are per-client, retries are not automatic, and no remote call
holds a database transaction. A separate transactional attachment step locks and
reconciles the attempt; an already-linked intent is retrieved rather than replaced.
The internal result includes the client secret; Checkout forwards it only in the
owned initiation response with no-store caching. Status reads omit it, diagnostic
strings redact it, and no secret is persisted or logged. Configuration comes from STRIPE_SECRET_KEY
and STRIPE_WEBHOOK_SECRET and is required only when functionality is invoked.

Minor-unit conversion uses exact BigDecimal/integer operations: ordinary charge
currencies use two decimals, Stripe's zero-decimal currencies use whole units,
and ISK/UGX require whole units represented times 100. HUF/TWD charge conversion
retains two decimals; payout rules do not apply. Fractional/overflowing conversions
fail instead of rounding; provider acceptance/minimum/maximum limits remain Stripe's
responsibility.

V3 adds a nullable unique stripe_payment_intent_id, attached once through domain
behavior. V4 adds an append-only event-ID ledger with type, local attempt UUID/FK,
and processing time. No webhook body, client secret, or speculative provider fields
are stored. POST `/api/v1/payments/stripe/webhook` passes raw bytes to SDK signature
verification before business deserialization. Configure the destination for the
SDK's pinned API version; mismatches fail closed. Verified unsupported events are
acknowledged without payment mutation. Relevant succeeded/payment_failed events
must reconcile local UUID metadata, order UUID, provider ID, currency, and amount.
A missing provider ID can be recovered from verified metadata after validation.

Processing locks PaymentAttempt before checking event history, transitions the
state, and inserts the processed event in the same transaction. Strict INSERT
preserves the event PK guarantee, avoiding merge/upsert races. Duplicates for the
same attempt return 200 as true no-ops, including concurrent delivery. Integrity
conflicts are rejected with 409; invalid signatures
or malformed supported payloads return 400. Relevant infrastructure failures remain
5xx, never false acknowledgements. PaymentIntent creation/redirects do not establish
success. A payment_failed event records a retryable decline. A subsequent verified
success recovers FAILED; delayed failures and distinct success IDs are recorded
without downgrading success or duplicating the outbox. Same-Intent retry retrieves
the bound Intent rather than creating a replacement. See ADR 0013.

PostgreSQL and real-SDK signature tests use generated test secrets and substitute
only the external gateway, with no live Stripe dependency. They verify transaction
boundaries, rollback, recovery, duplicate processing, and actual row-lock contention.
See ADR 0005 for the finite provider idempotency window and manual reconciliation
requirement for older ambiguous outcomes. Hibernate DDL and Open EntityManager in
View stay disabled; smoke tests remain Docker-free. Stripe Elements collection is
implemented in the frontend; refunds and automated provider reconciliation remain
future work. Checkout-linked verified
success now also inserts a deterministic outbox event atomically with payment
status and the Stripe ledger. Payment V6 creates `payment.payment_outbox` and
backfills existing checkout-linked SUCCEEDED attempts.

The focused dispatcher claims a due row with FOR UPDATE SKIP LOCKED, commits a
60-second lease/token, performs HTTP outside the transaction, then conditionally
records its result using that token. Stale workers cannot overwrite a newer claim.
Timeouts, 408/429 and 5xx retry with 5-second exponential backoff capped at
300 seconds; ten attempts or a non-retryable response stop delivery as FAILED.
Only a Checkout completion acknowledgement marks DELIVERED. Fixed/truncated
diagnostics exclude response bodies and secrets. This is at-least-once HTTP
delivery with idempotent effects, not exactly-once delivery.

### Checkout Service

`checkout-service` orchestrates initiation and reliable paid fulfillment. Cart supplies product
UUIDs/quantities and Catalog supplies authoritative names, prices and currency.
The `checkout` schema stores a session and immutable plan before remote effects,
including every reservation UUID, order UUID and first PaymentAttempt UUID.
It owns orchestration state only, with no cross-service SQL or foreign keys.

POST `/api/v1/checkouts` requires a 1–128 character ASCII Idempotency-Key
(`[A-Za-z0-9._:-]`) and a body containing only cartId. Reuse with another cart
returns 409. GET by checkout UUID returns durable status/timestamps without secrets
or remote side effects. Initiation returns 201 with a usable Location; a completed
initiation replay returns 200 and retrieves its existing payment intent.

The state path is CREATED -> PLANNED -> INVENTORY_RESERVED -> ORDER_CREATED ->
PAYMENT_PENDING, then PAYMENT_CONFIRMED -> INVENTORY_COMMITTED -> ORDER_PAID ->
COMPLETED after verified payment notification. Database uniqueness and short row-locked local transitions protect
concurrent planning; callers reuse the winning plan. Remote PUTs are idempotent by
caller-known identity, so overlapping requests cannot duplicate business effects.
No Checkout database transaction or row lock spans an HTTP call.

Inventory reserves in canonical product UUID order. Definitive stock rejection
durably starts compensation before releasing/cancelling every planned reservation
identity. Successful compensation ends FAILED; any failure or crash during
compensation leaves COMPENSATION_REQUIRED. There is no background recovery yet.
Ambiguous network/5xx failures preserve progress and the same key resumes with the
same identities. No blind automatic retry loop is introduced.

Internal Inventory PUT/release adds a cancellation fence for missing reservations,
preventing a delayed create after compensation. Its identity advisory lock is
transaction-scoped, followed by the reservation row and InventoryItem locks.
Public reservation lifecycle behavior is unchanged. Internal Order creation and
Payment initialization compare immutable checkout data under local identity locks.
Nullable unique checkout references preserve historical records. Those locks never
span Stripe or other remote calls.

Payment receives amounts only from this internal trusted backend flow; public
Checkout input cannot supply prices or totals. These internal HTTP endpoints
require scoped service JWTs from Identity, independently of user authentication.
The `internal` path and network location are not service identity. Checkout never stores/logs clientSecret.
Stripe retains its existing UUID idempotency, signature verification and webhook
authority. Internal PUT `/internal/v1/checkouts/{id}/payment-succeeded` validates
the persisted payment/order identities, records payment confirmation, and resumes
sequential inventory commit, Order paid, then Cart consumption. It returns 204
only when COMPLETED, including identical completed replay. Temporary failures
leave the last durable successful step and return 503; deterministic conflicts
record FULFILLMENT_REQUIRED and return 409. No post-payment stock release or
payment rollback is attempted. Refunds/manual recovery tooling remain deferred.

Initiation records PAYMENT_PENDING before contacting Payment, closing the crash
window in which a verified success could otherwise arrive before local readiness.
A lost initialization response after success retrieves the linked intent rather
than creating another one. Once confirmation is recorded, callers use GET status
instead of restarting initialization. Fulfillment itself never calls Stripe or
uses clientSecret. See [ADR 0006](decisions/0006-checkout-initiation.md) and
[ADR 0007](decisions/0007-reliable-payment-success-fulfillment.md).

### Notification Service

`notification-service` owns durable order-confirmation receipt and SMTP delivery
status in its own PostgreSQL database. Checkout atomically inserts a completion
event when ORDER_PAID becomes COMPLETED, then a leased HTTP outbox delivers it
to Notification. An independent worker obtains current email from the authenticated
Identity contact API and sends plain-text SMTP mail. Notification failures never
change Checkout/Order state. There is no public Notification Gateway route.
See [notifications](notifications.md) and [ADR 0012](decisions/0012-reliable-order-confirmations.md).

## Current local topology

The nine applications and eight owned databases below are implemented. Arrows
from Gateway indicate public routing, not the complete checkout dependency graph.
The React client uses Gateway. Persistence nodes denote logical ownership on the
local PostgreSQL server, not eight separate physical servers.

```mermaid
flowchart TB
    client[Browser / React] --> gateway[API Gateway]
    gateway --> identity[Identity Service]
    gateway --> catalog[Catalog Service]
    gateway --> inventory[Inventory Service]
    gateway --> cart[Cart Service]
    gateway --> checkout[Checkout Service]
    gateway --> orders[Order Service]
    gateway --> payment[Payment Service]
    checkout --> notification[Notification Service]
    identity --> identityStore[(Identity-owned persistence)]
    catalog --> catalogStore[(Catalog-owned persistence)]
    inventory --> inventoryStore[(Inventory-owned persistence)]
    cart --> cartStore[(Cart-owned persistence)]
    checkout --> checkoutStore[(Checkout-owned persistence)]
    orders --> orderStore[(Order-owned persistence)]
    payment --> paymentStore[(Payment-owned persistence)]
    notification --> notificationStore[(Notification-owned persistence)]
    payment -->|provider API| stripe[Stripe test mode]
    stripe -->|signed webhook / direct ingress| payment
    notification -->|SMTP| mailpit[Mailpit]
    metrics[Nine application Actuator endpoints] --> prometheus[Prometheus]
    prometheus --> grafana[Grafana]
```

## Customer authorization and internal trust

The local Compose runtime uses one backend bridge network, with all applications
on internal port 8080 and DNS-based HTTP/JWKS URLs. Loopback Gateway (8087),
Payment (18086, for Stripe development), Prometheus (9090), Grafana (3000) and Mailpit UI (8025) ports
are published. One PostgreSQL 17
server has eight databases, each owned by a distinct non-superuser service login;
PUBLIC database access is revoked. Its named volume survives normal shutdown.
This instantiates ADR 0002's logical database ownership without changing service
boundaries. Each service runs its own Flyway migrations. Identity keys are generated
once outside Git and mounted read-only. Health checks use basic Actuator HTTP and
PostgreSQL readiness; startup ordering does not replace recovery/idempotency.
See [local runtime](local-runtime.md) for setup, resource budgets and trust limits.

The identity path is JWT.sub -> Cart.owner_user_id -> Checkout.customer_id ->
Order.customer_id -> PaymentAttempt.customer_id. Checkout validates access to the
Cart via its public GET with the original customer bearer. Other Cart owners receive
404. Replay checks bind Checkout key/cart/customer, Order identity/snapshots/customer,
and Payment identity/amount/customer. Fulfillment uses durable identities and internal
APIs after access-token expiry; it never stores or needs the customer JWT.

Cart V4, Checkout V3, Order V5 and Payment V7 add mandatory external UUID ownership
references, without cross-service foreign keys or invented backfill IDs. Current
fresh-development migrations fail on populated unowned databases; an explicit
legacy-data ownership migration plan is required before deployment there.

Resource services protect internal workflow ingress using separately validated
service JWTs and domain scopes. User JWTs cannot authorize internal work, and service
JWTs cannot become customers. Identity issues Client Credentials tokens internally;
Gateway never routes that endpoint. Network isolation remains defense in depth;
local HTTP, in-memory authorization storage and bearer replay remain deployment
limits. See [service security](service-security.md) and
[ADR 0011](decisions/0011-internal-service-oauth2.md) for the current caller graph,
scope matrix and Identity/Checkout/Payment diagram. mTLS and production TLS remain
deferred; this is not a zero-trust platform.

## Internal service identity

```mermaid
flowchart TD
    identity[Identity: signed machine JWT issuance]
    checkout[Checkout] -->|client_credentials| identity
    payment[Payment] -->|client_credentials| identity
    notification[Notification] -->|client_credentials / identity.internal contact| identity
    checkout -->|notification.internal| notification
    checkout -->|cart.internal| cart[Cart consumption]
    checkout -->|inventory.internal| inventory[Inventory reservations]
    checkout -->|order.internal| order[Order initialization / paid]
    checkout -->|payment.internal| payment
    payment -->|checkout.internal| checkout
```

## Data ownership

Every service owns its persistence boundary. Cross-service database access is
forbidden: no service may directly query another service's tables. JPA entities
are private implementation details; sharing JPA or domain entities between
services is forbidden. Services communicate through explicit HTTP or event
contracts, not shared persistence models.

Database per service means logical ownership and isolation. It does not require
a separate physical PostgreSQL server or container per service in every
environment. Local development may use one PostgreSQL server hosting multiple
isolated databases, provided service access boundaries remain enforced.
Cross-service consistency must not rely on distributed transactions.

## Future communication

- **Synchronous HTTP:** use when the caller needs an immediate result. Not every
  service interaction should be synchronous; call chains introduce availability
  and latency dependencies.
- **Asynchronous events:** use when loose coupling, retries, and eventual
  consistency suit the workflow. Kafka is not implemented and would be introduced
  only for a concrete asynchronous requirement.

There is no current requirement for gRPC; it is not selected.

## Checkout initiation and completion

The conceptual sequence is:

1. Read the cart.
2. Retrieve or validate authoritative product information and prices.
3. Reserve inventory.
4. Create or establish order state.
5. Initiate payment.
6. Confirm successful checkout after the required outcomes are known.

Steps 1–5 are implemented by initiation. Verified payment success now drives
inventory commit, Order paid, purchased-quantity Cart consumption and COMPLETED.
Declined confirmations can retry the same bound Intent, as specified by ADR 0013.
Refunds, shipping and coordinated payment cancellation remain deferred.
An unknown payment outcome must be reconciled before assuming no charge occurred.

## Concurrent purchase invariant

If two customers simultaneously attempt to buy the final available unit, at
most one reservation may succeed for that unit. Available stock must always
satisfy `available stock >= 0`.

Inventory now uses PostgreSQL pessimistic row locks within each stock-changing
transaction, as recorded in ADR 0004. Real concurrent PostgreSQL tests verify that
competing reservations cannot exceed on-hand stock and that each reservation's
terminal effect is applied at most once. Checkout initiation reuses these guarantees
through idempotent internal reservation identities.

## Reliability guarantees and remaining work

Checkout implements reservation idempotency, payment-success outbox delivery and
forward fulfillment recovery as described above. The broader properties below
cover current guarantees and future reliability work; not every listed capability
is implemented.

| Property | Purpose in CommerceCore |
| --- | --- |
| Idempotency | Repeated checkout, reservation, and payment requests must not repeat business effects. |
| Eventual consistency | Order, inventory, and payment state may converge over time across service boundaries. |
| Inventory reservation | Hold stock during checkout without allowing simultaneous buyers to oversell it. |
| Compensating actions | Release reservations and resolve other completed steps when checkout cannot finish. |
| Transactional outbox | Publish required events reliably alongside local state changes when such publication is needed. |
| Duplicate-event handling | Repeated events must not repeat stock changes, order transitions, or notification effects. |
| Webhook idempotency | Repeated provider callbacks must not repeat payment or order effects. |
| Timeouts | Bound remote waits and preserve a recoverable state when the outcome is unknown. |
| Retries | Recover from transient failures without duplicate charges or state transitions. |
| Observability | Expose logs, metrics, and health information to diagnose failures across services. |
| Distributed tracing | Deferred until a concrete operational requirement; current correlation is not tracing. |
| CI/CD | Maven/Compose CI verification is implemented; deployment automation remains deferred. |

### Payment failure scenario

Payment integration assumes requests can fail, network calls can
time out, clients can retry, provider callbacks/webhooks can be duplicated, and
events can arrive more than once. Duplicate payment notifications must not
create duplicate business effects. Retries must not create duplicate charges or
order transitions. Failed checkout must not permanently strand reservations,
and partial failures must leave the system recoverable. The mechanisms for
achieving these guarantees for payment failure/cancellation remain future work.
Payment success already uses the outbox and forward recovery described above;
fulfillment failure after successful payment must not be treated as payment rollback.

## Local observability

All nine applications expose health and Prometheus metrics on their own ports.
Prometheus scrapes backend Docker DNS directly; Gateway never proxies downstream
Actuator. Grafana provisions one datasource and CommerceCore Overview dashboard.
Business services do not depend on either monitoring container. Native Boot ECS
console JSON and safe synchronous `X-Correlation-Id` propagation support local
investigation; asynchronous outbox work uses existing business identifiers.
Selected committed Checkout transitions and recorded outbox delivery outcomes
provide low-cardinality telemetry without changing workflow/transaction semantics.
This is local metrics and correlation, not distributed tracing or production
monitoring. See [observability](observability.md) for exact semantics and trust limits.

## Order confirmation flow

```mermaid
flowchart LR
    completed[Checkout ORDER_PAID to COMPLETED] -->|same local transaction| outbox[(Checkout notification outbox)]
    outbox -->|Checkout service JWT / notification.internal| notification[Notification durable ingest]
    notification --> queue[(Notification order_confirmations)]
    queue --> worker[Leased delivery worker]
    worker -->|Notification service JWT / identity.internal| identity[Identity email-only contact API]
    worker -->|SMTP outside DB transaction| smtp[Mailpit local inbox]
```

Checkout retains no email address. Notification resolves current contact per attempt
and persists only event identity, delivery state and safe diagnostics. Two separate
local queues provide at-least-once event delivery and retryable SMTP delivery; no
distributed transaction or broker is introduced. SMTP ambiguity can duplicate an
external email despite one durable logical notification.

## Frontend contract freeze

The backend public API is frozen for frontend implementation, subject only to bug fixes or explicitly reviewed contract changes.

The [frontend API contract](frontend-api-contract.md) inventories all Gateway
operations and DTOs, owner/role rules, pagination, stable ProblemDetail codes,
status semantics, Stripe browser boundary and current idempotency guarantees.
It also records the local transaction and replay boundaries without introducing
a shared abstraction. Expected public errors use explicit service-owned codes;
Inventory's existing machine-consumed codes remain unchanged.

React/TypeScript and browser integration are implemented, with dated verification
evidence in the linked reports. The frontend uses memory-only bearer credentials,
no authentication cookies and same-origin development proxying. TLS/ingress,
deployment origins/CSP, abuse controls, retention, backups and operational recovery
still require deployment review. See the [public release review](public-release.md)
for current evidence and blockers. No additional backend feature milestone is
required for the defined first frontend journey.
