# CommerceCore

CommerceCore is a Java 21 / Spring Boot 4.1.2 e-commerce backend built to demonstrate
correct, understandable service boundaries, persistence, security and distributed
workflow recovery. It is a portfolio project developed in reviewable increments.

## Current state

The backend is feature-complete for the first frontend journey: register/login,
browse Catalog, manage an owned Cart, initialize checkout using authoritative
backend prices, confirm a Stripe test payment, and read owned purchase state.
An original React/TypeScript frontend now implements customer and administrative
screens against that contract. [Browser validation](docs/full-product-e2e.md) covers
customer/admin flows with the real local backend, a simulated-provider resilience
journey and a verified real Stripe sandbox purchase in a visible browser.
Headless Stripe confirmation was not rerun after the SDK lifecycle correction.
This is a locally verified backend, not a public production deployment.

The backend public API is frozen for frontend implementation, subject only to bug fixes or explicitly reviewed contract changes.

The [frontend API contract](docs/frontend-api-contract.md) is the starting point
for frontend work: exact routes, DTOs, pagination, ownership, errors, authentication,
Stripe client-secret handling, status polling and current limitations.

| Application | Implemented responsibility |
| --- | --- |
| API Gateway | Explicit public routes, JWT validation, body/time limits and correlation |
| Identity | Registration/login, signed access JWTs, refresh rotation/reuse protection, logout, machine identity |
| Catalog | Category/Product CRUD and deterministic bounded pagination |
| Inventory | Stock adjustments, locked reservations, release/commit and replay protection |
| Cart | Customer-owned quantities, bounded distinct lines and idempotent purchased-quantity consumption |
| Checkout | Durable initiation, compensation boundaries and payment-success forward fulfillment |
| Order | Immutable commercial snapshots, owner reads and local order cancellation |
| Payment | Payment attempts, Stripe test integration, verified webhooks and transactional success outbox |
| Notification | Durable completion-event receipt and retryable SMTP order confirmations |

Each of the eight business services owns its PostgreSQL database and Flyway
migrations; Gateway has no database. Services communicate through HTTP contracts,
with separate customer JWT and scoped OAuth2 machine identities. No service queries
another service's database. Catalog owns prices; Inventory owns stock. Payment
success and notification delivery use independent service-owned transactional
outboxes, without distributed transactions or a broker.

## Build and verification

Use Java 21 and a running Docker engine for the real PostgreSQL/Testcontainers
suite. The Maven Wrapper downloads Maven 3.10.0; global Maven is not required.
No production secrets or independently running applications are needed by Maven.

Windows PowerShell:

```powershell
.\mvnw.cmd validate
.\mvnw.cmd clean verify
git diff --check
```

Unix/macOS/Linux:

```sh
./mvnw validate
./mvnw clean verify
git diff --check
```

Tests cover domain behavior, real PostgreSQL/Flyway persistence, concurrency,
transaction rollback, HTTP contracts, ownership and JWT/JWKS security. Required
infrastructure tests fail rather than silently skip when Docker is unavailable.
Manual Stripe sandbox E2E is separate from normal Maven verification.

The [CI workflow](docs/ci.md) runs the full reactor and Compose configuration
validation on Java 21. Dependabot proposes dependency/action updates. This private
repository has no GitHub Code Security entitlement, so CodeQL and Dependency Review
are not claimed as active gates.

## Local runtime

Follow [local setup](docs/local-runtime.md) to prepare ignored environment values
and external Identity signing keys, then build/start the root Compose stack.
Never commit `.env`, keys, tokens, logs or generated `.local` reports.

```powershell
docker compose config --quiet
docker compose build
docker compose up -d --wait --wait-timeout 300
```

The local stack has 13 containers: nine applications, PostgreSQL, Mailpit,
Prometheus and Grafana. Gateway defaults to loopback port 8087. Payment's separate
loopback ingress supports signature-verified Stripe webhooks. Monitoring and
Mailpit are development/operator tools, not public customer APIs.

- [Architecture and decisions](docs/architecture.md)
- [Frontend API contract](docs/frontend-api-contract.md)
- [Runtime setup and limits](docs/local-runtime.md)
- [Order confirmations and delivery guarantees](docs/notifications.md)
- [Service security](docs/service-security.md)
- [Observability](docs/observability.md)
- [Deterministic system E2E/resilience gate](docs/system-testing.md)
- [Performance/security tooling and measured limitations](docs/performance-security.md)
- [Optional real Stripe sandbox verification](docs/stripe-sandbox-e2e.md)

The explicit local system gate verifies 20 end-to-end/recovery scenarios using an
isolated Compose project and provider protocol fixture. The security profile checks
256 controls; k6 tooling provides bounded performance characterization. These
operator gates run separately from PR/Maven tests. Existing measured high-concurrency
regressions remain disclosed; local success is not a production capacity guarantee.

## Next milestones

1. Review deployment-specific browser security and normal operator ADMIN setup;
   local isolated ADMIN and successful Visa sandbox journeys are now verified.
2. Extend provider-specific verification for decline/3DS requirements when needed.
3. Complete deployment-specific public-release hardening: TLS/ingress, abuse
   controls, key/secret rotation, retention/backups and email delivery operations.

Redis, Kafka and distributed tracing are conditional on demonstrated workload or
operational requirements. Search, shipping, tax, refunds, payment retry and
coordinated checkout cancellation are not implemented or promised by this freeze.

## Engineering approach

Prioritize correctness, clarity, maintainability and meaningful tests. Keep
transactions local, protect invariants with database constraints, expose controlled
domain operations, and add infrastructure only for a concrete need. See
[AGENTS.md](AGENTS.md) and the historical [ADRs](docs/decisions/).

`services/` contains backend applications; `infrastructure/` contains runtime and
verification tooling; `docs/` contains contracts and decisions; `frontend/` is
the React/TypeScript application.
