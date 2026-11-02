# Full product browser and integration validation

Started: 2026-10-28. Final review: 2026-11-01. Local validation evidence, not
production-readiness certification. See
[security revalidation](frontend-security-revalidation.md) for the complementary
30-point audit. PASS below always names its actual boundary; simulated provider
results never mean a real Stripe sandbox payment.

**Historical baseline (2026-11-01): FAIL for complete real-provider validation.**
The release-hardening follow-up below records the subsequent verified visible
Stripe sandbox purchase. No public-release-readiness claim is made.

1. **Baseline - PASS.** Branch `test/full-product-e2e`, HEAD `c3c44b6`,
   initially clean. Existing frontend/backend contracts and engineering rules
   reviewed. No commit/push, migration, backend application or architecture
   change.
2. **Tools - PASS.** Java 21 / Boot 4.1.2 unchanged. Node 24.15.0, npm 11.12.1,
   TypeScript 7.0.2, React 19.3.1, Vite 8.3.5, Vitest 5.0.5. Playwright 1.64.1
   and Node types 24.19.2 are exact dev pins. Pinned browser versions: Chromium
   156.0.8078.4, Firefox 157.0, WebKit 27.2.
3. **Architecture - PASS.** Three explicit boundaries: controlled API/provider
   UI matrix; real Gateway/PostgreSQL/ADMIN browser suite using the existing
   isolated system lifecycle; separately gated external Stripe browser test.
   Role/label locators, observable state waits, no arbitrary sleeps or automatic
   retries. Controlled failures retain traces/screenshots; real-auth evidence
   retains only safe metadata and no browser snapshots, HAR, auth state, video
   or trace.
4. **Fixtures/cleanup - PASS (residuals documented).** Isolated data uses unique
   run namespaces and the established operator-only Identity test ADMIN
   bootstrap. Catalog/Cart/checkout mutations go through public authenticated
   contracts. The existing exact-run cleanup handles durable workflow records
   and removes only owned mail/data, without deleting volumes. Journals contain
   IDs/namespaces, never credentials, and merge across Playwright worker
   restarts. A discovered restart-overwrite problem was fixed; five lost owned
   Identity labels from the interrupted isolated run were recovered by exact run
   prefix and cleaned using the existing lifecycle. Previous audit: two
   synthetic users/two empty carts; initial normal-stack browser probe: five
   additional users/two empty carts. Public user/cart deletion does not exist,
   so those normal-stack residuals remain documented, not manually erased. Their
   observed refresh families were revoked.
5. **Authentication - PASS (local real backend).** Browser registration, login,
   invalid login, protected navigation, logout/re-login/reload and invalid
   bearer denial verified. Memory-only session behavior is intentional. Real
   refresh rotation is triggered by a controlled one-time 401 challenge;
   actually waiting fifteen minutes for JWT expiry was NOT EXECUTED. Cross-user
   lifecycle races also have existing component security evidence, not a claimed
   all-tab browser proof.
6. **Session races - PASS (controlled browser + existing security tests).**
   Delayed private response after logout, concurrent refresh single flight and
   refresh rejection/clearing. Existing tests cover late login/identity, hung
   refresh and switching authentication generations. No stale private result may
   populate the next session. Multiple independent physical browser tabs were
   NOT EXECUTED.
7. **Catalog - PASS (controlled matrix + real API).** Empty/populated states,
   pagination, category filtering, details, price, 180-character names, missing
   product and backend failures. No invented photos, stock, reviews or
   discounts.
8. **Cart - PASS (controlled + real).** Add, double-click guard, quantity
   replace, remove/empty, owned persistence, 100 distinct lines and cross-owner
   hidden 404. The 100-line bound is a real API assertion inside the browser
   suite, not 100 repeated UI clicks. Unknown Catalog references are permitted
   by the existing Cart contract; those quantity/ownership checks do not assert
   Catalog validation. Unknown mutation outcomes are never automatically
   retried.
9. **Checkout/idempotency - PASS (real backend, simulated provider).** Real
   browser initiates through Gateway. Test forwarding loses the first real
   response; same-key replay must retain Checkout/Order/Payment identities.
   Backend amount 12.3400 RON is checked, never supplied as an authoritative
   browser total. Reload requires re-login and resumes stored non-authorizing
   references. Namespaced test keys remain opaque valid idempotency values.
   Fixtures seed only an opaque recovery reference, preserving native UUID
   generation for application and Stripe.js consumers.
10. **Automated provider - PASS (real backend, simulated provider).** Only
    provider JavaScript and external provider protocol are simulated; React,
    Gateway, owned databases, production signature verification, outboxes and
    fulfillment run normally in the isolated environment. Client-side
    confirmation first displays waiting; a separately authenticated Node-only
    loopback operator control submits the signed simulated webhook. It is not an
    application endpoint or browser API.
11. **Real Stripe - FAIL (browser automation, before confirmation).** On
    2026-11-01 local sandbox keys and a public test key were present. Stripe CLI
    1.55.1 listener preflight matched SDK event version `2026-09-30.endive`. The
    explicit isolated `browser.py --stripe` run created one owned real sandbox
    PaymentIntent, then timed out locating the official Card number field at
    Checkout. No confirmation was submitted, no successful webhook/real
    fulfillment is claimed. Read-only provider verification returned
    `livemode=false`, `requires_payment_method`, `amount_received=0`. The source
    of widget/selector availability remains undetermined; this is not asserted
    to be a backend regression or invalid keys. No retry/confirmation followed,
    respecting the prior sandbox stop-on-error instruction. Owned backend
    fixtures were cleaned. The unconfirmed Intent remains in Stripe test
    history; its ID is retained only in ignored provider-resource evidence. It
    must not be used to resume the cleaned-up CommerceCore purchase.
    Consequently the full real-provider definition of done is **not achieved**.
12. **Order/fulfillment - PASS (real backend, simulated provider).** Existing
    verifier checks immutable product/price snapshot, Order PAID, Payment
    SUCCEEDED, inventory COMMITTED, Checkout COMPLETED, consumed Cart and one
    logical order/payment/consumption.
13. **Notification - PASS (real backend, simulated provider).** Durable
    completion/outbox delivery, Notification SENT and exactly one owned Mailpit
    confirmation, including duplicate signed webhook handling. UI explicitly
    separates fulfillment from email delivery.
14. **ADMIN - PASS (real isolated backend).** Isolated legitimate ADMIN browser
    login, Category creation, Product create/edit/delete, form validation, stock
    adjustment and `409 CATEGORY_IN_USE` explanation; public API state verifies
    mutations. Inventory initialization already has existing component/backend
    tests; it is not claimed as newly verified browser coverage. Normal-stack
    operator ADMIN credentials remain unavailable; the isolated test identity is
    not a shortcut.
15. **Authorization - PASS.** Real anonymous and USER denials, protected routes,
    invalid bearer and Cart ownership. Existing system initiation assertions
    cover other-owner/admin attempts against Cart/Checkout/Order/Payment. No
    browser state can replace backend authorization, and no machine issuance is
    proxied.
16. **Errors - PASS.** Controlled browser 400/401/403/404/408/409/503/504,
    connection failure, malformed JSON and invalid list envelope. Three
    application corrections: safe JSON decode errors, explicit page-envelope
    rejection and one submitted add-to-bag action per displayed quantity.
    Database/business logic untouched.
17. **Accessibility - PASS within tested pages.** axe checks storefront/account
    at all five projects, keyboard dialog opening/Escape/focus restoration,
    labels, status/alert regions, reduced motion and document-width assertions.
    Decorative aria-hidden auth monogram is explicitly excluded from text
    contrast, not a global disabled rule. Small auth intro text darkened to meet
    contrast. No WCAG certification or exhaustive assistive-technology
    evaluation is claimed.
18. **Responsive - PASS within the matrix.** Chromium 375x812, 768x1024 and
    1440x1000; Firefox/WebKit desktop. Catalog, details, auth, Cart, checkout
    and admin dialog/mobile navigation are exercised. Concurrent Windows native
    input was unreliable; ten serial focused repetitions passed, followed by the
    full 270-case serial matrix. Windows uses one worker. Linux/CI permits two
    workers (WebKit remains capped at one). No sleeps/retries hide failures.
19. **Security - PASS (scope limitations documented).** 25-case subset, bundle
    sentinels, current source/history/exact-value review, scoped bearer traffic
    and no stored client secret. Real-auth reporter omits error payloads/step
    values. Local files stay ignored. Fresh Vite private-file probes pass after
    restarting one stale development process. Console forwarding now disabled.
    See companion audit.
20. **Resilience - PASS at stated boundaries.** Controlled
    pending/failed/recovery- required states, delayed confirmation, status 503
    and refresh recovery. Existing 20-case deterministic backend suite passes
    outage/restart/outbox/SMTP/lease/ duplicate-delivery/overselling scenarios.
    No second chaos framework was added. Real provider
    cancellation/decline/3DS/recovery flows were NOT EXECUTED after the stopped
    sandbox browser failure; no coordinated cancellation/refund invented.
21. **Stability - PASS: 270/270 (27 scenarios x five projects x two
    repetitions).** All retained failed attempts remain in local safe status
    logs. Fixture email local-part length, namespace collisions, worker-restart
    journaling, mobile locator synchronization and WebKit keyboard focus were
    corrected. A Vite config change during running tests invalidated one run.
    Real ADMIN locators were corrected for CSS-generated name prefixes and the
    native Category combobox. Header instrumentation now inspects API and
    external requests, excluding disposable local assets during reload. Final
    real deterministic suite: 8 PASS, one opt-in external case NOT EXECUTED,
    zero FAIL. The separate real Stripe run failed before card confirmation, as
    described above. Zero retries. The 270-case controlled matrix is retained
    from 2026-10-28; the corrected real suite and frontend
    static/unit/security/build gates passed on 2026-11-01.
22. **CI - PASS locally / NOT EXECUTED on GitHub.** New frontend job runs npm
    ci, strict typechecks, Prettier, unit/security/build gates and controlled
    Chromium. Official actions pinned to verified commit hashes. No
    Docker/ADMIN/Stripe secret required for ordinary UI PR checks; existing Java
    job unchanged. No unsafe upload of real-auth artifacts. GitHub execution
    requires a future push.
23. **Performance - PASS as inspection, not a benchmark.** Actual production JS
    approximately 361.50 kB / 113.03 kB gzip; CSS approximately 22.58 kB / 5.84
    kB gzip. No production maps, photo/font/analytics scripts or performance
    framework. Stripe pure loader avoids script insertion during public Catalog
    browsing. Query cache shares category/product requests; no unexplained
    fetch/re-render optimization was introduced. No Lighthouse/Core Web Vitals
    guarantee.
24. **Exact file changes.**

    Content changes to existing files:

    - `.gitattributes`
    - `.github/workflows/ci.yml`
    - `README.md`
    - `frontend/README.md`
    - `frontend/package-lock.json`
    - `frontend/package.json`
    - `frontend/scripts/security-check.mjs`
    - `frontend/src/api/catalog.ts`
    - `frontend/src/api/client.ts`
    - `frontend/src/pages/ProductDetail.tsx`
    - `frontend/src/styles.css`
    - `frontend/vite.config.ts`

    New files:

    - `docs/frontend-security-revalidation.md`
    - `docs/full-product-e2e.md`
    - `frontend/e2e/controlled-fixture.ts`
    - `frontend/e2e/controlled.spec.ts`
    - `frontend/e2e/provider-fixture.ts`
    - `frontend/e2e/real.spec.ts`
    - `frontend/e2e/safe-reporter.ts`
    - `frontend/e2e/tsconfig.json`
    - `frontend/playwright.config.ts`
    - `frontend/playwright.real.config.ts`
    - `frontend/playwright.vite.config.ts`
    - `infrastructure/system-tests/browser.py`

    LF normalization only (no semantic Git diff), matching the frontend
    attributes rule and existing EditorConfig; Windows status may show these
    until attributes are indexed:

    - `frontend/.env.example`
    - `frontend/.prettierignore`
    - `frontend/.prettierrc.json`
    - `frontend/index.html`
    - `frontend/scripts/smoke.mjs`
    - `frontend/src/App.tsx`
    - `frontend/src/api/codec.ts`
    - `frontend/src/api/operations.ts`
    - `frontend/src/api/types.ts`
    - `frontend/src/auth/AuthProvider.tsx`
    - `frontend/src/components/CategoryPicker.tsx`
    - `frontend/src/components/layouts.tsx`
    - `frontend/src/components/ui.tsx`
    - `frontend/src/hooks/useCart.ts`
    - `frontend/src/hooks/useCategories.ts`
    - `frontend/src/main.tsx`
    - `frontend/src/pages/Account.tsx`
    - `frontend/src/pages/AdminCatalog.tsx`
    - `frontend/src/pages/AdminInventory.tsx`
    - `frontend/src/pages/Cart.tsx`
    - `frontend/src/pages/Checkout.tsx`
    - `frontend/src/pages/Storefront.tsx`
    - `frontend/src/test/accessibility.test.tsx`
    - `frontend/src/test/admin.test.tsx`
    - `frontend/src/test/auth.test.tsx`
    - `frontend/src/test/cart.test.tsx`
    - `frontend/src/test/checkout.test.tsx`
    - `frontend/src/test/client.test.ts`
    - `frontend/src/test/codec.test.ts`
    - `frontend/src/test/render.tsx`
    - `frontend/src/test/security.test.tsx`
    - `frontend/src/test/setup.ts`
    - `frontend/src/test/storefront.test.tsx`
    - `frontend/tsconfig.json`

25. **Commands/results.**
    `mvnw.cmd --batch-mode --no-transfer-progress clean verify`: BUILD SUCCESS,
    XML totals 997 tests, zero failure/error/skip. Existing
    `py infrastructure/system-tests/run.py --pause-default-stack`: 20/20 PASS.
    Frontend typecheck/typecheck:e2e/format:check: PASS; npm test: 43 PASS;
    test:security: 25 PASS plus sentinel/config checks; production build: PASS;
    npm audit: zero advisories. Browser matrix and isolated runner results
    above. The real-run evidence is
    `.local/system-tests/da32b4eaf10f4add9d4b8d35d2ad3c44/result.json`; its
    monitoring/privacy and exact-owned cleanup scenarios also passed. Read-only
    smoke: 8/8 PASS. Restored normal runtime: 13/13 healthy, Prometheus 9/9 UP,
    Grafana 11/11 panels with finite numeric samples. Fresh HTTP read traffic
    warmed post-restart histograms; no metrics or business records were
    fabricated. Git diff/check/stat/staged and source/artifact/history privacy
    checks passed. Index is empty. No separate ESLint command exists. Backend
    suites were not rerun for browser/security-only edits.
26. **Remaining validation - FAIL / NOT EXECUTED.** Real Stripe browser
    card-field automation failed; actual confirmation, real webhook/fulfillment
    and external decline/cancellation/3DS behavior remain unverified.
    Credentials are configured, not falsely classified as missing. Isolated
    ADMIN passed through the existing authorized workflow; no normal ADMIN
    password was obtained.
27. **Risks/limits.** In-memory tokens remain accessible to malicious
    same-origin scripts/extensions. Shared-tab resource references remain until
    cleared. Local HTTP is not production TLS/CSP. Old dev processes must be
    restarted after hardening. Normal-stack synthetic account/cart residuals are
    recorded above. Deep arbitrary-schema validation and full
    physical-device/a11y coverage are outside this milestone. No production
    readiness or security certification.
28. **One recommended commit.**
    `test(frontend): add browser integration and security checks`.


## Release hardening follow-up ? 2026-11-02

This follow-up preserves the preceding milestone and its working tree on
`test/full-product-e2e` (`c3c44b6`). Historical results above describe their own
runs; the evidence below records the subsequent engineering fixes.

### Checkout rejection and recovery

The frontend stored its idempotency key before POST but learned the Checkout UUID
only from successful responses. A legacy FAILED session therefore returned 409
forever without exposing the reference needed for GET. Reloading or restarting
containers could not repair the retained reference. Owned conflict responses now
include the Checkout UUID only after customer/Cart binding is verified. Cross-user
and different-Cart conflicts do not expose it.

GET exposes `restartAllowed` only for FAILED: the existing state machine reaches
that state before Order/Payment initialization, after planning rejection or
completed Inventory compensation. The browser first obtains owned status, stops
terminal POST replays, and rechecks this permission when the user explicitly
requests recovery. Only that owner's checkout reference is removed. Cart/auth
state is preserved; the next deliberate preparation creates a new key. Unknown
status, pending/failed PaymentAttempts, compensation and fulfillment recovery do
not permit replacement. Preallocated Order/Payment UUIDs no longer trigger reads
of rows that have not been created in pre-payment failed stages.

Read-only normal-runtime inspection found six FAILED sessions, three with
preallocated IDs, zero Orders and zero PaymentAttempts. Historical first-error
logs do not establish each original rejection reason. Controlled tests reproduce
planning rejection without IDs and stock rejection with IDs; both stop before
Order/Payment calls. For the reported 99.90 RON amount, three planned lines
reference one Product, with three persisted cancellation fences and no reservation
rows. Current stock is 12 on hand / 0 reserved against planned quantity 1. These
are present-day observations, not recovered historical stock values: correcting
stock/configuration cannot make the old terminal key resumable. Missing Stripe
settings occur later and cannot explain those FAILED transitions. Review of the Checkout state-transition history back to its
initial orchestration commit confirmed the same pre-payment FAILED invariant.
Absence of downstream rows alone is not evidence about an
external provider outcome and is never used as restart permission.

### Payment configuration and browser integration

Payment checks its API and webhook configuration before persisting a new
PaymentAttempt. Missing configuration returns a safe 503; Checkout retains its
existing identities/key for resumption after operator repair. Input identity
validation still precedes configuration checks. The first full build caught a
400-to-503 precedence regression; the shared identity guard corrected it, and the
subsequent full build passed. No migration, dependency or version change was made
by this follow-up.

Stripe confirmation is disabled until Payment Element readiness, with a safe load
failure message. The installed SDK documents `elements.submit()` before
confirmation; the form now awaits this pre-validation and stops if it rejects the
details. A focused regression proves that rejection neither calls confirmation
nor reinitiates Checkout. Read-only official-widget probes established that browser locale
affected both frame titles and card-field labels: Romanian active frames differed
from the English selectors, and transient frames could be hidden. The real test
now uses explicit `en-US`, the visible payment frame, Card selection and the exact
billing Country control (distinct from Link country-code selection). This changes test
configuration, not production payment behavior. No payment was submitted by the
failed selector diagnostics; only fresh test-owned Intents may be confirmed by
the complete sandbox journey.

### Verification completed for the follow-up

| Gate | Result |
| --- | --- |
| Full Maven clean verify | PASS: 999 tests, 0 failures/errors/skips |
| Distributed deterministic suite | PASS: 20/20 scenarios, run `59c265bc7c874966810e4fc3321748fa` |
| Real-backend browser suite, explicitly simulated provider | PASS: 9/9; Stripe case intentionally separate |
| Focused initial backend regression | PASS: 56 tests |
| Frontend unit/component suite | PASS: 50 tests |
| Frontend security regression | PASS: 32 tests plus sentinel/config build checks |
| Existing controlled Chromium suite | PASS: 27 tests |
| Earlier checkout/payment/responsive cases, five projects, two repeats | PASS: 50 tests, zero retries |
| Post-SDK-fix checkout/provider cases, five projects | PASS: 20 tests, zero retries |
| TypeScript application/E2E checks and formatting | PASS |
| Production frontend build | PASS |
| npm dependency audit | PASS: zero advisories |
| Current source/bundle exact configured-secret comparison | PASS: 494 candidate paths, 3 production artifacts, 15 server values, zero matches |
| Ignored local text-artifact comparison | PASS: 370 artifacts, zero configured-secret matches; final real browser output is metadata-only |
| Reachable history | PASS: 92 commits, 972 blobs, zero configured-secret matches; pattern candidates are established synthetic controls |

Real Stripe browser verification on the final SDK sequence: **PASS (2/2)** in
visible Chromium, run `564f85ab75a64630b090082c8ab16352`, with independent customer,
Cart, Checkout and PaymentAttempt fixtures, zero retries. Both real signed
webhooks led to Payment SUCCEEDED, Order PAID, Checkout COMPLETED, committed
reservations, exactly one Cart consumption per purchase, delivered outboxes and
one Mailpit confirmation each. Replaying each exact real success event caused no
duplicate logical effects. Monitoring, private-log checks (including the actual
client secrets held only in memory) and exact fixture cleanup passed.

The final real-backend browser suite also passed **9/9** with an explicitly
simulated provider, run `cbd81bad95a2467dbd73059fe6765499`. Its separate Stripe case
is intentionally NOT EXECUTED in that mode, and is covered by the real run above.
The new pre-payment rejection test reauthenticates after reload, preserving the
memory-only credential policy, and simulates only the irrelevant provider SDK;
Cart, Inventory, Checkout, authentication and persistence remain real.

Prior diagnostic failures are retained: four selector/locale attempts, two
headless confirmation stalls, and one failed visible repetition before the SDK
pre-validation correction. Two test-setup failures (reload authentication and
external SDK loading with a synthetic key) were corrected without weakening the
network audit. A read-only audit of all eleven owned sandbox Intents found seven
`requires_payment_method` with zero received and four distinct SUCCEEDED test
purchases totaling 4936 minor units RON across the investigation. All were test
mode and their metadata matched the owned attempts. No live payment occurred.

Headless real confirmation was not rerun after the SDK correction. Its earlier
exact stall mechanism was not established; hCaptcha traffic alone did not prove
a visible human challenge. The verified final gate is visible Chromium, without
a CAPTCHA bypass or production payment shortcut. Reproduce it with
`py -3 infrastructure/system-tests/browser.py --stripe --headed --repeat 2`.

Normal runtime verification: **PASS** after recreating only Checkout/Payment from
the final local images. 13/13 containers are healthy, Prometheus has 9/9 targets
UP and all 11 Grafana panels returned finite numeric samples. Read-only real HTTP
traffic warmed the post-restart histograms. The existing frontend on loopback
5173 serves the current recovery/SDK code and configured public test key; its
Gateway smoke passed 8/8. Three private-file probes returned 403; the normal
webhook rejected an unsigned request with 400. Server Stripe settings match the
ignored local settings and are test-only (checked without value disclosure).
Normal business state remains six FAILED Checkouts, zero Orders and zero
PaymentAttempts, matching the initial aggregate observations. No user data was
removed. The test listener was stopped; normal manual payments require the
listener workflow in local-runtime.md.

Detailed local evidence is retained under ignored `.local/full-product-e2e/`.
ESLint is not configured; no new linter or dependency was introduced to imply a
check that does not exist. Existing auth/service capabilities remain intact.

### Current review manifest

This includes preserved prior-milestone work and this follow-up. Git status may
also show frontend line-ending-only changes; the table lists semantic diffs and
new source/documentation files. No local artifacts or credentials are included.

| File | Purpose |
| --- | --- |
| `.gitattributes` | Consistent frontend line endings. |
| `.github/workflows/ci.yml` | Existing frontend quality and controlled-browser CI gates. |
| `README.md` | Accurate current verification status and documentation links. |
| `docs/frontend-api-contract.md` | Owned conflict reference, restart permission and recovery semantics. |
| `docs/frontend-security-revalidation.md` | Existing source/bundle/history privacy review evidence. |
| `docs/full-product-e2e.md` | Baseline, follow-up evidence and complete change manifest. |
| `docs/local-runtime.md` | Stripe prerequisites, correct ports and isolated test workflow. |
| `frontend/README.md` | Development/testing instructions and safe recovery limits. |
| `frontend/e2e/controlled-fixture.ts` | Explicit controlled API fixtures. |
| `frontend/e2e/controlled.spec.ts` | Existing browser contract, accessibility and failure coverage. |
| `frontend/e2e/provider-fixture.ts` | Explicit provider-JavaScript simulation only. |
| `frontend/e2e/real.spec.ts` | Real API/auth/admin/purchase and stock-rejection recovery coverage. |
| `frontend/e2e/safe-reporter.ts` | Secret-safe results and opt-in availability reporting. |
| `frontend/e2e/tsconfig.json` | Strict E2E TypeScript verification. |
| `frontend/package-lock.json` | Locked existing browser-test development dependencies. |
| `frontend/package.json` | Existing pinned browser tooling commands. |
| `frontend/playwright.config.ts` | Controlled cross-browser/responsive matrix. |
| `frontend/playwright.real.config.ts` | Private real integration runner and deterministic Stripe locale. |
| `frontend/playwright.vite.config.ts` | Allowlisted isolated loopback Gateway proxy. |
| `frontend/scripts/security-check.mjs` | Secret/configuration build sentinels and console-forwarding guard. |
| `frontend/src/api/catalog.ts` | Reject malformed pagination envelopes safely. |
| `frontend/src/api/client.ts` | Safe JSON failures and validated owned Checkout conflict context. |
| `frontend/src/api/types.ts` | Fail-closed optional backend restart permission. |
| `frontend/src/pages/Checkout.tsx` | Verified reference-only recovery and documented SDK pre-confirmation validation. |
| `frontend/src/pages/ProductDetail.tsx` | Existing duplicate-add submission guard. |
| `frontend/src/styles.css` | Existing authentication text contrast correction. |
| `frontend/src/test/checkout.test.tsx` | Recovery, uncertainty, permission recheck and SDK validation regressions. |
| `frontend/vite.config.ts` | Existing private diagnostic and test discovery hardening. |
| `infrastructure/system-tests/browser.py` | Isolated lifecycle, provider modes, private-log checks and visible/repeated verification. |
| `services/checkout-service/src/main/java/com/commercecore/checkout/api/ApiExceptionHandler.java` | Add owned Checkout reference to conflict ProblemDetail. |
| `services/checkout-service/src/main/java/com/commercecore/checkout/api/CheckoutResponse.java` | Explicit backend restart permission for pre-payment FAILED. |
| `services/checkout-service/src/main/java/com/commercecore/checkout/application/CheckoutConflictException.java` | Preserve conflict type/cause while attaching owned context. |
| `services/checkout-service/src/main/java/com/commercecore/checkout/application/InitiateCheckoutService.java` | Enrich conflicts only after customer/Cart verification. |
| `services/checkout-service/src/test/java/com/commercecore/checkout/CheckoutIntegrationTests.java` | PostgreSQL/HTTP proof of recoverable pre-payment failure. |
| `services/checkout-service/src/test/java/com/commercecore/checkout/CustomerAuthorizationIntegrationTests.java` | No conflict-reference disclosure across owners. |
| `services/payment-service/src/main/java/com/commercecore/payment/application/EnsurePaymentAttemptService.java` | Shared required-identity guard preserves input rejection precedence. |
| `services/payment-service/src/main/java/com/commercecore/payment/application/InitializeCheckoutPaymentService.java` | Configuration preflight before PaymentAttempt persistence. |
| `services/payment-service/src/test/java/com/commercecore/payment/InternalPaymentIntegrationTests.java` | Missing configuration creates no PaymentAttempt. |

### Final local verification commands

Repository root (run the system/browser gates serially):

```powershell
.\mvnw.cmd --batch-mode --no-transfer-progress clean verify
py -3 infrastructure/system-tests/run.py --pause-default-stack
py -3 infrastructure/system-tests/browser.py
py -3 infrastructure/system-tests/browser.py --stripe --headed --repeat 2
git diff --check
git status --short
git diff --stat
git diff
git diff --staged
```

Inside `frontend/`:

```powershell
npm.cmd run typecheck
npm.cmd run typecheck:e2e
npm.cmd run format:check
npm.cmd test
npm.cmd run test:security
npm.cmd run build
npm.cmd run smoke
npx.cmd playwright test --grep 'checkout|controlled provider'
```

Local startup and normal CLI webhook forwarding are documented in
[local runtime](local-runtime.md) and [frontend setup](../frontend/README.md).
Normal ADMIN credentials, deployment-specific security, real decline/3DS paths,
and unsupported refund/retry/cancellation workflows are not certified by this
successful Visa sandbox journey. There is no production-readiness claim.

Current commit recommendation for the combined reviewed tree:
`fix(checkout): harden recovery and Stripe confirmation`.

Final Git hygiene: whitespace check passed, the index is empty, AGENTS.md and ADRs
are unchanged, and no credential/IDE/cache/build paths are Git candidates. The
38-path manifest includes preserved earlier work; line-ending-only status entries
remain visible without unrelated content edits. No commit or push was performed.

## Payment reliability investigation (2026-11-02)

### A. Baseline

Branch `fix/payment-state-reconciliation`, HEAD `a781bce`, initially clean worktree.
The preceding stabilization is already merged. Its 999 backend tests, system
20/20 and two real browser purchases are historical evidence, not fresh results.

### B. Findings and timeline

The two screenshots previously described as unresolved actually identify the two
successful purchases in isolated run `564f85ab75a64630b090082c8ab16352`.
Matching exact UUIDs against its private provider-resource ledger establishes this;
similar amounts or a generic successful test would not be sufficient.

| Session (redacted reference) | Intent created (UTC) | Success event (UTC) | Fresh provider observation |
| --- | --- | --- | --- |
| Screenshot 1, `03a7a892…` | Nov 1, 23:40:59 | Nov 1, 23:41:13 | succeeded, sandbox, 1234 minor RON received |
| Screenshot 2, `28d4f581…` | Nov 1, 23:41:32 | Nov 1, 23:41:38 | succeeded, sandbox, 1234 minor RON received |

These times are Nov 2, 01:40–01:41 in Europe/Bucharest. A fresh read-only Stripe
GET verified both amounts, currency, `livemode=false`, matching PaymentAttempt
metadata and one matching success event each with `pending_webhooks=0`.
That counter alone does not establish CommerceCore fulfillment.

The retained run report, two browser PASS results and provider ledger supply the
remaining historical evidence. The control callback in
`infrastructure/system-tests/browser.py` waits for Notification SENT, calls
`Suite.assert_completed`, replays the exact owned success event, then repeats
the completion checks. Those checks require Payment SUCCEEDED, Order PAID,
Checkout COMPLETED, reservation COMMITTED, one Order/Payment/Cart consumption,
both source deliveries complete and one logical notification/email.

Classification: intermediate expected pending observations followed by recorded
completion, not demonstrated stranded payments. The precise local webhook/row
transition timestamps and transport acknowledgement history were not retained.
Exact isolated fixture rows were deliberately cleaned after that successful run;
they are not current normal-runtime customer purchases. No historical rows were
recreated or edited. Earlier unrelated diagnostic sessions are not automatically
classified by this evidence.

### C. Root causes

No production defect is demonstrated by these two observations. The earlier
explanation failed to correlate screenshot UUIDs with the test ledger. This is
an evidence interpretation correction, not a reason to change payment state.
No claim is made that every possible payment interruption recovers automatically.

### D. Invariants and existing coverage

| Guarantee | Actual mechanism / relevant existing test |
| --- | --- |
| Immutable payment identity and exact amounts | `StripeIntentReconciler.validate`; signed amount/currency/order/intent mismatch integration cases |
| No new Intent on fulfillment/recovery | Fulfillment/outbox has no Stripe dependency; linked initialization retrieves the same Intent |
| Verified success only | Raw-body SDK signature verification before `ProcessStripeWebhookService.process`; unsupported processing events do not fulfill |
| Monotonic terminal state | `PaymentAttempt.requirePending` rejects terminal changes, including late failure after success |
| Atomic durable success | Payment status, processed event and success outbox share one local transaction; rollback tests inject ledger/outbox insertion failure |
| Duplicate/concurrent delivery | Attempt row lock, event/outbox uniqueness, leased claim token fencing; duplicate-webhook and two-claimant integration cases |
| No false Checkout completion | `FulfillCheckoutService.fulfill` advances Inventory commit, Order paid and Cart consumption before COMPLETED |
| Browser independence | Durable outbox scheduling and forward resume; existing system crash/outage scenarios |
| Ownership | Customer-owned reads and separately scoped machine callback; no public reconciliation endpoint |

An unsupported processing event is acknowledged without mutation; a timeout or
browser exit is not a failure transition. A new failure event after success is
rejected (409), preserving success rather than silently consuming the event.
The existing local FAILED model is intentionally terminal even though Stripe
can reuse an Intent after a declined method. Changing that policy would require
an explicit reviewed retry/cancellation design, not an inferred repair here.

### E. Design decision

Retain existing webhook/outbox recovery. Option A (change transitions) has no
demonstrated incorrect transition to fix. Option B (extend delivery) duplicates
already durable leased delivery for these cases. Option C (new reconciliation)
adds provider calls, concurrency and operational responsibilities without a
stranded verified success in scope. No scheduler, endpoint, dependency or generic
abstraction is justified. Missing webhooks and exhausted/conflicting work remain
explicit operational limitations, not fabricated automatic recovery guarantees.

### F–G. Changes and test-first evidence

Only this existing documentation file changes. No production method, frontend,
schema, dependency, ADR or test expectation changes. No new regression test or
RED/GREEN cycle is claimed because no code defect was established.

### H–J. Consistency, concurrency and provider evidence

Fresh Stripe reads prove provider success and correlation for both exact sessions.
Historical real application checks prove the completed business effects at the
time of the original run. The earlier deterministic 20/20 run separately covers
Checkout outage, Payment crash after claim/lost callback, restart/lease recovery,
duplicate delivery and anti-overselling using a simulated external provider.
It does not establish real-provider outage recovery. A fresh real sandbox outage
purchase was not executed; no new charge or arbitrary historical replay occurred.

### K–L. Review and commands

Existing separation keeps initiation, signature verification, reconciliation,
local persistence and remote delivery distinct. No wrapper or abstraction was
added. Specific errors preserve ambiguity, local transactions exclude remote
HTTP and status reads remain read-only. Existing logging uses fixed diagnostics
and identifiers, not provider bodies. No demonstrated visibility gap required a
logging change.

Executed from the repository root:

```powershell
.\mvnw.cmd --batch-mode --no-transfer-progress -pl services/payment-service,services/checkout-service,services/order-service -am test
.\mvnw.cmd --batch-mode --no-transfer-progress -pl services/payment-service '-Dtest=StripeAmountConverterTests,StripeSdkPaymentGatewayTests' test
docker info --format '{{.ServerVersion}}'
git diff --check
git status --short
git diff --stat
git diff
git diff --staged
```

The reactor test attempt failed in Order: 7 reported tests, 2 passed, 5
infrastructure errors, no assertion failures or skips. Payment and Checkout were
not reached. Testcontainers could not find a valid Docker environment; direct
Docker info returned HTTP 500 from dockerDesktopLinuxEngine. The separate focused
unit run passed 21/21, zero failures/errors/skips (real SDK request construction
with mocked external client, not a real provider transaction).

Private read-only scripts and safe results are under ignored
`.local/payment-reliability-*`. The initial combined investigation obtained Stripe
data but timed out on a Docker DB read; a separate provider-only run completed.
No credentials or client secrets are included in its safe result.

### M. Limitations

BLOCKED: fresh PostgreSQL integration, current normal DB inspection, distributed
system/browser and sandbox outage recovery validation, because Docker is unhealthy.
NOT EXECUTED: full Maven verify (no backend change; infrastructure prerequisite
already failed), new browser flows and new Stripe purchases. Historical successful
runs are not counted as newly passing tests. No production-readiness claim.

### N. Junior developer walkthrough and safe operator escalation

1. `InitiateCheckoutService.initiate` persists one plan and calls Payment;
   `InitializeCheckoutPaymentService.initialize` ensures the fixed attempt.
2. `CreateStripePaymentIntentService.create` uses authoritative values and a stable
   provider key; `AttachStripePaymentIntentService.attach` locks, validates and
   persists the immutable provider ID after the remote call.
3. `StripeWebhookController.receive` verifies raw bytes through the SDK verifier;
   `ProcessStripeWebhookService.process` correlates identity/amount/currency and
   atomically writes success, processed-event identity and outbox.
4. `PaymentOutboxDispatcher.dispatchOne` claims through `PaymentOutboxStore`, calls
   Checkout outside the DB transaction and records a token-fenced result.
5. `FulfillCheckoutService.fulfill` resumes durable steps using the same reservation,
   Order and Cart-consumption identities. Repeated completion is a no-op.
6. This investigation changes documentation only; these existing methods remain
   the implementation. Read-only GET status never creates a payment or fulfills it.

For a future stuck session, first read its owned Checkout/Order/Payment state,
then privately retrieve only its exact linked sandbox Intent and verify immutable
IDs, amount and currency. Inspect processed events and source outbox separately
using each service's own role; never cross-join service databases. Preserve safe
timestamps/correlation before changing anything. Do not publish payloads or keys.
Provider processing/action-required is not success; retain the same payment.
Verified SUCCEEDED with retryable PENDING outbox can resume automatically within
the bounded policy (60-second lease, up to ten claims, capped 300-second backoff).
FAILED/exhausted outbox, FULFILLMENT_REQUIRED, a correlation mismatch, missing
webhook evidence or old ambiguous unlinked Intent requires operator escalation.
Repair the delivery/configuration cause and use a deliberately authorized exact
event recovery procedure; never confirm again, invent success, reset rows or
allocate another Intent to reconcile an old payment. No general retry API exists.

Official references: [Stripe webhook behavior](https://docs.stripe.com/webhooks)
and [PaymentIntent lifecycle](https://docs.stripe.com/payments/paymentintents/lifecycle).
Their provider guarantees do not replace the service-owned transaction evidence.

### O. Final Git scope

Only `docs/full-product-e2e.md` is modified; local evidence is ignored. No source,
test, migration, secret, generated artifact or configuration enters the diff.
Recommended commit: `docs(payments): record pending-session reliability evidence`.
No commit or push is performed.
