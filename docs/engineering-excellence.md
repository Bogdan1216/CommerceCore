# CommerceCore engineering excellence and release review

Verification on 2026-12-04. Earlier findings, counts and interrupted-run evidence
are preserved in the [independent engineering audit](final-engineering-audit.md).
This report assesses the current working tree for a Java backend internship portfolio.

## A. Overall assessment

The Docker recovery and system verification blockers are closed. Two defects
were reproduced and corrected in this pass. The exact cleanup retry preserves
the identities it needs across an interruption. A successful Stripe webhook now
requires evidence of full receipt before it can advance a payment.

CommerceCore demonstrates concrete backend engineering through owned PostgreSQL
data, checkout identity, outbox recovery, concurrency tests and a runnable web UI.
The checks and publication blockers below determine the verdict. The review uses
the supplied engineering references for explicit invariants, responsibility,
readability and developer ownership. The original reference material stays private.

## B. Correctness

| Invariant | Source and evidence |
| --- | --- |
| Only the correct signed sandbox payment advances checkout | `StripeWebhookVerifier`, `StripeIntentReconciler`, `ProcessStripeWebhookService`. Integration tests bind Attempt/Order metadata, amount, currency and Intent identity and exercise rejected signatures/modes. |
| Success represents full receipt | `StripeWebhookVerifier.verify` requires `amount_received` to equal the signed Intent amount before the state update. The existing reconciler verifies that intended amount against the persisted checkout attempt. The two HTTP/PostgreSQL cases returned 200 before the fix and return 409 afterward. They assert unchanged attempt state and an empty ledger. Stripe distinguishes [intended and collected funds](https://docs.stripe.com/api/payment_intents/object). |
| A decline can recover on the same Intent and success is absorbing | `CreateStripePaymentIntentService`, `PaymentAttempt`. PostgreSQL tests cover both delivery orders, duplicate IDs, separate success IDs and contention. |
| Event receipt, successful payment and outbox write are atomic | `ProcessStripeWebhookService`, `PaymentOutboxStore`. An injected constraint failure rolls back the three writes and the same event succeeds on retry. |
| Checkout-linked orders cannot be locally cancelled | `Order.cancel`, `InternalOrderIntegrationTests`. The guard is inside the domain operation under the existing lock, including the race with a paid acknowledgement. Owner tests cover customer access separately. |
| Only unchanged purchased lines can be consumed | `CartItem`, `Cart.consumePurchasedQuantity`, `ConsumeCheckoutCartService`, `CheckoutStore`. Revision tests cover removal, re-addition, increase, reduction, restoring a quantity, concurrent edits, legacy plans and idempotent replay. |
| Stock cannot be sold twice | `EnsureReservationService`, PostgreSQL item and reservation locks, quantity constraints and durable reservation IDs. Competing customers and duplicate operations have integration scenarios. |
| Fulfillment resumes after a lost response | `FulfillCheckoutService` resumes Inventory commit, Order paid and Cart consumption from the persisted state. Every destination sees the original identities. Actual progress is reported in E. |

## C. Architecture

The nine Java 21 / Spring Boot applications have eight business databases and one
Gateway without a database. React/TypeScript handles UI and Stripe Elements.
Flyway owns schema changes. Customer and machine identities use separate validation
and scopes. Checkout persists its plan before downstream writes. Outbox claims
commit before HTTP, and each service commits its own state. The additional
operational cost of starting nine applications is visible in the system gate.

## D. Clean Code

Domain verbs such as `recordVerifiedStripeSuccess` and `consumePurchasedQuantity`
describe state transitions. Controllers validate transport, application services
coordinate and persistence classes own local writes. Interfaces are useful where
they isolate Stripe and SMTP. Repeated security/outbox patterns across independently
deployed services merit a consistent review, without sharing domain models.
The cleanup runner has a single ordered operator workflow. This change retains the
order and test meaning without adding a retry framework. Some existing integration
helpers construct Java 21 HTTP clients per request and leave resource lifetime implicit.

## E. Testing

Docker Desktop and its WSL2 distribution appeared active while Engine requests
timed out. The normal Desktop restart reported a deadline while stopping. A new
Desktop session then answered both probes and reported Linux Engine 29.9.1.
Windows system records show the earlier sleep at 04:00:43 and wake at 10:50:36
(Bucharest). The earlier full-run error was a bounded operator command timeout
during the whole-stack restart. Cleanup then failed with an operator command
error. This establishes the interruption and engine failure. The evidence does
not identify the exact daemon mechanism or prove that sleep caused every failure.

Cleanup of `2dd689007d334a34a48168375edcfff7` exited zero. The original safe
25-pass/two-fail result stays archived separately from the cleanup-only result.
The journal resolved four run-owned account labels, 12 checkout keys, nine
category slugs and nine SKUs in the isolated Compose project. The run checked
the Checkout, Identity, Catalog, Inventory, Cart, Order, Payment and Notification
databases and set `cleanupCompleted=true`. No lock remained. The separate offline
regression reproduced interrupted cleanup reporting success while retaining an
owned reservation. After changing deletion order, the test verified removal of
the owned reservation and its fence and preservation of both unrelated rows.

| Recovery run | Passed | Failed | Cleanup journal |
| --- | ---: | ---: | --- |
| Earlier interrupted run | 25 | 2 | Initially incomplete. Monitoring did not execute. |
| Cleanup only, `2dd689007d334a34a48168375edcfff7` | 1 | 0 | Complete |
| First recovery run, `ecec8775711d4131a8555b2833af116a` | 28 | 0 | Complete |
| Second recovery run, `0c4f39d0c1224557aec8c35b4d06b0c7` | 28 | 0 | Complete |
| Actual Stripe sandbox, `ef397ecbe9e948ada349446ca5d237c1` | 7 | 0 | Complete |
| Final images after the receipt fix, `817f616c2fb64de8aea5a24e2701d80e` | 28 | 0 | Complete |

The two recovery runs used the same retained volumes. Whole-stack restart and
monitoring passed in both. The receipt change was subsequently tested against
PostgreSQL and packaged in all nine candidate images. The final images passed
the whole suite again, including restart, restored monitoring and exact cleanup.

| Focused check | Observed result |
| --- | --- |
| Cleanup fault injection, before | One assertion failed after the interrupted retry reported success and retained a run-owned reservation. |
| Offline system runner tests, after | Five passed. |
| Full-funds receipt integration cases, before | Two ran and both failed with HTTP 200 in place of HTTP 409. Zero errors or skips. |
| Focused Payment suite, after | 63 passed with zero failures, errors or skips. Includes the two new cases and Payment outbox regression tests. |
| Docker Compose example configuration and candidate image builds | Validation passed. Nine images built. |
| `.\mvnw.cmd --batch-mode --no-transfer-progress clean verify` in the candidate clone | Build successful. 1,153 tests passed, with zero failures, errors or skips. |
| `.\mvnw.cmd --offline --batch-mode --no-transfer-progress -pl services/catalog-service '-Dtest=ShoppingAssistantBrowserE2E' test` | One failure in the nested `.local` clone. The same command in the normal workspace passed one case with zero failures, errors or skips. |

### Actual Stripe sandbox

Sandbox run `ef397ecbe9e948ada349446ca5d237c1` used the production Payment adapter,
the authorized existing test-mode key and a Stripe CLI listener with the exact
SDK event version. The provider confirmed a test-mode Intent for 1,234 minor
units in RON. It returned the expected card decline and delivered a signed failure.
Payment became FAILED, Checkout remained PAYMENT_PENDING, and Order remained CREATED.
The same checkout key reused the same Intent, which then collected the full
amount. The signed success led to a paid Order, committed stock, Cart consumption,
completed Checkout and a single logical notification. Replays of the provider's
already-seen success and failure payloads were signed locally for the original
listener and preserved the result. Those replay deliveries are separate from
actual provider webhook delivery. Monitoring, log privacy and exact local fixture
cleanup passed. Stripe's synthetic objects remain in the test account.

The regular Chromium run used the actual Gateway and databases and simulated the
external payment provider. Nine required browser scenarios passed and the optional
Stripe case in that invocation was explicitly unexecuted. The stock scenario
covered rejection and recovery. The deterministic system runs covered actual
concurrent reservations. Monitoring and browser fixture cleanup also passed.

The first actual Stripe Elements run failed while waiting for verified fulfillment
in headless Chromium, after reaching the confirmation step. Cleanup completed. The run-owned
PaymentIntent was retrieved privately from Stripe after cleanup. It remained
`requires_payment_method` with zero funds received, no attached payment method and
no charge. The browser contacted hCaptcha origins. Contact with those origins alone
cannot identify the cause of the stalled confirmation. The successful server-side
sandbox result remains separate from this browser failure.

The documented visible rerun, `py -B infrastructure/system-tests/browser.py
--stripe --headed --repeat 2`, exceeded the harness timeout and exited one.
Exact fixture cleanup passed. The visible run did not establish a browser
purchase result. Treat both browser attempts as failed verification.

### Principal commands

PowerShell at the repository root, with the noted clone and frontend directories.

```powershell
docker info --format '{{.ServerVersion}}/{{.OSType}}'
docker ps --quiet
docker desktop status
wsl.exe --list --verbose
docker desktop restart --timeout 90
py -B infrastructure/system-tests/run.py --cleanup 2dd689007d334a34a48168375edcfff7
py -B infrastructure/system-tests/run.py --pause-default-stack
py -B -m unittest discover -s infrastructure/system-tests -p test_cleanup.py
py -B -m unittest discover -s infrastructure/system-tests -p 'test_*.py'
.\mvnw.cmd --offline --batch-mode --no-transfer-progress -pl services/payment-service '-Dtest=StripePaymentIntegrationTests#shouldRequireTheFullReceivedAmountOnSuccessfulEvents' test
.\mvnw.cmd --offline --batch-mode --no-transfer-progress -pl services/payment-service '-Dtest=StripePaymentIntegrationTests,PaymentOutboxIntegrationTests,StripeSdkPaymentGatewayTests,StripeSettingsTests' test
# In the local release snapshot
docker compose --env-file .env.example config --quiet
docker compose --env-file .env.example --parallel 1 build
# Root with its private configuration
py -B infrastructure/system-tests/run.py --stripe --pause-default-stack
py -B infrastructure/system-tests/browser.py
py -B infrastructure/system-tests/browser.py --stripe
```

An ignored wrapper loaded the authorized existing `sk_test_` key into the process
before invoking the sandbox CLI command. The source/history scan and provider read
ran with output restricted to counts, paths and safe diagnostic fields. Resolved
Maven public coordinates were queried via OSV, and `npm.cmd audit --json` ran in
the frontend. Raw provider bodies, keys and screenshots stayed private.

## F. Security

The current scope includes working-tree tracked/nonignored candidate files and
1,156 blobs across 112 locally reachable commits. Private values were compared in memory. Zero
of 17 configured values matched current files, reachable history or the inspected
frontend bundle. The scan found four current pattern candidates in synthetic tests
and no tracked private/build artifacts. Four distinct historical author/committer
emails include one outside GitHub noreply domains. The email values stay private.
The scan does not cover every unknown credential, unreachable object or remote.

`npm audit --json` reported zero vulnerabilities. The OSV query found no matches
in 219 public Maven coordinates from the resolved inventory. The dependency
versions did not change in this pass. Those queries do not cover container OS/JDK
advisories. No configured container scanner was available.

The earlier audit reports an external disclosure of an old local webhook
credential. A clean Git scan and a newly created listener do not establish
retirement of that earlier value.

The Gateway applies issuer, audience, required timestamps and role/subject shape
checks. Services independently protect customer ownership and distinguish scoped
machine access. Payment verifies raw bounded request signatures and explicit
sandbox mode. Reconciliation errors expose a fixed ProblemDetail, without provider
payloads, credentials or SQL. Local deployment security still requires operator
care with signing keys, full Compose output and private logs.

## G. Reliability

PostgreSQL locking protects reservation and webhook races. Stable identities support
retries after acknowledgement loss. Outbox leases and token checks protect worker
ownership while idempotent receivers handle repeated effects. A committed payment
can still require operator reconciliation if downstream delivery exhausts retries
or hits a permanent conflict. The runtime guide now explains how to identify that
state and verify what committed. It provides no automatic redrive or refund workflow.

## H. Reproducibility

A local clone started at `daad26237f902b96d12f4bf101eb3690981380fe`. The candidate
source overlay copied and verified 530 tracked or nonignored files by SHA-256.
It started without private `.env`, frontend `node_modules` or service `target`
directories. GitHub hosting and package-cache cold starts are separate checks.
Compose validation used `.env.example` in the clone. All nine application images
built, with optional upstream metadata HTTP 401 warnings during Maven packaging.
These builds relied on the available Docker/Maven caches and resolved their required
dependencies. The full runtime tests used the configured isolated projects on the
host so they could exercise retained volumes and safely use existing sandbox keys.

## I. Documentation

Frontend verification used `npm.cmd ci`, `npm.cmd run typecheck`,
`npm.cmd run typecheck:e2e`, `npm.cmd run format:check`, `npm.cmd run test`,
`npm.cmd run test:security`, `npm.cmd run build`, and
`npm.cmd run test:browser -- --project=chromium-desktop`. Install, types,
formatting and build passed in the clone. Putting the clone under `.local` was
an audit setup error. Vite deliberately denies this directory. The first
Vitest invocations failed before collecting tests and Chromium also failed.
From a clean temporary copy outside `.local`, 63 component/unit tests, 34
security subset tests, the artifact sentinel and 31 controlled Chromium cases
passed. The corrected browser run followed removal of the earlier audit's
orphaned Vite listener on port 5174.

README explains the stack, service responsibilities, setup, test mode and current
limits. It now links directly to the live demo and source walkthrough. The runtime
guide documents paid-checkout triage. ADR 0007 now points to the applicable machine
authorization decision. No reuse license was selected for the owner.

## J. Changes in this pass

| File | Change and verification |
| --- | --- |
| `infrastructure/system-tests/run.py` | Verify dependent fixture cleanup before deleting Checkout plans and remove plans in one local transaction. Check cancellation fences in the Inventory cleanup assertion. |
| `infrastructure/system-tests/test_cleanup.py` | Reproduce an Inventory interruption using the SQL in SQLite. Two owned cleanup targets are removed on retry, and two unrelated targets stay present. |
| `services/payment-service/src/main/java/com/commercecore/payment/infrastructure/stripe/StripeWebhookVerifier.java` | Reject a successful signed event if its received amount is absent or differs from its intended amount. |
| `services/payment-service/src/test/java/com/commercecore/payment/StripePaymentIntegrationTests.java` | Two HTTP/PostgreSQL cases show the rejection and assert unchanged state and an empty event ledger. |
| `services/payment-service/src/test/java/com/commercecore/payment/StripeTestEvents.java` | Include received funds in the fixture, matching the successful or declined event. |
| `.github/workflows/ci.yml`, `docs/ci.md`, `docs/system-testing.md` | Add the offline cleanup regression to the existing runner check and explain the cleanup order. |
| `README.md`, `docs/demo.md` | Link the current release evidence and the walkthrough. |
| `docs/decisions/0007-reliable-payment-success-fulfillment.md`, `docs/decisions/0013-payment-order-and-cart-recovery.md`, `docs/local-runtime.md` | Align authorization and receipt validation with the implementation and document paid checkout diagnosis. |
| `docs/public-release.md`, `docs/engineering-excellence.md` | Link the new evidence while preserving the previous audit. |

The earlier working-tree fixes and dependency changes were retained. This pass
adds no application dependency or database migration. The audit logs and local clone
are ignored. Suggested Conventional Commit message.

```text
fix: verify Stripe receipts and resume fixture cleanup
```

## K. Remaining technical debt

| Severity and scope | Location | Action |
| --- | --- | --- |
| MEDIUM, publication verification | Historical sandbox webhook secret, [original disclosure record](public-release.md) | Verify the prior endpoint or secret has retired. See [Stripe's endpoint rotation guidance](https://docs.stripe.com/webhooks#roll-endpoint-secrets). |
| MEDIUM, live-operation debt | `PaymentOutboxStore.java:71` and `FulfillCheckoutService.java:39` | Design operator redrive after reconciliation if unattended commerce becomes a goal. Retry exhaustion and permanent conflicts can leave confirmed money with incomplete fulfillment. |
| MEDIUM, payment setup and availability | `CheckoutPlanner.java:57` and `InitiateCheckoutService.java:87` | A four-decimal Catalog price can produce a total that the provider cannot represent or accept. The conversion rejects inexact amounts. Agree on a pricing policy and how reserved stock recovers before deploying an active store. |
| MEDIUM, deployment debt | `InitiateCheckoutService.java:73` and the reservation lifecycle in [architecture](architecture.md#inventory-service) | Reservation expiry and coordinated payment cancellation/refunds need an explicit design for a real deployment. |
| LOW, test maintainability | `InternalOrderIntegrationTests.java:239`, `PaymentOutboxIntegrationTests.java:327` | Make Java 21 HTTP client lifetime explicit when revisiting helper code. |
| LOW, release decisions | Git metadata and absent application LICENSE | Choose reuse terms and accept or separately address historical email visibility. |

## L. Engineering scores

| Category | Score | Evidence and remaining limit |
| --- | ---: | --- |
| Functional correctness | 8.5 | Full-funds validation, state/replay tests and successful sandbox fulfillment. Real browser confirmation remains unresolved. |
| Architecture | 8 | Owned data and explicit transaction boundaries. Nine processes have a real operational cost. |
| Clean Code | 8 | Named domain transitions and focused corrections. Some test helpers obscure resource ownership. |
| SOLID and maintainability | 8 | Cohesive services and useful provider seams. Repeated infrastructure patterns require coordinated maintenance. |
| Testing | 8.5 | Reproduced defects, PostgreSQL and full system evidence. Real Stripe Elements remains unverified. |
| Security | 7.5 | Signed test-mode boundary and scoped authorization. Historical secret retirement and container advisories remain unverified. |
| Reliability and recovery | 8 | Restarts, lease recovery and idempotent fulfillment verified. Exhausted work lacks a supported redrive. |
| Reproducibility | 8 | Source-matched clone and nine successful image builds. Hosted CI and a completely uncached setup remain unverified. |
| Documentation | 8.5 | Clear setup, ADRs and paid-checkout triage. The external browser path needs new reproducible evidence. |
| GitHub portfolio presentation | 8 | Strong demonstrable workflows and a guided demo. Remaining release checks require a documented result. |
| **Overall** | **8.1** | Mean of the ten assessments, rounded to one decimal. |

## M. Final verdict

**NOT READY FOR PUBLIC RELEASE**

Restore reproducible payment confirmation in the documented visible Stripe
Elements run and confirm retirement of the previously disclosed webhook signing
secret. The API sandbox purchase and system gate passed. Verify the browser
confirmation reaches Stripe before modifying checkout logic. If the provider
shows an interactive challenge, use the normal visible flow. Reconcile test
attempts before retrying and keep both earlier failures in the evidence.

This verdict assesses publication as a portfolio. Live operation would also
require a supported recovery process and deployment controls.
