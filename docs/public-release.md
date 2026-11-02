# Public repository release review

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
