# ADR 0007: Reliable Payment-Success Fulfillment

## Status

Accepted. Extends ADRs 0005 and 0006 with payment-success fulfillment.
[ADR 0013](0013-payment-order-and-cart-recovery.md) supersedes quantity-only Cart
cleanup and local cancellation of checkout-linked orders described below.

## Context

A verified payment can commit before the process contacts Checkout. An in-memory
notification would lose that irreversible business fact after a crash. HTTP
responses can also disappear after Inventory, Order or Cart commits. The required
reliability now justifies a transactional outbox; Kafka is not needed for one
current consumer.

## Decision

Payment V6 creates payment.payment_outbox. A checkout-linked verified success
commits PaymentAttempt SUCCEEDED, Stripe processed-event identity and outbox insert
in one local transaction. No Checkout HTTP call occurs there. Non-checkout legacy
attempts have no Checkout destination and do not create fulfillment events.
Migration backfills existing checkout-linked SUCCEEDED attempts.

The event UUID is the PaymentAttempt UUID and the unique business key is
payment-succeeded-{paymentAttemptId}; event type is PAYMENT_SUCCEEDED. Only checkout,
payment and order identities are delivered. No provider payload, secrets, card
data, clientSecret or commercial values are stored in the outbox.

### Delivery ownership and retries

A short transaction selects one due PENDING row using FOR UPDATE SKIP LOCKED,
increments attempt_count and commits a new claim token with a 60-second lease.
next_attempt_at doubles as lease expiry. HTTP runs outside that transaction with
3-second connect/10-second read timeouts. Success/failure updates compare the
claim token; an expired worker cannot overwrite a newer claim.

The poll processes one event, with no tight loop. Runtime
PAYMENT_OUTBOX_DISPATCH_ENABLED defaults true; PAYMENT_OUTBOX_POLL_DELAY_MS defaults
5000. CHECKOUT_SERVICE_URL defaults to http://localhost:8085. Normal test resources
explicitly disable scheduling, including the manual sandbox harness's test context.

A completed Checkout acknowledgement makes DELIVERED. Network/timeout, 408/429 and
5xx leave PENDING with exponential backoff: 5, 10, 20, 40, 80, 160, then at most
300 seconds. At ten automatic attempts, or a definite non-retryable response,
delivery becomes FAILED. Expired final claims also become FAILED after restart.
last_error contains only fixed transport/status diagnostics, at most 160 characters,
never response bodies or exception stacks.

This is **at-least-once delivery plus idempotent business effects**, not exactly-once
distributed delivery. A lease cannot revoke an HTTP request already in flight;
expired requests may finish or be redelivered. Token fencing protects local ownership
and downstream idempotency protects business effects. FAILED events require operator
or future recovery tooling; there is no admin UI or automatic reset loop.

### Checkout and forward recovery

Initiation records PAYMENT_PENDING before requesting Payment initialization, so
a fast webhook cannot outrun durable readiness. A lost initialization response
after success retrieves the existing succeeded intent instead of creating another.
An initialization retry after a prior failed response may therefore return 200.
Once confirmation is recorded, use public GET status rather than restart initiation.
A legacy ORDER_CREATED checkout receiving success too early returns retryable 503
until initiation is resumed; it is not falsely acknowledged.

Internal PUT /internal/v1/checkouts/{checkoutId}/payment-succeeded accepts only
paymentAttemptId/orderId. Both must match the persisted plan. It first records
PAYMENT_CONFIRMED, then resumes:

PAYMENT_PENDING -> PAYMENT_CONFIRMED -> INVENTORY_COMMITTED -> ORDER_PAID -> COMPLETED

Each local transition commits before the next HTTP operation. The orchestration
rejects an outer transaction. Reservations are committed sequentially in persisted
canonical product UUID order. No new business UUID is generated, no Cart/Catalog
snapshot is reread, and Checkout fulfillment never contacts Stripe or uses clientSecret.

The endpoint returns 204 only for COMPLETED, including identical completed replay.
Temporary infrastructure failure returns 503 with the last successful durable step
unchanged. Deterministic remote identity/lifecycle/content conflict records
FULFILLMENT_REQUIRED and returns 409. Replays remain blocked for explicit recovery.
An unexpected paid notification for a previously failed/compensating plan also
records FULFILLMENT_REQUIRED, rather than pretending the money was not collected.
Wrong notification identities return 409 without poisoning a legitimate checkout.

Payment remains SUCCEEDED. Fulfillment never releases stock as compensation or
changes a paid checkout back to FAILED. Concurrent monotonic progress cannot
downgrade COMPLETED. The internal endpoint now requires the scoped machine
identity defined in [ADR 0011](0011-internal-service-oauth2.md).

### Downstream effects

- Inventory PUT /internal/v1/inventory-reservations/{id}/commit includes expected
  productId and quantity, checked before mutation. ACTIVE commits once, COMMITTED
  replays, RELEASED/missing/mismatched reservations conflict. Identity/reservation
  then item locks retain existing stock protection. Public lifecycle rules stay strict.
- Order V4 permits CREATED -> PAID or CREATED -> CANCELLED. Internal PUT
  /internal/v1/orders/{id}/paid validates checkout association under an Order row
  lock. PAID replays; CANCELLED conflicts; PAID cannot be cancelled.
- Cart V3 stores immutable checkout consumption identity and purchased lines.
  Internal PUT /internal/v1/carts/{cartId}/consumptions/{checkoutId} atomically
  subtracts purchased quantities and records consumption. Identical unordered
  lines replay without another subtraction; changed cart/quantities conflict.
  Missing or insufficient current quantities conflict without partial mutation.
  Excess quantities and unrelated products remain. Existing Cart mutation use cases
  now take the same parent row lock, preventing concurrent additions being lost.
  Consumption is quantity-based by product; it does not identify individual units.

## Crash recovery

| Committed point before crash/lost response | Resume behavior |
| --- | --- |
| Payment success + Stripe ledger + outbox | PENDING outbox survives and is claimed after restart. |
| Outbox claim | Lease expires; another token reclaims; stale updates are ignored. |
| Checkout PAYMENT_CONFIRMED | Same notification resumes Inventory; no new payment. |
| Some Inventory commits | Same reservation IDs replay safely; remaining lines commit. |
| Order PAID | Idempotent paid acknowledgement, then Cart consumption. |
| Cart consumption | Same checkout identity replays without touching newer contents. |
| Checkout COMPLETED before outbox acknowledgement | 204 with no remote business operations; outbox becomes DELIVERED. |

## Consequences and limits

Payment, Inventory, Order, Cart and Checkout keep their own databases and migrations.
There is no distributed database transaction, cross-service FK, generic event bus,
generic outbox/workflow framework, Kafka or Redis. PostgreSQL/Testcontainers tests
prove persistence/claiming/concurrency; focused HTTP tests verify adapter contracts.
Normal verification requires no running services or Stripe credentials/network.
StripeSandboxE2E remains manual-only and was not executed for this feature.

Refunds, shipping, authentication, notifications, reservation expiry, cleanup,
manual recovery endpoints/UI and automatic refund compensation remain out of scope.
Payment failure/cancellation coordination is separate from this success-only flow.
