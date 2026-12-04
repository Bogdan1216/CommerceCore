# System end-to-end and resilience gate

This explicit local gate exercises the running CommerceCore services across real
HTTP, OAuth, PostgreSQL, process and SMTP boundaries. It supplements, and does not
replace, the normal `./mvnw clean verify` PostgreSQL/Testcontainers gate. Neither
Compose nor Stripe CLI becomes a requirement of ordinary Maven verification.

## Actual flow and recovery boundaries

```mermaid
flowchart TD
    customer[Customer: access JWT] --> gateway[Gateway]
    gateway --> identity[Identity registration / login / refresh]
    gateway --> cart[Owned Cart]
    gateway --> checkout[Checkout initiation]
    checkout -->|customer bearer: ownership| cart
    checkout -->|authoritative snapshot| catalog[Catalog]
    checkout -->|inventory.internal| inventory[Inventory reservation]
    checkout -->|order.internal| order[Order snapshot]
    checkout -->|payment.internal| payment[Payment initialization]
    payment --> provider[External Stripe boundary]
    provider -->|signed webhook| payment
    payment -->|same local transaction| paymentOutbox[(Payment success outbox)]
    paymentOutbox -->|checkout.internal| fulfillment[Checkout fulfillment]
    fulfillment --> inventory
    fulfillment --> order
    fulfillment --> cart
    fulfillment -->|same local transaction| completed[(COMPLETED + Checkout notification outbox)]
    completed -->|notification.internal| notification[Notification durable ingest]
    notification --> worker[Separately leased delivery]
    worker -->|identity.internal: current email| identity
    worker --> smtp[SMTP / Mailpit]
```

| Remote boundary | Durable source and retry identity | Lost response, outage or restart |
| --- | --- | --- |
| Cart/Catalog planning | Checkout session key/cart/customer, then one immutable plan | Planning reads run outside transactions. The winning persisted plan fixes snapshots and remote UUIDs. |
| Inventory reserve | Checkout line reservation UUID, product and quantity | Same immutable reservation replays; a conflict is explicit. Definitive rejection compensates all planned identities. |
| Order creation | Persisted Checkout order UUID and immutable snapshot/customer | Same identity/content replays; never allocate another order on HTTP retry. |
| Payment initialization | Checkout payment UUID, amount/currency/customer | Payment commits its attempt before Stripe HTTP. The provider idempotency key derives from the attempt UUID. Ambiguous old unlinked intents require reconciliation. |
| Verified payment success | Payment state + processed Stripe event + Payment outbox in one transaction | Stable PaymentAttempt/event identity. Claim commits before HTTP; 60-second lease and token fencing recover crashes. |
| Fulfillment | Monotonic PAYMENT_CONFIRMED, INVENTORY_COMMITTED, ORDER_PAID, COMPLETED | Inventory commit, Order paid and Cart consumption are idempotent stable-ID PUTs. No remote HTTP holds the local state transaction. |
| Completion notification | COMPLETED + immutable event inserted in the same Checkout transaction | Same checkout/event UUID, leased at-least-once HTTP and idempotent durable receiver. |
| Email delivery | Notification PENDING/attempt/due/claim metadata in its own DB | Identity/SMTP run outside the claim transaction. Retry recovers, but external SMTP acknowledgement ambiguity can duplicate a physical email. |

See ADRs 0005–0007, 0011–0012 and [notification contracts](notifications.md) for the
current retry limits, failure classifications and production limitations.

## Prerequisites and deterministic command

- Python **3.11+**, standard library only; no pip, Node, browser driver or new Java dependency.
- Docker/Compose and enough memory for the local backend (at least 4 GB; more gives headroom).
- Existing private `.env` and read-only Identity keypair prepared using
  [local runtime instructions](local-runtime.md). Use distinct literal local
  credentials, not deployment secrets or shell interpolation expressions.
- Keep the PostgreSQL bootstrap shell script in LF format, as enforced by
  `.gitattributes`. A Windows CRLF checkout cannot execute its Linux shebang and
  can leave a newly initialized PostgreSQL volume without the service databases.
  The runner checks this before startup; existing initialized volumes can mask it.
- Build the ordinary production images first:

```powershell
docker compose config --quiet
docker compose build
py infrastructure/system-tests/run.py --pause-default-stack
```

Linux/macOS use `python3` instead of `py`. The same runner builds its two small
test-image targets automatically. `--pause-default-stack` explicitly permits it
to stop the normal `commercecore` services except Mailpit while running, then restore
its previously running services with the original environment. Normal Mailpit stays
running because its ephemeral inbox must not be lost. This bounds memory
and prevents two full stacks competing on a small Docker Desktop. Without this
flag, stop the other normal services yourself before running; preserve normal
Mailpit. No volume deletion occurs.

Restoration uses `compose start --wait` on those existing containers, preserving
their original configuration rather than recreating them with test overrides.

The fixed isolated project is **commercecore-system-resilience**, with its own PostgreSQL,
Prometheus and Grafana volumes/network. It cannot target the normal project's
database volume. Normal app images, private role configuration and read-only
Identity keys are reused; the logical issuer is separately `http://localhost:28087`.
No application receives another service's DB credential or signing private key.

| Test host port, loopback only | Service |
| --- | --- |
| 28087 | Gateway |
| 28086 | Payment webhook ingress |
| 29090 | Prometheus |
| 23000 | Grafana |
| 28025 | Mailpit UI |

There are **14 containers during deterministic testing**: the existing thirteen
plus one narrow external Stripe HTTP protocol fixture. It has no host port. The
fixture's Java classes are compiled against the existing Payment JAR/libraries
using the same pinned Java 21 build image, into a separate test-only JAR/image.
Only that image adds a primary external `StripePaymentGateway` adapter pointing
the official SDK at the fixture. The normal production JAR/image cannot activate
it with a flag. No security, webhook-signature, transaction, domain-service or
business endpoint implementation is substituted.

The fixture models only PaymentIntent creation/retrieval and stable request
identity. The runner emits explicitly synthetic success/failure events signed with
a per-run local signing secret; the real Payment verifier/SDK validates them.
This proves the CommerceCore workflow, **not actual Stripe acceptance or charging**.
The optional mode below uses the original production Stripe adapter instead.

## Scenarios and timing

The deterministic journey deliberately groups recovery steps around one real
customer checkout; additional isolated checkouts cover contention, cached-token
use, database outage and pending restart. It checks:

- registration/login/`me`, refresh rotation/reuse revocation, logout and existing
  access-JWT lifetime; USER/ADMIN ownership concealment and edge denials;
- admin API Catalog/Inventory setup, owned Cart, authoritative Checkout initiation,
  identical Idempotency-Key replay and conflicting request rejection;
- real machine identities on all seven service-to-service paths;
- synchronous correlation through Gateway, Checkout, Cart and Catalog;
- verified success while Checkout is stopped; Payment outbox remains retryable;
- Payment restart retaining pending work, then SIGKILL during an actual claimed
  callback to a paused Checkout. Unpausing lets the accepted request finish after
  the sender has died; lease expiry/replay must not repeat business effects;
- Notification outage and Checkout restart with durable notification outbox work;
- SMTP outage, Notification readiness, Identity outage with cached callers, then
  Notification restart clearing its token cache and failing closed before recovery;
- actual SMTP mail, duplicate signed webhook/event, no duplicate logical effects;
- failed-payment behavior and two customers competing for one available unit;
- recovery of a decline using the same PaymentIntent, delayed distinct webhook
  events, denial of local checkout-order cancellation, and post-snapshot Cart edits
  (removal, re-addition, reductions, additions, restored quantity and unrelated products);
- PostgreSQL outage, safe DB-dependent errors/health, recovery without new schemas;
- whole-stack down/up with SENT and PENDING rows, unchanged delivered attempt
  counts, owned resources accessible after login and eventual pending delivery;
- Prometheus DOWN/UP, retry meters, all eleven Grafana panel queries and log privacy.

Every poll/command has a deadline. A failure reports expected state, last safe
observed state and a controlled scenario name; it never dumps HTTP/provider bodies.
The crash case intentionally respects the **actual 60-second Payment lease**.
Only a fixture's unclaimed `next_attempt_at` is occasionally moved to make retry or
persisted PENDING observable; production lease duration/TTL is never changed.
Budget roughly 10-20 minutes per run on a 4 GB Docker Desktop, depending on image
caches, JVM startup and the deliberate lease/database waits. This is not a
throughput or latency benchmark.

The Gateway caps downstream DNS cache entries at ten seconds. The system crash
scenario reproduced persistent `NoRouteToHost` routing after Compose changed a
restarted service's IP; a healthy target alone did not restore the cached route.
The cap refreshes addresses without retrying business requests or changing security.
The real restart scenarios are the regression coverage for this behavior. See
[Reactor Netty DNS settings](https://github.com/reactor/reactor-netty/blob/main/docs/modules/ROOT/pages/http-client.adoc).

Run the complete command **twice against the same persistent test volumes**.
Each run has a fresh random namespace and cleans its data; volumes intentionally
remain so a second run exercises non-empty infrastructure rather than fresh init.

## Isolation, cleanup and reports

Fixture names use `e2e-<random run UUID>`. Public/admin APIs create users, products,
stock, carts and checkouts. The only admin precondition without a public setup API
is granting ADMIN to the generated admin account through Identity's own DB role.
Assertions/cleanup connect separately with each service's own database credential;
there is no superuser test account or cross-service SQL join.

The ignored `.local/system-tests/<run UUID>/fixtures.json` journals labels/UUIDs
and idempotency keys, **never email/password/token/client secret/webhook payload**.
Before cleanup the three asynchronous writers are stopped. Exact identities are
discovered from this journal, and only their dependent rows are deleted. Checkout
plans remain until all dependent databases have been cleaned and checked. A retry
can then rediscover the reservation IDs if cleanup stops partway through. Mailpit
cleanup submits only matching message IDs, never an empty ID list (which would
delete everything). See the [Mailpit API](https://mailpit.axllent.org/docs/api-v1/).
Normal developer data belongs to a different Compose project and is untouched.

`result.json` contains scenario/result/duration and safe failure diagnostics.
Reports are not committed. On a normal failure or Ctrl-C the runner still attempts
exact cleanup, removes test containers **without `-v`**, and restores the default
stack. Following a hard operator/process kill, first verify the PID in
`.local/system-tests/running.lock` is no longer running, remove that stale lock,
then explicitly clean its journal:

```powershell
py infrastructure/system-tests/run.py --cleanup <32-character-run-UUID>
```

Do not manually truncate databases or reset volumes to make a rerun pass. Preserve
the safe report, inspect the relevant service locally, correct the cause and rerun.
Do not publish expanded `docker compose config`, raw Stripe responses or listener
readiness output: they can contain secrets.

## Optional real Stripe sandbox journey

Normal tests never need internet access or Stripe credentials. For one real sandbox
journey, prepare an authorized **sk_test_** key privately in the process environment
and install/login Stripe CLI. Never use `sk_live_`, live mode or a real card.

```powershell
# Read privately, without a literal key in shell history:
$env:STRIPE_SECRET_KEY = [Net.NetworkCredential]::new('', (Read-Host 'Sandbox key' -AsSecureString)).Password
py infrastructure/system-tests/run.py --stripe --pause-default-stack
Remove-Item Env:STRIPE_SECRET_KEY
```

The separate `commercecore-system-stripe` project runs the **production** Payment
image, without the fixture adapter. The runner privately captures the CLI signing
secret, requires its event API version to match the installed SDK, initiates a
customer Checkout, and verifies the returned PaymentIntent's identity, metadata,
amount and currency. It first confirms with `pm_card_visa_chargeDeclined`, requires
HTTP 402 and a signed failure without fulfillment, then resumes the same Checkout
and confirms the same Intent with `pm_card_visa`. It awaits the real forwarded
signed success through completion and Mailpit. Only owned provider IDs and selected
mode/status/money fields are recorded privately; secrets/full responses are not printed.
Actual provider success and failure events are retrieved and re-signed with that
local listener secret for duplicate/delayed replay verification; no Payment DB state
is edited. This replays already-seen IDs; new-ID reordering and concurrent delivery
are covered separately by SDK/PostgreSQL tests.

Run the runner's HTTP safety and cleanup retry checks offline with this command.

```powershell
py -B -m unittest discover -s infrastructure/system-tests -p 'test_*.py'
```

Consult the [current audit](final-engineering-audit.md) for the real sandbox result.

If no accepted sandbox key/session is available, do not fabricate a provider pass.
Report the deterministic and external results separately. No test key, webhook
secret or external provider is added to normal PR CI. Existing required Maven and
Compose validation gates remain unchanged; this expensive destructive-to-process
local gate is intentionally explicit rather than an automatic PR workflow.

## Limits

No real financial payment, production email deliverability, provider chaos,
arbitrary network partition, sustained load, TLS deployment or production security
certification is demonstrated. SMTP can physically duplicate after ambiguous acceptance
despite one logical command. Failed/exhausted work still needs the documented
manual recovery design; payment-failure cancellation/refunds and reservation expiry
remain unimplemented. The test provider is volatile and is not a Stripe emulator.
The separate [performance/security harness](performance-security.md) now records
bounded workloads and security controls. Frontend, public-release hardening,
conditional brokers/tracing and cloud deployment remain separate work. No new ADR
or business migration is required by this gate.
