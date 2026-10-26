# ADR 0012: Reliable order confirmation delivery

## Status

Accepted. Extends ADRs 0007 and 0011 for one concrete post-completion workflow;
Payment outbox behavior and existing service boundaries remain unchanged.

## Context

A committed Checkout completion must not lose its notification because SMTP,
Identity or another process is unavailable. Email failures must never invalidate
paid/fulfilled business state. Checkout does not own customer contact information.
No current workflow requires a message broker or generic event infrastructure.

## Decision

Insert an immutable CheckoutCompleted notification event into a dedicated local
Checkout outbox atomically with ORDER_PAID -> COMPLETED. Use the checkout UUID
as stable event ID and snapshot only checkout/order/customer IDs and completion
time. Do not backfill historical completions. Deliver at least once over scoped
OAuth-authenticated HTTP to a new Notification service.

Notification durably deduplicates by event ID and checkout identity, rejects
conflicting payloads, then processes a separately leased delivery queue in its own
PostgreSQL database. Both workers use short SKIP LOCKED claims, expiring leases,
claim-token result fencing, ten attempts and capped retry delays. Network and SMTP
operations never hold the claim/completion transaction open.

Notification resolves the current email through an email-only Identity internal
contract protected by identity.internal. Checkout gets notification.internal;
Payment gets no additional scope. Notification never queries another service DB
or persists a duplicate customer profile. Use the Boot-managed SMTP adapter behind
a small EmailSender boundary and pinned local Mailpit for actual development mail.

## Consequences

Completion survives outages; durable state supports recovery and bounded failure
inspection. Duplicate event ingestion creates one logical notification, not a
promise of mathematically exactly-once external email. SMTP acknowledgement/crash
ambiguity and expired workers can cause duplicate physical delivery. Current
contact is resolved per attempt, not frozen at checkout. Failed work requires an
explicit future operational redrive design; there is no public retry API.

Two service-owned queues add limited SQL and operational complexity for real
reliability needs. They remain independent of Payment's existing outbox: no shared
framework, broker or distributed transaction is introduced. Local loopback Mailpit
and plaintext development networking are not production delivery/security design.
See [notification contracts and limits](../notifications.md) for the current rules.
