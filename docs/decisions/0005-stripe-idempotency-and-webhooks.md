# ADR 0005: Stripe PaymentIntent Identity and Verified Webhooks

## Status

Accepted. The terminal-failure lifecycle below is superseded by
[ADR 0013](0013-payment-order-and-cart-recovery.md).

## Context

Stripe can create a PaymentIntent even when its response is lost. Webhooks can
arrive before local attachment, more than once, or concurrently. Payment owns its
database and cannot make a remote Stripe request atomic with a local transaction.

## Decision

- Use official stripe-java 34.0.0 behind one focused StripePaymentGateway. Use
  per-client/per-request configuration, with no global API key and no automatic
  retries. Gson is already an SDK runtime dependency; declare it at compile scope
  to handle the SDK's specific JSON exceptions without broad catches.
- Create from immutable PaymentAttempt values only, using
  `commercecore-payment-attempt-{UUID}` as the stable Stripe idempotency key and
  paymentAttemptId/orderId metadata. No public creation endpoint is provided.
- Read locally, finish that transaction, call Stripe, then lock/validate/attach in
  a separate short local transaction. The orchestration entry point rejects an
  outer transaction. Reuse a linked intent by retrieval; never replace its ID.
- Verify the untouched raw body with Webhook.constructEvent before interpreting
  business data. Configure the Stripe webhook destination with the SDK's pinned
  API version; incompatible payloads fail closed instead of using unsafe parsing.
- Reconcile metadata, provider identity, currency, and exact minor-unit amount.
  A verified webhook may attach a missing ID after those checks, recovering a
  crash between remote creation and local persistence.
- Lock PaymentAttempt, check the event ID, transition, and insert the event record
  in one local transaction. Event insertion is append-only SQL, never JPA merge.
  The event primary key protects races; the intent unique constraint protects
  ownership. Duplicate delivery to the same attempt is a successful no-op.

## Consequences

Success is authoritative only through a verified succeeded event, never intent
creation or a browser redirect. payment_intent.payment_failed makes this local
attempt terminal FAILED. A retry requires a new PaymentAttempt; later conflicting
events or distinct event IDs against terminal state are rejected, not used to
reset it. This deliberately does not mirror Stripe's reusable-intent lifecycle.

Creation and webhook tests require no live Stripe account or credentials; only
the external gateway is substituted. PostgreSQL verifies locking, uniqueness,
recovery, and rollback of both state and event record. HTTP tests use generated
ephemeral signing secrets and the real SDK. Secrets and full payloads are neither
persisted nor logged; internal result diagnostics redact the client secret.

Stripe can prune idempotency keys after at least 24 hours. Stable keys protect
retries within provider retention, not unlimited-time deduplication: an ambiguous
unlinked attempt older than that window needs provider reconciliation before an
operator retries it. No automatic recovery/retry loop or provider search is added.
Unexpected database/provider failures remain visible and relevant webhook failures
are never acknowledged as successful. Checkout, refunds, and Order updates remain
outside this decision.

Sources: [official SDK](https://github.com/stripe/stripe-java/tree/v34.0.0),
[currency rules](https://docs.stripe.com/currencies),
[idempotent requests](https://docs.stripe.com/api/idempotent_requests).
