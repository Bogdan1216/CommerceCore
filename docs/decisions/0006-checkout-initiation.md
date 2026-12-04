# ADR 0006: Durable Checkout Initiation and Remote Identities

## Status

Accepted. This records the initiation milestone. ADRs
[0007](0007-reliable-payment-success-fulfillment.md),
[0010](0010-gateway-jwt-and-customer-ownership.md),
[0011](0011-internal-service-oauth2.md) and
[0013](0013-payment-order-and-cart-recovery.md) extend its fulfillment, security and
payment-resumption rules; the historical limits below are not the current feature inventory.

## Context

HTTP responses may be lost after Inventory, Order or Payment commits. Checkout
cannot atomically commit their databases. Retrying with new remote identifiers
would risk duplicate reservations, orders and PaymentIntents.

## Decision

Checkout owns only orchestration state in its own PostgreSQL database/schema.
Use JDBC for explicit SQL, uniqueness and short local transactions; no JPA entity
or shared model is needed for this immutable plan. Flyway owns the schema.

Cart supplies product UUIDs and quantities. Catalog supplies names, prices and
currency. Reject an empty cart, missing product, mixed currencies, non-positive
total or a total not exactly representable in NUMERIC(19,4). Never round or use
floating point. The HTTP caller supplies only cartId; unknown fields are rejected.
The key accepts 1–128 characters from `[A-Za-z0-9._:-]`.

Insert/load the session with UNIQUE(idempotency_key) and INSERT ON CONFLICT,
then compare cart identity. Read Cart/Catalog outside transactions. Commit one
winning immutable plan under a short session row lock, including orderId,
paymentAttemptId and a reservationId for every line, before any remote mutation.
Concurrent planners discard their losing candidate and use the committed plan.
A different key intentionally denotes a different attempt, even for the same cart.

Reserve sequentially by canonical product UUID. Internal contracts:

- PUT /internal/v1/inventory-reservations/{reservationId}: identical product and
  quantity returns the existing logical reservation; conflicting reuse is 409.
- PUT /internal/v1/inventory-reservations/{reservationId}/release: ACTIVE becomes
  RELEASED, RELEASED is a no-op, COMMITTED conflicts. Missing IDs receive a durable
  cancellation fence and 204; a later create is rejected. This deliberately
  differs from public release semantics and prevents late reservation after
  compensation. Inventory V4 owns the cancellation IDs.
- PUT /internal/v1/orders/{orderId}: compare checkoutId, currency and unordered
  immutable line snapshots; same data replays, different data conflicts.
- PUT /internal/v1/payment-attempts/{paymentAttemptId}/stripe-intent: ensure the
  same checkout/order/amount/currency, commit locally, then invoke existing Stripe
  orchestration outside that transaction. Reuse the existing PaymentAttempt-based
  Stripe idempotency key and retrieve a linked intent. Never mark it SUCCEEDED.

Order V3 and Payment V5 add nullable unique checkout references, preserving
historical records. There are no cross-service foreign keys. Local PostgreSQL
transaction advisory locks serialize absent operation identities (hash collisions
only serialize unrelated work); existing Inventory reservation then item row
locks retain the order from ADR 0004. Order/Payment also serialize checkout identity
to reject a second identity for the same checkout. No JVM-global locks are used.

Checkout state transitions are monotonic:
CREATED -> PLANNED -> INVENTORY_RESERVED -> ORDER_CREATED -> PAYMENT_PENDING.
Local row locks protect only persistence operations and are released before HTTP.
The orchestration entry point rejects an outer transaction, preventing accidental
network calls under a caller's transaction. RestClient connect/read timeouts are
3/10 seconds. There are no blind retry loops.

A timeout/5xx is ambiguous, not insufficient stock: return 503 and retain the
durable plan/progress for the same key. Retries safely repeat idempotent PUTs.
Definitive insufficient/missing stock first records COMPENSATION_REQUIRED, then
releases/cancels every planned reservation ID, including uncertain/delayed ones.
Attempt all releases and propagate failures. Only complete compensation records
FAILED and returns 409. A failed or interrupted compensation remains
COMPENSATION_REQUIRED and returns 503 on replay; explicit recovery is deferred.
No Order or Payment call follows definitive reservation rejection.

## Consequences and limits

POST returns 201 with Location; PAYMENT_PENDING replay returns 200 and obtains the
same linked intent's clientSecret from Payment, never from Checkout persistence.
GET returns durable status and preallocated remote references without network
calls or clientSecret. The client secret is response-only and diagnostic strings
redact it. No raw card data enters Checkout. Stripe webhook remains authoritative for
payment success. Current Payment initialization requires PENDING; replay after a
terminal payment is not a new payment attempt and is rejected, pending a later
payment-completion/recovery contract.

Stripe idempotency retention and older ambiguous outcomes retain ADR 0005's
manual reconciliation limitation. Internal initialization refuses an unlinked
attempt at least 24 hours old before another provider call; this conservative
age guard prevents a retry after Stripe may have pruned the key. No automatic
reconciliation is added. External cancellation/commit of a checkout reservation
is not orchestrated here; conflicting remote lifecycle data fails closed.

Internal endpoints are trust boundaries, not implemented security controls.
No authentication or service authorization is added. Restrict deployment access;
never expose them to untrusted callers. Checkout input has no pricing fields.

There is no distributed DB transaction, Saga framework, Kafka or outbox. No
inventory commit, Cart clearing, order completion, expiry, scheduler or fulfillment
is implemented. This feature can leave stock held while payment is pending or
initialization is retryable; later recovery/fulfillment must address that lifecycle.

## Local configuration and verification

Checkout listens on CHECKOUT_PORT (default 8085). Set CHECKOUT_DB_URL,
CHECKOUT_DB_USERNAME and CHECKOUT_DB_PASSWORD for its own database.
Configure CART_SERVICE_URL, CATALOG_SERVICE_URL, INVENTORY_SERVICE_URL,
ORDER_SERVICE_URL and PAYMENT_SERVICE_URL. Local URL defaults use ports
8082, 8080, 8081, 8083 and 8084 respectively. Existing services otherwise default
to 8080: set their standard SERVER_PORT environment variable to these distinct
values, or override the URLs. No runtime infrastructure is provisioned.

Automated tests use real PostgreSQL/Testcontainers for durable state and local
concurrency. Checkout integration tests substitute remote boundaries; separate
MockRestServiceServer tests verify actual HTTP adapter contracts. Existing-service
internal HTTP tests use real repositories; only Stripe's external gateway is
substituted. Normal clean verify needs Docker, not running services, Compose,
Stripe credentials or Stripe network. StripeSandboxE2E retains its non-default
Surefire name and manual opt-in; it is not part of normal verification.
