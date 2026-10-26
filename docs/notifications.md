# Order confirmations

## Contract and ownership

Only a successful Checkout `ORDER_PAID -> COMPLETED` transition creates this
notification. Cart consumption has already succeeded. `CheckoutStore.markCompleted`
updates state and inserts `checkout.notification_outbox` in one local transaction;
an insertion failure rolls back completion. No HTTP, email, Identity lookup or SMTP
runs in that transaction. Replayed completion returns the existing state/event.
Historical COMPLETED rows are deliberately not backfilled into unsolicited mail.

The immutable event consists of `eventId`, `checkoutId`, `orderId`, `customerId`
(UUIDs) and `occurredAt` (UTC timestamp). There is one confirmation per checkout,
so eventId is the checkout UUID: retries never create a new identity. occurredAt is
the persisted completion timestamp, not a retry timestamp. The wire contract uses
PostgreSQL microsecond precision; higher-precision instants are rejected instead
of being silently rounded during replay comparison. No email, bearer, client
secret, payment client secret, product snapshot or price is included.

Checkout sends authenticated `PUT /internal/v1/notification-events/{eventId}` with
JSON body `{checkoutId, orderId, customerId, occurredAt}`. Notification commits
receipt before returning **202 with no body**. Identical payload replay receives
202 even after SENT/FAILED; it never schedules another logical command. Changed
immutable payload or another event ID for the same checkout receives 409
ProblemDetail. Invalid/missing fields receive 400. There is no public API or
Gateway route, and no synchronous send-on-ingest behavior.

Notification owns database `commercecore_notification`, role `notification_user`,
Flyway V1 schema `notification` and table `order_confirmations`. Its unique event
and checkout identities protect concurrent duplicate ingestion. It persists event
metadata, PENDING/SENT/FAILED, attempt count, due/lease time, claim token, received
and sent times, and a bounded safe diagnostic. It stores no recipient/profile.
Checkout has its own separate V4 outbox with PENDING/DELIVERED/FAILED. There are
no cross-database queries, shared entities or distributed transactions.

## Workers and recovery

Each scheduler claims at most one due row per poll (default 5000 ms). A short
transaction uses `FOR UPDATE SKIP LOCKED`, increments the attempt count and writes
a random claim token plus a 120-second lease. The claim commits before HTTP/SMTP.
Only the current token may record success/failure. Other instances skip locked or
unexpired work; an expired lease can be reclaimed after a crash. Stale workers
cannot overwrite a newer database result. Expired final claims become FAILED.

Both queues permit ten claims total. Retry delays are 5, 10, 20, 40, 80, 160,
then 300 seconds (capped). Transport failures, 5xx, 408, 429 and recoverable service
authentication 401/403 are retryable. Other upstream 4xx are permanent, including
immutable-event conflicts and missing customer contact. Invalid recipient/config
and reliable SMTP invalid-address evidence are permanent; ambiguous SMTP transport
errors retry. Last diagnostics contain fixed safe categories, never raw provider
bodies, addresses, tokens or exception messages. Exhaustion/permanent failure leaves
a durable FAILED record; no admin retry API or automated infinite retry exists.
Investigate the cause before an explicitly reviewed operational redrive. Replaying
ingest alone intentionally does not reset FAILED or SENT work.

Checkout DELIVERED means Notification durably accepted the event, not email sent.
Notification SENT means SMTP accepted and the current worker recorded that result;
it does not prove delivery to the customer's final inbox. Neither failure state
undoes business completion, stock commit, Order paid or Cart consumption.
`CHECKOUT_NOTIFICATION_DISPATCH_ENABLED` and
`NOTIFICATION_DELIVERY_ENABLED` default true; tests disable schedulers and invoke
real workers explicitly. `CHECKOUT_NOTIFICATION_POLL_DELAY_MS` and
`NOTIFICATION_POLL_DELAY_MS` configure poll intervals.

## Contact and SMTP

Notification obtains an `identity.internal` service JWT and calls Identity
`GET /internal/v1/users/{userId}/notification-contact`. Only `{email}` is returned,
with `Cache-Control: no-store`; missing users return safe 404. Current email is
resolved for each attempt, so a changed contact may receive a later retry. No
registration profile is duplicated. Identity outage or token acquisition failure
leaves retry work. Contact/auth/SMTP connections have explicit timeouts.

`EmailSender` is the small external delivery boundary; its SMTP adapter uses the
Boot-managed mail starter/JavaMailSender. The plain-text subject is
**Your CommerceCore order is confirmed**. Body identifies the order UUID, confirms
checkout completion and asks the recipient to retain the reference. It contains
no HTML, tracking, raw customer input, catalog calls or invented monetary values.
Default sender is `no-reply@commercecore.test`; `NOTIFICATION_EMAIL_FROM` may
configure a valid sender. Local SMTP host/port are `mailpit:1025` in Compose and
localhost:1025 otherwise. Mailpit never relays real customer mail in this setup.

**Exactly-once external email is not guaranteed.** SMTP may accept the message
before a lost acknowledgement or process crash prevents SENT persistence. A lease
may expire while an old worker is stalled. Retry can then send a second physical
email, despite a single durable logical command and database result fencing.
Neither local transactions nor deterministic event IDs eliminate this external
side-effect ambiguity. No provider-side idempotency guarantee is invented.

## Security and operations

Checkout adds only `notification.internal` to its existing four capabilities.
Payment keeps only `checkout.internal`; Notification gets only `identity.internal`.
User/ADMIN tokens cannot invoke either new internal contract. Identity retains the
existing signing key/issuer and machine audience. No private key or other client's
credential is shared with Notification. See [service security](service-security.md).

Notification DB connectivity participates in health, but SMTP does not: provider
outage must not prevent ingestion or make a healthy retry worker unready. Metrics
and safe worker logs expose attempts/results, not recipients/bodies. See
[observability](observability.md). PostgreSQL persists both queues across ordinary
Compose down/up; Mailpit inbox is intentionally ephemeral and SENT records are
not resent just to rebuild it. See [local setup](local-runtime.md).

Integration coverage uses real PostgreSQL/Flyway, concurrent ingestion/claims,
transaction rollback, stale claims, bounded failures, real Mailpit SMTP and HTTP
protocol fixtures for outbound Identity/auth failure paths. The complete Compose
smoke additionally uses the actual Identity token/contact endpoints and a controlled
ORDER_PAID fixture completed through the real fulfillment HTTP service. This is a
notification workflow check, not proof of a real Stripe payment. No payment is
performed to test email.

Production email deliverability, authenticated/encrypted SMTP, TLS between services,
secret rotation, provider-specific idempotency/reconciliation, alerting, manual
redrive tooling and sustained load capacity remain unimplemented. One row per poll
is an intentional small-runtime throughput limit. No broker, generic event bus,
marketing/preferences, SMS or frontend is introduced.
