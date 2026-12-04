# ADR 0013: Payment success, checkout cancellation and Cart snapshot cleanup

## Status

Accepted. Supersedes the terminal Stripe-failure rule in ADR 0005 and the
quantity-only Cart consumption and checkout-order cancellation rules in ADR 0007.

## Context

A Stripe PaymentIntent can succeed after a declined confirmation. Its webhooks
can arrive repeatedly, concurrently or out of order. A local cancellation must
not invalidate an order whose external payment remains collectible. Cart edits
must not block completion of a paid purchase or remove newer customer intent.

## Decision

### Payment

Keep the existing PaymentAttempt and bound PaymentIntent identity. A verified
success moves PENDING or FAILED to SUCCEEDED; SUCCEEDED is absorbing. Failure
records FAILED only from PENDING and cannot downgrade success. FAILED describes
a declined confirmation, not proof that the Intent can never succeed. Same-Intent
resumption retrieves a bound declined Intent; it never creates a replacement.
An unlinked FAILED attempt cannot initialize another Intent.

Only the verified-webhook path uses these reconciliation operations. Existing
strict local transition operations remain strict. Signature verification precedes
processing; attempt/order metadata, bound Intent ID, exact amount and currency are
validated before the event ledger or state is changed. The PaymentAttempt row lock
serializes concurrent events. A success event also requires the received amount
to equal the intended amount. A partial or missing receipt leaves the attempt
unchanged and requires reconciliation. New valid event IDs are recorded even when their
business effect is already satisfied. Reusing an event ID for a different type or
attempt conflicts. Success, event receipt and the unique success outbox commit in
one local transaction. No provider HTTP occurs under that lock.

Success wins over failure by business meaning, not by delivery timestamp. Distinct
success events and delayed failures are acknowledged without repeating fulfillment
or changing the successful transition timestamp. The browser resumes the same
checkout key after a decline and still waits for verified backend completion.

### Order

Order.cancel rejects every checkout-associated order, including CREATED, inside
the domain operation. Ownership checks and the existing Order row lock remain.
Standalone CREATED orders retain local cancellation. There is no coordinated
Stripe cancellation, reservation release or refund feature. Existing historical
CANCELLED rows are not rewritten and still require explicit recovery if paid.

### Cart

Each Cart line has an opaque UUID revision. Creation and every quantity edit
assign a new revision; removal/re-addition also creates a new revision. Checkout
persists the revision alongside its immutable purchased quantity and sends both
to Cart consumption. The browser does not choose this snapshot metadata.

Consumption subtracts only from a matching current revision. A missing or edited
line is left untouched, including a quantity changed back to its original value.
Other unchanged purchased lines can still be consumed. A matching revision with
insufficient quantity indicates an invalid snapshot and rolls back consumption.
Checkout identity, product, quantity and revision are recorded atomically and
compared on replay. A replay never consumes contents added afterward.

This is deliberately conservative cleanup: an edited line can retain quantities
also present in the paid snapshot. Treating the edited line as newer customer
intent avoids guessing the identity of fungible units or introducing a unit ledger.
Payment, inventory and the commercial Order snapshot remain authoritative.

Cart V5 backfills existing live revisions from line IDs and preserves NULL
revisions in historical consumption records. Checkout V5 leaves old plan revisions
NULL. A legacy snapshot without provenance completes without modifying current
Cart contents; its consumption marker is still durable and idempotent. Deploy the
Cart migration/service before Checkout; do not run the old Cart consumer against
new revision-bearing requests. No applied migration is changed.

## Verification

PostgreSQL regressions cover signed failure/success delivery orders, duplicate and
distinct event identities, concurrent webhook contention, immutable payment data,
cancellation racing with payment acknowledgment, edited/re-added Cart lines,
consumption replay and populated-schema migration. The system gate additionally
checks same-Intent decline recovery, cancellation denial and post-snapshot edits
through the running services with a simulated external provider.

## Remaining limits

No distributed transaction, broker, new dependency or generic workflow framework
is introduced. Reservation expiry, refunds, coordinated cancellation, historical
paid-data reconciliation and operator redrive of exhausted outboxes remain outside
this change. Simulated-provider system tests do not prove real Stripe acceptance.

References: [Stripe Intent lifecycle](https://docs.stripe.com/payments/paymentintents/lifecycle)
and [webhook ordering/duplicate handling](https://docs.stripe.com/webhooks).
