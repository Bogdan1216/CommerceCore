# Local performance characterization and security review

This is a reproducible local characterization, not a production capacity claim,
penetration-test certification or ASVS compliance declaration. Security controls,
PBKDF2 work factor, ownership and transactional invariants stay enabled under load.
No cache, index, connection-pool or JVM tuning was justified by the baseline.

## Run the checks

Use the prerequisites and private configuration in [local runtime](local-runtime.md).
Build images first; do not run Maven, another load generator or the system suite
while measuring. Run from the repository root, with Docker available:

```powershell
.\mvnw.cmd clean verify
docker compose config --quiet
docker compose build
py -B infrastructure/performance/run.py --profile smoke --label final --pause-default-stack
py -B infrastructure/performance/run.py --profile load --label final --pause-default-stack
py -B infrastructure/performance/run.py --profile stress --label final --pause-default-stack
py -B infrastructure/performance/run.py --profile security --label final --pause-default-stack
py -B infrastructure/performance/summarize.py <printed-run-uuid>
py -B infrastructure/system-tests/run.py --pause-default-stack
```

Choose smoke for wiring, load for moderate workloads, stress for the bounded
read exploration plus the same moderate workloads, and security for explicit
negative probes. `baseline` labels must describe measurements made before changes;
renaming a final run does not reconstruct a baseline.

The harness imports the existing system-test lifecycle rather than copying its
database, credentials, SMTP or cleanup infrastructure. It uses the same isolated
Compose project and PID lock. It pauses the normal stack except Mailpit, restores
the original services and cleans only journaled fixture IDs through each database's
own role. It does not remove database volumes or the normal Mailpit inbox.
Ignored results live under `.local/system-tests/<run-uuid>/`; do not commit them.
On a hard-killed run, first remove only containers carrying that exact
`commercecore.performance=<run-uuid>` label, then use the documented system-test
`--cleanup <run-uuid>` recovery. Check the PID before removing a stale lock.

k6 **2.3.0**, pinned to
`sha256:2dd4756ec6e14e62778916e1eb850108e4b499304c02df56760fa0bdb0fba0b8`,
is a real HTTP load generator with percentile and correctness metrics. The actual
image reference is authoritative in `infrastructure/performance/run.py`.
It runs locally, without cloud output, usage reporting or a web dashboard, with
one CPU, 256 MiB, a read-only root, dropped capabilities and no privilege escalation.
Disposable credentials arrive through environment variables, never script files,
command-line values or result bodies. The provider is the isolated deterministic
Stripe-compatible fixture; no external Stripe call or real charge occurs.

## Workload and interpretation

Reference host: Windows 10 build 19045, 16 logical CPUs and about 13.84 GiB usable
RAM. Docker Desktop 29.9.1 has **4 CPUs / 3.83 GiB**, unchanged between runs.
Java is Temurin 21.0.12.1; application containers retain their pinned Jammy images,
512 MiB limit and 50% maximum heap. The generator shares this small VM.

Fixtures are two accounts, one category, 50 products, stock 1,000 and fresh carts.
Startup/readiness and a 30-second read warmup are separate from reported steady
phases. Products use page size 20. Moderate reads use 5 VUs for 30 seconds;
categories use 15 seconds. Direct and Gateway requests are separate sequential
windows. Login uses 2 VUs for 30 seconds with a 200 ms pause; Cart uses 3 VUs,
create/add/change/read and the same pause. Checkout is a short 20-request burst at
2 VUs after one distributed warmup. All use real HTTP, databases and auth.

Stress uses 1/5/10/25/50 VUs, 30 seconds each, with a 50 ms think time. It stops
increasing on errors, observed pool waits or conservative sampled CPU/memory
guards. Reaching 50 VUs does not establish saturation or maximum backend capacity.
A separate 60-second, 5-VU window includes one Catalog restart. The final harness
temporarily holds the removed test endpoint's IP with a tiny labeled container,
forcing a genuine DNS address change; it removes that holder in `finally`.
The baseline restart reused the same IP, so fault-window error rates are not a
controlled before/after comparison. Both windows deliberately include downtime.

The backlog check stops Checkout, submits 21 signed success webhooks through the
real verifier, starts Checkout and waits for natural polling to drain the pipeline.
Every flow must finish with one captured email, paid order, consumed cart and exact
stock conservation (979 on hand, zero reserved). No leases or retry times are forced.
The current one-event-per-five-second worker explains the roughly two-minute drain;
batching requires a throughput requirement and separate concurrency evidence.

Results include request rate, error rate and p50/p95/p99/max; resources include
application CPU, heap, threads, Hikari activity/waits, Docker CPU/memory, PostgreSQL
connections/deadlocks/temp bytes and the actual Catalog page plan. Prometheus's
15-second scrape and the operator sampler can miss short peaks. In particular the
short Checkout burst has too few samples for a CPU attribution or reliable tail
estimate. HTTP pool occupancy and exact per-request SQL counts are not instrumented;
timeouts, end-to-end behavior and existing query-count tests are different evidence.

Baseline run `99fb302dcc9440278c1832a127368992`, started 2026-10-27 11:34:41 UTC, used commit
`b5b2c063fb0b60e9352423f065d1909489671449` before production changes:

| Phase | Requests/s | p50 / p95 / p99 (ms) | HTTP errors |
| --- | ---: | --- | ---: |
| Products via Gateway | 89.11 | 4.76 / 8.99 / 11.94 | 0% |
| Products direct | 93.40 | 2.28 / 4.85 / 7.16 | 0% |
| Categories via Gateway | 91.54 | 3.44 / 6.51 / 10.04 | 0% |
| Categories direct | 94.77 | 1.82 / 2.94 / 4.51 | 0% |
| Login | 5.86 | 133.96 / 169.97 / 202.78 | 0% |
| Cart (four requests per iteration) | 49.32 | 9.18 / 19.55 / 31.53 | 0% |
| Checkout (20 requests) | 13.89 | 135.59 / 191.60 / 215.57 | 0% |

At 50 paced VUs, reads reached 858.61 requests/s with zero errors and p95 16.16 ms.
Sampled Catalog CPU was 0.158 of application CPU capacity, Hikari active at most 3
and pending 0; Gateway was 0.148. Login Identity CPU peaked at 0.192 in the sampled
window. No pool saturation, PostgreSQL deadlocks or temporary spill bytes appeared.
Each database had 11 connections including the operator connection. The 50-row
Catalog page used a sequential scan/sort, 0.183 ms execution; an index is not
justified by that dataset. Baseline backlog drain was 124.55 seconds including
Checkout recovery. Small data and co-location limit all these observations.

Final run `892da936bea9434998b97613d1c9af97`, started 2026-10-27 12:49:14 UTC,
used the Boot 4.1.2 image set, the
same committed base plus the reviewed hardening diff, allocation, dataset, pacing
and k6 script. Raw artifacts record UTC start, source commit/dirty state and harness
SHA-256; the committed base is not misrepresented as the uncommitted final tree.

| Phase | Final requests/s | Final p50 / p95 / p99 (ms) | HTTP errors |
| --- | ---: | --- | ---: |
| Products via Gateway | 88.78 | 4.86 / 8.86 / 13.15 | 0% |
| Products direct | 93.27 | 2.41 / 5.02 / 8.16 | 0% |
| Categories via Gateway | 89.67 | 3.92 / 9.79 / 16.99 | 0% |
| Categories direct | 94.46 | 1.86 / 3.56 / 6.94 | 0% |
| Login | 5.83 | 136.71 / 172.61 / 215.64 | 0% |
| Cart | 48.78 | 10.00 / 20.27 / 36.01 | 0% |
| Checkout (20 requests) | 9.98 | 185.97 / 272.95 / 281.12 | 0% |
| Products via Gateway, 50 VUs | 788.19 | 5.27 / 37.07 / 92.78 | 0% |

There is no claimed performance improvement. Moderate product reads are similar;
category tails and the short Checkout burst are slower. At 50 VUs throughput is
about 8% lower and p95 is higher (37.07 versus 16.16 ms). One short paired run
cannot distinguish hardening/managed-patch cost from VM scheduling, warmup or GC
noise. Repeat with longer independent windows and a dedicated generator before
attributing a cause or tuning; security controls were not weakened to improve a
score. Final sampled Catalog/Gateway CPU fractions were 0.165/0.177, heap about
57.5/43.4 MB and Catalog Hikari active 2/pending 0. No saturation was established.
Login Identity CPU reached 0.199 in coarse samples. Checkout again had no aligned
resource sample. The one-CPU generator sampled 48.55% CPU at baseline stress-50
and 55.83% in the final run; no generator saturation was demonstrated either.
PostgreSQL connections remained 11 per database, deadlocks/temp
bytes zero; the final Catalog plan executed in 0.180 ms.

The final changed-address restart recovered, with 18.91% failed requests in its
intentional-outage window. k6's zero-error threshold exits 99 in this window;
the harness explicitly permits that fault measurement and separately requires
address change and recovery. It does not treat this as a healthy steady workload.
All other measured phases had zero HTTP errors. The 21-event backlog drained in
119.13 seconds, with all business/email/stock invariants passing. Exact cleanup
and normal-stack restoration passed. Final smoke run
`32e64998435a43b89d16867c8c6ff5e7` also passed.

Final security run `e54a0ab0d6ca4e1585f74844159b9ee4` passed **256/256** explicit
controls and cleanup/restoration. The full Maven reactor passed **996 tests** with
zero failures, errors or skips. Raw machine-specific results remain ignored.

The PostgreSQL outage system probe also accepts a Gateway 504: the explicit
30-second response deadline can expire before Hikari's connection wait. A 504 must
be a safe ProblemDetail; the probe still requires failed database health, restored
connectivity and preserved durable state. It does not extend production timeouts
or accept a successful response during the outage.
The complete final system rerun `100f7b8e83ab49c5ac44091aae26fe86` passed all
20 scenarios, exact fixture cleanup and normal-stack restoration. The earlier
attempt exposed the obsolete 500/503-only assertion; it is retained as a failed
run in ignored local evidence rather than represented as a successful suite.

## Security scope and findings

The public inventory is the explicit Gateway auth, Catalog, Cart, Checkout, Order,
Payment-read and JWKS routes. Inventory writes and Catalog writes require ADMIN;
customer workflow resources require the owner even for another ADMIN. Internal
workflow APIs, machine `/oauth2/token`, Notification and sensitive Actuator paths
are absent from Gateway. The direct Payment host binding is loopback-only for
Stripe CLI webhooks and still enforces its own security chain. A public deployment
must restrict that ingress to the intended webhook path and provide TLS.

Verified controller/security-chain inventory (all prefixes below include `/api/v1`):

| Surface | Methods / suffixes | Authority |
| --- | --- | --- |
| `/auth` | POST register, login, refresh, logout; GET me | Credentials/refresh proof; me requires customer JWT |
| `/categories`, `/products` | GET collection and `/{id}`; POST collection; PUT/DELETE `/{id}` | Anonymous reads; ADMIN writes |
| `/inventory-items` | POST collection; GET `/{productId}`; POST `/{productId}/adjustments` | ADMIN |
| `/inventory-reservations` | POST collection; GET `/{id}`; POST `/{id}/release`, `/{id}/commit` | ADMIN |
| `/carts` | POST collection; GET `/{id}`; POST `/{id}/items`; PUT/DELETE `/{id}/items/{productId}` | Customer and owner |
| `/checkouts` | POST collection; GET `/{id}` | Customer and owner; POST idempotency key |
| `/orders` | GET `/{id}`; POST `/{id}/cancel` | Customer and owner |
| `/payments` | GET `/{id}` | Customer and owner |
| `/.well-known/jwks.json` | GET, outside versioned prefix | Public keys only |
| `/payments/stripe/webhook` | POST, direct Payment ingress only | Stripe signature; no Gateway route |

Gateway health/Prometheus are intentionally exposed by its own minimal Actuator
configuration. Internal endpoints and machine scopes are enumerated in
[service security](service-security.md#clients-and-protected-contracts).

Body-bearing public mutations use JSON and explicit DTOs; webhook JSON is verified
as raw bytes. Catalog pages are capped at 100 items, Cart at 100 distinct lines,
and login password input at 128 characters before hashing. Authentication routes
are hash/credential-abuse targets, public reads are traffic-volume targets, and
Checkout is a fan-out/resource target: per-request bounds do not replace admission
control. Checkout receives a Cart ID/idempotency key and obtains authoritative
Catalog prices; clients cannot select downstream URLs, roles, owners or totals.
Downstream service identities and provider signatures are distinct trust boundaries.

The explicit HTTP matrix covers two distinct owners and ADMIN, Cart mutations,
Order cancellation, unknown fields, generic login failures, token purpose,
content types, malformed/deep/oversized/chunked JSON, SQL literals, correlation and
forwarded headers, sensitive caching, internal APIs, Actuator, container flags and
all 56 cross-database login attempts. It records statuses and timings, not bodies
or credentials. This complements Maven JWT/signature, refresh/replay, concurrency,
transaction and outbox tests; it does not replace them.

| Reference / threat | Current control and evidence | Remaining boundary |
| --- | --- | --- |
| ASVS 5.0.0 V2, V4; API4 resource consumption | DTO bounds, strict JSON/content types, bounded pages, 100 distinct Cart lines, 1 MiB actual Gateway body limit including chunked transfer | Edge admission/rate limits and deployment-specific concurrency budgets |
| ASVS V6/V7; Top10 A07 authentication | Existing PBKDF2, generic login failures, rotating refresh tokens and replay tests | MFA, recovery, breached-password policy and retention are separate requirements |
| ASVS V8; Top10 A01; API1/API3/API5 | Owner-specific access and ADMIN/function checks, no writable owner/role/amount fields | Reassess new endpoints individually |
| ASVS V9; Top10 A04/A08 | RS256, issuer/audience/time/role checks; customer tokens must lack service discriminator; machine kind/scope remains separate | Key rotation and issuer availability need deployment operations |
| ASVS V13; Top10 A02/A03 | Non-root/read-only apps, capability drop, no-new-privileges, pinned images, bounded logs, managed security patches | Central retention, image scanning and authenticated advisory access |
| ASVS V16; Top10 A09/A10 | ProblemDetail, no secret/internal errors, correlation; bounded upstream/JWKS/body waits and fail-closed tests | Production alerting and incident response |
| Top10 A05; API7 SSRF | Parameterized persistence, literal SQL payload round trip; upstream URLs come from trusted configuration | No user-controlled URL fetch feature exists |
| Top10 A06; API6/API8/API9/API10 | Transactional inventory/idempotency/outbox system tests, explicit routes, provider signature verification | Business abuse controls and supplier trust remain deployment obligations |

This is an applicability review of the named control families, not every ASVS
requirement. A baseline 227-control probe run found 22 gaps: Gateway/direct-webhook
body bounds, unbounded Cart lines, and missing capability/privilege flags on nine
apps. The added regression tests also exposed signed service-kind tokens accepted
as customers when supplied with forged user-shaped claims; purpose is now explicit.
It requires a trusted issuer signature, not an outsider's unsigned token.

Gateway now bounds body input to 1 MiB and 30 seconds, outgoing connection to
3 seconds and response to 30 seconds. Key retrieval uses 3/10-second connect/read
bounds and a 10-second DNS cache ceiling; unavailable key transport returns safe
503 ProblemDetail, never authenticated fallback. Invalid tokens still return 401.
Servlet JWKS clients retain framework 30-second connect/read defaults and cached
keys. Direct webhook input reads at most 1 MiB plus one sentinel byte before HMAC
verification; both fixed-length and chunked oversize input return 413. Signatures
still cover the original unmodified bytes. No webhook auth or idempotency is bypassed.

The Cart limit rejects only a new 101st distinct line under the existing aggregate
lock, before mutation; existing-line quantity changes still work. Historical carts
are not truncated. No inventory, pricing or workflow semantics were changed.

All nine app containers now have read-only roots, writable 64 MiB `/tmp`, all
capabilities dropped, no privilege escalation and local logs limited to three
10 MiB files. Log rotation bounds storage, not retention time; high read volume
can rotate early fixture logs, so the harness checks privacy both before and after
load. No database/monitoring volume is made read-only and no privileges are added.

Spring's nosniff, frame denial and no-store behavior remain enabled. HSTS is a TLS
deployment concern. CSP is not added to JSON APIs. No cookies authenticate these
bearer APIs, so CSRF is disabled deliberately; a future browser/cookie architecture
must revisit it. CORS is not opened to wildcard origins. Rate limiting is deferred
to a deployment design covering login/register/refresh/Checkout across instances;
no misleading process-local limiter or Redis dependency was added. PBKDF2 was not
weakened. Request limits alone do not make an Internet-facing service DoS-proof.

## Dependency and operational review

Boot **4.1.1 → 4.1.2** is a justified patch: its BOM updates Jackson to
3.1.7/2.21.7 and pgJDBC to 42.7.14, addressing published advisories without manual
transitive overrides. It also manages Security 7.1.2, Tomcat 11.0.27 and Netty
4.2.19.Final. Java 21, Cloud 2025.1.2/Gateway 5.0.2, Stripe 34.0.0, Flyway 12.4.0
and Testcontainers 2.0.5 remain unchanged. Gateway 5.0.2 already fixes
CVE-2026-47825; no demonstrated defect justified the available Cloud patch here.
The pgJDBC issues concern optional authentication/ByteStreamWriter paths not used
by this application; patching is prudent, not evidence of observed exploitation.

Temurin 21.0.13 binaries exist, but matching official pinned Jammy image tags were
not published when checked. Existing official 21.0.12.1 images are retained rather
than inventing digests or changing the distribution. Recheck before deployment.
Existing Mailpit 1.32.0, Prometheus 3.15.1 and Grafana 13.2.4 pins are retained;
Grafana 13.3 is a minor update, not an automatic patch requirement. CI action pins
are current. No new Maven dependency, migration, CI scanner or entitlement is added.
The private repository has no GitHub Code Security entitlement or authenticated
alert access in this session; manual review is not an exhaustive vulnerability scan.

Targeted authenticated probes were preferred to adding ZAP as another always-on
container or noisy required gate in the 4 GiB VM. This leaves a full independent
DAST/penetration assessment for public-release preparation. SMTP is not an exactly
once protocol; bounded retry/exhaustion and current recovery limitations remain
documented in the existing service docs. No Redis, Kafka, tracing or cloud platform
is implied by this milestone.

## Primary references

- [OWASP ASVS 5.0.0](https://github.com/OWASP/ASVS/tree/v5.0.0/5.0/en)
- [OWASP Top 10 2025](https://top10.owasp.org/2025/0x00_2025-Introduction/)
- [OWASP API Security Top 10 2023](https://api-security.owasp.org/editions/2023/en/0x11-t10/)
- [Spring Security response headers](https://docs.spring.io/spring-security/reference/servlet/exploits/headers.html)
- [Spring Security JWT/JWKS](https://docs.spring.io/spring-security/reference/servlet/oauth2/resource-server/jwt.html)
- [Boot Actuator exposure](https://docs.spring.io/spring-boot/reference/actuator/endpoints.html)
- [Boot 4.1.2 release](https://spring.io/blog/2026/10/23/spring-boot-4-1-2-available-now/)
- [Jackson advisory](https://github.com/FasterXML/jackson-core/security/advisories/GHSA-649p-m576-vr99)
- [pgJDBC 42.7.14 security release](https://jdbc.postgresql.org/changelogs/2026-10-07-42.7.14-release/)
- [Gateway CVE-2026-47825](https://spring.io/security/cve-2026-47825/)
- [k6 v2.3.0](https://github.com/grafana/k6/releases/tag/v2.3.0)
- [Official Temurin image manifest](https://github.com/docker-library/official-images/blob/master/library/eclipse-temurin)
