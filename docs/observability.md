# Observability

The local backend provides native Spring Boot ECS JSON console logs, synchronous
HTTP correlation, Actuator health/Prometheus endpoints, and a provisioned
Prometheus/Grafana stack. This is local engineering infrastructure, not a
production monitoring deployment or distributed tracing.

## Run and inspect

Follow [local runtime setup](local-runtime.md), including private `.env` values
and Identity keys. Set a distinct `GRAFANA_ADMIN_PASSWORD` before startup.

```powershell
docker compose config --quiet
docker compose build
docker compose up -d --wait --wait-timeout 300
docker compose ps
```

- Gateway: `http://localhost:8087`.
- Prometheus: `http://localhost:9090`; inspect **Status / Targets**.
- Grafana: `http://localhost:3000`; sign in with the private `.env` admin values.
  Open **CommerceCore / CommerceCore Overview**. Anonymous access/signup are off.

Ports are bound to loopback. The optional host-port variables in `.env.example`
allow local conflicts to be resolved. Prometheus scrapes each application directly
through backend Docker DNS on port 8080 every 15 seconds. It does not use Gateway.
Grafana's provisioned datasource uses `http://prometheus:9090`, UID
`commercecore-prometheus`; the dashboard UID is `commercecore-overview`.
Configuration and dashboard JSON are versioned; runtime databases are not.

Prometheus retains local samples for at most 24 hours, with a 512 MB size cap.
Its named volume preserves this short history across normal restarts. Grafana's
named volume preserves local settings/admin initialization. Changing its initial
admin password environment variable does not rotate an existing database password;
use Grafana's password-management mechanism. These volumes are not backups.

```powershell
docker compose stop grafana prometheus
# Business services continue operating.
docker compose up -d --wait --wait-timeout 300 prometheus grafana
# Stop the entire local stack without deleting named volumes:
docker compose down
```

`down -v` deletes business AND observability volumes. Do not use it casually.
Prometheus/Grafana do not appear in business-service startup dependencies. Their
failure cannot block a business HTTP request; missing metrics are not business
failure. Container budgets are 256 MiB for Prometheus and 384 MiB for Grafana,
in addition to the existing application/database budgets.

## Correlation and logs

The only request-correlation header is `X-Correlation-Id`. Exactly one value
matching `[A-Za-z0-9][A-Za-z0-9._-]{0,63}` is preserved. Missing, duplicated,
oversized or unsafe values are replaced with a generated UUID. The effective ID
is returned in the response and forwarded by Gateway and existing synchronous
Checkout/Payment HTTP clients. Valid inputs are not silently normalized.

Eight Servlet services put `correlationId` in MDC for the filter chain and remove
it in `finally`, including failures. Gateway uses request-local reactive exchange
state and explicit structured log fields, without MDC/ThreadLocal or global hooks.
Request completion logs include the correlation ID and method, excluding Actuator
polling; they do not log URLs, queries, headers or bodies. HTTP status/latency are
available in metrics. Existing Cart bearer forwarding remains unchanged; Catalog
and background fulfillment do not receive customer bearer credentials.

Compose selects Boot's built-in `logging.structured.format.console=ecs` and disables
the startup banner. JSON records include timestamp, level, application/service,
logger and message, plus safe MDC/fluent fields. Non-Docker console defaults remain
unchanged. JVM launcher diagnostics are not application JSON records.

```powershell
$headers = @{ 'X-Correlation-Id' = 'local-investigation-1' }
Invoke-WebRequest http://localhost:8087/api/v1/products -Headers $headers
# Inspect only the relevant services and ID; never dump credentials:
docker compose logs --no-log-prefix api-gateway catalog-service |
    Select-String 'local-investigation-1'
```

Correlation IDs are untrusted operational context, not authentication,
authorization or guaranteed trace identities. Do not put personal identifiers or
secrets in them. They follow synchronous HTTP only. Payment outbox execution does
not persist/recover the originating HTTP correlation ID; its existing event and
checkout identities provide business correlation in structured logs instead.

Passwords, bearer/refresh credentials, Stripe keys/webhook secrets, private keys,
SQL parameters and request/response bodies must not be logged. No DEBUG logging
or new log aggregation service is enabled.

Compose bounds each application's Docker JSON logs to three 10 MB files. This is
a short local diagnostic window, not an audit archive; sustained load can rotate
earlier entries. Preserve only reviewed, redacted diagnostics when needed. The
load harness checks fixture-setup logs before generating high-volume read traffic.

## Metrics and dashboard

All nine applications use Boot-managed `micrometer-registry-prometheus` and a
stable `application` tag from `spring.application.name`. Standard exports cover
HTTP request count/status/duration, JVM heap/nonheap, GC, threads, process CPU and
uptime. Eight database services expose Hikari active/idle/pending connections;
Gateway intentionally has no pool.

`management.metrics.distribution.percentiles-histogram.http.server.requests=true`
enables real aggregable HTTP histogram buckets. This adds bounded per-route/status
bucket series and timer memory; histograms are enabled only for HTTP server timers. The dashboard uses exported
`http_server_requests_seconds_{count,bucket}` meters and a five-minute rate window.
HTTP panels exclude `/actuator.*` polling. p95 uses:

```promql
histogram_quantile(0.95, sum by (application, le) (
  rate(http_server_requests_seconds_bucket{uri!~"/actuator.*"}[5m])
))
```

The eleven panels show scrape availability; request rate; 4xx/5xx response rates;
p95 latency; heap utilization; process CPU; JDBC pool usage; selected committed
Checkout transitions; and Payment outbox attempts/results. Error panels show rates,
not percentages. Rates require two scrapes. Idle services may have no non-operational
HTTP series and no meaningful p95; this is not fabricated as zero latency.
The exact queries live in the committed dashboard JSON.

Custom counters (Prometheus export names):

| Counter | Bounded labels | Meaning |
| --- | --- | --- |
| `commercecore_checkout_transitions_total` | `transition=payment_pending,completed,unplanned_rejected` | Actual committed transitions to PAYMENT_PENDING or COMPLETED, or CREATED to FAILED before a plan exists. The last value is not a count of every checkout failure. |
| `commercecore_payment_outbox_attempts_total` | none beyond application | A committed due-row claim about to attempt delivery; idle dispatch calls do not count. |
| `commercecore_payment_outbox_results_total` | `outcome=delivered,retryable_failure,permanent_failure` | A delivery/failure outcome successfully recorded for the current claim. A stale claim that records nothing does not count. Retryable describes failure classification, even when the attempt limit ends delivery. |

Checkout counters update after transaction commit, not before it; replay/rollback
does not increase them. Outbox retries increase attempts separately; acknowledged
recorded delivery increases delivered once per durable event completion. Metric updates do not replace lease, retry, transaction or idempotency guarantees.
These are process-lifetime telemetry, reset on restart, not durable accounting.
A process crash between database commit and increment can undercount. They are
not a replacement for database audit/recovery state and do not claim exactly-once
metric delivery. Zero outbox counters are expected without payment activity.

Metric labels must remain low-cardinality. No correlation, customer, product,
checkout, payment, event, email, token, raw URL or exception-message labels are
added. IDs belong only in appropriate safe structured log context. HTTP route
labels use Spring's instrumentation rather than custom raw request paths.

## Operational trust boundary and limits

Only `health` and `prometheus` are exposed through Actuator. Operational reads
are available without a customer JWT so internal Prometheus can scrape them;
sensitive endpoints such as `env` remain unexposed and denied. Gateway serves its
own operational endpoints but never proxies downstream Actuator. The existing
Gateway and direct Payment ports also make their own operational reads reachable
to trusted local processes. Other applications/PostgreSQL have no host bindings.

Prometheus has no local authentication and Grafana uses local admin credentials.
The backend bridge is trusted development networking, not production isolation or
service identity. Internal business APIs now require separately scoped service JWTs;
see [service security](service-security.md).
Do not publish these ports on a public interface or treat these settings as a
production deployment/security design.

Tests cover MDC cleanup/concurrency, reactive request isolation, propagation,
existing bearer semantics, operational security and custom-counter commit/retry
semantics. Runtime verification must additionally check all nine scrape targets,
provisioned datasource/dashboard queries and operation while monitoring is stopped.
No real Stripe payment is needed for observability verification.

There is no Loki/log shipping/search, tracing/spans/OTel, alerting, production TLS,
production Grafana identity, cloud monitoring or monitoring backup strategy.

Gateway's local credential limiter exports
`commercecore_gateway_rate_limited_total{operation="login"}`
(operation is one of `login`, `register`, `refresh`, plus the normal application tag). Real
Gateway HTTP tests verify export after a rejected request. No IP, email, subject
or credential is a metric label.
`sum by (operation) (rate(commercecore_gateway_rate_limited_total[5m]))` is a manual diagnostic query,
not an active alert rule. This is process-lifetime telemetry and resets on restart.
See the [nine-gate review](performance-security.md#nine-gate-pre-deployment-review-2026-11-02)
for the difference between current signals and unimplemented alert delivery.

## Notification telemetry

Prometheus now scrapes nine application targets, including `notification-service`.
The overview adds Checkout notification outbox and Notification receipt/delivery
panels. The existing Payment outbox panel and delivery behavior are unchanged.

| Counter | Bounded labels | Meaning |
| --- | --- | --- |
| `commercecore_checkout_notification_outbox_attempts_total` | application only | A committed producer claim about to attempt authenticated HTTP delivery. |
| `commercecore_checkout_notification_outbox_results_total` | outcome=delivered,retryable_failure,permanent_failure | Current claim outcome recorded. Delivered means durable Notification acceptance, not email sent. |
| `commercecore_notifications_accepted_total` | application only | First logical event receipt committed; replay/rollback does not count. |
| `commercecore_notifications_attempts_total` | application only | A committed delivery claim about to resolve contact/send SMTP. |
| `commercecore_notifications_results_total` | outcome=sent,retryable_failure,permanent_failure | Current claim outcome recorded; sent means SMTP acceptance recorded, not final inbox delivery or exactly-once email. |

Counters are process-lifetime telemetry with the same restart/crash-gap limitations
as existing meters. Retryable is a failure classification even when the attempt
budget is exhausted. No email, UUID, token, recipient or body is a metric label.
Worker logs contain event IDs, attempt/outcome and fixed safe diagnostics only;
external exception messages and mail/contact payloads are not logged. SMTP failure
does not turn Notification health DOWN; inspect delivery state/counters for backlog.
