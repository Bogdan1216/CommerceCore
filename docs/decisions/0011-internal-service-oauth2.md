# ADR 0011: Internal Service OAuth2 Client Credentials

## Status

Accepted. Supersedes network-only internal trust in ADRs 0006, 0007 and 0010;
existing business contracts and customer identity decisions remain unchanged.

## Context

Gateway exclusion and Docker networking prevent accidental external ingress but
cannot authenticate a process that reaches an internal workflow endpoint.
Checkout and Payment outbox need independent service identities. Customer tokens
must continue expressing ownership rather than impersonating calling services.

## Decision

Use Boot 4.1.1-managed Spring Security Authorization Server/Client/Resource Server
support. Identity issues five-minute RS256 client-credentials JWTs with its existing
stable signing key and issuer. Client authentication uses client_secret_basic.
Only `/oauth2/token` is enabled for machine issuance, reachable internally; Gateway
never routes it. The existing public JWKS remains the sole key publication path.

Machine audience is commercecore-internal and token_kind is service. Subject and
client_id identify the registered caller; scopes map to standard SCOPE_ authorities.
No user roles or refresh tokens exist for machines. User JWT contract/audience,
login/refresh, ownership and Stripe webhook authentication remain unchanged.

Checkout receives cart.internal, inventory.internal, order.internal and
payment.internal; Payment receives only checkout.internal. Each current target
uses a separate ordered internal security chain validating signature, issuer,
timestamps, audience and token kind before its required scope. Missing/invalid
credentials return 401, insufficient scope 403. Unknown internal routes are denied.

Secrets are distinct, externally configured and hashed inside Identity registrations
using the existing adaptive encoder. Fixed in-memory registrations avoid new tables
for two infrastructure-owned clients. Framework in-memory authorization state is a
local development choice; production storage/retention remains required before
production deployment. No OAuth migrations are introduced.

Callers use application-scoped framework authorized-client management, bounded
HTTP timeouts, reuse and serialized token acquisition. Tokens are never persisted
in business/outbox state. Separate Checkout clients preserve the original customer
bearer on Cart GET and anonymous Catalog reads. Acquisition failure fails closed
through existing unavailable/outbox retry paths; no anonymous fallback, blind
business retry or transaction/lease/state-machine change is added.

## Consequences

- Direct internal HTTP now requires an authorized service capability rather than
  trusted network location or human ADMIN status.
- Identity availability is required for new tokens, not every locally verified
  request. Resource JWKS caching and caller token caching remain process-local.
- Existing tokens survive ordinary issuer restart with unchanged signing identity;
  secret rotation does not revoke already issued bearer JWTs before expiry.
- HTTP Compose does not encrypt credentials/tokens and is not production-ready.
  TLS is required in real deployments; replay-proof tokens/mTLS are not claimed.
- Actuator remains a separate trusted local operational plane. Monitoring does not
  receive application machine credentials.
- No shared security module, API-key fallback, dynamic registration, machine
  refresh/introspection, secret manager or user authentication redesign is added.

See [service security](../service-security.md) for exact endpoint/scope contracts,
configuration, verification, storage limits and failure behavior.
