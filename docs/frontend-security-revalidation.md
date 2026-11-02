# Frontend security revalidation

Started: 2026-10-28. Final revalidation: 2026-11-01. Companion to
[the original audit](frontend-security-audit.md) and
[browser validation](full-product-e2e.md). This is a local evidence-based
review, not a penetration test, security certification or production-readiness
claim.

1. **Branch and baseline.** `test/full-product-e2e`, HEAD `c3c44b6`. The
   original browser task started clean. This additional audit started with that
   task's uncommitted browser tests, CI/configuration and focused frontend
   corrections. Those changes were preserved. Index was empty; no
   commit/push/history rewrite.
2. **Versions.** React/DOM 19.3.1, Router 7.18.4, Query 5.105.0, Stripe React
   7.0.1, Stripe.js 10.2.0, lossless-json 4.3.3, Vite 8.3.5, TypeScript 7.0.2,
   Vitest 5.0.5, axe-core 4.14.0. New browser tooling: Playwright **1.64.1**,
   Node types **24.19.2**, both exact pins. Node 24.15.0, npm 11.12.1, Python
   3.14.4. No Java/dependency upgrade.
3. **Coverage.** All 43 tracked frontend files plus new browser files,
   manifests, lockfile, configuration,
   API/auth/hooks/pages/components/tests/scripts, production dist, relevant
   backend security/contracts, root ignores/Docker context/Compose, CI,
   staging/untracked/local artifacts and reachable history were considered.
   Inventory: 494 current tracked/untracked files, 92 reachable commits and 971
   distinct reachable blobs. No unrelated user-directory or external account
   scan.
4. **Environment inventory (no values).**

   | Names/data                                                                                                                      | Classification                 | Handling                                                         |
   | ------------------------------------------------------------------------------------------------------------------------------- | ------------------------------ | ---------------------------------------------------------------- |
   | `VITE_STRIPE_PUBLISHABLE_KEY`                                                                                                   | Public                         | Only approved VITE name; empty or test publishable format        |
   | `POSTGRES_PASSWORD`, all eight `*_DB_PASSWORD` values                                                                           | Server secrets                 | Root ignored env; never frontend build input                     |
   | `CHECKOUT_SERVICE_CLIENT_SECRET`, `PAYMENT_SERVICE_CLIENT_SECRET`, `NOTIFICATION_SERVICE_CLIENT_SECRET`                         | Server secrets                 | Internal machine OAuth only                                      |
   | `GRAFANA_ADMIN_PASSWORD`                                                                                                        | Server secret                  | Operator monitoring only                                         |
   | `STRIPE_SECRET_KEY`, `STRIPE_WEBHOOK_SECRET`                                                                                    | Server secrets                 | Sandbox server key/signing secret configured locally; never VITE |
   | Identity private PEM / signing material                                                                                         | Server secret                  | Ignored local key directory, outside frontend and Docker context |
   | JWT issuer/audience/key ID, host ports, Grafana user                                                                            | Server/operator configuration  | Not signing material; not browser configuration                  |
   | `FRONTEND_SMOKE_BASE_URL`, `E2E_GATEWAY_URL`, `E2E_PRODUCT_ID`, `E2E_RUN_ID`, `E2E_BROWSER_GREP`, `E2E_BACKEND_CONTAINER`, `CI` | Test/operator configuration    | Node/test process; approved local Gateway allowlist              |
   | `E2E_ADMIN_PASSWORD`, `E2E_CONTROL_TOKEN`                                                                                       | Sensitive test runtime         | Generated process memory, not VITE, no files/reports             |
   | `E2E_ADMIN_EMAIL`, `E2E_CONTROL_URL`, `E2E_STRIPE_ENABLED`, `PLAYWRIGHT_NO_COPY_PROMPT`                                         | Test runtime/operator metadata | Not browser build settings                                       |
   | Passwords, bearer/refresh credentials, PaymentIntent client secret                                                              | Sensitive runtime              | Memory and necessary authenticated request bodies only           |
   | Other `VITE_*` names                                                                                                            | Unapproved                     | Startup/build rejects without printing supplied values           |

   Frontend `.env.local` now contains a public sandbox key; `.env.example` stays
   empty. Root local values were read only for exact comparisons in memory; 15
   configured confidential values were checked. Vite's actual injection
   mechanism was inspected, including plugins and lack of custom `define`/HTML
   substitutions. [Vite guidance](https://vite.dev/guide/env-and-mode).

5. **Source scan.** No actual confidential value found.
   Prefix/private-key/JWT/PAT/ cloud/credential-URL checks were complemented by
   exact local-value comparisons and manual input/output-boundary review.
   Candidates in `e2e/controlled-fixture.ts` and `scripts/security-check.mjs`
   are unmistakably synthetic negative controls, not usable credentials. Generic
   password/token assignments are fixtures or runtime references; no hardcoded
   ADMIN password.
6. **Production artifacts.** Actual build HTML/CSS/JS inspected and scanned,
   including exact local-secret comparisons. No confidential key, signing
   material, JWT fixture, sensitive local path or credential-bearing URL found.
   Synthetic sentinel build excludes seven server values, includes its public
   positive control and rejects four unsafe public configurations without
   disclosure.
7. **Maps/assets.** No production source maps, manifest/static JSON, auth-state
   export or public asset directory. No tracked dist/cache output. Minification
   is not a security control. Public assets would be public even if Git-ignored.
8. **Storage.** No application localStorage token store, cookies, IndexedDB,
   service worker or persisted Query cache. Access/refresh credentials and
   payment setup remain in memory; owner-keyed Cart/Checkout references persist
   in tab sessionStorage. References are not authorization, but reveal
   shared-device activity. Reload requires re-login.
   [OWASP storage guidance](https://cheatsheetseries.owasp.org/cheatsheets/HTML5_Security_Cheat_Sheet.html).
9. **Access tokens.** Relative Gateway calls only. Fifteen-minute default
   lifetime; issued JWTs can remain valid after logout until expiry. Same-origin
   malicious JavaScript/extensions can still access memory: in-memory storage is
   not XSS immunity. No HttpOnly-cookie contract was silently introduced.
10. **Refresh.** Generation-scoped single flight, rotation, failed-refresh
    clearing, immediate local logout, late-response rejection and user-switch
    isolation reviewed and regression tested. Tabs do not share refresh
    credentials. Lost rotation responses require re-login. A cancelled login can
    leave an unused server refresh family until expiry, but its token is not
    installed locally.
11. **Authorization headers.** Every production request goes through the
    relative `/api/v1` wrapper. Caller Authorization removed, managed bearer
    only for private calls, ambient cookies omitted, cache disabled, redirects
    refused. Absolute, authority, backslash and namespace-escaping paths fail
    before fetch. No internal OAuth client credential or machine token is used
    by browser code.
12. **Network/origins.** Browser requests are inspected without retaining
    bodies, tokens or query values. Local frontend origin serves
    app/HMR/same-origin APIs; Vite alone contacts the approved Gateway. Official
    `js.stripe.com` is deferred until configured Checkout. Controlled provider
    interception is explicitly a fixture. The external attempt observed official
    widget/API/fraud origins: `js.stripe.com`, `api.stripe.com`,
    `merchant-ui-api.stripe.com`, `m.stripe.network`, `m.stripe.com` and
    `r.stripe.com`. Card input/confirmation remained unverified; no customer
    bearer transfer outside the frontend was observed. No fonts, image CDN,
    analytics or telemetry service is configured. Documentation URLs and SVG
    namespaces in packages are not outbound requests.
13. **Stripe keys.** Only public `pk_test_` format accepted by frontend guard;
    confidential/restricted/webhook and live keys rejected. Backend keys never
    cross the frontend environment boundary. Publishable keys are intentionally
    public, as described by [Stripe](https://docs.stripe.com/keys).
14. **Client secrets.** Received only through authenticated checkout initiation,
    held in component/Elements memory, excluded from sessionStorage and Query
    status cache. Redirect client-secret parameters are removed before
    rendering; no-referrer metadata limits onward referral. Initial provider
    redirect URLs can still touch browser/server history before JavaScript runs:
    production ingress must redact queries. Backend amount, webhook verification
    and fulfillment are authoritative; client confirmation alone never displays
    completion.
15. **ADMIN.** Route/role controls are UX only. Real USER mutation denials and
    ownership checks remain backend-enforced. Isolated ADMIN uses the existing
    system-test Identity bootstrap, never public registration elevation. No
    hidden administrative credentials or privileged browser token is bundled.
16. **XSS.** User catalog/profile/error text is rendered via React text nodes;
    no production raw HTML/Markdown sanitizer/dynamic untrusted script path.
    Only the official payment loader adds external script. Hostile catalog
    string regression passes.
    [React warns against untrusted raw HTML](https://react.dev/reference/react-dom/components/common#dangerously-setting-the-inner-html).
17. **Privacy/minimization.** Public catalog fields are public by contract.
    Identity email/UUID are shown to that session; cart/order/payment/checkout
    require backend ownership. Admin sees intended operational fields only, no
    invented customers, revenue or stock in public Catalog. No payload/PII
    telemetry. Non-authorizing sessionStorage references and necessary
    payment-provider data remain limits.
18. **Git/history.** Current source, index (empty), untracked files and all
    reachable blobs scanned. Two synthetic fixture candidate objects, no actual
    local-secret matches. No tracked env override, PEM/private key, HAR, browser
    state, build or dependency cache. No installed gitleaks/trufflehog; this is
    not claimed as an established scanner result. No history rewriting or
    external content upload.
19. **CI/artifacts.** Frontend CI uses pinned checkout/setup-node, npm ci and
    strict checks plus controlled Chromium. No private sandbox prerequisite,
    broad artifact upload or production credential input. Controlled failure
    traces/screenshots contain synthetic data only and stay in ignored `.local`.
    Real-auth browser tracing/screenshots/video and automatic failure page
    snapshots are disabled.
20. **Dependencies.** `npm audit --json`: zero low/moderate/high/critical
    advisories. All 203 non-root lock entries use npm registry sources where
    resolved, with integrity. Optional macOS fsevents has the one flagged
    install script; not an unexplained new runtime package. Playwright/Node
    types have concrete test roles. Audit absence is not supply-chain
    certification. Remotely served Stripe.js is trusted third-party code, not
    byte-pinned by npm integrity.
21. **Vite/deployment.** Loopback bind, strict ports, public-versioned namespace
    proxy only, private env/Git/local/key filesystem deny retained. Test-only
    Vite configuration accepts exactly normal/isolated loopback Gateway targets.
    Dev proxy is not authorization or production deployment. A pre-existing
    stale process on 5173 served an owned synthetic `.local` sentinel (200),
    while the freshly started current-config server on 5174 denied it (403).
    Only the verified stale Vite PID was restarted with documented
    configuration; no real private content was fetched. Apply configuration
    changes by restarting old dev processes. TLS, same-origin ingress,
    CSP/frame/connect policies, HSTS and provider-compatible headers remain
    deployment requirements; no production infrastructure was invented.
22. **Logs/diagnostics.** No production console payload
    logger/interceptor/telemetry. API errors map stable status/code, not raw
    ProblemDetail. Browser reporter emits static scenario/status, fixed phase
    labels and source-line metadata only; never raw Playwright error
    bodies/steps/console. Real network review stores origin names only. Operator
    and third-party tooling remain outside an absolute application redaction
    guarantee.
23. **Findings.** No confirmed remaining confidential-secret exposure in
    reviewed browser artifacts or reachable history. Prior F1-F5 were already
    fixed in the committed baseline. New LOW information-disclosure hardening:
    malformed JSON parser errors could expose response fragments in user-visible
    messages; now mapped to a safe ApiError. No real secret theft observed. New
    browser diagnostics are configured defensively before real credentials are
    used. Separate browser correctness/accessibility findings are documented in
    the E2E report.

    | Finding                                                                 | Severity              | Location and disposition                                                                                          |
    | ----------------------------------------------------------------------- | --------------------- | ----------------------------------------------------------------------------------------------------------------- |
    | Raw decode error text could expose malformed response fragments         | LOW                   | `src/api/client.ts` decode boundary now emits safe ApiError; browser regressions pass                             |
    | Stale dev process served an owned ignored-file sentinel                 | MEDIUM, local runtime | Port 5173 process used old configuration; restarted current config returns 403; no actual private content fetched |
    | Automatic dev diagnostic forwarding creates an extra disclosure channel | LOW, conditional      | `vite.config.ts` explicitly disables forwarding; `scripts/security-check.mjs` asserts resolved policy             |

24. **Changes.** `api/client.ts` safely wraps decode failures; `api/catalog.ts`
    rejects invalid page envelopes; `vite.config.ts` disables console
    forwarding. Existing duplicate-click fix, formatting/CI and browser
    infrastructure belong to the ongoing browser task. No backend code,
    migrations, dependency upgrades, AGENTS or ADR changes. Exact combined file
    list is in the companion browser report. The explicit external operator
    harness mode reuses the existing listener and test-only ADMIN lifecycle; it
    does not add an application endpoint or modify production payment behavior.
25. **Regressions.** Existing 25-case security subset plus synthetic production
    sentinel checks; new browser malformed JSON/page, safe HTTP errors, delayed
    logout response, concurrent/failed refresh, no stored payment secret and
    backend-confirmed completion checks. Real browser origin/header/query
    boundary checks use metadata only. No real secret is a test fixture.
26. **Execution.** Typechecks, formatter, 43 unit/component tests, 25 security
    subset, sentinel builds and production build passed again on 2026-11-01. npm
    advisory query passed with zero findings. Browser/real-runtime final results
    are recorded in the companion report. No ESLint script exists: strict
    TypeScript/Prettier are the configured static gates. Maven 997 and system
    20/20 had already passed for the browser baseline; neither was repeated for
    this security revalidation.
27. **Limits.** The separate real Stripe browser attempt FAILED before card
    confirmation (field not located); configured keys and a verified listener
    were available. Read-only provider state was sandbox-only,
    requires_payment_method, zero received. No further confirmation attempt was
    made. This is an unresolved integration/automation limit, not a confirmed
    credential exposure. No public deployment/CSP/TLS certification,
    arbitrary-extension defense, exhaustive malformed-data schema validation or
    full external penetration test. Source/exact-value scans cannot identify
    every possible unknown secret. Development HTTP must not become production
    HTTP.
28. **Rotation.** No credential requiring rotation identified within this audit.
    Ignored local keys/env are intentionally sensitive, not safe merely because
    ignored. Prior exposure in chats, provider dashboards or other systems is
    outside the workspace review; any such evidence requires independent
    revocation. Separately, a Stripe CLI webhook signing secret was pasted
    earlier in this conversation. Treat that earlier secret as disclosed and
    regenerate it if still in use; it was not reproduced or found in the
    reviewed current bundle/history. No credential was automatically rotated or
    copied into a report.
29. **Verdict: PASS WITH LIMITATIONS.** No confirmed remaining
    confidential-secret exposure within the audited source, artifacts and tested
    local boundaries. This does not assert security certification, production
    readiness or a real Stripe transaction. See browser report for integration
    prerequisites/results.
30. **Recommended commit.**
    `test(frontend): add browser integration and security checks`.


Release-hardening follow-up (2026-11-02): the existing source/bundle and reachable
history review was refreshed after the Checkout recovery fixes. Comparison of 15
configured server values found zero matches in 494 candidate source paths or the
production bundle; 92 reachable commits / 972 blobs contained no actual configured
secret. Established pattern candidates remain synthetic negative controls. The
visible real Stripe sandbox browser purchase and subsequent private-log checks
passed. See [the follow-up evidence](full-product-e2e.md#release-hardening-follow-up--2026-11-02)
for scope, results, prior diagnostic failures and remaining automation limits.
