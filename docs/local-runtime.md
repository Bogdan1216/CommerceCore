# Local Docker runtime

This Compose stack runs the nine backend services, PostgreSQL, Prometheus,
Grafana and Mailpit (13 containers). It is local infrastructure, not a production deployment. Use Docker Desktop with Linux
containers (or Docker Engine on Linux), Docker Compose v2.20+ and PowerShell for
the supplied key-generation helper. Java/Maven/OpenSSL on the host are not required
to build the images. Keep Docker CLI on PATH. Allow at least 4 GB of Docker memory;
6 GB or more provides headroom. A cold build requires registry/Maven network access.

## Prerequisites and first-clone order

Install Git, Docker/Compose and Node 22.12+ with npm (Node 24 is used in CI).
Java 21 is required for host Maven/Testcontainers verification, not Docker image
packaging. Python 3.11+ is needed only for optional system/browser operator runners.
Stripe CLI and sandbox keys are optional until testing payments. No host database
or global Maven installation is required. Observability is provisioned by Compose;
it is optional to the business workflow, not a prerequisite for API correctness.

```powershell
git clone https://github.com/Bogdan1216/CommerceCore.git
cd CommerceCore
docker info --format '{{.ServerVersion}}'
```

Proceed to private environment/key setup below, build/start Compose, then start
the [frontend](../frontend/README.md). On a fresh clone copy templates once; do
not replace an existing `.env`, database volume or signing keypair to resolve a
startup failure. Never upload expanded Compose configuration or private logs.

## First startup

The optional shopping assistant is disabled by default. For Gemini, follow the
[provider setup, Free Tier eligibility and privacy prerequisites](shopping-assistant.md#setup).
Set `GEMINI_API_KEY` privately in the ignored root `.env`, alongside
`CATALOG_AI_ENABLED=true`, `CATALOG_AI_MODEL=gemini-3.1-flash-lite` and
`CATALOG_AI_ENDPOINT=https://generativelanguage.googleapis.com/v1beta/openai/chat/completions`.
Compose forwards these only to Catalog; a host environment variable alone is not
automatically inherited by containers. After changing configuration, recreate it
with `docker compose up -d --build catalog-service`. Never print expanded Compose
configuration or expose the key through `VITE_*`. Do not enable billing to unblock
the assistant; use only an eligible, confirmed Free Tier project. Ordinary browsing
and checkout do not require Gemini.

From the repository root, copy the template and replace all password and machine-client secret
placeholders with distinct local values. Do not reuse deployment credentials.
Generate three independent 32-byte machine secrets as described in
[service security setup](service-security.md). Identity receives all three registrations;
Checkout, Payment and Notification each receive only their own credential.
Use single-quoted `.env` values if a password contains Compose interpolation
characters such as `$`; do not echo the file while configuring it.

```powershell
Copy-Item .env.example .env
# Edit .env privately; do not paste its contents into logs or chat.
powershell -NoProfile -ExecutionPolicy Bypass -File .\infrastructure\local\generate-identity-keys.ps1
docker compose config --quiet
docker compose build
docker compose up -d --wait --wait-timeout 300
docker compose ps
```

The helper runs OpenSSL from the pinned Java runtime image, writes a 3072-bit RSA
PKCS#8 private PEM and X.509 public PEM, and refuses to overwrite either existing
file. Only `.local/secrets/identity` is mounted for generation. It assigns UID/GID
10001 and private mode 0400 for the non-root Identity process. Windows bind-mount
permissions differ from native Linux permissions: protect that directory with your
local account's filesystem ACLs. Files are mounted read-only in Identity only;
do not share the private key with other services. Keep the keypair and key ID
stable across normal restarts.
The Windows command permits this reviewed local script in that process only; it
does not change the machine's execution policy.

On Linux/macOS without PowerShell, generate the same files using host OpenSSL:

```sh
(
set -eu
umask 077
mkdir -p .local/secrets/identity
if test -e .local/secrets/identity/private.pem || test -e .local/secrets/identity/public.pem; then
  echo 'Identity keys already exist; refusing to overwrite them.' >&2
  exit 1
fi
openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:3072 -out .local/secrets/identity/private.pem
openssl pkey -in .local/secrets/identity/private.pem -pubout -out .local/secrets/identity/public.pem
sudo chown 10001:10001 .local/secrets/identity/*.pem
sudo chmod 0400 .local/secrets/identity/private.pem
sudo chmod 0444 .local/secrets/identity/public.pem
)
```

Stop on any command failure. Native Linux requires the mounted private file to be
readable by UID 10001; do not solve permission failures by making it world-writable.
Compose refuses missing bind-mount files rather than creating directories in their
place. The entire `.local` directory and `.env` are ignored by Git and Docker builds.
Environment variables supplied by the shell override `.env`; avoid stale overrides.
`docker compose config` without `--quiet` expands passwords and optional Stripe
secrets, so use `--quiet` for validation and never publish expanded configuration.

## Services and routes

Every application uses port 8080 inside Docker; PostgreSQL uses 5432. Service DNS
names distinguish destinations without changing normal non-Docker defaults.

| Service | Host binding | Purpose |
| --- | --- | --- |
| `api-gateway` | `127.0.0.1:8087` | Normal customer entry point |
| `payment-service` | `127.0.0.1:18086` | Local Stripe CLI forwarding only |
| Identity, Catalog, Inventory, Cart, Checkout, Order, Notification | None | Reachable on the backend bridge network |
| `postgres` | None | Service databases, inspected with `compose exec` |
| `prometheus` | `127.0.0.1:9090` | Local metrics and target inspection |
| `grafana` | `127.0.0.1:3000` | Local provisioned metrics dashboard |
| `mailpit` | `127.0.0.1:8025` | Controlled local email inbox; SMTP 1025 stays internal |

`GATEWAY_HOST_PORT` and `PAYMENT_HOST_PORT` can override the host ports. The Gateway
URL is `http://localhost:8087` by default. Gateway routes point to each service's
Docker DNS name at port 8080. Checkout uses `cart-service`, `catalog-service`,
`inventory-service`, `order-service` and `payment-service`. Payment's outbox uses
`http://checkout-service:8080`; its lease/retry/idempotency behavior is unchanged.

`IDENTITY_JWT_ISSUER` defaults to `http://localhost:8087` in Compose and is shared by
Identity issuance and all resource validators. This is a logical issuer identifier,
not the JWKS fetch address. JWKS is fetched inside Docker from
`http://identity-service:8080/.well-known/jwks.json`. Audience defaults to
`commercecore-api`. RS256, issuer, audience, roles, timestamps and ownership checks
remain active independently in Gateway and resource services. Catalog reads remain
public; writes and public Inventory management require ADMIN. Registration creates
USER only. ADMIN impersonation is not added.

## Database ownership and persistence

One pinned PostgreSQL 17 server hosts isolated service databases, consistent with
ADR 0002. There is no shared application login or cross-service foreign key.

| Service | Database | Login/owner |
| --- | --- | --- |
| Identity | `commercecore_identity` | `identity_user` |
| Catalog | `commercecore_catalog` | `catalog_user` |
| Inventory | `commercecore_inventory` | `inventory_user` |
| Cart | `commercecore_cart` | `cart_user` |
| Checkout | `commercecore_checkout` | `checkout_user` |
| Order | `commercecore_order` | `order_user` |
| Payment | `commercecore_payment` | `payment_user` |
| Notification | `commercecore_notification` | `notification_user` |

The first empty-volume startup executes `infrastructure/postgres/init-databases.sh`.
It creates only roles/databases and revokes PUBLIC database access. psql consumes
passwords from the container environment using `\getenv` and quoted SQL literals;
SQL errors stop initialization. Application logins are not superusers and cannot
create roles or databases. Each service then runs its own Flyway migrations; no
central migration runner or Hibernate DDL generation is introduced.

The `postgres-data` named volume survives `stop` and ordinary `down`. Initialization
runs only on a new volume. Editing `.env` does not rotate existing database passwords;
perform deliberate SQL password rotation or reset disposable data. If first-time
initialization fails partway, inspect the error before deliberately resetting that
new, incomplete volume. Do not expect a restart to rerun provisioning.

```shell
docker compose exec postgres psql -U postgres -d postgres -c '\l'
docker compose logs -f identity-service
docker compose logs -f payment-service
docker compose down
docker compose up -d --wait --wait-timeout 300
```

For a **deliberate destructive reset** of all local databases:

```shell
docker compose down -v
```

This removes the PostgreSQL volume. It does not delete the host Identity keypair
or `.env`. Do not point this stack at legacy ownerless databases: existing ownership
migrations deliberately require real ownership rather than inventing a backfill.

## Images, startup and health

One parameterized multi-stage Dockerfile packages the selected Maven module with
the repository Wrapper. A shared BuildKit Maven cache avoids repeated downloads;
its locked mount and `COMPOSE_PARALLEL_LIMIT=1` bound concurrent work on small
Docker Desktop installations. Image packaging skips test compilation/execution
locally in that build step only; full Maven verification remains a separate local
and CI gate. Maven configuration and critical Testcontainers tests are unchanged.

The builder includes `unzip` so the Wrapper verifies its configured ZIP checksum
instead of falling back to a different archive. Builder/runtime are official
Temurin 21.0.12.1+1 Jammy JDK/JRE images, and PostgreSQL
is official 17.11 Alpine 3.24. All three multi-platform digests were verified through
the official registry and are pinned in Dockerfile/Compose. Runtime contains the
application JAR and JRE, not Maven, sources, tests, Git or local secrets. Applications
run as UID/GID 10001 with Docker init enabled. No automatic restart policy hides
configuration failures.

Each JVM container has a 512 MiB limit and a maximum heap of 50% of that limit,
leaving room for native memory and threads. PostgreSQL also has a 512 MiB limit.
These are local budgets, not GC or production sizing recommendations. Increase
Docker Desktop memory if the full stack competes with other workloads.

PostgreSQL health uses `pg_isready` over TCP, avoiding its temporary initialization
socket. The eight database-backed applications depend only on PostgreSQL health.
Gateway has no startup dependency on downstreams. Existing remote failure/recovery
semantics remain necessary: startup order does not guarantee runtime availability.

All applications check real HTTP `/actuator/health` every ten seconds, with a
five-second timeout, a two-minute startup period and six retries. DB-backed health
includes connectivity; Flyway/context failure prevents healthy startup. Only basic
UP/DOWN is exposed, without components or details. Gateway exposes its own basic
health and Prometheus metrics but does not proxy other services' Actuator endpoints.
See [observability](observability.md) for the loopback Prometheus/Grafana ports,
private Grafana admin setup, JSON logs, correlation and metric semantics.
Use `docker compose ps` and service logs to investigate failures;
do not replace readiness checks with sleeps.

## Stripe and trust limits

For Catalog/Identity/Cart-only startup, `STRIPE_SECRET_KEY` and
`STRIPE_WEBHOOK_SECRET` may remain empty. Full checkout requires configured
Stripe test settings. Real PaymentIntent creation still
requires sandbox credentials; missing API/webhook settings fail on use before a
new PaymentAttempt is stored. The Checkout remains resumable with its original
key; configuration failure is not evidence that payment failed. To opt in, configure
test-mode credentials privately and recreate Payment so it receives the new values.
Use a test-mode secret (`sk_test_`) or appropriately scoped restricted (`rk_test_`)
server key. Never configure live keys or commit secrets.
Payment rejects live/public/missing server keys before SDK use, and signed events
must explicitly contain `livemode=false`; a valid signature alone does not establish
test mode. Run the Stripe CLI listener on the host forwarding to
`http://localhost:18086/api/v1/payments/stripe/webhook`, with the
SDK-compatible event API version described in ADR 0005. Gateway intentionally does
not route this webhook. Its raw-body signature verification is unchanged.

For a manual local purchase, first install/login the official Stripe CLI in the
same terminal environment where `stripe --version` succeeds. Keep this listener
running in a separate private terminal:

```powershell
stripe listen --events payment_intent.succeeded,payment_intent.payment_failed --forward-to http://localhost:18086/api/v1/payments/stripe/webhook
```

The readiness output contains a signing secret: do not record/share that terminal.
Privately set the listener's current signing secret and a matching account's test
API key in ignored root `.env`; recreate Payment so it receives them. The event API
version must match the installed Stripe Java SDK; use the existing
[sandbox guide](stripe-sandbox-e2e.md) for compatibility checks rather than disabling
deserialization/signature checks. Configure only the test publishable key in
ignored `frontend/.env.local`, then restart Vite. All three must use the same
sandbox/account context. Reopening a listener requires checking its secret again.

Use a synthetic customer, an operator-created product with stock, and Stripe's
official Visa test card `4242 4242 4242 4242`, a future expiry and test CVC.
Never use a real card. The browser confirms through Elements; do not also run a
CLI confirmation for that purchase. Wait for backend COMPLETED/Order PAID, then
inspect the matching Mailpit message. If pending persists, retain the same
checkout/payment identity and follow the read-only investigation in
[the payment report](full-product-e2e.md#payment-reliability-investigation-2026-11-02).
Do not create another payment to repair an ambiguous outcome.

The direct Payment binding exposes that service's port to local processes, including
its internal APIs; it is not a webhook-only firewall. Trust local users/processes.
Other service ports and PostgreSQL are not published, but containers on the backend
network can reach operational endpoints, but internal business APIs now require
scoped service JWTs. Local HTTP does not encrypt those bearer credentials; this is
not production transport security or zero trust. Stripe needs
outbound Internet access, so the bridge network is not marked internal-only.

The separate manual `StripeSandboxE2E` harness also needs host port 18086 by default.
Stop Compose before following [its instructions](stripe-sandbox-e2e.md), or choose
a different Compose Payment host port. For the isolated browser purchase use
`py -3 infrastructure/system-tests/browser.py --stripe --headed` from the repository root.
It reads ignored test settings, coordinates the SDK-compatible CLI listener on
28086, and restores the normal stack. Never run system/browser harnesses together.
The normal host listener remains port 18086; changing ignored environment files
requires recreating Payment (`docker compose up -d --no-deps --force-recreate payment-service`)
and restarting Vite. Do not publish expanded Compose configuration or CLI secrets.

CI validates Compose with `.env.example` and `config --quiet`, requiring no real
secrets or key files. It retains the full Maven/Testcontainers gate. Building nine
images or booting the distributed stack on every PR would duplicate packaging and
increase runner cost, so system-level Compose E2E/image CI is deferred. Production
deployment, TLS, mTLS, backups, distributed tracing and brokers remain out of scope.
The frontend is implemented and runs separately; Vite is not a production ingress.

## Authorized local ADMIN and demo data

A new database contains no seeded products or privileged account. Register a
synthetic account through `/account`; public registration grants USER only.
Only the repository operator controlling this private development database may
grant ADMIN. No API, default password or application privilege-escalation path is
introduced. In a private PowerShell terminal at the repository root:

```powershell
$adminEmail = Read-Host 'Normalized email of your own registered local demo account'
@'
INSERT INTO identity.user_roles(user_id, role)
SELECT id, 'ADMIN' FROM identity.users WHERE normalized_email = :'admin_email'
ON CONFLICT (user_id, role) DO NOTHING;
SELECT count(*) AS matching_admin_accounts
FROM identity.users u JOIN identity.user_roles r ON r.user_id = u.id
WHERE u.normalized_email = :'admin_email' AND r.role = 'ADMIN';
'@ | docker compose exec -T postgres psql -U identity_user -d commercecore_identity --set=ON_ERROR_STOP=1 "--set=admin_email=$adminEmail"
Remove-Variable adminEmail
```

The count must be exactly 1; zero means the registered account was not found.
This uses only Identity's own database and parameter quoting, not concatenated SQL.
Logout and login again to obtain a token containing the role. Open
`/admin/categories`, `/admin/products`, then `/admin/inventory`: create a synthetic
category and product, then initialize stock using that Product UUID. Catalog
does not initialize Inventory automatically. Use a separate USER account for the
customer demo. Never grant privileges to an unknown account or use this procedure
as a production identity-management design. This documented procedure has been
checked against the schema; execution awaits a working local Docker engine.

## Troubleshooting and non-destructive shutdown

- If Docker reports HTTP 500 or the `dockerDesktopLinuxEngine` pipe is missing,
  open Docker Desktop and select Linux containers, wait for engine readiness,
  then rerun `docker info`. If necessary restart Docker Desktop deliberately;
  it interrupts other local containers. Do not reset/delete volumes. Once ready,
  run Compose validation, `up --wait`, health checks and Maven verification again.
- `config --quiet` checks syntax/interpolation; it does not prove engine or DB health.
- If `stripe` is not recognized, install the official CLI and reopen the terminal
  or use its actual executable path. Do not paste keys into chat/command arguments.
- If Vite port 5173 is occupied, inspect/stop your existing Vite process; the strict
  port prevents accidentally demonstrating a different stale build. Do not kill
  unrelated Node processes. A server restart applies private-file deny rules.
- Stop Vite/listener with Ctrl+C. `docker compose stop` preserves containers and
  named volumes; stopping Mailpit can lose its ephemeral inbox. Ordinary
  `docker compose down` preserves named volumes but removes that inbox.
  Neither is a backup; never use `down -v` for troubleshooting normal data.

Current execution limits and the release recommendation are in
[the release review](public-release.md).

### A paid checkout stops progressing

1. Find the Checkout, PaymentAttempt and Order IDs in the owned resource views or
   local correlation logs. Check the bound PaymentIntent in Stripe Test Mode and
   confirm the amount, currency and received funds before diagnosing fulfillment.
2. Check the Payment outbox result and current Checkout state. For a `PENDING`
   outbox row, restore the failing service and follow the existing retry to the
   next committed state. Inventory commitment, Order payment and Cart consumption
   each use the identities stored in the checkout plan.
3. If delivery is `FAILED` or Checkout is `FULFILLMENT_REQUIRED`, preserve the
   evidence and review which reservations, order and cart operations committed.
   The current project has no supported redrive for those states. Keep the
   existing payment identity and leave the records available for reconciliation.

See [ADR 0007](decisions/0007-reliable-payment-success-fulfillment.md) for the retry
budget and [observability](observability.md) for the delivery metrics.

## Application rollback on the local stack

Compose is single-instance per service: restart/rollback causes downtime; there
is no blue-green or zero-downtime release pipeline. Base images are digest-pinned,
but application `:local` tags are mutable. After verifying the existing version's
health and business checks, retain its exact running images before rebuilding,
using an unused local label:

```powershell
$rollbackLabel = Read-Host 'Unused rollback label (lowercase letters, digits, dots, underscores or hyphens)'
if ($rollbackLabel -notmatch '^[a-z0-9][a-z0-9._-]{0,63}$') { throw 'Invalid rollback label' }
$rollbackFile = Join-Path '.local/rollback' "$rollbackLabel.yaml"
if (Test-Path -LiteralPath $rollbackFile) { throw 'Rollback label already exists' }
New-Item -ItemType Directory -Force .local/rollback | Out-Null
$rollbackServices = @('api-gateway', 'identity-service', 'catalog-service', 'inventory-service', 'cart-service', 'checkout-service', 'order-service', 'payment-service', 'notification-service')
$rollbackLines = @('services:')
foreach ($rollbackService in $rollbackServices) {
    $rollbackContainer = docker compose ps -q $rollbackService
    if ($LASTEXITCODE -ne 0 -or !$rollbackContainer) { throw "Missing running service: $rollbackService" }
    $rollbackImage = docker inspect --format '{{.Image}}' $rollbackContainer
    if ($LASTEXITCODE -ne 0) { throw 'Image inspection failed' }
    $rollbackTag = "commercecore/${rollbackService}:rollback-$rollbackLabel"
    docker image inspect --format '{{.Id}}' $rollbackTag 2>$null | Out-Null
    if ($LASTEXITCODE -eq 0) { throw 'Rollback image tag already exists; choose a new label' }
    docker image tag $rollbackImage $rollbackTag
    if ($LASTEXITCODE -ne 0) { throw 'Image snapshot tag failed' }
    $rollbackLines += "  ${rollbackService}:"
    $rollbackLines += "    image: $rollbackTag"
}
Set-Content -LiteralPath $rollbackFile -Value $rollbackLines -Encoding UTF8
docker compose -f compose.yaml -f $rollbackFile config --quiet
```

Do not reuse rollback tags or prune retained images. Keep the matching committed
source and privately managed configuration/signing identity; an image tag does
not capture `.env`, Compose settings or database contents. This procedure was
syntax-reviewed but could not run while Docker was unavailable.

Before applying a release, stop new checkout traffic during the maintenance
window, inspect existing paid/pending work and take an access-controlled database
backup with a tested restore plan. Do not discard webhook/outbox work to make a
restart look healthy. Validate configuration before recreating only the changed
applications. Health is necessary, but also verify ownership, payment identities
and durable fulfillment afterward.

If the new application fails, first determine which Flyway versions actually
committed in each service. **An older image cannot undo a database migration.**
Use older applications only if their SQL/mappings and service contracts remain
compatible with the current schema/data. PostgreSQL transactional DDL can roll
back a failed migration, not an already committed release. Never edit applied
migrations, run `clean`, delete volumes or blindly `repair` schema history.
For incompatible changes, prefer a reviewed forward-fix migration; a backup
restore requires deliberate reconciliation of newer orders, Stripe payments,
reservations and delivered events. Never erase a paid fact by restoring blindly.

Only after confirming that compatibility and the retained private configuration,
restore the snapshot applications (same `$rollbackFile`/service list as above):

```powershell
docker compose -f compose.yaml -f $rollbackFile config --quiet
docker compose -f compose.yaml -f $rollbackFile up -d --no-build --pull never --wait --wait-timeout 300 $rollbackServices
docker compose ps
```

The override changes application image references only, not PostgreSQL or volumes.
Confirm basic health, public Gateway contracts, outbox progress and owned resource
reads before reopening traffic. Keep exact safe diagnostics if health fails; do
not loop deployments indefinitely. The current change introduces no migration,
but changing images still needs these compatibility checks.

## Notification and local email

Mailpit uses the official `axllent/mailpit:v1.32.0` image pinned to multi-platform
SHA-256 `0790692be935ea4420d085694f7985b1f692ca6a8771ab0e0bd8ba75ac180498`.
Notification sends to `mailpit:1025` without external relay or production credentials.
Open `http://localhost:8025` (override `MAILPIT_HOST_PORT`) to inspect controlled
local mail. Its inbox is bounded to 100 messages and intentionally ephemeral;
durable delivery state lives in PostgreSQL. Mailpit UI has no authentication: keep
the loopback binding and use test recipients. Notification has no host port or
Gateway route. Its DB health does not probe SMTP: provider outages remain durable
retry work, not a reason to mark the running service unhealthy.

For an existing volume provisioned before Notification, privately add the new
`NOTIFICATION_DB_PASSWORD` and distinct `NOTIFICATION_SERVICE_CLIENT_SECRET`
from `.env.example`. Preserve every existing secret. Recreate PostgreSQL so it
receives the additional environment variable and read-only provisioning script,
then add only the missing database/login without deleting old data:

```powershell
docker compose up -d --wait postgres
docker compose exec -T postgres psql --username postgres --dbname postgres --set ON_ERROR_STOP=1 --file /run/commercecore/create-notification-database.sql
docker compose build
docker compose up -d --wait --wait-timeout 300
```

The focused provisioning script is idempotent and does not rotate an existing
login password. Fresh-volume initialization invokes the same script automatically.
Restart Prometheus after changing its mounted target configuration. Notification
needs neither Identity nor Mailpit availability to start; worker retries handle
runtime outages. See [notification recovery and guarantees](notifications.md).
