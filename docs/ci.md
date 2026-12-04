# Continuous integration and repository gates

## Verification

`.github/workflows/ci.yml` defines `CI`, with `verify` and `frontend` jobs. It runs on
PRs targeting `main`, pushes to `main`, and manual dispatch. There are no path
filters or per-service builds: Maven remains the verification source of truth.

The frontend job uses Node 24, lockfile-based `npm ci`, both TypeScript checks,
Prettier, unit/component tests, the security sentinel build and production build.
It installs Playwright Chromium and runs the `chromium-desktop` controlled suite.
These tests intercept explicit API/provider fixtures; they do not prove real
PostgreSQL or Stripe behavior. Its timeout is 15 minutes. No ESLint script is
configured. Real-backend/system/browser and sandbox gates remain explicit local
operations, documented in [system testing](system-testing.md) and
[browser testing](full-product-e2e.md).

The `verify` job additionally installs Node/Chromium and runs the explicit
`ShoppingAssistantBrowserE2E` gate after the reactor. It starts run-owned Gateway
and Vite processes and an isolated Catalog/PostgreSQL Testcontainer. Only Identity
issuance and model interpretation are controlled fixtures; Gateway/Catalog JWT
verification, ADMIN fixture creation and Catalog reads use real HTTP/service logic.
No OpenAI key or paid call is required. See the [assistant guide](shopping-assistant.md).

The job uses GitHub-hosted `ubuntu-24.04`, Temurin Java 21, and:

```shell
./mvnw --batch-mode --no-transfer-progress clean verify
```

It also runs the system runner's standard-library Python tests without credentials
or network calls.

```shell
python3 -B -m unittest discover -s infrastructure/system-tests -p 'test_*.py'
```

The tests distinguish a card decline from an authorization failure, reject live
keys and responses, and exercise resuming fixture cleanup after an interruption.

It also validates root Compose using `docker compose --env-file .env.example config
--quiet`; no real secrets or key files are needed for syntax validation. Image builds
and distributed-stack smoke tests remain local to avoid duplicating Maven packaging.

The complete reactor runs real PostgreSQL Testcontainers, including concurrency,
outbox, recovery, Identity and Gateway security tests. Docker availability is
checked first; missing infrastructure fails instead of skipping tests. No GitHub
application secrets, external Identity/JWKS, Stripe connection, database service
container or running microservices are needed. `StripeSandboxE2E` remains outside
Surefire's default test naming patterns and requires explicit manual opt-in.
Existing integration tests use the `*Tests` pattern and execute through Surefire;
there is no separate Failsafe execution configured in the reactor.

The original local baseline was 795 tests in 4 minutes 45 seconds; later counts
are dated in [the release review](public-release.md), not fixed CI expectations.
A 30-minute job timeout
allows cold dependency/image downloads and slower hosted runners while bounding
hangs. PR runs share a workflow/PR concurrency group and cancel obsolete running
versions. Push/manual groups use the ref; running `main` verification is not
cancelled by a PR update.

Checkout fetches full history and does not persist its token. PR whitespace checks
compare the merge base with the event's PR head (`base...head`), covering the
whole PR rather than only its latest commit. Pushes check `before` to `head`.
Initial pushes or unavailable force-push bases check the complete head tree
against Git's empty tree. Manual runs check the selected commit with `git show
--check`. Event SHAs enter Bash through quoted environment variables, not executable
expression interpolation.

The full-tree fallback also checks pre-existing whitespace: the current history
contains extra blank lines at EOF in some security files. Retrospective checks
correctly reject that older range; ordinary PR checks do not recheck unchanged
base files. Any historical cleanup belongs in a separate change.

## Dependency integrity and permissions

The workflow grants only `contents: read`. It uses `pull_request`, never
`pull_request_target`, and supplies no repository/environment secrets to PR code.
There is no publishing, deployment, privileged follow-up workflow or automatic merge.
Maven dependency caching uses `setup-java` with keys covering the root/service POMs
and wrapper properties; no custom cache or credentials are stored by this workflow.

Actions are pinned to full commits resolved from their official release tags:

| Action | Release | Commit |
| --- | --- | --- |
| `actions/checkout` | v7.0.1 | `3d3c42e5aac5ba805825da76410c181273ba90b1` |
| `actions/setup-java` | v6.1.0 | `b843ebf9b913146b38da2eaa7aeddf76074ae1ad` |
| `actions/setup-node` | v6.5.0 | `249970729cb0ef3589644e2896645e5dc5ba9c38` |

Pins were verified through the original repositories' GitHub release/tag APIs.
Review updates as dependencies. Workflow dependency lockfiles were evaluated but
remain an Enterprise Cloud public-preview feature; full SHA pins keep this setup
supported and simple. Dependabot checks Maven and GitHub Actions weekly, with at
most two open version-update PRs per ecosystem and no auto-merge. Security alerts
and security-update settings are separate GitHub settings, not enabled by this file.

Maven Wrapper 3.3.4 still uses Maven 3.10.0. Its distribution SHA-256 is configured
in `.mvn/wrapper/maven-wrapper.properties`. The digest was computed from the exact
[Apache Maven distribution](https://repo.maven.apache.org/maven2/org/apache/maven/apache-maven/3.10.0/apache-maven-3.10.0-bin.zip)
after verifying it against Apache's published
[SHA-512](https://repo.maven.apache.org/maven2/org/apache/maven/apache-maven/3.10.0/apache-maven-3.10.0-bin.zip.sha512).
No Maven upgrade, repository credentials or insecure settings were introduced.

No arbitrary coverage threshold or additional Java analyzer is added. CodeQL is
the intended next static-security gate once available. Test reports are not uploaded
automatically: Surefire XML can contain system properties, and job logs provide
failure diagnostics without creating additional downloadable artifacts.

## GitHub settings and deferred security analysis

The owner confirmed this repository is private without GitHub Code Security.
CodeQL and Dependency Review workflows are therefore deliberately absent, rather
than failing permanently or pretending to pass with ignored errors.

To add those gates, first make the repository public or move it to an eligible
organization with GitHub Code Security enabled. Enable the dependency graph for
Dependency Review. For CodeQL, enable advanced setup and avoid duplicate default
setup analysis. Use official, verified SHA-pinned `github/codeql-action` init/analyze,
`java-kotlin` with `build-mode: none`: this repository contains Java, no Kotlin or
generated application sources, so a second full build is unnecessary. Run on PRs
to and pushes to `main`, with `contents: read` and `security-events: write` only.
Dependency Review should run on PRs with `contents: read`, using the official pinned
`actions/dependency-review-action`, rejecting new high/critical vulnerabilities
(`fail-on-severity: high`), without license lists or ignored failures.

After observing a successful GitHub run, configure a `main` branch rule/ruleset to
require PRs and both `verify` and `frontend and controlled browser` checks from
workflow `CI`. Select the actual emitted checks and require
the branch to be up to date before merging. Do not require nonexistent CodeQL or
dependency-review checks; add them only after those features are available and
their checks have run successfully. Files alone do not enable branch protection,
security entitlements, Actions allowlists or Dependabot security alerts. Those
settings have not been changed or verified here.

Local verification cannot prove GitHub event delivery, cache behavior, hosted
runner execution, Dependabot PR creation or branch-rule enforcement. Confirm them
on the first GitHub PR. Compose runtime E2E, CD, image/artifact publishing, SonarCloud,
extra linters and coverage gates remain outside this change.

References: [secure workflow practices](https://docs.github.com/en/actions/reference/security/secure-use),
[workflow lockfiles](https://docs.github.com/en/actions/how-tos/secure-your-work/lock-workflow-dependencies),
[CodeQL Java build modes](https://docs.github.com/en/code-security/how-tos/find-and-fix-code-vulnerabilities/manage-your-configuration/codeql-for-compiled-languages),
[Dependency Review availability](https://docs.github.com/en/code-security/concepts/supply-chain-security/dependency-review),
and [Ubuntu runner software](https://github.com/actions/runner-images/blob/main/images/ubuntu/Ubuntu2404-Readme.md).
