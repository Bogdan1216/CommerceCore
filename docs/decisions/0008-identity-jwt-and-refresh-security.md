# ADR 0008: Identity JWT and Refresh-Token Security

## Status

Accepted.

## Context

CommerceCore needs local identities and a verification foundation for future
resource services. Identity must retain signing authority without sharing private
keys. Refresh rotation must remain safe across multiple application instances.

## Decision

Identity owns a separate PostgreSQL database. Flyway V1 creates `identity.users`,
`user_roles`, `refresh_families`, and `refresh_tokens`; migration history stays in
`public`. JDBC supports explicit transactional SQL and row locks without JPA
entities or Hibernate DDL. All foreign keys are local.

Store one canonical email: trim surrounding whitespace and lowercase with
`Locale.ROOT`. No display-email column or provider-specific rewriting is needed.
PostgreSQL UNIQUE plus `INSERT ... ON CONFLICT DO NOTHING` ensures one registration
and deterministic 409 under competing registrations. Registration grants USER;
ADMIN exists only as a durable role, with no public administration API.

Passwords preserve whitespace and well-formed Unicode, with 12–128 code points
for registration. A Spring Security `DelegatingPasswordEncoder` uses
`{pbkdf2-sha256-600k-v1}`: PBKDF2-HMAC-SHA256, 600,000 iterations, a framework-generated
16-byte salt, and a 256-bit hash. Unlike bcrypt's 72-byte limit, this supports the
chosen Unicode policy without truncation. Unknown-user login still performs a
password comparison against an encoded dummy credential and returns the same
generic 401 as a wrong password. Rate limiting is not implemented.

Spring Security 7.1.1, managed by Boot 4.1.1, provides `PasswordEncoder`,
`NimbusJwtEncoder`, `NimbusJwtDecoder`, and the OAuth2 Resource Server bearer filter.
Access JWTs use RS256 with `kid`, `iss`, UUID `sub`, `iat`, `nbf`, `exp`, UUID `jti`,
`aud`, and a nonempty USER/ADMIN `roles` list, mapped to ROLE_USER/ROLE_ADMIN.
No email or credentials are included. Validation requires trusted RS256 signature,
configured issuer/audience/key ID, timestamps, canonical UUID subject, and valid
role shape. Clock-based expiry has no implicit grace period; clocks must be synchronized.

One stable key ID and external matching RSA pair of at least 2048 bits are required:
PKCS#8 private PEM and X.509 public PEM paths. Missing/invalid keys fail startup.
Production does not generate ephemeral replacements. JWKS publishes only the
public RSA key with signature metadata. Tests generate keys in memory. Multi-key
rotation and external key management are deferred.

Access lifetime defaults to 15 minutes (configurable, at most one hour). Refresh
credentials use SecureRandom 32-byte values encoded as unpadded Base64url. Store
only SHA-256 hex digests, never raw refresh or access tokens. SHA-256 is suitable
for these high-entropy credentials, not passwords. Each login starts a family with
an absolute 30-day default lifetime (configurable, at most 90 days); rotation does
not extend it.

### Transaction and concurrency rules

Password hashing/comparison and JWT signing execute outside database transactions.
The application boundary rejects an outer transaction. Registration and initial
family creation each have a short local transaction. Refresh looks up the family,
locks the family row first, then locks/rechecks the supplied token row. Logout
takes the same family lock. This serializes all operations within a family and
prevents a concurrent operation from inserting an active token after revocation.
A partial unique index permits at most one ACTIVE token per family.

Rotation marks the old token ROTATED and inserts its replacement ACTIVE in one
transaction. A persistence failure rolls both back. Reusing ROTATED history marks
the family revoked and all ACTIVE tokens REVOKED; historical ROTATED rows remain
for replay recognition. The store returns a denial outcome normally so revocation
commits before the application raises 401. Throwing inside that transaction would
incorrectly roll back the security effect.

Two simultaneous refreshes of the same credential produce one rotation and one
replay denial, leaving the whole family revoked, including the winner's replacement.
Clients must serialize refreshes. PostgreSQL contention tests prove this durable
state rather than relying on JVM synchronization.

Signing happens after commit to avoid holding locks during cryptography. If signing
or response delivery fails after rotation, the credential may be lost; retrying the
old credential triggers revocation and requires login. This deliberately fails closed.
Refresh history cleanup is deferred; deleting replay history before family expiry
would weaken reuse detection.

### HTTP and operational boundaries

Public POST endpoints are `/api/v1/auth/register`, `/login`, `/refresh`, and `/logout`.
`GET /api/v1/auth/me` requires a verified bearer JWT and uses its subject, not a
caller-supplied user identity. Public JWKS is `GET /.well-known/jwks.json`; other
routes are denied. Error redispatch is allowed only to preserve actual error
responses, not as a public route. Authentication is STATELESS; form login, HTTP
Basic, and HTTP sessions are disabled. CSRF is disabled because credentials are
explicit bearer headers/body refresh tokens, with no ambient authentication cookie.
No wildcard CORS policy is introduced.

Login/refresh return no-store responses. Expected errors use safe ProblemDetail
400/401/409; filter denials use 401/403. Credential DTO string rendering is redacted.
Persistence failures produce a fixed 500 diagnostic without exception details:
PostgreSQL failing-row text can contain credentials. Framework request/JDBC logging
defaults avoid payload/parameter diagnostics. Deployment must retain that discipline,
use TLS, protect key files, and avoid recording sensitive PostgreSQL parameters.

Logout idempotently revokes the supplied refresh family, including unknown/repeated
credentials. **Access JWTs remain cryptographically valid until expiry after logout
or replay revocation.** No blacklist or per-request session lookup is introduced;
`/me` reads user information as its application operation.

## Consequences and deferred scope

JWT trust does not yet secure Catalog, Inventory, Cart, Order, Payment, or Checkout.
Internal paths still require deployment access restrictions. Gateway/resource-service
authorization and service authentication remain separate work. There is no email
verification, password reset, profile feature, public role management, MFA, social
login, external IdP, OAuth/OIDC provider, frontend authentication, or brute-force
protection. Distributed edge rate limiting and multi-key rotation remain deferred.

Framework references: [password storage](https://docs.spring.io/spring-security/reference/features/authentication/password-storage.html),
[JWT Resource Server](https://docs.spring.io/spring-security/reference/servlet/oauth2/resource-server/jwt.html),
and the [7.1.1 PBKDF2 implementation](https://github.com/spring-projects/spring-security/blob/7.1.1/crypto/src/main/java/org/springframework/security/crypto/password/Pbkdf2PasswordEncoder.java).
