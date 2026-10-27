# CommerceCore

CommerceCore is an incremental, production-oriented e-commerce portfolio project
for demonstrating professional Java and Spring backend engineering.

## Currently implemented

- Root Maven parent/aggregator (`pom` packaging) with `catalog-service`,
  `inventory-service`, `cart-service`, `order-service`, and `payment-service`
  Spring Boot modules, plus `checkout-service` for initiation and payment fulfillment
  and `identity-service` for authentication, with `api-gateway` as the public edge
  and `notification-service` for durable order confirmations.
- Java 21 configuration and Spring Boot 4.1.2 dependency/plugin management
  inherited from `spring-boot-starter-parent`.
- Repository directories, ignore rules, and editor formatting defaults.

Identity exposes registration/login/refresh/logout under `/api/v1/auth`, protected
`GET /api/v1/auth/me`, and public `GET /.well-known/jwks.json`. Registration grants
USER only; canonical emails are trimmed and lowercased. Passwords preserve input
and support 12–128 Unicode characters using Spring Security delegating PBKDF2
encoding. RS256 access JWTs last 15 minutes by default. Opaque 256-bit refresh
credentials are stored only as SHA-256 digests, rotate atomically, and expire after
an absolute 30-day family lifetime by default. Reuse revokes the family; logout
does the same idempotently. **Access JWTs remain valid until expiry after logout.**

Set `IDENTITY_DB_URL` (default `jdbc:postgresql://localhost:5432/commercecore_identity`),
`IDENTITY_DB_USERNAME`, and `IDENTITY_DB_PASSWORD`. Flyway owns the `identity` schema;
Identity uses JDBC, with no Hibernate schema generation. Required external RSA
configuration is `IDENTITY_JWT_PRIVATE_KEY_PATH` (PKCS#8 PEM),
`IDENTITY_JWT_PUBLIC_KEY_PATH` (X.509 PEM), and stable `IDENTITY_JWT_KEY_ID`.
Supply a matching RSA keypair of at least 2048 bits outside the repository; missing
or invalid configuration fails startup. Only the public key is published.
`IDENTITY_JWT_ISSUER` defaults to `http://localhost:8086`,
`IDENTITY_JWT_AUDIENCE` to `commercecore-api`, and `IDENTITY_PORT` to 8086.
Deployment must use HTTPS and protect key files. Automated tests generate keys
in memory and require no developer secrets.

Gateway and resource services validate Identity JWTs independently through JWKS.
Email verification, password reset,
MFA, social/external identity providers, public role administration, and edge rate
limiting are absent. Login is not yet brute-force protected. See
[ADR 0008](docs/decisions/0008-identity-jwt-and-refresh-security.md).

Gateway (port 8087 by default) exposes only explicit public service routes. Catalog
GET is anonymous; Catalog writes and public Inventory management require ADMIN.
Cart, Checkout, Order and Payment reads require authentication and persisted customer
ownership. Another customer receives 404 even with ADMIN; no impersonation bypass
exists. Public JSON cannot assign ownership. JWT subject becomes Cart owner and
Checkout customer, then the persisted customer propagates to internal Order/Payment
creation. Checkout forwards the original bearer only to Cart GET, not to Catalog
or background fulfillment. Tokens are never stored in business tables.

Configure resource services and Gateway with `IDENTITY_ISSUER`, `IDENTITY_JWKS_URI`,
and `COMMERCECORE_API_AUDIENCE`. Gateway routes use `IDENTITY_SERVICE_URL`,
`CATALOG_SERVICE_URL`, `CART_SERVICE_URL`, `CHECKOUT_SERVICE_URL`, `ORDER_SERVICE_URL`,
`PAYMENT_SERVICE_URL`, and `INVENTORY_SERVICE_URL`. No discovery is used. Private
signing material stays in Identity. All public APIs use stateless bearer security;
form/basic login, user HTTP sessions and wildcard CORS are absent.

Gateway never routes `/internal/**` or `/oauth2/token`. Internal APIs require
short-lived RS256 service JWTs obtained from Identity using OAuth2 Client Credentials.
Separate machine audience/token kind and service scopes isolate Checkout, Payment and Notification
from user identities. Secrets are distinct private runtime configuration; Checkout
still forwards the user bearer only for Cart ownership. See
[service security and local setup](docs/service-security.md). Stripe webhook
uses direct Payment ingress and its existing signature verification, without JWT.
Deploy the new ownership schema on fresh development databases. Migrations deliberately
fail on legacy unowned rows; real ownership/backfill planning is required before
upgrading a populated database. No fake owner UUID is supplied. See
[ADR 0010](docs/decisions/0010-gateway-jwt-and-customer-ownership.md).

Payment owns durable payment attempts, independent of Order lifecycle. Internal
services create PENDING attempts and mark them SUCCEEDED or FAILED; both outcomes
are terminal and repeated transitions are rejected. Multiple attempts for the
same order UUID are allowed. Amount/currency come from trusted backend
orchestration using authoritative Order data; no Order lookup exists yet.
Amounts use BigDecimal, must be positive, and must fit NUMERIC(19,4) exactly
without rounding. PostgreSQL row locks protect competing terminal transitions.

The public read API is `GET /api/v1/payments/{paymentId}`. There is no frontend
payment creation or success/failure mutation endpoint. Internal Stripe PaymentIntent
creation now uses the official Java SDK 34.0.0, authoritative PaymentAttempt values,
and a stable UUID-based idempotency key. It retrieves an already-linked intent and
persists its immutable provider ID; the client secret is only returned internally,
never persisted or logged. Stripe calls occur outside database transactions.

`POST /api/v1/payments/stripe/webhook` verifies the raw body with Stripe's SDK,
reconciles identity/metadata/amount/currency, and handles succeeded/payment_failed
events. Payment state and a processed-event ID are committed atomically under a
row lock; duplicate deliveries receive 200 without another mutation. Checkout-linked
success also writes a deterministic PaymentSucceeded outbox event in that same
transaction. A leased PostgreSQL dispatcher delivers it to Checkout over HTTP
outside the webhook transaction, with bounded retries and safe diagnostics.
Only verified
webhooks establish provider success. A payment_failed event terminates that attempt;
a payment retry requires a new PaymentAttempt. Set `STRIPE_SECRET_KEY` and
`STRIPE_WEBHOOK_SECRET` only in the process environment when invoking Stripe
functionality; use Stripe test mode in development. Webhook API versions must
match the SDK's pinned version. Missing
configuration fails on use, while smoke tests still boot without Stripe settings.
Tests use a substituted gateway and locally generated signatures, with no live
Stripe account or credentials. Frontend payment collection remains
unimplemented. See [ADR 0005](docs/decisions/0005-stripe-idempotency-and-webhooks.md)
for recovery semantics and Stripe's finite idempotency-key retention window.
Set `PAYMENT_DB_URL` (default: `jdbc:postgresql://localhost:5432/commercecore_payment`),
`PAYMENT_DB_USERNAME`, and `PAYMENT_DB_PASSWORD`; credentials have no defaults.
Flyway owns the `payment` schema, with history in `public`; Hibernate DDL and Open
EntityManager in View are disabled. PostgreSQL Testcontainers verify persistence,
money, lifecycle, concurrency, and HTTP contracts; smoke tests need no Docker.

Order owns durable commercial snapshots in its own PostgreSQL database. Internal
`CreateOrderService` accepts trusted backend snapshots of product UUID/name,
BigDecimal unit price, and quantity, with one order currency. Line/order totals
are derived without rounding or redundant total columns. Prices must fit
`NUMERIC(19,4)` exactly. Public creation (`POST /api/v1/orders`) is intentionally
absent: Checkout obtains authoritative Catalog pricing rather than trusting
frontend prices. Order itself makes no calls to the other services.

`GET /api/v1/orders/{orderId}` returns the snapshot and totals; POST to
`/{orderId}/cancel` returns the cancelled order. The lifecycle is only
CREATED -> CANCELLED or CREATED -> PAID; a paid order cannot be cancelled.
A repeated cancellation returns 409 ProblemDetail. The internal paid operation
is an idempotent acknowledgement for the associated Checkout.
Cancellation uses a transactional Order row lock; GET fetches items explicitly
without write locks or N+1 queries. Set `ORDER_DB_URL` (default:
`jdbc:postgresql://localhost:5432/commercecore_order`), `ORDER_DB_USERNAME`, and
`ORDER_DB_PASSWORD`; credentials have no defaults. Flyway owns the `orders`
schema, with history in `public`; Hibernate DDL and Open EntityManager in View
are disabled. PostgreSQL Testcontainers verify persistence, money, lifecycle,
HTTP contracts, and competing cancellations. Bootstrap smoke tests need no Docker.

Cart owns temporary shopping state in its own PostgreSQL database. Its versioned
API supports creating/retrieving a cart and adding, replacing quantity, or removing
items under `/api/v1/carts`. Adding an existing product increments its quantity;
POST item and PUT quantity both return the updated cart with 200, while removal
returns 204. Items contain only product UUID and positive quantity, ordered by
creation time then UUID. Cart does not call Catalog or Inventory, verify product
existence/stock, store prices, or calculate totals. Catalog remains authoritative
for products/prices and Inventory for stock. Checkout-aware consumption subtracts
only purchased quantities and records its immutable checkout identity atomically.
Newer excess quantities and unrelated products remain; missing/insufficient lines
conflict rather than being discarded. Cart mutations serialize on their parent row.

Set `CART_DB_URL` (default: `jdbc:postgresql://localhost:5432/commercecore_cart`),
`CART_DB_USERNAME`, and `CART_DB_PASSWORD`; credentials have no defaults. Flyway
creates the `cart` schema and tables, with history in `public`. Hibernate DDL and
Open EntityManager in View are disabled. PostgreSQL Testcontainers verify
persistence and HTTP behavior; separate bootstrap smoke tests require no Docker.

Inventory provides application bootstrap, `/actuator/health`, and PostgreSQL/JPA
persistence infrastructure. Flyway V1 creates the `inventory` schema; V2 adds
`inventory_items`, with a JPA model and repository keyed by external Product UUID.
`AdjustStockService` applies nonzero signed on-hand adjustments while preserving
reserved stock and rejecting integer overflow. The versioned stock API provides
`POST /api/v1/inventory-items` for initialization, `GET /api/v1/inventory-items/{productId}`,
and `POST /api/v1/inventory-items/{productId}/adjustments`. Responses include derived
available quantity; errors use ProblemDetail (400 invalid input, 404 missing item,
409 existing item or conflicting adjustment). Product UUIDs are not verified with
Catalog. Reservation APIs under `/api/v1/inventory-reservations` support creation,
GET by reservation ID, and POST `/{reservationId}/release` or `/{reservationId}/commit`.
Reservations start ACTIVE and may become RELEASED or COMMITTED once. Reserve
increases reserved stock only; release decreases it without creating stock;
commit decreases both on-hand and reserved stock equally. Each operation is one
local transaction. PostgreSQL row locks serialize stock mutations per item and
protect reservation terminal transitions. Real concurrent PostgreSQL tests verify
anti-overselling and prevention of duplicate lifecycle effects. See
[ADR 0004](docs/decisions/0004-inventory-pessimistic-locking.md). Set
`INVENTORY_DB_URL` (default: `jdbc:postgresql://localhost:5432/commercecore_inventory`),
`INVENTORY_DB_USERNAME`, and `INVENTORY_DB_PASSWORD`; credentials have no defaults.
Hibernate DDL is disabled and Flyway history lives in `public`, following Catalog's
migration conventions below. HTTP smoke tests exclude datasource configuration
and need no database or Docker. Separate Testcontainers tests require Docker and
verify Flyway migrations, persistence, quantity constraints, and disabled Hibernate DDL.

Catalog contains application bootstrap, Actuator health checking at
`/actuator/health`, PostgreSQL/JPA persistence, and Category/Product CRUD under
`/api/v1/categories` and `/api/v1/products`. The old `/api/categories` and
`/api/products` routes are removed; Checkout uses the versioned Product route.
List APIs return `{items, page, size, totalElements, totalPages}` with zero-based
`page=0`, default `size=20`, and maximum size 100. Negative pages, sizes outside
1–100, and offsets above 2147483647 return 400 ProblemDetail. Ordering is fixed:
name ascending, then UUID ascending. Product listing retains optional `categoryId`;
unknown or empty Categories return an empty page, not 404. Pagination/counting
execute through Spring Data in PostgreSQL, not by slicing complete Java lists.

Running Catalog requires an existing PostgreSQL database. Set `CATALOG_DB_URL`
(default: `jdbc:postgresql://localhost:5432/commercecore_catalog`),
`CATALOG_DB_USERNAME`, and `CATALOG_DB_PASSWORD` in the process environment.
Credentials have no defaults. Hibernate automatic DDL is disabled (`none`), and
Open EntityManager in View is disabled. The HTTP smoke tests exclude datasource
auto-configuration; they do not test PostgreSQL connectivity, JPA persistence, or
migrations. PostgreSQL (`postgres:17-alpine`) Testcontainers tests verify Flyway,
persistence, application behavior, and HTTP contracts, including pagination.
V1 creates the `catalog` schema, V2 Categories, and V3 Products, with migration
history in `public.flyway_schema_history`.
Docker is required for the database integration test suite; missing Docker fails
the build rather than skipping the test.

Migrations live in `services/catalog-service/src/main/resources/db/migration/`
and run in version order using the application datasource. Flyway records history
in `public`; V1 creates the `catalog` schema used by Hibernate. The configured
database user needs permission to create that schema and maintain Flyway history.
Committed/applied migrations are immutable: future changes require new migration
files, never edits to existing migrations. Hibernate must match mapped entities
to the migrated schema, not evolve it; DDL remains `none` and real PostgreSQL tests
verify the mappings.

Inventory business ProblemDetails include stable service-owned `code` values.
Checkout interprets reservation rejection using status/code, never human-readable
title/detail. Unknown, missing, inconsistent, or malformed codes fail closed as
integration/unavailable errors. Catalog/Inventory/Checkout contract changes assume
coordinated deployment; there is no legacy-route or title-based fallback. See
[ADR 0009](docs/decisions/0009-versioned-catalog-and-service-error-contracts.md).

Checkout initiation is available through `POST /api/v1/checkouts` with an
`Idempotency-Key` header and only `cartId` in the body. Cart supplies quantities;
Catalog supplies authoritative product snapshots/prices. Checkout persists its
immutable plan and reservation/order/payment UUIDs before remote effects. Internal
Inventory, Order and Payment PUT contracts reuse those identities on retries;
Stripe retains its PaymentAttempt-based idempotency key. GET
`/api/v1/checkouts/{checkoutId}` reads durable status without a client secret.
Initiation records `PAYMENT_PENDING` before remote payment initialization can
produce success. Verified Stripe success drives reliable fulfillment through
`PAYMENT_CONFIRMED -> INVENTORY_COMMITTED -> ORDER_PAID -> COMPLETED`.
Inventory commit, Order paid and Cart consumption are idempotent. Completion
uses at-least-once notification plus idempotent business effects, not exactly-once
distributed delivery. No client secret is involved in fulfillment.

Remote timeouts preserve resumable state. Definitive stock rejection compensates
reservations before payment; failed compensation leaves `COMPENSATION_REQUIRED`.
After payment success, temporary fulfillment failures resume forward; deterministic
conflicts become `FULFILLMENT_REQUIRED`. Payment never rolls back and stock is not
released as generic compensation. There is no distributed transaction, Saga framework
or Kafka. Cart consumption deliberately replaces blind Cart clearing. Refunds and
manual recovery tooling remain unimplemented.
Internal endpoints require the appropriate authenticated machine capability; network
isolation remains defense in depth. See [ADR 0006](docs/decisions/0006-checkout-initiation.md) for contracts,
configuration, concurrency and recovery limits, and
[ADR 0007](docs/decisions/0007-reliable-payment-success-fulfillment.md) for the outbox
and fulfillment protocol. Runtime delivery is enabled by
`PAYMENT_OUTBOX_DISPATCH_ENABLED` (default true), uses `CHECKOUT_SERVICE_URL`
(default localhost:8085), and polls every `PAYMENT_OUTBOX_POLL_DELAY_MS` (default
5000). Normal tests explicitly disable the scheduler and never call Stripe or
running services; the manual Stripe sandbox harness remains separate.

Notification now accepts durable Checkout completion events through an authenticated
internal API. Checkout completion and its notification outbox insert are atomic;
independent workers resolve the current Identity contact and send a plain-text
order confirmation through SMTP. Mailpit captures local mail. Delivery retries
never undo a completed Checkout. SMTP acceptance has an unavoidable crash/acknowledgement
ambiguity; this is not exactly-once email delivery. See [notification contracts,
recovery and limits](docs/notifications.md).

The root build requires JDK 21. The Maven Wrapper downloads and uses Maven
3.10.0; a global Maven installation is not required.

Windows:

```powershell
.\mvnw.cmd validate
.\mvnw.cmd verify
```

Unix/macOS/Linux:

```shell
./mvnw validate
./mvnw verify
```

`validate` checks the reactor configuration; `verify` builds the parent and
Catalog, Inventory, Cart, Order, Payment, Checkout, Identity, Gateway and Notification modules and runs their tests.

## Local Docker runtime

The complete current backend can run through root `compose.yaml`. Copy
`.env.example` to ignored `.env`, replace the local password placeholders, then run:

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\infrastructure\local\generate-identity-keys.ps1
docker compose build
docker compose up -d --wait --wait-timeout 300
docker compose ps
```

Gateway is `http://localhost:8087`. Gateway and a loopback-only Payment port
for Stripe forwarding are published alongside loopback Prometheus (9090) and Grafana
(3000), and the local Mailpit inbox (8025). Eight isolated databases/users share one PostgreSQL server and a persistent named volume. Normal startup requires no Stripe
credentials. `docker compose down` preserves data; `down -v` deliberately deletes
the local databases. See [local runtime setup and limits](docs/local-runtime.md)
for prerequisites, key permissions, logs, optional Stripe and reset instructions.

## Observability

The local stack includes native ECS JSON application logs, safe `X-Correlation-Id`
propagation, Actuator health/Prometheus, and a provisioned **CommerceCore Overview**
Grafana dashboard. Prometheus scrapes all nine applications directly. Grafana uses
private local admin credentials from `.env`; monitoring ports are loopback-only.
Selected Checkout/outbox counters preserve transaction and retry semantics.
This is local metrics/correlation, with no tracing, centralized log storage or alerts.
See [observability setup, metric semantics and trust limits](docs/observability.md).

## Continuous integration

Local [performance characterization and security checks](docs/performance-security.md)
cover bounded k6 workloads, API abuse probes and the current deployment limits.

The explicit [system E2E/resilience gate](docs/system-testing.md) exercises an
isolated real Compose stack, recovery and SMTP; it runs separately from Maven/PR
verification. An optional Stripe sandbox journey is documented separately from
the deterministic external-provider fixture.

The `CI` workflow verifies PRs targeting `main`, pushes to `main`, and manual runs
on Ubuntu with Temurin Java 21 and the Maven Wrapper. It checks diff whitespace
and runs the complete `clean verify` reactor, including PostgreSQL/Testcontainers,
concurrency, recovery, JWT/JWKS and customer-ownership tests. No application or
production secrets or separately running services are required; Stripe sandbox
E2E remains manual. Dependabot proposes Maven and GitHub Actions updates weekly.

CodeQL and Dependency Review are deferred: this private repository has no GitHub
Code Security entitlement. Branch protection must be configured separately after
the first successful GitHub run. See [CI configuration and prerequisites](docs/ci.md).

## Service boundaries and roadmap

The architecture consists of independently deployable services.
Each service owns its data and communicates through explicit HTTP or event
contracts. Cross-service database access and shared domain entities are forbidden.

| Service | Responsibility |
| --- | --- |
| `identity-service` | Accounts, authentication, and profiles |
| `catalog-service` | Products, categories, and prices |
| `inventory-service` | Stock and inventory reservations |
| `cart-service` | Shopping carts |
| `order-service` | Order lifecycle and history |
| `payment-service` | Payment attempts and provider integration |
| `notification-service` | Durable order confirmations |
| `checkout-service` | Checkout orchestration and fulfillment |
| `api-gateway` | External entry point and routing |

A React/TypeScript frontend remains planned. Redis, Kafka and distributed tracing
may be introduced only when workload or deployment requirements justify them.

## Repository layout

- `services/` — implemented backend services.
- `frontend/` — future frontend application.
- `infrastructure/` — local runtime and observability configuration.
- `docs/` — project documentation; `docs/decisions/` holds ADRs.

## Development philosophy

Build in small, coherent steps. Prioritize correctness, clarity, maintainability,
testability, and reliability. Introduce dependencies and infrastructure only when
a concrete requirement justifies them, and test behavior as it is implemented.
See [AGENTS.md](AGENTS.md) for the engineering guidelines.
