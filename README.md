# CommerceCore

CommerceCore is a Java 21 / Spring Boot 4.1.2 e-commerce portfolio application
with a React/TypeScript storefront and administrative workspace. It demonstrates
service-owned data, stock concurrency, backend-authoritative prices and durable
checkout recovery across independent services.

This is a local engineering project, not a production deployment. Payments use
**Stripe Test Mode only**. The [release review](docs/public-release.md) separates
current checks, historical evidence and remaining owner actions.

## Implemented scope

| Component | Responsibility |
| --- | --- |
| Frontend | Catalog browsing, account forms, owned Cart/Checkout, Stripe Elements, ADMIN Catalog and Inventory screens |
| API Gateway | Explicit versioned routes, JWT validation, request limits and correlation |
| Identity | Registration/login, signed access JWTs, refresh rotation/reuse detection, logout and machine identities |
| Catalog | Product/Category CRUD, deterministic pagination, category filtering and optional AI shopping discovery |
| Inventory | Stock initialization/adjustment, locked reservations, release/commit and replay protection |
| Cart | Customer-owned quantities and idempotent purchased-quantity consumption |
| Checkout | Durable initiation, pre-payment compensation and forward fulfillment after verified payment |
| Order | Immutable commercial snapshots, owned reads and local cancellation |
| Payment | Stripe PaymentIntents, signed webhook processing and transactional success outbox |
| Notification | Durable completion-event receipt and retryable SMTP confirmation through local Mailpit |

The UI uses real API contracts and original CSS artwork labeled as unavailable
product imagery. It does not invent reviews, discounts, shipping or product photos.

## Architecture and engineering decisions

```mermaid
flowchart LR
    browser[React browser] --> gateway[API Gateway]
    gateway --> services[Identity / Catalog / Inventory / Cart / Checkout / Order / Payment]
    services --> databases[(Eight service-owned PostgreSQL databases)]
    services --> notification[Notification]
    notification --> databases
    notification --> mail[Mailpit SMTP]
    services --> stripe[Stripe test API]
    stripe -->|signed webhook / direct Payment ingress| services
    services -->|Actuator| prometheus[Prometheus]
    notification --> prometheus
    prometheus --> grafana[Grafana]
```

The diagram groups services for readability; the [architecture document](docs/architecture.md)
shows actual service connections. No service queries another service's database.

- **Stock consistency:** PostgreSQL row locks serialize changes to an Inventory
  item. Reservation identities prevent replayed operations from committing stock twice.
- **Payment identity:** Checkout persists one plan and reuses its IDs. Stripe
  initialization uses an attempt-derived idempotency key and never replaces a linked Intent.
- **Durable fulfillment:** verified success, webhook ledger and Payment outbox
  commit together. Leased delivery resumes idempotent Inventory/Order/Cart steps
  after temporary failures. This is eventual consistency, not a distributed transaction.
- **Authorization:** customer JWTs and scoped machine tokens serve different
  purposes. Services enforce ownership, including for ADMIN; frontend guards are UX.

See [ADRs](docs/decisions/), [service security](docs/service-security.md) and the
[frontend API contract](docs/frontend-api-contract.md) for tradeoffs and exact contracts.

For a guided review, follow the [five-minute demo](docs/demo.md), from Catalog
and Cart through a sandbox checkout, then inspect the outbox and the order state.

## Stack

Java 21, Maven Wrapper (Maven 3.10.0), Spring Boot 4.1.2, Spring Security,
Spring Cloud Gateway, PostgreSQL 17, JPA/JDBC, Flyway and Testcontainers.
The frontend uses React 19, TypeScript strict mode, Vite, Tailwind CSS 4,
TanStack Query, Stripe Elements, Vitest and Playwright. Docker Compose provides
local runtime infrastructure; GitHub Actions provides CI, not deployment.
Versions and integrity pins are authoritative in the POMs, lockfile and Compose.

## Local setup

Prerequisites: Git, Docker Desktop with Linux containers (or Docker Engine),
Compose v2.20+, Node 22.12+ and npm. Java 21 is needed for host Maven verification;
Docker image builds supply their own JDK. No global Maven or PostgreSQL is needed.
The complete [setup guide](docs/local-runtime.md) covers private secrets, key
generation, authorized local ADMIN provisioning, Stripe forwarding and troubleshooting.

From a fresh clone, in Windows PowerShell:

```powershell
git clone https://github.com/Bogdan1216/CommerceCore.git
cd CommerceCore
Copy-Item .env.example .env
# Replace all password/client-secret placeholders privately before continuing.
powershell -NoProfile -ExecutionPolicy Bypass -File .\infrastructure\local\generate-identity-keys.ps1
docker compose config --quiet
docker compose build
docker compose up -d --wait --wait-timeout 300
docker compose ps
cd frontend
npm.cmd ci
npm.cmd run dev
```

Open **http://127.0.0.1:5173**. Gateway is on **http://localhost:8087**.
On Unix use `npm`, `./mvnw`, and the documented OpenSSL key-generation alternative.
Do not overwrite existing `.env` or keys. A fresh database has no demo products
or ADMIN account; follow the operator setup before preparing a purchase.

Stripe configuration is optional for catalog/account/cart exploration, required
for payment. Configure server `sk_test_` (or appropriately scoped `rk_test_`) and
webhook values privately, and only the public `pk_test_` value in ignored
`frontend/.env.local`. Follow the
[Stripe setup](docs/local-runtime.md#stripe-and-trust-limits); never use live keys.
The backend rejects live server keys and signed events without explicit `livemode=false`.

Stop Vite with Ctrl+C. From the repository root, `docker compose stop` preserves
containers and volumes. `docker compose down` preserves named volumes but loses
Mailpit's ephemeral inbox. Do not use volume-deleting commands for normal shutdown.

## Verification

```powershell
# Repository root; Docker must be working for Testcontainers.
.\mvnw.cmd --batch-mode --no-transfer-progress clean verify
git diff --check

# Frontend directory; no backend required for these controlled checks.
npm.cmd run typecheck
npm.cmd run typecheck:e2e
npm.cmd run format:check
npm.cmd test
npm.cmd run test:security
npm.cmd run build
npx.cmd playwright install chromium
npm.cmd run test:browser -- --project=chromium-desktop
```

Backend tests cover PostgreSQL/Flyway, constraints, concurrency, security and
recovery; missing infrastructure fails instead of silently skipping. Frontend
unit/component and controlled browser tests use explicit fixtures. There is no
configured ESLint gate; TypeScript and Prettier are the configured static checks.

The [CI guide](docs/ci.md) describes both backend and frontend jobs. Separate
[system tests](docs/system-testing.md) use real services with a simulated external
provider. [Browser integration](docs/full-product-e2e.md) distinguishes controlled
UI, real-backend and real Stripe sandbox results. No ordinary PR needs Stripe keys.
Historical test counts are not fresh validation: see the dated [release review](docs/public-release.md).

## Observability and demonstration

Compose includes **Mailpit :8025**, **Prometheus :9090** and **Grafana :3000** on
loopback. Grafana uses private local credentials. Monitoring can be stopped
independently; application behavior does not depend on it. Structured logs,
correlation and metrics are implemented; distributed tracing is not.

Use the [five-minute demo and interview guide](docs/demo.md). It lists genuine
screens to capture with synthetic data; no screenshots or mockups are claimed as
runtime proof. See [observability](docs/observability.md) and measured
[performance/security limits](docs/performance-security.md).

## Known limitations

The optional [shopping assistant](docs/shopping-assistant.md) uses Google Gemini to interpret
RO/EN requests, then returns real Catalog facts with Java-enforced price limits.
Its storefront panel supports bounded follow-ups and factual comparisons. It is
disabled by default. Its explicit browser integration exercises real Gateway and
PostgreSQL boundaries with a controlled provider.
Real-model conversational quality requires separate provider verification.
No simulated-provider result is presented as real Google Gemini evidence.

- No shipping, tax, refunds, account order-history listing, general text-search API, variants or analytics.
- Local cancellation is allowed only for standalone orders; checkout-linked orders
  reject it because coordinated Stripe/Inventory cancellation is not implemented.
- A declined payment can resume the same checkout and bound Stripe Intent. Creating
  replacement attempts, reservation expiry and operator redrive of exhausted
  outboxes are not implemented. Pending is not proof of payment success or failure.
- Catalog supports four fractional places; a payable total must also fit Stripe's
  charge units exactly and meet its account-specific limits. Rejected payment
  initialization can require manual recovery of held reservations.
- Cart cleanup removes only unchanged snapshot lines. Later edits remain in the
  Cart, even when they retain quantities also present in the paid purchase.
- SMTP acknowledgement ambiguity can duplicate a physical email. Logical event
  deduplication does not promise exactly-once external delivery.
- Browser auth is memory-only: reload requires login. No public ADMIN registration
  or role-assignment endpoint exists.
- TLS/ingress, abuse controls, deployment CSP, secret rotation, backup/retention and
  real email delivery need deployment-specific work. Local HTTP is not production security.
- Redis, Kafka and tracing are deferred until a concrete need exists. Local load
  observations are not capacity or uptime guarantees.

## Repository and licensing

`services/` contains nine applications; `frontend/` contains the UI and browser
tests; `infrastructure/` contains runtime and verification tooling; `docs/` contains
contracts, decisions and operational guides.

No application license has been selected by the owner. Public visibility alone
does not make this application open source. Third-party dependencies retain their
own terms; the vendored Wrapper's [license and notices](third-party/maven-wrapper/)
apply only to that component. See the [license review](docs/public-release.md#licenses-and-assets).
Never commit `.env`, signing keys, credentials or `.local` evidence.
