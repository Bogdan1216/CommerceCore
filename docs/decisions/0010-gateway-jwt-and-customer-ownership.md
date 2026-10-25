# ADR 0010: Gateway, JWT Validation and Customer Ownership

## Status

Accepted. Extends ADRs 0006–0009 with resource authorization; Identity issuance,
refresh rotation and the payment-success protocol remain unchanged.

## Context

Identity provides RS256 tokens and JWKS, but an authenticated user must not access
another customer's Cart, Checkout, Order or Payment. An edge-only JWT check would
also leave direct resource-service access unprotected.

## Decision

Use Spring Cloud Gateway Server WebFlux as the public edge. The Gateway-only
Spring Cloud 2025.1.2 BOM selects Gateway 5.0.2 and supports the existing Boot 4.1.1;
Java remains 21. No service discovery or shared domain/security module is added.
All routes use explicit environment-configured URLs.

| Gateway path | Access | Destination |
| --- | --- | --- |
| POST `/api/v1/auth/register`, `/login`, `/refresh`, `/logout` | Public | Identity |
| GET `/.well-known/jwks.json` | Public | Identity |
| GET `/api/v1/auth/me` | Authenticated | Identity |
| GET `/api/v1/products`, `/categories`, UUID subresources | Public | Catalog |
| POST/PUT/DELETE Catalog resources | ADMIN | Catalog |
| `/api/v1/carts/**` | Authenticated, then ownership | Cart |
| `/api/v1/checkouts/**` | Authenticated, then ownership | Checkout |
| `/api/v1/orders/**` | Authenticated, then ownership | Order |
| GET `/api/v1/payments/{id}` | Authenticated, then ownership | Payment |
| Public Inventory item/reservation APIs | ADMIN | Inventory |
| `/internal/**`, unknown paths | Denied, never routed | None |

Each collection root is also explicitly routed where an API exists. HTTP-method
predicates limit forwarding to the implemented methods. Stripe webhook remains
direct Payment ingress, authenticated by its existing signature verification;
Gateway does not route it or transform its raw body.

### JWT trust

Gateway and all six public resource services are independently configured OAuth2
Resource Servers. Nimbus verifies RS256 using Identity public JWKS with caching.
Validation requires issuer, audience, expiration, not-before, canonical UUID subject
and a nonempty USER/ADMIN roles list. Roles map to ROLE_USER/ROLE_ADMIN. Malformed,
expired, forged, wrong-key/algorithm/issuer/audience tokens fail with safe 401
ProblemDetail. Authenticated role denial returns 403.
Clock skew is zero, consistent with Identity; deployment clocks must be synchronized.

The private RSA key stays only in Identity. No per-request Identity user query,
replacement JWT, custom crypto, blacklist or user HTTP session is introduced.
Security is stateless; form/basic login and request caching are disabled. CSRF is
disabled because credentials are explicit bearer headers/body refresh tokens, not
ambient browser authentication cookies. CORS remains deferred.

Gateway forwards the original Authorization header and strips unsupported identity
headers (`X-User-Id`, `X-Roles`, `X-Authenticated-User`, `X-Username`). Services never
use those headers as identity. Request/security diagnostics do not log credentials.

### Durable customer ownership

Public controllers derive customer UUID exclusively from verified JWT subject.
Application operations enforce durable ownership and return 404 for missing or
not-owned resources, including for ADMIN. No admin impersonation API exists.
Public JSON cannot assign owner/customer IDs; unsupported fields are rejected.

The identity path is:

`JWT.sub -> Cart.owner_user_id -> Checkout.customer_id -> Order.customer_id -> PaymentAttempt.customer_id`.

Cart creation takes the authenticated customer. Reads and all public mutations
check that owner; existing parent-row locking remains intact. Trusted consumption
uses the explicitly internal lookup/lock operation.

Checkout forwards the original bearer only to the public Cart GET, where Cart
performs its own ownership check. Catalog reads remain anonymous. Customer and
bearer parameters are operation-local and never stored in business token fields.
Checkout persists customer with its initial durable identity and rejects a replay
whose key is associated with another customer or Cart.

Internal Order/Payment creation receives the persisted Checkout customer. Their
idempotency comparisons include that immutable customer in addition to existing
identities and commercial snapshots. Public Order read/cancel and Payment read
check ownership locally. The Gateway does not query domain ownership.

Cart V4, Checkout V3, Order V5 and Payment V7 add NOT NULL UUID ownership columns.
There are no cross-service foreign keys or speculative owner indexes. These
migrations target the current fresh development databases. Populated unowned
databases fail migration rather than receiving invented owners: a deliberate,
verified legacy-data migration/backfill plan is required before such deployment.

### Internal trust and fulfillment

Background payment-success fulfillment uses persisted customer/resource identities
and existing internal operations, without customer JWT. It must continue after
access-token expiry. No remote call or JWKS lookup runs inside a business database
transaction; Checkout retains its explicit rejection of an outer transaction.

Gateway has no internal/catch-all route and explicitly denies internal paths.
Resource services still allow direct internal workflow ingress without an end-user
JWT. **Their ports require trusted network isolation.** A path is not authentication;
anyone able to reach those internal service endpoints is inside the present trust
boundary. User JWT is not service identity. This is not a zero-trust architecture.

Service-to-service cryptographic authentication, mTLS, client credentials, rate
limiting, frontend/CORS, social login, MFA, email verification and password reset
remain deferred. No ad-hoc shared header or API key is introduced.

## Verification

Tests generate RSA keys in memory and serve JWKS locally. Actual servlet/reactive
security chains verify signed tokens; authentication decoders are not mocked.
PostgreSQL/Testcontainers verify ownership and replay integrity, while existing
concurrency, signed Stripe webhook, outbox and recovery tests retain their behavior.
Gateway tests prove denied requests do not reach downstream and bearer propagation
does not trust spoofed identity headers. Manual StripeSandboxE2E remains excluded.

References: [Spring Cloud compatibility](https://cloud.spring.io/),
[Gateway WebFlux](https://docs.spring.io/spring-cloud-gateway/reference/spring-cloud-gateway-server-webflux.html),
[Spring Security JWT](https://docs.spring.io/spring-security/reference/servlet/oauth2/resource-server/jwt.html).
