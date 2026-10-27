# Internal service security

## Trust model

Internal workflow APIs now require OAuth2 Client Credentials service identities.
Network placement, an `/internal` path, an ADMIN user token and an arbitrary
signed JWT are not sufficient. Identity is the sole issuer, using Spring
Security Authorization Server 7.1.2 managed by Boot 4.1.2. User login/refresh,
ownership and Stripe signature authentication retain their existing contracts.

See the [current service identity diagram](architecture.md#internal-service-identity).

## Clients and protected contracts

| Client ID | Granted scopes |
| --- | --- |
| `checkout-service` | `cart.internal inventory.internal order.internal payment.internal notification.internal` |
| `payment-service` | `checkout.internal` |
| `notification-service` | `identity.internal` |

Only these current callers receive credentials. Gateway, Catalog, Inventory,
Order, Cart, Prometheus and Grafana do not get machine-client secrets.

| Target | Internal endpoint | Required scope | Caller |
| --- | --- | --- | --- |
| Inventory | PUT `/internal/v1/inventory-reservations/{id}` | `inventory.internal` | Checkout |
| Inventory | PUT `/internal/v1/inventory-reservations/{id}/release` | `inventory.internal` | Checkout |
| Inventory | PUT `/internal/v1/inventory-reservations/{id}/commit` | `inventory.internal` | Checkout |
| Order | PUT `/internal/v1/orders/{id}` | `order.internal` | Checkout |
| Order | PUT `/internal/v1/orders/{id}/paid` | `order.internal` | Checkout |
| Payment | PUT `/internal/v1/payment-attempts/{id}/stripe-intent` | `payment.internal` | Checkout |
| Cart | PUT `/internal/v1/carts/{cartId}/consumptions/{checkoutId}` | `cart.internal` | Checkout |
| Checkout | PUT `/internal/v1/checkouts/{id}/payment-succeeded` | `checkout.internal` | Payment outbox |
| Notification | PUT `/internal/v1/notification-events/{eventId}` | `notification.internal` | Checkout outbox |
| Identity | GET `/internal/v1/users/{userId}/notification-contact` | `identity.internal` | Notification |

Each target's ordered internal security chain accepts only service JWTs and its
own scope. Unknown internal families are denied. Catalog has no internal API and
denies internal requests. The existing customer/admin chain remains separate.
Scope authorities use Spring's `SCOPE_` conversion and principal name is JWT `sub`.
No machine roles or customer UUIDs are invented.

Checkout's Cart ownership GET still sends the original customer bearer. Catalog
public GET remains anonymous. The machine interceptor is applied only to the
separate internal builder. Cart holds distinct customer and consumption clients;
Inventory/Order/Payment adapters use the internal builder. Payment obtains its
own identity for background fulfillment, independent of any customer session.
No access token is persisted in business tables or outbox rows.

## Token authority and contract

POST `/oauth2/token` is the only enabled OAuth machine protocol endpoint. It uses
standard form `grant_type=client_credentials`, explicitly requested allowed `scope`, and
`client_secret_basic` authentication. An omitted scope does not imply all capabilities.
Spring handles the required OAuth Basic URL encoding of credentials.
It is reachable through service DNS inside
Compose: `http://identity-service:8080/oauth2/token`. Identity has no host binding;
Gateway has no OAuth/internal/catch-all route. Token failures are OAuth JSON,
without a browser login redirect.

The Authorization Server chain matches only `/oauth2/token`; authorization,
introspection, revocation, metadata, device, dynamic registration, OIDC and
additional JWK protocol endpoints are unavailable. Existing
`/.well-known/jwks.json` continues publishing the one established public RSA key.
User REST endpoints and Actuator are handled by the existing chain.

| Property | Machine token | User token (unchanged) |
| --- | --- | --- |
| Format/signature | Self-contained RS256 JWT, established Identity `kid`/RSA key | Same signing identity |
| Issuer | Existing configured `IDENTITY_JWT_ISSUER` | Same logical issuer |
| Audience | `commercecore-internal` | Configured user audience, normally `commercecore-api` |
| Subject | Registered service client ID | Canonical user UUID |
| Additional claims | `client_id`, `token_kind=service`, allowed `scope` list | USER/ADMIN `roles` |
| Time/identity | `iat`, `nbf`, `exp`, `jti` | Existing claims retained |
| Lifetime | Five minutes | Existing 15-minute default |
| Refresh | None | Existing opaque rotating refresh credentials |

Resources verify RS256 using JWKS, logical issuer, required expiry/not-before
with zero grace, internal audience, service discriminator, matching subject/client
ID, issued-at/token ID presence and absence of roles. Correct signature/claims but
missing scope returns 403. Missing, malformed, expired, wrong-issuer/audience/kind
or user token returns 401. Customer validators still require user audience,
canonical UUID and roles; machine JWTs cannot become users or administrators.
There is no remote introspection per request. Clocks must remain synchronized.

The three infrastructure-owned client registrations use stable IDs/scopes from code
and secrets from configuration. Identity hashes configured secrets with its
existing delegating PBKDF2-HMAC-SHA256 encoder (600,000 iterations, per-hash salt),
not plaintext or `{noop}` registered secrets. A framework in-memory registered
client repository avoids unnecessary OAuth database tables. Registrations rebuild
consistently on restart; hashing salt changes do not change accepted credentials.

Authorization state uses the framework `InMemoryOAuth2AuthorizationService` for
this local development runtime. It is not a production persistence/revocation
solution: completed authorizations are retained in memory until process restart.
Production token-issuance storage/retention must be designed before deployment.
Existing signed tokens remain independently valid until expiry across ordinary
Identity restarts with the same issuer/key. No migrations are required here.

## Configuration and local setup

Identity requires `CHECKOUT_SERVICE_CLIENT_SECRET`, `PAYMENT_SERVICE_CLIENT_SECRET`
and `NOTIFICATION_SERVICE_CLIENT_SECRET`; all must be nonblank and pairwise distinct.
Each caller receives only its own secret. Missing required
configuration fails startup. `.env.example` contains unmistakable placeholders.
Use three independent cryptographically random values of at least 32 bytes in the
ignored local `.env`; never reuse database passwords or deployment secrets.

To initialize the three template placeholders privately in an existing `.env`:

```powershell
$path = Join-Path $PWD '.env'
$content = [IO.File]::ReadAllText($path)
$rng = [Security.Cryptography.RandomNumberGenerator]::Create()
try {
    foreach ($service in @('checkout', 'payment', 'notification')) {
        $name = $service.ToUpperInvariant() + '_SERVICE_CLIENT_SECRET'
        $placeholder = $name + '=replace-with-local-' + $service + '-client-secret'
        if (!$content.Contains($placeholder)) {
            throw "Expected template placeholder missing for $name; existing credentials are not replaced."
        }
        $bytes = New-Object byte[] 32
        $rng.GetBytes($bytes)
        $content = $content.Replace($placeholder, $name + '=' + [Convert]::ToBase64String($bytes))
    }
    [IO.File]::WriteAllText($path, $content, [Text.UTF8Encoding]::new($false))
} finally { $rng.Dispose() }
```

This writes only after all three placeholders were found; it does not rotate existing
credentials. Protect `.env` with your local filesystem permissions. Never publish
expanded `docker compose config` output; use `--quiet`.

Compose supplies the internal DNS token URI to each caller and all three registrations
to Identity. For direct non-Docker runs, callers may override `INTERNAL_TOKEN_URI`
(default `http://localhost:8086/oauth2/token`) along with existing service URLs.
Resources retain existing `IDENTITY_ISSUER`, `IDENTITY_JWKS_URI` and user-audience
settings; machine audience/scopes are fixed explicit contracts. Restart affected
processes after deliberate credential changes. No new host ports/dependency cycles
or Identity health startup dependency were introduced.

## Token reuse, failure and correlation

The calling services use Spring's `AuthorizedClientServiceOAuth2AuthorizedClientManager`,
client-credentials provider and `OAuth2ClientHttpRequestInterceptor`. Registration
`internal` and a fixed service principal scope the framework in-memory token cache
to the application, not the current user. Unexpired tokens are reused; the standard
60-second provider clock skew obtains a replacement near expiry. No machine token
cache table, refresh timer or custom OAuth protocol implementation exists.

Authorization/cache-miss acquisition is serialized per process so concurrent first
calls do not stampede Identity; business HTTP runs outside that short monitor.
Token HTTP uses the existing 3-second connect/10-second read timeout convention.
The framework invalid-token failure handler removes rejected cached credentials
for a future authorization attempt; requests are not blindly replayed.

Identity unavailability or invalid credentials prevent obtaining a new token.
No unauthenticated business fallback is sent. Acquisition errors retain their cause
but cross the existing adapter boundary as a safe `RestClientException`; Checkout
returns its existing unavailable outcome and Payment outbox treats acquisition
failure as retryable transport failure. Existing outbox attempt limits/backoff,
lease ownership, result classification and business transaction boundaries remain
unchanged. Target HTTP 4xx/5xx responses retain existing adapter classifications;
configuration failures require diagnosis rather than bypassing authorization.
A valid cached token can be used while Identity issuance is unavailable, subject
to resource JWKS cache availability. Startup itself does not fetch a token.

Synchronous business HTTP still carries `X-Correlation-Id`; cached service tokens
contain no request-specific correlation. Async outbox retains the documented
absence of the original request ID. No credentials or Authorization headers are
logged, and no new high-cardinality metrics were introduced.

Actuator health/Prometheus remain operational reads on the existing trusted local
plane; Prometheus is not an OAuth client. Customer ownership, webhook signature
verification, deterministic IDs and idempotency contracts are unchanged.

## Remaining limits

Local Compose uses HTTP, so OAuth provides authenticated authorization but no
transport encryption. Real deployments must use TLS. Service tokens are replayable
short-lived bearer credentials, not proof-of-possession tokens. Compromised caller
secrets require rotation; already issued JWTs remain valid until expiry. The local
fixed-registration/in-memory authorization storage is not a production authorization
server deployment. Network isolation remains defense in depth and protects the
operational plane, not a replacement for internal application authentication.

mTLS, DPoP, secret managers, dynamic clients, machine refresh tokens/introspection,
production TLS/rotation/storage, user-auth redesign and additional infrastructure
remain deliberately deferred. See [ADR 0011](decisions/0011-internal-service-oauth2.md).

Sources: [Boot 4.1.1 authorization-server starter](https://github.com/spring-projects/spring-boot/blob/v4.1.1/starter/spring-boot-starter-security-oauth2-authorization-server/build.gradle),
[Boot 4.1.1 client starter](https://github.com/spring-projects/spring-boot/blob/v4.1.1/starter/spring-boot-starter-security-oauth2-client/build.gradle),
[Spring Authorization Server configuration](https://docs.spring.io/spring-security/reference/servlet/oauth2/authorization-server/configuration-model.html),
[Spring OAuth2 clients](https://docs.spring.io/spring-security/reference/servlet/oauth2/client/authorized-clients.html).

Identity contact reads use a separate ordered internal JWT chain with scope
authorities; user-role conversion is not reused. It verifies the established local
signing key and service claims. The email-only response uses `Cache-Control:
no-store`; missing users return safe 404 ProblemDetail. User/ADMIN JWTs are not
service identities. Notification has no user-facing API. See [delivery contracts](notifications.md).
