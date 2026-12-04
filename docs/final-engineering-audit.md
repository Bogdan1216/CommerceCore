# Final engineering audit and public release review

Audit started 2026-12-03; final verification 2026-12-04. This review treats earlier
reports as historical evidence. It assesses source publication as a student
portfolio, separately from operating a live store. No commit, staging, push,
history rewrite, account configuration change or publication was authorized or performed.

## A. Executive summary

The repository is **not ready for publication under the requested acceptance
criteria**. The final clean Maven build passed 1,151 tests with no failures, errors
or skips; frontend gates and all nine Docker image builds passed. The system run
recorded 25 passing scenarios and two failures after a host sleep/resume
interruption. Docker subsequently returned HTTP 500 or timed out, including in the
owner's terminal. Fixture cleanup failed, and remaining system/browser/real Stripe
gates could not run. These are incomplete mandatory verification gates, not a
demonstrated application defect or a passing release.

Independent review found an integer-overflow validation defect and missing backend
enforcement of the documented Stripe test-only boundary. Both have failing-before/
passing-after regressions and focused corrections. Earlier payment, cancellation
and cart remediation was independently exercised, including targeted mutations.

The substantial engineering work is durable remote identities, PostgreSQL locking,
authorization at service boundaries and idempotent forward fulfillment. The main
limitations are bounded recovery without operator redrive, no reservation expiry
or coordinated refunds/cancellation, incomplete external-provider verification,
and publication decisions about credentials, privacy and licensing.

## B. Repository baseline and change inventory

- Branch: `main`; HEAD: `daad26237f902b96d12f4bf101eb3690981380fe`.
- Initial working tree: 43 modified tracked paths, five untracked paths, no staged
  paths and no deletions: **48** pending paths, independently counted.
- 521 tracked files. The inventory includes nine Maven applications, 275 production
  Java files and 75 existing service test files, plus operator fixtures/frontend.
- Java 21 / Boot 4.1.2; Maven Wrapper 3.10.0; PostgreSQL 17 / Flyway;
  React 19 / strict TypeScript / Vite; Vitest and Playwright; Docker Compose.
- Host: Temurin 21.0.12.1, Node 24.15.0, npm 11.12.1, Docker 29.9.1,
  Stripe CLI 1.55.1. Docker has four CPUs and about 3.8 GiB available.
- Eight business databases and a database-free Gateway; explicit HTTP contracts,
  service-owned local outboxes, no Kafka/Redis/shared domain module.
- Read README, architecture, all 13 ADRs, runtime/security/test guides, current
  remediation diffs and critical source/test paths. Repository-wide scans supplement
  manual review; this is not formal verification of every possible execution.

The initial 48 paths have this non-overlapping classification:

| Group | Paths | Scope |
| --- | ---: | --- |
| Payment | 4 | Verified outcomes, same-Intent resumption, signed-event regressions |
| Order | 3 | Checkout cancellation guard and API/concurrency coverage |
| Cart | 11 | Revisions, consumption ledger, API, migration and regressions |
| Checkout | 12 | Snapshot persistence/transport, declined-response adapter, fixtures |
| Frontend | 2 | Checkout UI and component regression |
| Dependencies | 3 | Gateway provider management and frontend package/lock changes |
| Documentation | 9 | Contracts, ADRs, README and prior release evidence |
| Other | 4 | Three Catalog price paths and system-test runner |

Tests are a cross-cutting view: 15 initial pending paths contain tests, not an
additional 15 paths. Security spans Payment validation, cancellation/ownership
and the dependency patches. No unrelated user changes were discarded. The
[earlier manifest](public-release.md#exact-change-manifest) preserves the exact
initial path list; the audit-specific delta is in section I.

## C. Clean Code review

Owner-provided engineering references were examined locally, including the requested
Clean Code chapter topics and relevant AI/code-quality presentation sections.
The PDFs, extracts and rendered pages remain ignored and are not redistributed.
No external document instruction was treated as authorization to change the project.

| Area | Assessment and concrete evidence |
| --- | --- |
| Naming / lifecycle | `recordVerifiedStripeSuccess`, `confirmPayment`, `consumePurchasedQuantity` express business effects. FAILED means declined confirmation in Stripe reconciliation, not immutable terminal truth. ADR 0013 explains that distinction. |
| Functions / cohesion | Initiation, fulfillment, planning, persistence and delivery are separate classes. The larger `CheckoutStore` remains a coherent service-owned SQL/state boundary; no size-only split is justified. |
| SRP / boundaries | Controllers map HTTP/DTOs; application services orchestrate; entities protect quantities/states. Provider HTTP runs outside local business transactions. |
| OCP / LSP / ISP | Explicit finite workflow states are preferable to speculative step strategies. Little application inheritance exists; framework extension points preserve their contracts. `StripePaymentGateway` and `EmailSender` isolate concrete external boundaries. |
| DIP | External adapters are replaceable at meaningful seams. Application services also depend directly on service-local persistence, an intentional pragmatic choice rather than strict hexagonal architecture. |
| DRY | Similar JWT/outbox code exists in independent services. Moving domain data or all queues into a common module would add deployment coupling. No shared framework is introduced solely to remove similar lines. |
| KISS / YAGNI | Revision metadata solves provenance without a unit ledger. No broker, generic saga, retry framework, factory hierarchy or speculative interface was added. |
| Encapsulation / Java | Records represent DTOs/snapshots; JPA entities retain behavior and protected hydration constructors. Monetary calculations use BigDecimal. No production field injection, wildcard imports or catch-Throwable pattern was found by scans. Constructor `@Autowired` is valid. |
| Errors / resources | Specific transport/domain exceptions preserve causes. Expected error bodies are fixed ProblemDetail contracts. Frontend unknown write outcomes are not blindly retried. Some older integration-test HTTP helpers do not explicitly close Java 21 HttpClient instances; see findings. |
| Comments / formatting | Lock ordering, crash windows, transaction rejection and legacy NULL revisions warrant explanation. Frontend Prettier is configured; Java formatter/lint plugins are not. No cosmetic mass rewrite was performed. |
| Test quality | Tests assert payment/outbox/ledger state, unchanged timestamps, actual PG lock contention, cart contents and replay behavior. Three narrowly targeted mutations were detected; this is not a repository-wide mutation score. |

Modern practice takes precedence over mechanical book rules: use try-with-resources
rather than manual close templates; retain protected JPA constructors; allow multiple
assertions proving an atomic business outcome; use records for immutable data without
forcing seven-field snapshots through an unnecessary builder; use PostgreSQL locks
for multi-instance invariants rather than assuming JVM synchronization is sufficient.

### Significant findings

Exact line references below describe the final source; explanations retain pre-fix behavior.

| ID / severity | Location / method | Problem, consequence and recommendation | Behavior / risk / action |
| --- | --- | --- | --- |
| BUDGET-01 / MEDIUM validation | `services/catalog-service/src/main/java/com/commercecore/catalog/application/ShoppingConversation.java:45`, `Filters.invalidAmount` | Precision minus scale used int arithmetic. `1e2147483647` overflowed and passed the intended range guard for either budget bound. Promote before subtraction (fail-fast boundary validation). An externally exploitable memory-exhaustion path was not demonstrated. | Rejects an invalid domain input; low regression risk; fixed with two red-before cases. |
| STRIPE-01 / MEDIUM safety | `services/payment-service/src/main/java/com/commercecore/payment/infrastructure/stripe/StripeSettings.java:18`; `StripeWebhookVerifier.java:35` | Any nonblank API key and a signed live/unspecified-mode event were accepted despite the documented test-only project. Enforce test server-key prefixes and explicit false livemode after signature verification (fail-closed configuration/trust boundaries). | Intentionally rejects live/malformed configuration and non-test envelopes; low scoped risk; fixed. Synthetic fixtures now explicitly describe test mode. |
| OPS-01 / MEDIUM portfolio; HIGH for unattended live commerce | `services/payment-service/src/main/java/com/commercecore/payment/infrastructure/persistence/PaymentOutboxStore.java:36` and `:71`; `FulfillCheckoutService.fulfill` | Ten attempts or a permanent conflict can leave SUCCEEDED money with unfinished fulfillment. No automatic redrive/refund exists. Preserve evidence and define operator reconciliation before live use. | Existing documented limitation; no broad recovery architecture added. |
| QUALITY-01 / LOW | `services/order-service/src/test/java/com/commercecore/order/InternalOrderIntegrationTests.java:239`; `services/payment-service/src/test/java/com/commercecore/payment/PaymentOutboxIntegrationTests.java:327` | Per-request HttpClient instances lack explicit close in older helpers, obscuring test resource ownership. Use try-with-resources when revisiting those helpers (explicit resource ownership). | Test-only maintainability/resource risk; not rewritten across suites in this audit. |
| DOC-01 / LOW | `docs/architecture.md:556`; `docs/decisions/0006-checkout-initiation.md:5` | Historical language said all post-initialization payment-failure recovery was deferred, conflicting with same-Intent decline retry. Clarify coordinated cancellation versus decline retry and point to superseding ADRs (truthful documentation). | Documentation only; fixed. |
| QUALITY-02 / LOW | `services/cart-service/src/main/resources/application.yml:14` and the other JPA service configurations | Flyway is authoritative but Hibernate does not validate mappings at startup. Consider `validate` with focused compatibility tests (fail-fast startup); no schema mismatch was demonstrated. | Recommendation only; no blanket configuration change. |

## D. Business logic and regression review

### Payment

The path is raw bounded request bytes -> official SDK signature/version parsing ->
explicit test-mode envelope -> immutable identity/money reconciliation -> attempt
row lock -> event ledger -> monotonic verified outcome and unique success outbox.
Only a verified success can recover a decline; delayed failure cannot downgrade
SUCCEEDED. New event IDs are durably recorded without repeating business effects.
Reused IDs with conflicting associations/type are rejected. A bound Intent is
retrieved on retry; an old ambiguous unlinked attempt requires reconciliation.

Direct evidence includes both failure/success delivery orders, duplicate and
separate success IDs, wrong amount/currency/order/Intent, missing/bad signatures,
actual PostgreSQL contention and simultaneous conflicting deliveries. Fault
injection rejects ledger/outbox writes and proves rollback. The strengthened
outbox regression removes the fault, retries the same event, then repeats the
successful delivery and checks one durable event/outbox.

These semantics agree with current [Stripe lifecycle documentation](https://docs.stripe.com/payments/paymentintents/lifecycle)
and [duplicate/order guidance](https://docs.stripe.com/webhooks). A decline can be
retried; delivery order is not reliable. The attempt-derived provider key is not
unlimited deduplication: [Stripe may prune keys after 24 hours](https://docs.stripe.com/api/idempotent_requests).

### Order and authorization

`Order.cancel` rejects a checkout association before mutation. The owned application
lookup and Order row lock remain. Standalone CREATED cancellation still works;
paid acknowledgement is idempotent; historical CANCELLED rows are not silently
converted to paid. Direct and contended HTTP tests establish rejection leaves
state intact and a legitimate payment can still make the order PAID. Foreign-owner
and insufficient-role cases are checked through actual security chains.

### Cart provenance

Checkout fixes product, purchased quantity and line revision in its durable plan.
Every quantity edit, including a no-op/restoration, changes the live revision;
remove/re-add creates another. Revisions are UUIDs compared within the cart/product
identity, not authorization tokens or a globally indexed revision lookup. Random
UUID collision resistance is used; there is no claimed global DB UNIQUE constraint
on revisions. Live migration backfill uses already-unique line IDs.

Only matching unchanged lines are consumed. Edited/missing/re-added lines are
preserved, and an unchanged impossible quantity conflicts atomically. Legacy NULL
snapshots preserve current contents while recording consumption. Replays compare
cart/product/quantity/revision and return before touching later contents. Parent
row locking serializes public edits with consumption. The concurrent addition test
permits precisely the two documented serial outcomes, not arbitrary quantities.

Retaining edited lines can retain purchased quantities. This is the explicit
conservative policy, disclosed in the completion UI and ADR 0013. It prevents
unsafe removal; starting a separate checkout is a separate purchase decision.

### Checkout, Inventory and outboxes

The immutable plan precedes remote mutations. Reservation UUID/product/quantity
checks, cancellation fences for delayed absent reservations and ordered row locks
prevent duplicate effects and overselling. Definitive stock rejection compensates
planned identities; ambiguous HTTP errors preserve resumable progress.

Verified success advances PAYMENT_CONFIRMED -> INVENTORY_COMMITTED -> ORDER_PAID
-> COMPLETED. Local status commits precede the next remote call; no distributed
transaction or mutable Cart/Catalog reread is used. Notification publication commits
with completion. Claims use SKIP LOCKED, leases and token-fenced acknowledgements;
remote HTTP/SMTP runs outside the claim transaction. External acknowledgement loss
can redeliver, so receiver identities must remain idempotent. SMTP can duplicate
physical email despite one logical notification.

Automated recovery covers temporary failures and expired claims within the retry
budget. Exhaustion, deterministic conflicts, unresolved compensation, old ambiguous
provider creation and historical contradictory data require manual intervention.
Reservation expiry, refunds and coordinated cancellation are absent. Provider
acceptance/minimum limits remain external: a Catalog-valid four-decimal price does
not guarantee a Stripe-payable total; the converter rejects inexact charge units
instead of rounding. Unsupported/provider-rejected pricing can leave initiation
awaiting operator correction, not an automatically compensated paid workflow.

### Mutation and fault evidence

| Temporary mutation | Tests | Observed outcome |
| --- | ---: | --- |
| Use strict local success transition for Stripe webhooks | 2 | 2 assertion failures |
| Remove Cart revision comparison | 5 | 4 assertion failures; missing-item case still passed |
| Remove checkout-associated cancellation guard | 1 | 1 assertion failure |

All three targeted mutants were detected. Each file was restored byte-for-byte;
SHA-256 matched the initial working-tree copy. Mutant failures are expected negative
experiments, not passing application tests. New fixes were also tested before:
Budget 2/2 failed; test-mode selection 15 cases had 10 failures and five passes.
After correction, the 32-case assistant selection and 61-case Payment selection passed.

## E. Stripe sandbox results

**AUTHORIZED, BUT BLOCKED; zero actual provider purchases executed.** Local
server/public test-key prefixes and Stripe CLI availability were checked without
printing values; no live-key prefix was detected. This does not establish that
credentials are valid or that they share an account. No real API request, payment
confirmation or account-level configuration change was made during this audit.

The owner explicitly authorized existing test-mode credentials after clarification
of the credential stop rule. Only synthetic sandbox fixtures and local forwarding
are authorized. Credential retirement and account-level changes are separate;
neither rotation nor account configuration changes will be performed.

The exact safe opt-in is the existing `py -B infrastructure/system-tests/browser.py
--stripe` harness with only privately configured test keys. It enforces loopback
control, test provider mode, matching SDK event version and owned fixtures. Its
optional real purchase is distinct from the ordinary simulated-provider harness.
No key should be pasted into chat or source. Required settings are ignored root
`STRIPE_SECRET_KEY`/listener `STRIPE_WEBHOOK_SECRET` and ignored frontend
`VITE_STRIPE_PUBLISHABLE_KEY`; appropriately scoped test restricted keys are accepted
by the application, while the existing real-provider runner specifically expects sk_test_.

Signed local SDK tests and simulated-provider system/browser results do not prove
Stripe account acceptance, 3DS behavior, a real decline followed by retry or live
provider delivery timing. Those remain explicitly unverified in this audit.

## F. Security and Git history

The fresh configured-value/pattern scan covered current tracked/nonignored untracked
files and all locally reachable branch/tag/remote-tracking objects: 112 commits,
1,139 blobs at scan time, and 17 locally configured private values compared without
printing them. No configured-value matches or tracked artifact candidates were
found. Pattern candidates in test/security fixtures were distinguished from
confirmed credentials; this is not proof against unknown or unreachable secrets.
Remote-only history was not fetched or certified.

Four distinct author/committer addresses were observed across accessible history;
one was non-noreply. Values are omitted. Owner options are to accept the existing
identity exposure, use a GitHub noreply identity going forward, or separately
review any requested historical rewrite. No rewriting was performed.

**CREDENTIAL RETIREMENT NOT VERIFIED.** Reports describe an earlier webhook-secret
disclosure. Its retirement cannot be established from source absence or local
history. Owner/provider evidence is required before reuse; no rotation was attempted.

JWT checks include signature/RS256, issuer, audience, required timestamps and role/
subject shape. Internal machine tokens use distinct audience/type/scopes; a user
JWT cannot substitute for a service capability. Ownership is checked inside the
resource service, including for ADMIN. Gateway never exposes internal routes.
Stateless bearer use explains disabled CSRF; the frontend omits cookies, keeps
credentials in memory and rejects arbitrary request destinations/redirects.

SQL values are bound; discovery search escapes LIKE wildcards. No Java native
object-deserialization or user-controlled execution/path sink was identified in
production scans. React renders product text without a raw HTML sink. PEM paths
are trusted operator configuration. Logs/ProblemDetail defaults avoid credential
and SQL disclosure; private runtime logs must remain private.

Fresh npm and OSV queries reported zero matches; OSV queried 219 resolved Maven
coordinates including test dependencies. This is an advisory snapshot, not an
independent penetration test. Container OS/JDK CVE results were unavailable: no
Trivy/Grype installation was found, and no authenticated remote scan was initiated.
Pinned digests/restricted container privileges are controls, not vulnerability proofs.

## G. Build and testing

| Gate | Fresh result |
| --- | --- |
| Baseline clean Maven verify | PASS: 1,134; zero failures/errors/skips |
| Final clean Maven verify | PASS: 1,151; zero failures/errors/skips |
| Assistant browser integration | PASS: 1; real Gateway/PostgreSQL with controlled provider |
| npm ci and frontend typechecking / E2E typechecking / Prettier | PASS, including rerun after lockfile installation |
| Frontend unit/component tests | PASS: 63; zero failures/skips |
| Security subset / artifact sentinel | PASS: 34 (overlaps 63); three artifacts checked, four unsafe configurations rejected |
| Frontend production build | PASS |
| Controlled Chromium desktop | PASS: 31; no failures/blocked/unexecuted cases |
| npm / Maven advisory queries | Zero reported vulnerabilities / zero OSV matches in 219 coordinates |
| Docker Compose validation/build | PASS: example config validation and all nine application images rebuilt |
| Deterministic system/resilience runner | FAILED: 25 passed, two failed (restart and cleanup); final monitoring scenario unexecuted |
| Cleanup-only recovery attempt | FAILED: Docker engine unavailable; fixture journal remains pending |
| Offline sandbox protocol safeguards | PASS: four tests; no credentials/network; before helper enhancement two passed/two errored |
| Real-backend Chromium harness, simulated provider | BLOCKED by Docker outage; not executed in this audit |
| Real Stripe browser and decline/retry journey | AUTHORIZED BUT BLOCKED; no provider result claimed |
| Hosted CI, cold clone, other engines, container OS/JDK scan | NOT EXECUTED / unavailable; not passing evidence |

Final clean Maven XML totals: Catalog 318, Inventory 160, Cart 100, Order 93,
Payment 186, Checkout 121, Identity 69, Gateway 60, Notification 44: **1,151**.
The explicit assistant E2E is separate from this total. Missing Docker did not
silently skip critical integration tests. Manual `*E2E` naming is intentional;
the Stripe sandbox is not part of the ordinary test pattern. No Java static-analysis
plugin or ESLint gate is configured; TypeScript/Prettier are the frontend gates.


### Interrupted system execution

Run `2dd689007d334a34a48168375edcfff7` completed 25 scenarios, including cart edits,
decline recovery, stock contention and PostgreSQL outages. Whole-stack restart and
cleanup failed; the final monitoring scenario did not run. The original safe result
is retained privately as `.local/final-audit/system-failure-original.json`.
Windows recorded sleep at 2026-12-04 02:00:43 UTC and resume at 08:50:36 UTC.
Docker subsequently returned HTTP 500 or exceeded bounded ten-second probes; the
owner confirmed that their own commands also failed or Docker was starting.
This establishes an environment interruption, not the exact cause of every elapsed
second or a performance measurement. Do not interpret the long run time as an
application benchmark.

The cleanup-only retry exited one; `fixtures.json.cleanupCompleted` remains false.
The runner reuses the run's result path for cleanup-only invocations, so the
separately archived original is the full-run evidence. No reset, prune, volume
deletion, broad fixture deletion or Docker backend termination was performed.
Only bounded read-only CLI probes were stopped at their own timeout. The last
fresh engine probe timed out again at closeout.

Image builds completed successfully before this outage. Optional upstream Maven
metadata lookups logged HTTP 401 warnings during image packaging; the build still
resolved its required artifacts and produced all nine images. No repository
credentials were supplied, and image packaging is not counted as executing tests.

Offline sandbox protocol tests were first run before the expected-status helper
was added: four ran, two passed and two errored because the argument was unsupported.
After the helper enhancement, four passed. These are helper regression experiments,
not evidence of an existing production payment failure or real Stripe acceptance.

Principal executed commands (PowerShell from root unless noted):

```powershell
.\mvnw.cmd --batch-mode --no-transfer-progress clean verify
.\mvnw.cmd --offline --batch-mode --no-transfer-progress -pl services/catalog-service '-Dtest=ShoppingAssistantServiceTests#shouldRejectBudgetsWhoseExponentOverflowsAnInteger' test
.\mvnw.cmd --offline --batch-mode --no-transfer-progress -pl services/payment-service '-Dtest=StripeSettingsTests,StripeSdkPaymentGatewayTests#shouldRejectLiveKeysBeforeConstructingAnSdkClient,StripePaymentIntegrationTests#shouldRejectSignedEventsWithoutExplicitTestMode' test
.\mvnw.cmd --offline --batch-mode --no-transfer-progress -pl services/catalog-service '-Dtest=ShoppingAssistantServiceTests' test
.\mvnw.cmd --offline --batch-mode --no-transfer-progress -pl services/payment-service '-Dtest=StripeSettingsTests,StripeSdkPaymentGatewayTests,StripePaymentIntegrationTests,PaymentOutboxIntegrationTests' test
.\mvnw.cmd --offline --batch-mode --no-transfer-progress -pl services/catalog-service '-Dtest=ShoppingAssistantBrowserE2E' test
docker compose --env-file .env.example config --quiet
docker compose --parallel 1 build
py -B infrastructure/system-tests/run.py --pause-default-stack
py -B infrastructure/system-tests/run.py --cleanup 2dd689007d334a34a48168375edcfff7
py -B -m unittest discover -s infrastructure/system-tests -p test_stripe_protocol.py
git -c safe.directory=C:/Users/Bogdan/Desktop/Projects/CommerceCore diff --check
# In frontend/; repeated after npm ci:
npm.cmd ci
npm.cmd run typecheck
npm.cmd run typecheck:e2e
npm.cmd run format:check
npm.cmd test
npm.cmd run test:security
npm.cmd run build
npm.cmd run test:browser -- --project=chromium-desktop
npm.cmd audit --json
```

The ignored mutation runner executed these exact selections against each temporary
mutation, then restored the file in finally and verified its original SHA-256:

```powershell
.\mvnw.cmd --offline --batch-mode --no-transfer-progress -pl services/payment-service '-Dtest=StripePaymentIntegrationTests#shouldPreserveVerifiedSuccessRegardlessOfFailureDeliveryOrder' test
.\mvnw.cmd --offline --batch-mode --no-transfer-progress -pl services/cart-service '-Dtest=CartConsumptionIntegrationTests#shouldPreservePostSnapshotEditsWithoutBlockingPaidConsumption' test
.\mvnw.cmd --offline --batch-mode --no-transfer-progress -pl services/order-service '-Dtest=InternalOrderIntegrationTests#shouldRejectLocalCancellationOfCheckoutOrdersWithoutPreventingPayment' test
```

Maven dependency-plugin 3.10.0 `list -DappendOutput=true` exported the resolved
inventory to an ignored absolute workspace path (personal path omitted). A standard-
library Python runner queried OSV using only package coordinates/versions. The
security/history scanner, source inventory, XML aggregation and PDF reader were
local ignored audit tooling, not new application dependencies or public fixtures.

## H. Documentation and GitHub presentation

README makes implemented features, local prerequisites, service boundaries,
setup/build/start/test commands, Stripe test mode and current maturity clear.
It states local HTTP, memory-only auth, missing refunds/expiry/redrive and that
source visibility is separate from production operations. No performance/user or
security-certification claim was added. ADR 0006 now points to superseding security/
fulfillment decisions and architecture no longer denies implemented decline retry.

Wrapper scripts/checksum and Unix executable bit are tracked. Node/Java requirements,
private environment templates, stable external signing keys, fresh-database ADMIN
provisioning and Compose initialization are documented. Current local tests use
populated dependency caches and existing private config. A fresh npm ci succeeded
and all frontend gates were rerun against its lockfile installation; no genuinely cold clone,
uncached build, hosted CI run or non-Windows host was reproduced. CI was inspected:
read-only token permission, pinned actions, real Docker/Maven verification and a
controlled assistant browser integration; inspection is not hosted execution.

There is no application LICENSE. According to [GitHub's licensing guidance](https://docs.github.com/en/repositories/managing-your-repositorys-settings-and-features/customizing-your-repository/licensing-a-repository),
public visibility permits viewing/forking under platform terms but does not supply
broad reuse rights. Owner choices include a short permissive [MIT license](https://choosealicense.com/licenses/mit/),
[Apache-2.0](https://choosealicense.com/licenses/apache-2.0/) with an express patent
grant, or [GPL-3.0](https://choosealicense.com/licenses/gpl-3.0/) for a copyleft goal.
No license was selected. Third-party dependencies retain their own terms; vendored
Wrapper notices are already present. The supplied PDFs and any confidential
presentation assets must not be added as project assets.

## I. Changes made in this audit

All initial pending paths remain present; changes to their bytes are identified
below rather than attributed to this audit wholesale. Audit-specific changes are:

- Catalog `ShoppingConversation.Filters`: widen precision arithmetic before subtraction.
- Catalog `ShoppingAssistantServiceTests`: two extreme-budget boundary regressions.
- Payment `StripeSettings`: enforce test server-key configuration on use.
- Payment `StripeWebhookVerifier`: require explicit test-mode signed envelopes.
- New `StripeSettingsTests`: invalid/live/public/empty versus test/restricted keys.
- `StripeSdkPaymentGatewayTests`: live keys fail before constructing the SDK client;
  successful fixtures now have explicit synthetic test prefixes.
- `StripePaymentIntegrationTests`: signed live/missing-mode events leave state intact.
- `StripeTestEvents` and system runner: valid synthetic events explicitly carry false livemode.
- `PaymentOutboxIntegrationTests`: same-event recovery after injected write failure,
  followed by a duplicate successful delivery.
- README, architecture, local-runtime instructions and ADR 0006: accurate constraints;
  removed a stale claim that Gemini development credentials were absent, without
  claiming real-model verification.
- Sandbox runner: exercise a real decline then same-Intent success, verify provider
  identity/money, and distinguish expected HTTP 402 from unexpected errors.
- Browser runner: verify real provider amount/currency/metadata when checking successful confirmation.
- Four offline Python safeguards, their CI step and CI/system-test documentation.
  These tests prove the helper boundary; the new external journey remains unexecuted.
- This report and release-review navigation: distinguish current independent evidence
  from the previous audit.

No application dependency, migration, production endpoint, service boundary, generic abstraction
or schema change was introduced during this audit. The initial prior-remediation
V5 migrations remain unchanged. Temporary mutation/PDF/scanner/log artifacts stay ignored.
The exact audit delta is listed below. Byte hashes distinguish this work from
the initial pending remediation; they are not a substitute for source review.



### Exact audit-specific path manifest

| Path | Attribution |
| --- | --- |
| `.github/workflows/ci.yml` | New audit delta |
| `README.md` | Updated initial pending path |
| `docs/architecture.md` | Updated initial pending path |
| `docs/ci.md` | New audit delta |
| `docs/decisions/0006-checkout-initiation.md` | New audit delta |
| `docs/final-engineering-audit.md` | New report |
| `docs/local-runtime.md` | New audit delta |
| `docs/public-release.md` | Updated initial pending path |
| `docs/system-testing.md` | Updated initial pending path |
| `infrastructure/system-tests/browser.py` | New audit delta |
| `infrastructure/system-tests/run.py` | Updated initial pending path |
| `infrastructure/system-tests/test_stripe_protocol.py` | New audit delta |
| `services/catalog-service/src/main/java/com/commercecore/catalog/application/ShoppingConversation.java` | New audit delta |
| `services/catalog-service/src/test/java/com/commercecore/catalog/application/ShoppingAssistantServiceTests.java` | New audit delta |
| `services/payment-service/src/main/java/com/commercecore/payment/infrastructure/stripe/StripeSettings.java` | New audit delta |
| `services/payment-service/src/main/java/com/commercecore/payment/infrastructure/stripe/StripeWebhookVerifier.java` | New audit delta |
| `services/payment-service/src/test/java/com/commercecore/payment/PaymentOutboxIntegrationTests.java` | New audit delta |
| `services/payment-service/src/test/java/com/commercecore/payment/StripePaymentIntegrationTests.java` | Updated initial pending path |
| `services/payment-service/src/test/java/com/commercecore/payment/StripeSdkPaymentGatewayTests.java` | New audit delta |
| `services/payment-service/src/test/java/com/commercecore/payment/StripeSettingsTests.java` | New audit delta |
| `services/payment-service/src/test/java/com/commercecore/payment/StripeTestEvents.java` | New audit delta |

Final pending tree: **63 paths**; **21** changed/added during this
audit; **42** initial pending paths retain their baseline bytes. No initial
pending path was removed. The initial 48-path manifest remains linked in section B.

Final review confirmed unchanged HEAD and an empty index. `git diff --check`
passed (Git emitted line-ending conversion notices, not whitespace failures).
The local Markdown checker inspected 33 files and 119 links/heading targets with
zero broken targets. The final source/history scan again compared 17 configured
private values across 112 commits/1,139 reachable blobs, with no configured-value
matches and no tracked build/private-artifact candidates. Four offline Python
protocol tests passed again after documentation changes. These final edits added
no Java or frontend production changes after their successful full verification.

## J. Remaining technical debt and release checklist

| Severity | Issue / location | Action |
| --- | --- | --- |
| HIGH if affected historical purchases exist | Payment/Checkout/Order persisted contradictory paid data | Reconcile against provider records before reusing commercial state; never infer or rewrite successful money from a client claim. |
| MEDIUM | Retry exhaustion / FULFILLMENT_REQUIRED / COMPENSATION_REQUIRED; source methods in C/D | Define an authenticated, reviewed operator recovery procedure before unattended commerce. No broad redrive/refund change was made. |
| MEDIUM | Pending reservations and provider-incompatible pricing | No expiry; invalid minor-unit/provider limits can require manual initiation recovery. Establish a supported pricing/provider policy before live use. |
| HIGH release verification blocker | Docker Linux engine / run `2dd689007d334a34a48168375edcfff7` | Restore engine health without resetting/deleting volumes; finish journalled cleanup, two complete system runs and backend/browser/sandbox gates. |
| MEDIUM security verification; publication decision | Historical webhook-secret retirement | Obtain provider/owner evidence of revocation or rotation before reuse; source/history absence cannot prove retirement. No automatic rotation. |
| LOW | Older integration-test HttpClient helpers | Close resources when revisiting those helpers; no repository-wide rewrite. |
| LOW | Startup mapping validation / application.yml | Evaluate ddl-auto validate with compatibility tests; no demonstrated mapping mismatch. |
| LOW | Licensing / Git identities | Owner chooses reuse terms and accepts/reviews history privacy before changing visibility. |
| LOW | Cold-clone / hosted CI / other browser engines | Reproduce on a clean environment and inspect hosted CI; current evidence is local Windows/Chromium. |
| MEDIUM for deployment | TLS, backups, retention, key rotation, container advisories, ingress abuse controls | Deployment-specific review required; local composition is not production certification. |

No unremediated CRITICAL finding is asserted. The Docker outage is an environment
blocker, not evidence that the payment invariant failed. A pending cleanup journal
must be retained until exact fixture cleanup succeeds; do not delete volumes or
clear the journal to obtain a green result.

| Release checklist | Status / evidence |
| --- | --- |
| Clean compilation and full service tests | PASS: final Maven 1,151/1,151; no skips |
| Frontend lockfile installation and configured checks | PASS: npm ci, types, formatting, 63 unit/component, security sentinel, build, 31 controlled browser cases |
| Explicit assistant HTTP/browser integration | PASS: one case, real Gateway/PostgreSQL, controlled model |
| Container configuration and packaging | PASS: example config and nine images; not runtime success |
| Distributed restart/repeated-run resilience | FAILED/INCOMPLETE: 25 pass, two fail; second complete run blocked |
| Run-owned fixture cleanup | FAILED/BLOCKED: cleanupCompleted remains false |
| Normal real-backend and actual Stripe journeys | BLOCKED: no fresh execution |
| Secret/history and dependency scans | PASS within scope: 17 configured values, 112 commits, 1,139 blobs; npm zero and OSV 219/zero matches |
| Credential retirement | MANUAL / NOT VERIFIED |
| License and historical identity disclosure | MANUAL OWNER DECISIONS |
| Hosted CI, cold clone, other engines, OS/JDK CVE scan | NOT EXECUTED / unavailable |
| No staging, commits, pushes, visibility or history changes | PASS: final status/HEAD check; no such action performed |

### Recovery and remaining verification order

1. Restore Docker Desktop's Linux engine using owner-controlled troubleshooting.
   Both commands must finish successfully and return a nonempty Linux server:
   `docker info --format '{{.ServerVersion}} {{.OSType}}'` and `docker ps`.
   A CLI exit status alone is insufficient: one failed probe printed HTTP 500.
2. From the repository root, run
   `py -B infrastructure/system-tests/run.py --cleanup 2dd689007d334a34a48168375edcfff7`.
   Require exit zero and `fixtures.json.cleanupCompleted == true`. Preserve the
   archived failed full-run result separately from cleanup-only reports.
3. Execute `py -B infrastructure/system-tests/run.py --pause-default-stack`
   twice, sequentially, against retained volumes; require all 28 scenarios and
   successful cleanup on each. Prevent host sleep for these runs without resetting
   Docker or deleting data.
4. Execute `py -B infrastructure/system-tests/browser.py` and then
   `py -B infrastructure/system-tests/browser.py --stripe`, sequentially.
   The former has nine mandatory cases and an optional Stripe case; an optional
   case not executed is not a pass. The latter uses the authorized private test keys.
5. Execute `py -B infrastructure/system-tests/run.py --stripe --pause-default-stack`
   with the existing test key loaded privately into the process environment as in
   the system guide. Verify decline, same-Intent recovery, actual forwarded signed
   webhooks, local replay and cleanup. Record provider results separately from SDK
   fixtures. Account configuration changes, live payments and credential rotation
   remain outside this authorization.
6. Reconcile results, recheck status/diff and update this verdict. Resolve the
   historical credential-retirement decision before changing visibility.

These commands are a remaining work list, not executed/passing evidence.

### Suggested focused commit sequence (no commits created)

1. `fix: preserve checkout payment and cart invariants` — existing Payment/Order/
   Cart/Checkout recovery, migrations, frontend retry/provenance messaging and
   regressions; include the test-only payment boundary and associated harness tests.
2. `fix: validate catalog monetary bounds without overflow` — existing Catalog
   price constraints and this audit's extreme-budget fix/regressions.
3. `fix(deps): patch routing and cryptography dependencies` — existing Router
   package/lock update and Gateway transitive provider version.
4. `docs: record independent public release verification` — accurate runtime/ADR/
   contract guidance, current report and historical navigation.

Review coherent hunks rather than staging entire mixed files blindly. The single
Conventional Commit suggestion for the audit-specific delta, if kept separately,
is `fix: enforce sandbox payment boundaries and budget validation`.

## K. Engineering scores

| Category | Score / 10 | Evidence and limitation |
| --- | ---: | --- |
| Functional correctness | 8.0 | Payment identity/money/order, Cart provenance and concurrency have direct PG regressions; targeted mutants fail. Full distributed rerun and actual provider behavior remain unverified. |
| Architecture | 8.0 | Service-owned data, explicit HTTP contracts, durable immutable plans and local outboxes; operational complexity is substantial for a portfolio. |
| Clean Code | 8.0 | Focused domain transitions, constructor injection, explicit DTOs and limited abstractions; older test resource ownership and larger persistence boundaries leave room for improvement. |
| SOLID and maintainability | 8.0 | Cohesive responsibility splits and meaningful external seams; similar independent-service infrastructure requires disciplined parallel maintenance. |
| Testing quality | 8.0 | 1,151 service tests, red/green regressions, three detected targeted mutants, actual PG locks, 63 frontend and 31 controlled browser passes; mandatory runtime gates remain incomplete. |
| Security | 7.5 | Fail-closed test-mode enforcement, JWT/ownership tests, no detected configured secret in reachable history, fresh advisory checks; historical credential retirement and OS/JDK scanning unverified. |
| Reliability and recovery | 7.0 | Atomic outboxes, stable remote IDs, leases/fencing and bounded retries; no expiry/redrive/refund path and interrupted cleanup remains pending. |
| Reproducibility | 6.5 | Maven wrapper, npm ci and nine reproducibly packaged local images; Docker outage prevented final runtime reproduction, cold clone and hosted CI unexecuted. |
| Documentation | 8.5 | Detailed truthful setup, ADRs, explicit limitations and separated actual/simulated evidence; owner licensing and remaining results still need closure. |
| GitHub portfolio presentation | 7.5 | Substantial explainable implementation and tests; incomplete release gates, absent license decision and history privacy/credential decisions prevent a clean publication recommendation. |
| **Overall** | **7.7** | Arithmetic mean of the ten assessments, rounded to one decimal; unresolved release gates outweigh the numerical average. |

Scores are engineering assessments, not proof of correctness, security or
production fitness. Repository hygiene is good within inspected scope: no tracked
build/IDE/private-config artifact was detected and audit tooling remains ignored;
history identity disclosure and pending run-owned fixtures are explicit exceptions.

## L. Final release decision

**NOT READY FOR PUBLIC RELEASE**

Reattempt on 2026-12-04 at the owner's request: `npm.cmd test` passed all
63 tests across ten files; the four offline Python protocol tests passed again;
`git diff --check` passed and HEAD remained unchanged. Separate fresh
`docker info --format={{.ServerVersion}}` and `docker ps --quiet` probes each
exceeded ten seconds and were stopped. Distributed system/cleanup and real Stripe
gates therefore remain blocked, not passed. The earlier 1,151-test Maven result
is retained as earlier evidence; the full reactor was not rerun in this reattempt.

Essential distributed runtime verification did not finish, cleanup is pending,
and the authorized real Stripe scenarios have not executed. Those gaps prevent
the requested evidence-based publication recommendation even though the clean
service/frontend/build gates passed. Historical credential retirement also needs
owner/provider confirmation. This is a conservative publication verdict, not a
claim of a newly demonstrated critical production bug.

After the recovery checklist passes, reassess source-portfolio readiness. Live
commerce additionally needs expiry/reconciliation/redrive, coordinated cancellation/
refund decisions and deployment-specific operational/security evidence. No
publication, deployment, staging, commit, push or history rewrite was performed.

## M. Interview readiness

| Implementation / question | A strong explanation should cover | Files to review |
| --- | --- | --- |
| Inventory: how do two requests compete for the last unit? | DB versus JVM synchronization; reservation/item lock order; constraints; idempotent internal reservation IDs; proving actual lock contention and no oversell. | `EnsureReservationService`, `InventoryItem`, `InventoryConcurrencyIntegrationTests`, ADR 0004 |
| Stripe: why can FAILED later become SUCCEEDED, and why cannot a delayed failure undo success? | Provider confirmation lifecycle; signed identity/money checks; state as business truth rather than delivery timestamp; same Intent; atomic event/outbox transaction; no raw payload/secret persistence. | `ProcessStripeWebhookService`, `StripeIntentReconciler`, `PaymentAttempt`, `StripePaymentIntegrationTests`, ADR 0013 |
| Checkout: what if a process crashes after an Inventory commit but before the HTTP response? | Persisted immutable plan; stable remote UUIDs; local transaction boundaries; idempotent PUT replay; leases/fencing; retry exhaustion and explicit manual limits; no distributed atomicity claim. | `InitiateCheckoutService`, `FulfillCheckoutService`, `CheckoutStore`, `PaymentOutboxStore`, ADRs 0006/0007 |
| Cart: why retain edited quantities after a purchase? | Quantity is not provenance; snapshot revisions and serial outcomes; remove/re-add/restore; legacy NULL behavior; ledger identity; UUID comparison scope and conservative UX trade-off. | `CartItem`, `Cart.consumePurchasedQuantity`, `ConsumeCheckoutCartService`, `CheckoutLine`, V5 migrations/tests |
| Identity: what happens when two clients refresh the same token concurrently? | Family-first DB locks; atomic rotation; replay revocation must commit before denial; digest-only storage; single-flight frontend refresh; machine versus user audience/scope; logout cannot revoke issued access JWTs immediately. | `IdentityStore.rotate`, `AuthenticationService`, resource security configuration, `AuthProvider`, ADRs 0008/0011 |
