# Local Docker runtime

This Compose stack runs the nine backend services, PostgreSQL, Prometheus,
Grafana and Mailpit (13 containers). It is local infrastructure, not a production deployment. Use Docker Desktop with Linux
containers (or Docker Engine on Linux), Docker Compose v2.20+ and PowerShell for
the supplied key-generation helper. Java/Maven/OpenSSL on the host are not required
to build the images. Keep Docker CLI on PATH. Allow at least 4 GB of Docker memory;
6 GB or more provides headroom. A cold build requires registry/Maven network access.

## First startup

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
Never configure live keys or commit secrets. Run the Stripe CLI listener on the
host forwarding to `http://localhost:18086/api/v1/payments/stripe/webhook`, with the
SDK-compatible event API version described in ADR 0005. Gateway intentionally does
not route this webhook. Its raw-body signature verification is unchanged.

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
deployment, TLS, mTLS, backups, distributed tracing, brokers and frontend
remain out of scope.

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
