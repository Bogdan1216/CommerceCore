# Frontend security and data exposure audit

Audit date: 2026-10-27. This is a focused source/configuration/runtime audit and
targeted hardening review, not penetration-test certification. Secret values were
not included in reports, commands, traces or external scanning submissions.

1. **Branch and baseline.** `feat/react-typescript-frontend`, HEAD
   `19a40d61f46c5d71c3ce1154728b6e10c6b9f4c5`. The starting tree already contained
   the uncommitted frontend milestone: modified root README, deleted frontend
   `.gitkeep`, and 41 new frontend files. Index empty. Those existing changes were
   retained. No commits, pushes, fetches, credential rotation or history rewrites
   were performed.

2. **Framework and dependency versions.** Lockfile-resolved versions reviewed:

   | Runtime package | Version |
   | --- | --- |
   | React / React DOM | 19.3.1 |
   | React Router DOM | 7.18.4 |
   | TanStack React Query | 5.105.0 |
   | Stripe React / Stripe.js wrapper | 7.0.1 / 10.2.0 |
   | lossless-json | 4.3.3 |

   | Development package | Version |
   | --- | --- |
   | Vite / React plugin | 8.3.5 / 6.1.2 |
   | TypeScript | 7.0.2 |
   | Tailwind / Vite integration | 4.3.3 / 4.3.3 |
   | Vitest / jsdom | 5.0.5 / 30.1.3 |
   | Testing Library React / jest-dom / user-event | 16.3.3 / 7.0.1 / 14.6.8 |
   | React / React DOM type definitions | 19.3.0 / 19.3.0 |
   | axe-core / Prettier | 4.14.0 / 3.9.10 |

   No dependency/version changes were needed for this audit.

3. **Coverage and inventory.** Considered every frontend application, test,
   configuration and script file; package manifest/lock; current dist HTML/CSS/JS;
   root ignores; Compose and Docker build boundaries; GitHub workflows; Identity
   token issuance/revocation, Gateway authorization, resource ownership and relevant
   security tests/documentation. Initial workspace inventory contained 679 relevant
   files/assets, excluding Git internals, dependency caches and Maven targets.
   Three prior visual-review PNGs contain controlled fixture UI, not real credentials.
   No HAR, browser auth-state export or credential-bearing trace was found. There
   is no application public asset directory or frontend deployment image yet.

4. **Environment inventory (names only).** Root `.env` is server configuration;
   frontend does not load it. Root `.env.example` uses placeholders for secrets.
   Frontend `.env.example` defines an empty public test-key field; no frontend
   `.env.local`, development or production override was configured during review.
   No relevant credentials or VITE overrides were present in the audit process env.

   | Variable / data name | Classification | Boundary |
   | --- | --- | --- |
   | `VITE_STRIPE_PUBLISHABLE_KEY` | Safe public frontend configuration | Only permitted VITE setting; empty or test publishable format |
   | `POSTGRES_PASSWORD` | Server secret | Root local env / database runtime |
   | `IDENTITY_DB_PASSWORD`, `CATALOG_DB_PASSWORD`, `INVENTORY_DB_PASSWORD`, `CART_DB_PASSWORD` | Server secrets | Respective owned databases |
   | `CHECKOUT_DB_PASSWORD`, `ORDER_DB_PASSWORD`, `PAYMENT_DB_PASSWORD`, `NOTIFICATION_DB_PASSWORD` | Server secrets | Respective owned databases |
   | `GRAFANA_ADMIN_PASSWORD` | Server secret | Local operator tool only |
   | `CHECKOUT_SERVICE_CLIENT_SECRET`, `PAYMENT_SERVICE_CLIENT_SECRET`, `NOTIFICATION_SERVICE_CLIENT_SECRET` | Server secrets | Internal OAuth clients only |
   | `STRIPE_SECRET_KEY`, `STRIPE_WEBHOOK_SECRET` | Server secrets | Local env entries empty/placeholders; not frontend settings |
   | `IDENTITY_JWT_ISSUER`, `IDENTITY_JWT_AUDIENCE`, `IDENTITY_JWT_KEY_ID` | Server configuration, not private signing material | Backend identity validation |
   | `GATEWAY_HOST_PORT`, `PAYMENT_HOST_PORT`, `PROMETHEUS_HOST_PORT`, `GRAFANA_HOST_PORT`, `MAILPIT_HOST_PORT`, `COMPOSE_PARALLEL_LIMIT` | Server/operator configuration | Some occur only in the example |
   | `GRAFANA_ADMIN_USER` | Operator account identifier, not a password | Local Grafana only |
   | `FRONTEND_SMOKE_BASE_URL` | Public operator test target | Node smoke script, not browser bundle |
   | Access token, refresh token, password, PaymentIntent client secret | Sensitive runtime-only data | Memory/request bodies; never VITE settings |
   | Other `VITE_*` names | Unapproved configuration | Build/dev startup rejects them |

   Missing frontend settings are not asserted to be safely configured elsewhere.
   Public prefixes do not protect a confidential value placed under a public name.
   See [Vite environment guidance](https://vite.dev/guide/env-and-mode).

5. **Source secret scan.** Combined prefix/private-key/JWT/token/credential-URL
   searches, generic literal-assignment review and exact comparisons against all
   13 configured local server secret values. No confidential value was found in
   frontend source or files proposed for Git. The only real private-key pattern
   candidate was the expected ignored local Identity private PEM, outside the
   frontend root and excluded from Docker context. It was not copied or printed.
   Seven literal credential sites are synthetic test fixtures; the other reviewed
   site is an operator script referencing an environment variable, not a literal
   password. The final scan also flags two clearly synthetic negative-test literals
   in `frontend/scripts/security-check.mjs`; neither is an account credential or
   a rotation finding. No established secrets scanner was installed; this is not represented
   as a gitleaks/trufflehog result or a regex-only guarantee.

6. **Production bundle scan.** Built the actual production distribution, then
   scanned all three emitted artifacts: one HTML, one CSS and one JS bundle.
   No actual configured server secret, confidential Stripe key, client-secret
   pattern, private key, test-account fixture or local user filesystem path was
   detected. A synthetic build checks seven forbidden server env sentinels remain
   absent while a synthetic public-key positive control is present. Four unsafe
   public-config cases fail without printing their supplied values. An isolated
   pre-guard configuration reproduced confidential sentinel inclusion; that
   temporary configuration and output were removed.

7. **Source maps and build metadata.** No production source maps or static
   JSON/manifest files are emitted. No debug auth state is bundled. Minification
   was not treated as a security control. Development dependency source maps are
   not claimed to be production-delivered assets.

8. **Browser storage.** Access/refresh credentials live in refs/module memory,
   identity in Context, secret checkout initialization in component memory. No
   application cookies, IndexedDB, service-worker cache, localStorage token store
   or Query persistence is used. Owner-keyed Cart/Checkout UUID and idempotency-key
   references remain in sessionStorage for recovery. These IDs are not credentials
   but can reveal activity on a shared browser; retention is an explicit tradeoff
   because the backend has no current-cart/order-history discovery API. Reload
   requires login. In-memory data is still accessible to injected scripts and
   privileged extensions; see [OWASP storage guidance](https://cheatsheetseries.owasp.org/cheatsheets/HTML5_Security_Cheat_Sheet.html).

9. **Access-token assessment.** Bearer data is managed only by the HTTP client,
   never URL parameters or analytics. Actual `/me` and owned Cart calls returned
   no-store headers. Default lifetime is 15 minutes per the backend contract;
   logout does not instantly invalidate an issued access JWT. The audit added
   rejection of late authenticated responses after session changes, preventing
   stale private results reaching the next session's UI/cache callbacks.

10. **Refresh assessment.** One in-flight refresh per authentication generation;
    separate tab logins have independent families, so credentials are not shared
    across tabs. Failed refresh clears local auth/cache. Logout now clears locally
    before network completion, even if refresh hangs. Existing Identity lookup
    revokes a family through a rotated member too, so logout need not await rotation.
    Late login, `/me` and refresh results cannot restore a cancelled session. New
    generations do not reuse an old generation's pending refresh. Real HTTP checks
    confirmed rotation, logout and refusal of the revoked refresh credential.
    Lost refresh responses still require re-login, as the backend specifies.

11. **HTTP Authorization.** All application calls target relative `/api/v1`
    Gateway paths, with cookies omitted and fetch cache disabled. Caller-provided
    Authorization is stripped; only the managed bearer is added to authenticated
    calls. Absolute/authority/backslash/escaping paths are rejected. Redirects are
    refused before following, including for password/refresh JSON bodies. A local
    synthetic two-server 307 probe confirmed default following forwards a body and
    `redirect: error` does not. No malicious backend redirect was observed; this
    is a conditional exposure-path hardening, not a reported credential theft.
    See [Fetch redirect guidance](https://developer.mozilla.org/en-US/docs/Web/API/Response/redirected).

12. **Network/origin assessment.** Twelve real checks through the Vite/Gateway
    origin covered registration, login, identity, Cart creation/read, USER denials
    for Catalog/Inventory/internal access, refresh, rotated identity, logout and
    revoked-refresh denial. Recorded only status/cache/media-type metadata. The
    probe was run twice and left two synthetic USER accounts and two empty Carts;
    their random passwords were not saved and refresh families were revoked. No
    ADMIN or payment mutation occurred. Browser DOM inspection found Stripe's
    external script on the catalog before hardening; after a full reload only the
    local origin remained. The browser tool did not expose a complete Network/HAR
    interface, so this is not a full browser packet capture of every flow.

    | Origin / literal | Purpose and observed boundary |
    | --- | --- |
    | Local frontend origin | App assets, development HMR and same-origin API calls |
    | Local Gateway loopback target | Server-side Vite proxy only; no direct microservice browser access |
    | `js.stripe.com` | Official remote payment script; now deferred until Checkout/test-key setup |
    | Stripe-controlled payment/frame/fraud origins | Expected during configured Elements use; real payment traffic not exercised |
    | Documentation/vendor URLs in bundles | React, Router, Stripe, GitHub and Tailwind reference/error URLs, not evidence of requests |
    | `www.w3.org` / synthetic invalid origin | SVG namespace / URL-validation constant, not outbound requests |

    No third-party fonts, product-photo CDNs or analytics are configured.

13. **Stripe keys.** Official client packages are used. Publishable keys are
    intentionally public; confidential/restricted API keys and webhook secrets
    belong only on the server. Runtime and configuration reject live keys for this
    test workflow. Build validation prevents a secret accidentally assigned to the
    public key variable from being bundled. This validates format/environment, not
    possession of a real Stripe account or a successful charge. See [Stripe keys](https://docs.stripe.com/keys).

14. **PaymentIntent secret.** Only authenticated checkout initiation returns it;
    no browser webhook verification, server Stripe API call or authoritative amount
    submission is introduced. It stays out of session/local storage and Query cache;
    regression assertions cover both. Redirect secret parameters are removed before
    React renders, and referrer policy is no-referrer. A redirect query can still
    reach the frontend hosting server before JavaScript executes: ingress/CDN
    query-log redaction remains mandatory. Stripe confirmation never marks commerce
    fulfilled; owned backend status remains authoritative. Real browser Stripe
    confirmation was not run because no publishable test key was configured.

15. **ADMIN authorization.** No embedded ADMIN credential or role-assignment
    shortcut exists. USER UI guards do not show privileged controls. Real USER
    Catalog mutation and Inventory reads returned 403; internal ingress was denied.
    Existing Gateway and Catalog security tests verify signed role checks and
    spoofed-header denial, supporting source review without rerunning Maven.
    Browser state changes cannot manufacture a backend-valid ADMIN JWT. A real
    authorized ADMIN browser workflow remains unverified pending credentials.

16. **XSS/injection.** Product/category/user fields and notices use React text
    rendering, not raw HTML. No dangerouslySetInnerHTML, eval, markdown renderer,
    inline untrusted script, sanitizer shortcut or external user-controlled image
    URL exists. Hostile catalog markup is tested as literal text with no created
    image/script node. Native form validation does not replace server validation.
    See [React HTML-sink guidance](https://react.dev/reference/react-dom/components/common#dangerously-setting-the-inner-html).

17. **Privacy/minimization.** Email is used for own-account display/initials,
    not telemetry. Catalog is public; inventory remains ADMIN-only. Owner data
    is enforced on the backend rather than UUID obscurity. In-flight network bytes
    cannot be recalled or erased by logout, but late results are now discarded.
    Stripe uses the official pure loader and loads only on mounted Checkout with
    test configuration, reducing unrelated browsing exposure. Tradeoff: reduced
    site-wide advanced fraud-signal coverage; no fraud detection setting was
    disabled for Checkout. See [Stripe loader options](https://github.com/stripe/stripe-js#importing-loadstripe-without-side-effects).

18. **Git and history.** Inspected tracked, modified, untracked and staged paths;
    index empty. Scanned all 90 commits reachable from local refs: 2,783 objects,
    948 text blobs, zero credential-pattern candidates. Exact configured-secret
    comparisons over those blobs also found none. No Git history rewrite or remote
    scan/fetch was performed; unreachable objects and remote-only history are not
    certified. Ignore checks cover local env/private material, generated assets,
    node_modules and audit evidence. No real sensitive file is proposed for Git.

19. **CI/build exposure.** Existing CI pins actions, uses read-only permissions,
    disables persisted checkout credentials and does not upload frontend traces or
    artifacts. It currently verifies backend/Compose, not the new frontend scripts.
    No frontend build secret is injected through CI. Root Docker context excludes
    env/local material and all frontend content; backend images do not package the
    frontend. Future static hosting must deploy only reviewed dist output, never
    repository root, `.env`, private files or development server content.

20. **Dependencies.** npm audit returned zero advisories across its 198-entry
    dependency graph. All lockfile registry sources use public npm and have integrity
    entries. Packages have concrete UI/build/testing roles; no speculative security
    framework was added. Advisory absence is not a supply-chain guarantee. The
    dynamically served Stripe script remains trusted third-party code, not a fixed
    byte-for-byte dependency controlled by npm integrity.

21. **Vite/deployment.** A real synthetic file under frontend `.local` was served
    before hardening (200); after fs deny changes it returns 403. Synthetic env and
    private PEM files also return 403; an outside-root sentinel was already denied.
    Proxy now matches only the public `/api/v1` namespace and binds loopback.
    Root `/internal` and `/oauth2/token` probes receive SPA HTML, not backend data or
    machine issuance. The dev proxy is not authorization. TLS, production same-origin
    reverse proxy, CSP/frame rules and ingress protections remain deployment work;
    no production infrastructure was invented. `public/` must never contain secrets:
    it is copied/served as public content, not protected by Git ignores or fs deny.
    See [Vite fs policy](https://vite.dev/config/server-options#server-fs-deny) and
    [Stripe deployment security](https://docs.stripe.com/security/guide).

22. **Logs/diagnostics.** No application console logging of credentials/payloads,
    HTTP debug interceptor, telemetry or error-reporting SDK exists. Smoke scripts
    print fixed paths/status only. ProblemDetail response bodies are not displayed
    raw; expected failures map safe code/status to messages. Audit outputs retain
    only classifications, locations, counts and response metadata. No real HAR or
    auth-state snapshot was written. Operator HTTP/Stripe/ingress logs remain outside
    this application's ability to guarantee redaction.

23. **Confirmed findings and severity.** No actual confidential credential exposure
    was found in delivered assets or reachable Git history. The findings below
    describe reproduced unsafe behavior or conditional exposure, not invented theft:

    | Finding | Severity | Evidence and remediation |
    | --- | --- | --- |
    | F1: confidential value accepted under public key name | HIGH, conditional on misconfiguration | Isolated prior-style build embedded a synthetic confidential marker. Config now rejects confidential/live/unknown public settings before bundling, without printing values. |
    | F2: ignored local files publicly served by dev server | MEDIUM, local-development scope | Synthetic `.local` file served 200 before, 403 after; no actual private frontend file exposure found. Added fs deny patterns. |
    | F3: auth lifecycle races / stalled logout | MEDIUM | Logout awaited refresh; pending login/identity/private responses could outlive the session. Immediate clear, generation-scoped refresh and late-result checks now have regressions. |
    | F4: redirect/caller-header/path boundary gaps | LOW, conditional hardening | Default 307 body forwarding reproduced with synthetic requests; no malicious current redirect observed. Managed headers, path checks and redirect refusal added. |
    | F5: premature third-party Stripe script | LOW, privacy | Browser catalog DOM contained Stripe script without test-key setup. Pure deferred loader removes that pre-checkout injection; verified on fresh reload. |

24. **Exact audit changes.** Existing milestone files remain intact except these
    focused changes: `frontend/src/api/client.ts` (headers/redirect/path/stale results),
    `frontend/src/auth/AuthProvider.tsx` (logout/login/refresh races),
    `frontend/src/pages/Checkout.tsx` (deferred pure Stripe loader),
    `frontend/vite.config.ts` (public env validation, loopback/proxy/private files),
    `frontend/package.json` (security command), `frontend/README.md` (security usage),
    `frontend/src/test/checkout.test.tsx` and `frontend/src/test/render.tsx` (provider
    timing/cache assertions). New: `frontend/src/test/security.test.tsx`,
    `frontend/scripts/security-check.mjs`, and this report. No backend, migrations,
    dependencies, lockfile, AGENTS or ADR changes were made by the audit.

25. **Security regressions.** Fifteen focused security cases cover USER guards,
    hung/failed refresh, login/identity completion after logout, generation-isolated
    refresh, stale private response rejection, hostile text rendering, public header
    stripping/redirect refusal, and six rejected path forms. Checkout adds provider
    deferral and no-secret-in-Query assertions. Synthetic production checks prove
    exclusion plus a positive control, no source maps and four fail-closed config
    cases. No real credential or charge is used by those tests.

26. **Commands/results.** `npm run typecheck`, `npm run format:check`, `npm test`
    (43/43, nine files), `npm run test:security` (25/25 subset plus production sentinel
    checks), and `npm run build` passed. `npm audit --json` reported zero advisories.
    Real proxy smoke checks and twelve real auth/authorization/cache checks passed;
    local private-file and 307 probes passed. Git diff/check/status/stat/staged
    inspection and source/bundle/history scans completed. No lint script exists;
    formatting and strict type checking are the configured static checks. The
    997-test Maven suite and system harness were deliberately not rerun because
    no backend behavior changed.

27. **Remaining limits.** No public deployment/TLS/CSP certification, full browser
    traffic capture, real ADMIN happy-path or Stripe sandbox purchase was performed.
    No production credentials were obtained. In-memory credentials cannot withstand
    arbitrary same-origin XSS or privileged extensions. Persisted resource references
    have shared-browser privacy implications. Logout leaves issued JWTs valid until
    expiry; remote revocation may fail independently of local clearing. A cancelled
    pending login may leave an unused server refresh family until expiry; no token
    from that response is installed locally. Development fs deny does not replace
    filesystem protection, deployment exclusions or secret management. Local scan
    patterns/exact comparisons cannot prove absence of every unknown secret.

28. **Rotation/revocation.** No credential requiring rotation was identified by
    this repository/artifact/history audit. The existing ignored Identity key and
    server env secrets were not exposed by the reviewed frontend paths. If operator
    evidence outside this scope indicates prior exposure, revoke/rotate independently;
    deleting a source string alone is never sufficient. No automatic rotation was
    attempted. Synthetic probe refresh families were explicitly revoked.

29. **Verdict: PASS WITH LIMITATIONS.** No confirmed remaining confidential secret
    exposure within the audited repository, delivered assets and tested local paths.
    Reproduced findings have targeted fixes and regression evidence. This verdict
    does not assert mathematical security, an external penetration test, production
    readiness or completion of unconfigured ADMIN/Stripe browser verification.

30. **Recommended commit:** `fix(frontend): harden credential and session boundaries`.
    Do not interpret this recommendation as a commit or push having been executed.
