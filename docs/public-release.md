# Public repository release review

See the [engineering excellence and release review](engineering-excellence.md)
for the latest verification and publication decision. The [previous independent
audit](final-engineering-audit.md) preserves the earlier evidence.

Review date: **2026-11-02**. Decision: **CONDITIONALLY READY** for owner review of
source publication, not production deployment. No demonstrated critical secret
exposure was found. Docker-dependent reproduction, owner privacy/licensing
decisions and hosted CI confirmation remain outstanding. Visibility, deployment,
commits, pushes and history rewriting were not performed.

## Baseline and scope

Branch `chore/public-release-preparation`, initial HEAD `4018a86`, clean initial
worktree, 494 tracked files. Java 21 / Boot 4.1.2, nine Maven applications, eight
service-owned PostgreSQL databases, React/TypeScript frontend and 13-container
local Compose configuration were verified against source/configuration.
Earlier payment reliability and frontend work is already committed in the base.
This change updates documentation and missing third-party notices only.

Read [architecture](architecture.md), [the API contract](frontend-api-contract.md)
and [the demo guide](demo.md) for actual functionality and source entry points.
Customer versus machine authentication, ownership, inventory row locking,
immutable checkout identities and local outboxes remain unchanged. No production
code defect requiring a change was demonstrated in the targeted review.

## Public security and privacy gate

The fresh scan inspected all tracked file bytes and every blob reachable through
available local Git refs: **96 commits / 987 blobs**. Patterns covered Stripe and
GitHub/cloud credentials, webhook/client secrets, JWTs, credential-bearing URLs
and private-key headers. Sixteen actual configured local values, including local
private-key material, were compared in memory only; values were not copied into
reports or external services. All comparisons found zero actual-secret matches in
tracked source, reachable history and the production bundle.

Three current pattern matches and five history object/pattern matches were
manually classified as synthetic controls in `frontend/e2e/controlled-fixture.ts`
and `frontend/scripts/security-check.mjs`. They are not provider credentials.
No non-example email literals were found in tracked source. No tracked private
environment overrides, keys, browser traces, session state, screenshots, dependency
caches, compiled artifacts or local operational reports were found.

This is a source/exact-value review, not a guarantee that all unknown credentials
or personal data can be detected. It does not scan unreachable objects, remote-only
refs, GitHub attachments, deleted external artifacts or private third-party systems.
No established secret-scanner certification or independent penetration test is claimed.

| Finding / boundary | Severity | Disposition |
| --- | --- | --- |
| Actual confidential value in tracked source/history/bundle | CRITICAL if found | None demonstrated in the reviewed scope; no rotation/history rewrite triggered by this scan |
| Missing license/attribution copies for vendored Maven Wrapper | MEDIUM | Fixed with exact upstream 3.3.4 LICENSE/NOTICE copies, scoped to Wrapper |
| Git author/committer identity is public with history | MEDIUM, privacy decision | Four distinct addresses, two not GitHub noreply; owner must consent before publication; values omitted |
| Earlier test webhook secret was disclosed outside Git in conversation | MEDIUM, local sandbox | Owner must ensure that earlier secret is retired before reuse; current rotation was not established; never reproduce it |
| Full runtime verification unavailable | MEDIUM, evidence gap | Current Docker engine unavailable; restore and execute the documented remaining gates |
| Deployment security remains incomplete | HIGH for an Internet deployment | TLS, ingress/CSP, abuse controls and operational recovery are required before deployment; this task does not deploy |

Root `.env`, `frontend/.env.local`, private keys under `.local` and all test
artifacts are ignored; example env files contain blank values/placeholders for
secrets. The fresh production build contains no server-secret matches or source
maps. The sentinel check proves public-key inclusion and excludes seven synthetic
server values; four unsafe public configurations fail without printing their values.
Fresh Vite on loopback :5176 returned 200 for the app and **403/403/403** for the
frontend env, root env and Git configuration probes; it was stopped afterward.

Real-auth Playwright configuration disables traces, screenshots, video and automatic
failure page snapshots. The reporter emits static scenario/status diagnostics.
Controlled artifacts use synthetic data and stay ignored. CI does not upload raw
Surefire/browser artifacts; future uploads must be reviewed for properties/tokens.
Privately retained logs are not safe to publish merely because Git ignores them.

## Licenses and assets

**No application LICENSE exists and none was selected.** The owner may choose
MIT (permissive reuse), Apache-2.0 (permissive with explicit patent provisions),
a copyleft license if that matches their intent, or retain default copyright for
a source-visible portfolio. That is an owner decision, not an automatic release
edit. Public visibility alone does not grant general open-source reuse rights;
see [GitHub's explanation](https://docs.github.com/en/repositories/managing-your-repositorys-settings-and-features/customizing-your-repository/licensing-a-repository).

The existing Wrapper 3.3.4 scripts are third-party source with ASF license headers.
Their upstream [LICENSE](../third-party/maven-wrapper/LICENSE) and
[NOTICE](../third-party/maven-wrapper/NOTICE) are retained from the
[official release tag](https://github.com/apache/maven-wrapper/tree/maven-wrapper-3.3.4).
These files apply only to the Wrapper, not to CommerceCore application code.

All 203 non-root npm lock entries declare licenses: MIT, MIT-0, Apache-2.0,
MPL-2.0, BSD-2/3-Clause, ISC, BlueOak-1.0.0 or CC0-1.0. Installed primary runtime
license texts (React/DOM, Router, Stripe, Query and lossless-json) were inspected.
MPL entries are axe-core/Lightning CSS and platform/tooling variants, not copied
application source. Their terms still apply if redistributing the tools;
[Mozilla's FAQ](https://www.mozilla.org/en-US/MPL/2.0/FAQ/) explains the distinction.
The packaged Java dependency inventory contains 161 unique library JARs; 106 have
embedded license/notice paths. This inventory is not a complete legal analysis of
every transitive artifact; absence of an embedded file is not itself proof of a
license violation. Dependencies are downloaded, not vendored as source in Git.

No React Bits Pro source/registry, paid template, downloaded product photography,
font files, third-party icon pack, professor's presentation or user reference
images are tracked. UI placeholders use original CSS and system font stacks.
There are no tracked screenshot/demo binary assets. Browser fixtures are local
synthetic protocols, not copied provider implementations. Stripe.js is an official
remote integration and remains third-party code/terms, not application-owned source.

This review found no demonstrated proprietary-code blocker to source publication.
Before distributing built bundles, JARs or images, preserve applicable dependency
copyright/license/NOTICE material and review transitive artifact obligations; do
not assume the application license replaces them. No built distribution is
published here and no legal guarantee is made.

## Current verification

These are fresh results from this branch, not inferred from historical reports:

| Check | Result |
| --- | --- |
| Frontend typecheck and E2E typecheck | PASS |
| Frontend Prettier | PASS |
| Frontend unit/component suite | 50/50 PASS |
| Frontend security subset | 32/32 PASS (overlaps the 50) |
| Production secret/config sentinel | PASS: 3 artifacts, 4 unsafe configurations rejected |
| Production frontend build | PASS |
| Controlled Chromium desktop | 27/27 PASS, zero retries |
| npm advisory query | 0 reported vulnerabilities |
| Nine-service Maven compilation/packaging | BUILD SUCCESS, explicitly `-DskipTests` |
| Focused Payment unit tests | 21/21 PASS, zero failures/errors/skips |
| Example-only Compose validation | PASS; no expanded configuration printed |
| Current full backend/system/browser integration | BLOCKED: Docker daemon unavailable |
| Normal Gateway/frontend/Mailpit/Prometheus/Grafana HTTP probes | UNAVAILABLE at time of review |
| Isolated fresh Vite / private-file denial | PASS: app 200, private paths 403 |

ESLint is not configured: lint is **N/A**, not a fabricated passing command.
The current Docker response says its Linux engine named pipe does not exist;
the preceding payment review observed HTTP 500. Neither establishes an application
defect. No destructive engine reset or volume removal was attempted.

Reproduction commands, from repository root unless noted:

```powershell
.\mvnw.cmd --batch-mode --no-transfer-progress -DskipTests package
.\mvnw.cmd --batch-mode --no-transfer-progress -pl services/payment-service '-Dtest=StripeAmountConverterTests,StripeSdkPaymentGatewayTests' test
docker info --format '{{.ServerVersion}}'
docker compose --env-file .env.example config --quiet
# In frontend/:
npm.cmd run typecheck
npm.cmd run typecheck:e2e
npm.cmd run format:check
npm.cmd test
npm.cmd run test:security
npm.cmd run build
npm.cmd run test:browser -- --project=chromium-desktop
npm.cmd audit --json
```

PowerShell log filenames must not contain colons from script names. Two initial
gate invocations could not create those log paths and were rerun with safe names;
only the corrected executed checks count as passing. Existing node_modules/cache
were reused; a clean-machine `npm ci`, cold image build and full first-clone journey
were not executed. Setup snippets were checked against source and PowerShell syntax;
operator ADMIN SQL was checked against Identity schema, not executed here.

The historical full backend **999/999**, deterministic system **20/20**, security
**256/256** and two consecutive real Stripe browser purchases remain dated
evidence in [the E2E report](full-product-e2e.md). The [payment investigation](full-product-e2e.md#payment-reliability-investigation-2026-11-02)
correlates the exact screenshot sessions with success. None is a new run in this
release task. No new Stripe payment was initiated to complete a checklist.

## CI and review experience

Both jobs in `.github/workflows/ci.yml` were inspected: SHA-pinned official actions,
`contents: read`, no persisted checkout token, bounded timeouts, lockfile npm install,
Docker/Testcontainers and full Maven, frontend static/unit/security/build plus
controlled Chromium. No deployment, privileged PR event, private Stripe input or
raw artifact upload exists. The [CI guide](ci.md) now describes both jobs.
Hosted execution, branch protection and security feature settings were not queried
or changed; confirm the emitted checks on the owner's next PR. Dependabot currently
covers Maven and Actions weekly; npm updates still need owner review/manual workflow.
No dependency PR was merged and no version was changed.

### Review manifest

| File | Reason |
| --- | --- |
| `README.md` | Accurate first-read architecture/features, startup, checks, limits and links |
| `docs/architecture.md` | Describe the implemented browser and remove stale future-frontend claims |
| `docs/frontend-api-contract.md` | Correct frontend integration status without changing API contracts |
| `docs/ci.md` | Document both actual jobs and their emitted required-check names |
| `docs/local-runtime.md` | First-clone prerequisites, private Stripe setup, local operator ADMIN and Docker recovery |
| `docs/demo.md` | Five-minute genuine demo/interview and manual screenshot guide |
| `docs/public-release.md` | Dated release evidence, license/privacy assessment and remaining gates |
| `third-party/maven-wrapper/LICENSE` | Exact upstream Apache-2.0 text for already-vendored Wrapper only |
| `third-party/maven-wrapper/NOTICE` | Upstream Wrapper attribution; one trailing space removed |

README now leads with implemented functionality, three concrete engineering
decisions, startup/testing, limitations and licensing. Architecture/API docs no
longer describe the implemented frontend as future work. Local setup adds exact
frontend/admin/payment prerequisites and non-destructive Docker troubleshooting.
[The demo guide](demo.md) supplies a five-minute walkthrough, actual methods to
discuss and safe real screenshot suggestions; fresh backend screenshot capture
was unavailable. No stable business code was cosmetically rewritten.

## Remaining owner actions and release decision

Before changing visibility:

1. Review Git author identity publication and choose whether to license the
   application. No license is required just to keep a source-visible portfolio,
   but do not advertise it as open source without an appropriate license.
2. Retire any previously disclosed local webhook secret before running a demo;
   never reuse that value as a production credential.
3. Restore Docker Desktop/Linux engine without deleting volumes. Follow
   [local setup](local-runtime.md), rerun full `clean verify`, confirm all services
   and perform the real-backend/system gate when resources permit. Capture current
   results separately; do not rewrite historical failures as successes.
4. Confirm both actual CI checks on GitHub. Review this diff, local privacy and
   artifact scope, then make the visibility decision yourself. Public availability
   of additional GitHub security features does not automatically configure them.

No unresolved critical repository exposure or demonstrated incompatible premium
source was found. The outstanding runtime and privacy/licensing decisions make
the verdict **CONDITIONALLY READY**, not a fully verified fresh release or a claim
of production readiness. If the restored runtime exposes a correctness failure
or a real secret is found, stop publication, address it and reassess.

Suggested repository description:

> Java 21/Spring Boot e-commerce portfolio with React, PostgreSQL, stock concurrency,
> idempotent checkout and Stripe test payments.

Suggested topics: `java`, `spring-boot`, `react`, `typescript`, `postgresql`,
`microservices`, `testcontainers`, `stripe`, `docker-compose`, `transactional-outbox`.

Only documentation and Wrapper notices are changed. AGENTS.md, ADRs, application
code, dependency versions and migrations are unchanged. No files are staged.
Final whitespace, source-secret, ignored-artifact and staged-diff checks passed;
all new/modified files were reviewed. Local links resolve and all eight PowerShell
snippets in the changed Markdown parse successfully. These checks do not execute
Docker-dependent setup. Wrapper LICENSE is unchanged; NOTICE text is preserved
with one upstream trailing space removed for repository whitespace hygiene.
Recommended commit: `docs: prepare CommerceCore for public review`.

## Remediation verification (2026-12-03)

This review covers the working tree based on `daad262`; no commit, push, history
rewrite, credential rotation or visibility change was performed. Earlier failed
or blocked runs remain historical evidence, not passing results. The architecture
remains nine Java 21 / Boot 4.1.2 services with service-owned PostgreSQL databases,
HTTP contracts and local transactional outboxes. No new application dependency,
service, broker or generic workflow abstraction was introduced.

### Correctness changes and reasoning

CommerceCore implements catalog/category administration, inventory reservations,
owned carts and orders, identity and authorization, checkout/payment orchestration,
notification delivery and a constrained shopping assistant. The frontend is React /
TypeScript / Vite; Maven, Flyway, PostgreSQL, Testcontainers and Docker Compose form
the principal build and integration toolchain. Checkout coordinates explicit HTTP
contracts and durable local outboxes rather than cross-service database access.

1. **Payment:** a signed, identity/amount/currency-validated success can recover a
   declined bound Intent. Success is absorbing; delayed failures and distinct valid
   success IDs cannot duplicate fulfillment. Attempt row locks, the event ledger
   and the unique success outbox remain one local transaction. Resumption retrieves
   the original Intent rather than creating another. The UI retains the same key,
   permits correcting declined details and waits for verified backend completion.
2. **Order:** domain cancellation rejects checkout-linked orders even while CREATED.
   Ownership and row locking remain; standalone CREATED cancellation still works.
   Historical CANCELLED orders are not rewritten or treated as paid automatically.
3. **Cart:** persisted per-line revisions bind cleanup to the immutable Checkout
   snapshot. Unchanged lines are consumed; missing/edited/re-added lines are preserved.
   This includes reducing then restoring the original quantity. An unchanged line
   with an impossible quantity still conflicts atomically. Consumption identity
   includes quantity and revision, so replay cannot consume newer contents.
4. **Earlier audit fixes retained:** Catalog rejects prices requiring NUMERIC(19,4)
   rounding/overflow; its validator handles extreme exponents without expanding the
   number. React Router is patched to 7.18.5. Gateway's existing transitive Bouncy
   Castle provider is managed at 1.85 for CVE-2026-8763 / CVE-2026-13506, without
   changing Boot or adding a provider dependency.

[ADR 0013](decisions/0013-payment-order-and-cart-recovery.md) defines the trade-offs,
migration behavior and deployment order. Cart V5 backfills live revisions from
existing line IDs; historical consumption revisions remain NULL. Checkout V5
preserves NULL for old plans. Such legacy plans finish without guessing which
current Cart units belong to them. Edited Cart lines may retain quantities also
present in the purchase; preserving later customer intent takes precedence over
aggressive cleanup. The checkout completion message explains this possibility.

| Fixed finding | Severity | Main location and demonstrated failure |
| --- | --- | --- |
| Retryable decline treated as terminal / delivery-order conflicts | HIGH | `PaymentAttempt`, `ProcessStripeWebhookService`, `CreateStripePaymentIntentService`: a declined bound Intent could later collect funds while local fulfillment rejected success; repeated distinct events could conflict. Signed-event and concurrent PostgreSQL regressions cover the repair. |
| Decline-resumption consumer contract mismatch | HIGH | Checkout `PaymentClient.initialize`: returned FAILED status caused HTTP 503 despite a valid same-Intent response. The expanded system test found this and the adapter regression reproduced it. |
| Local cancellation while payment remains collectible | HIGH | `Order.cancel`: checkout-linked CREATED order could be cancelled independently. The direct HTTP regression failed before the domain guard. |
| Post-checkout edits removed or completion blocked | HIGH | `Cart.consumePurchasedQuantity` / `ConsumeCheckoutCartService`: quantity alone could not distinguish the original snapshot from newer contents. All five edit regressions failed before revision checks. |
| Catalog storage rounding / overflow | MEDIUM | `ProductInputValidation.price`: values beyond supported precision needed boundary validation; HTTP and extreme-exponent unit cases now cover it. This fix was carried over from the preceding audit. |
| Affected transitive provider version | HIGH dependency finding; application exploitability not demonstrated | Gateway `pom.xml`: resolved Bouncy Castle 1.81.1 was within advisory ranges; the existing dependency is now 1.85 and the resolved OSV recheck returned no matches. |

### Regression evidence

The pre-fix payment selection had six cases: four assertion failures, one concurrent
timeout/error and one pass. The timeout is not classified as proof of the payment
defect. Behavioral failures demonstrated failure/success ordering, distinct-event
handling and same-Intent resumption; the final full Payment suite passed all 171
tests, including real PostgreSQL contention and actual SDK signature verification.
The frontend decline-resumption regression failed before its fix and passed afterward.
Its header assertion now reads the actual Headers object and verifies a nonempty
idempotency key rather than comparing two undefined values.

The pre-fix Order selection ran two tests: one failed and one passed depending on
the race ordering. The direct HTTP regression proved checkout-linked cancellation
was incorrectly accepted. All 93 Order tests subsequently passed, including the
competing cancellation/payment scenario and legacy-cancelled-state protection.

All five Cart edit regressions failed before the revision fix. Final verification
includes removal, re-addition, reduction, addition, restored quantities, unrelated
products, replay after later additions, concurrent consumption/addition, legacy
NULL snapshots and a populated Cart V4-to-V5 migration test. Checkout tests assert
revision transport and persistence along with existing recovery and ownership rules.

The first expanded system run exposed an additional missed consumer contract:
Checkout's PaymentClient accepted only PENDING/SUCCEEDED results and rejected the
valid FAILED response returned when retrieving a declined bound Intent. The run
finished with 17 passing scenarios and one failure (HTTP 503); fixture cleanup
passed and the remaining scenarios were not executed. A three-state adapter regression
then reproduced that rejection before its one-line accepted-status correction.
Payment identity, amount, currency, Intent ID and client-secret validation remain
mandatory. This failed system run is retained rather than hidden by the rerun.

### Executed verification

| Gate | Current result |
| --- | --- |
| Final clean Maven verify, all nine services | PASS: 1,134; 0 failures, errors or skips, after the system-discovered adapter correction |
| Final Checkout adapter contract selection | PASS: 30, including declined-response identity/amount/currency rejection |
| Explicit assistant browser integration, real Gateway/PostgreSQL and controlled provider | PASS: 1 test; patched-dependency rerun also passed |
| TypeScript and E2E typechecking | PASS |
| Frontend Prettier | PASS |
| Frontend unit/component tests | PASS: 63; 0 failures/skips |
| Security subset | PASS: 34; overlaps the 63 |
| Production configuration/secret sentinel | PASS; four unsafe configurations rejected |
| Frontend production build | PASS |
| Controlled Chromium desktop | PASS: 31; final-message rerun also passed |
| npm advisory query | 0 reported vulnerabilities |
| Maven advisory query | 219 distinct resolved coordinates, all scopes; 0 OSV matches after provider patch |
| Compose example validation | PASS |
| All nine Docker application images | PASS; Gateway and Checkout rebuilt after their final corrections |
| Expanded deterministic system/resilience gate | PASS: 28/28, 0 failures; earlier failed run retained |
| Real-backend Chromium harness | PASS: 9; real Stripe sandbox purchase NOT EXECUTED (1); monitoring and cleanup passed |

The full Maven gate ran three times: first offline, then online after the Gateway
dependency patch (1,129 each), then offline after the final adapter correction and
regressions (1,134). The last command returned BUILD SUCCESS; its Notification suite
includes an unusually long wall-clock gap, so its elapsed time is not performance
evidence. The XML reports confirm 44 Notification passes and no failures or skips.
Missing Docker did not silently skip integration
tests. The initial focused payment rerun had a timeout, and the first frontend
typecheck found an unused callback parameter; both are recorded above or in private
local logs and were followed by successful corrected gates. No failing run is
relabelled as passing. Java lint/static-analysis plugins and ESLint are not configured.

Principal commands, from repository root unless noted:

```powershell
.\mvnw.cmd --offline --batch-mode --no-transfer-progress -pl services/payment-service '-Dtest=StripePaymentIntegrationTests#shouldPreserveVerifiedSuccessRegardlessOfFailureDeliveryOrder+shouldSerializeConcurrentWebhookDeliveriesWithoutLosingSuccess+shouldResumeADeclinedPaymentByRetrievingOnlyItsBoundIntent' test
.\mvnw.cmd --offline --batch-mode --no-transfer-progress -pl services/payment-service test
.\mvnw.cmd --offline --batch-mode --no-transfer-progress -pl services/order-service '-Dtest=InternalOrderIntegrationTests#shouldRejectLocalCancellationOfCheckoutOrdersWithoutPreventingPayment+shouldPreventLocalCancellationRacingWithPaymentAcknowledgement' test
.\mvnw.cmd --offline --batch-mode --no-transfer-progress -pl services/order-service test
.\mvnw.cmd --offline --batch-mode --no-transfer-progress -pl services/cart-service '-Dtest=CartConsumptionIntegrationTests#shouldPreservePostSnapshotEditsWithoutBlockingPaidConsumption' test
.\mvnw.cmd --offline --batch-mode --no-transfer-progress -pl services/cart-service,services/checkout-service test
.\mvnw.cmd --offline --batch-mode --no-transfer-progress -pl services/checkout-service '-Dtest=CheckoutHttpClientTests#shouldInitializeTheSamePaymentIdentityAndRedactClientSecretFromDiagnostics' test
.\mvnw.cmd --offline --batch-mode --no-transfer-progress -pl services/checkout-service test
.\mvnw.cmd --offline --batch-mode --no-transfer-progress -pl services/checkout-service '-Dtest=CheckoutHttpClientTests' test
.\mvnw.cmd --offline --batch-mode --no-transfer-progress clean verify
.\mvnw.cmd --batch-mode --no-transfer-progress clean verify
.\mvnw.cmd --offline --batch-mode --no-transfer-progress -pl services/catalog-service '-Dtest=ShoppingAssistantBrowserE2E' test
docker compose --env-file .env.example config --quiet
docker compose --parallel 1 build
docker compose --parallel 1 build api-gateway
docker compose --parallel 1 build checkout-service
$env:COMPOSE_PARALLEL_LIMIT = '1'
py -B infrastructure/system-tests/run.py --pause-default-stack
py -B infrastructure/system-tests/browser.py
# In frontend/:
npm.cmd run typecheck
npm.cmd run typecheck:e2e
npm.cmd run format:check
npm.cmd test
npm.cmd run test:security
npm.cmd run build
npm.cmd run test:browser -- --project=chromium-desktop
npm.cmd audit --json
```

Maven dependency-plugin 3.10.0 `list` exported an ignored local inventory; an
ignored standard-library Python script queried OSV's batch API using only public
package coordinates/versions. The initial query identified bcprov-jdk18on 1.81.1.
Upstream advisories and Maven Central artifact availability were checked before the
1.85 override; the final resolved inventory and query confirm the patch. This is
an advisory snapshot, not a penetration test or a container/JDK vulnerability scan.
Provider references: [name-constraints advisory](https://github.com/advisories/GHSA-9pwp-9qqc-pr26)
and [ASN.1 depth advisory](https://github.com/advisories/GHSA-qp49-qgx5-5m26).

### Security, reproducibility and remaining boundaries

The final exact-value scan compared 16 configured private values against current
repository files and reachable Git blobs without printing the values; no matches
were found. This does not certify absence of unknown secrets or unreachable history.
Private logs, generated build outputs, fixtures and scanner scratch files remain
ignored. No application license was selected. Owner review of Git author identities
and retirement of the previously disclosed test webhook secret remain manual.

Existing already-paid FAILED/FULFILLMENT_REQUIRED or CANCELLED data requires explicit
provider reconciliation; this change does not invent paid truth, redrive exhausted
outboxes or rewrite historical commercial state. Reservation expiry, replacement
payment attempts, refunds and coordinated cancellation remain unimplemented and
documented. TLS, ingress, backups, retention, key rotation and deployment abuse
controls still need deployment review. Source publication is separate from deployment.

Real Stripe acceptance, a cold first-clone setup, hosted GitHub CI, other browser
engines, container OS vulnerability scanning and independent penetration testing
are not claimed by these local gates. The real-backend browser gate used actual
services and PostgreSQL with an explicitly simulated payment provider. Its optional
real Stripe purchase was not executed and is not included in the nine passes.

Final clean Maven counts, extracted from the Surefire XML reports:

| Service | Passed | Failed / errors / skipped |
| --- | ---: | --- |
| Catalog | 316 | 0 / 0 / 0 |
| Inventory | 160 | 0 / 0 / 0 |
| Cart | 100 | 0 / 0 / 0 |
| Order | 93 | 0 / 0 / 0 |
| Payment | 171 | 0 / 0 / 0 |
| Checkout | 121 | 0 / 0 / 0 |
| Identity | 69 | 0 / 0 / 0 |
| Gateway | 60 | 0 / 0 / 0 |
| Notification | 44 | 0 / 0 / 0 |
| **Total** | **1,134** | **0 / 0 / 0** |


### Remaining issues and owner actions

| Severity / context | Location | Recommended action |
| --- | --- | --- |
| HIGH if affected historical purchases exist | Payment/Checkout/Order persisted FAILED, FULFILLMENT_REQUIRED or CANCELLED records | Reconcile against provider records before reusing existing commerce data; use an explicitly reviewed recovery procedure. No historical repair was attempted. |
| MEDIUM, operational scope | Checkout reservations and exhausted outboxes; ADR 0013 remaining limits | Define reservation expiry, operator recovery, cancellation and refunds before offering a live store. These are documented unimplemented workflows, not guarantees supplied by this patch. |
| MEDIUM, verification boundary | Optional real Stripe browser scenario | Run with Stripe test-mode credentials and inspect provider outcomes before relying on a deployed payment integration. The simulated-provider passes do not replace this check. |
| MEDIUM, credential hygiene | Previously disclosed local test webhook credential | Retire the disclosed value before reuse; rotation/revocation was not performed or verified. The current repository/history scan found no configured-value matches. |
| LOW, publication decision | Repository root (no application LICENSE) | Choose a license deliberately or publish with all rights reserved; no license was invented. |
| LOW, privacy decision | Git author metadata | Review the non-noreply author identities before publication; any history changes require a separate explicit decision. |
| LOW, reproducibility evidence | Fresh clone / hosted CI / other browser engines | Run from a cold clone and inspect hosted CI; local verification used this Windows host and a populated dependency cache. |
| MEDIUM, production deployment only | Runtime/ingress/container environment | Review TLS, abuse controls, backups, retention, key rotation and container/JDK advisories before live deployment. No independent penetration test or OS scan was performed. |

### Architecture, presentation and engineering assessment

The focused changes preserve service ownership, controller/application/domain
responsibilities, existing row locks and transaction boundaries. Revision metadata
solves a concrete provenance problem without a unit ledger or new shared model.
The explicit retention trade-off is simpler to explain and test than inferring
which fungible Cart units a later edit intended to keep. The remaining orchestration
and recovery scope is substantial and should not be represented as a complete store.

README, architecture, API contracts, ADRs and test instructions now describe the
same behavior. Existing historical review text is labeled historical. Local links
and whitespace are checked; build products, private configuration, browser artifacts
and temporary audit scripts are ignored. The exact manifest below includes carried
over audit fixes rather than attributing them to newly discovered remediation.

| Category | Score / 10 | Evidence and limits |
| --- | --- | --- |
| Functional correctness | 8.5 | Signed-event ordering, identity/money checks, row contention and post-snapshot edits have regression coverage; historical recovery and several commerce workflows remain manual/unimplemented. |
| Testing | 9 | Full service suite, real PostgreSQL, Docker resilience, controlled and real-backend Chromium gates; real Stripe and other engines remain unexecuted. |
| Security | 8 | Signature/authorization checks, configured-value history scan and zero reported dependency matches after patches; no independent penetration or container/JDK scan and credential retirement remains manual. |
| Architecture and Clean Code | 8.5 | Small domain/adapter changes preserve existing boundaries and local transactions; distributed recovery still requires operational procedures. |
| Documentation | 8.5 | Contracts, migration order, conservative Cart semantics, exact changes and failed-run evidence are documented; deployment work is explicitly bounded. |
| Repository hygiene | 8.5 | No generated/private content introduced, staged changes or history rewrites; licensing and author privacy remain owner decisions. |
| Reproducibility | 8 | Clean local Maven, Docker images and full-stack gates executed; cold clone, uncached dependency acquisition and hosted CI were not independently reproduced. |
| Overall portfolio quality | 8.5 | Concrete concurrency/recovery defects are explained and reproduced, with focused fixes and candid limits; the project remains a portfolio implementation rather than a fully operated commercial platform. |

Scores are engineering assessments, not proof of complete correctness or security.

### Final verdict

**READY WITH MINOR IMPROVEMENTS** for public source review as a clearly scoped
portfolio project. The demonstrated payment, cancellation, Cart provenance and
dependency defects have focused fixes with executed regression and full-stack
verification. No known unresolved source-publication blocker was identified by
these checks. Licensing, author privacy and credential-retirement decisions remain
explicit owner actions. This verdict does not certify production readiness or
authorize deployment with unreconciled historical purchases.

All 48 changed/new paths are accounted for below. The final diff/whitespace and
local-link checks passed; no generated artifacts, private configuration, staged
changes, commits, pushes or history/visibility changes were introduced.

### Exact change manifest

Paths are relative to the repository root. The Catalog price tests/validation and
Router package changes were already present from the preceding audit and are
retained and verified here. All other paths implement or document this remediation.

| File | Purpose |
| --- | --- |
| `README.md` | Align current contracts, architecture, decisions and verification evidence |
| `docs/architecture.md` | Align current contracts, architecture, decisions and verification evidence |
| `docs/decisions/0005-stripe-idempotency-and-webhooks.md` | Align current contracts, architecture, decisions and verification evidence |
| `docs/decisions/0007-reliable-payment-success-fulfillment.md` | Align current contracts, architecture, decisions and verification evidence |
| `docs/decisions/0013-payment-order-and-cart-recovery.md` | Align current contracts, architecture, decisions and verification evidence |
| `docs/frontend-api-contract.md` | Align current contracts, architecture, decisions and verification evidence |
| `docs/public-release.md` | Align current contracts, architecture, decisions and verification evidence |
| `docs/system-testing.md` | Align current contracts, architecture, decisions and verification evidence |
| `frontend/README.md` | Align current contracts, architecture, decisions and verification evidence |
| `frontend/package-lock.json` | Retain patched React Router resolution |
| `frontend/package.json` | Retain patched React Router resolution |
| `frontend/src/pages/Checkout.tsx` | Same-checkout decline retry, polling and meaningful UI regression assertions |
| `frontend/src/test/checkout.test.tsx` | Same-checkout decline retry, polling and meaningful UI regression assertions |
| `infrastructure/system-tests/run.py` | Verify repaired workflows across real services with the simulated provider |
| `services/api-gateway/pom.xml` | Patch existing transitive Bouncy Castle provider |
| `services/cart-service/src/main/java/com/commercecore/cart/api/CartController.java` | Cart revision provenance, conditional cleanup, migration or regression coverage |
| `services/cart-service/src/main/java/com/commercecore/cart/api/CartItemResponse.java` | Cart revision provenance, conditional cleanup, migration or regression coverage |
| `services/cart-service/src/main/java/com/commercecore/cart/api/InternalCartConsumptionController.java` | Cart revision provenance, conditional cleanup, migration or regression coverage |
| `services/cart-service/src/main/java/com/commercecore/cart/application/ConsumeCheckoutCartService.java` | Cart revision provenance, conditional cleanup, migration or regression coverage |
| `services/cart-service/src/main/java/com/commercecore/cart/infrastructure/persistence/Cart.java` | Cart revision provenance, conditional cleanup, migration or regression coverage |
| `services/cart-service/src/main/java/com/commercecore/cart/infrastructure/persistence/CartItem.java` | Cart revision provenance, conditional cleanup, migration or regression coverage |
| `services/cart-service/src/main/resources/db/migration/V5__track_cart_item_revisions.sql` | Cart revision provenance, conditional cleanup, migration or regression coverage |
| `services/cart-service/src/test/java/com/commercecore/cart/CartConsumptionIntegrationTests.java` | Cart revision provenance, conditional cleanup, migration or regression coverage |
| `services/cart-service/src/test/java/com/commercecore/cart/CartDatabaseIntegrationTests.java` | Cart revision provenance, conditional cleanup, migration or regression coverage |
| `services/cart-service/src/test/java/com/commercecore/cart/CartHttpIntegrationTests.java` | Cart revision provenance, conditional cleanup, migration or regression coverage |
| `services/cart-service/src/test/java/com/commercecore/cart/CartRevisionMigrationIntegrationTests.java` | Cart revision provenance, conditional cleanup, migration or regression coverage |
| `services/catalog-service/src/main/java/com/commercecore/catalog/application/ProductInputValidation.java` | Retain and verify exact Catalog price validation |
| `services/catalog-service/src/test/java/com/commercecore/catalog/ProductHttpIntegrationTests.java` | Retain and verify exact Catalog price validation |
| `services/catalog-service/src/test/java/com/commercecore/catalog/application/ProductInputValidationTests.java` | Retain and verify exact Catalog price validation |
| `services/checkout-service/src/main/java/com/commercecore/checkout/application/CheckoutPlanner.java` | Persist/transport Cart snapshot revisions or adapt related test fixtures |
| `services/checkout-service/src/main/java/com/commercecore/checkout/domain/CheckoutLine.java` | Persist/transport Cart snapshot revisions or adapt related test fixtures |
| `services/checkout-service/src/main/java/com/commercecore/checkout/infrastructure/http/CartClient.java` | Persist/transport Cart snapshot revisions or adapt related test fixtures |
| `services/checkout-service/src/main/java/com/commercecore/checkout/infrastructure/http/PaymentClient.java` | Accept validated declined-Intent resumption while retaining identity/money checks |
| `services/checkout-service/src/main/java/com/commercecore/checkout/infrastructure/persistence/CheckoutStore.java` | Persist/transport Cart snapshot revisions or adapt related test fixtures |
| `services/checkout-service/src/main/resources/db/migration/V5__retain_cart_snapshot_revisions.sql` | Persist/transport Cart snapshot revisions or adapt related test fixtures |
| `services/checkout-service/src/test/java/com/commercecore/checkout/CheckoutFulfillmentIntegrationTests.java` | Persist/transport Cart snapshot revisions or adapt related test fixtures |
| `services/checkout-service/src/test/java/com/commercecore/checkout/CheckoutHttpClientTests.java` | Verify Cart revision transport and Payment resumption response contracts |
| `services/checkout-service/src/test/java/com/commercecore/checkout/CheckoutIntegrationTests.java` | Persist/transport Cart snapshot revisions or adapt related test fixtures |
| `services/checkout-service/src/test/java/com/commercecore/checkout/CheckoutMetricsIntegrationTests.java` | Persist/transport Cart snapshot revisions or adapt related test fixtures |
| `services/checkout-service/src/test/java/com/commercecore/checkout/CheckoutNotificationOutboxIntegrationTests.java` | Persist/transport Cart snapshot revisions or adapt related test fixtures |
| `services/checkout-service/src/test/java/com/commercecore/checkout/CustomerAuthorizationIntegrationTests.java` | Persist/transport Cart snapshot revisions or adapt related test fixtures |
| `services/order-service/src/main/java/com/commercecore/order/api/ApiExceptionHandler.java` | Reject unsafe local cancellation or verify lifecycle/concurrency behavior |
| `services/order-service/src/main/java/com/commercecore/order/infrastructure/persistence/Order.java` | Reject unsafe local cancellation or verify lifecycle/concurrency behavior |
| `services/order-service/src/test/java/com/commercecore/order/InternalOrderIntegrationTests.java` | Reject unsafe local cancellation or verify lifecycle/concurrency behavior |
| `services/payment-service/src/main/java/com/commercecore/payment/application/stripe/CreateStripePaymentIntentService.java` | Monotonic verified Stripe outcomes, same-Intent resumption or webhook regressions |
| `services/payment-service/src/main/java/com/commercecore/payment/application/stripe/ProcessStripeWebhookService.java` | Monotonic verified Stripe outcomes, same-Intent resumption or webhook regressions |
| `services/payment-service/src/main/java/com/commercecore/payment/infrastructure/persistence/PaymentAttempt.java` | Monotonic verified Stripe outcomes, same-Intent resumption or webhook regressions |
| `services/payment-service/src/test/java/com/commercecore/payment/StripePaymentIntegrationTests.java` | Monotonic verified Stripe outcomes, same-Intent resumption or webhook regressions |
