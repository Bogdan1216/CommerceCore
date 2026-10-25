# Manual Stripe sandbox E2E

`StripeSandboxE2E` is excluded by normal Surefire naming patterns. It uses the
production Payment application/Stripe adapter on port 18086 and PostgreSQL
Testcontainers. Docker is required. No production endpoint or dependency is added.

Required environment variable names:

- `COMMERCECORE_STRIPE_SANDBOX_E2E=true`
- `STRIPE_SECRET_KEY` (test-mode key only; live keys are rejected before API calls)
- `STRIPE_WEBHOOK_SECRET` (the active Stripe CLI forwarding listener's secret)

Start the authenticated sandbox listener before the test, forwarding relevant
events to `http://localhost:18086/api/v1/payments/stripe/webhook`. Its event API
version must match the SDK's pinned version, as described in ADR 0005. Supply
secrets privately through the environment; never paste them into tracked files or
terminal output. Keep port 18086 free.

Set the opt-in in the same terminal that runs Maven, with both required secrets
already supplied privately in that terminal's environment. Run from the repository root:

```powershell
$env:COMMERCECORE_STRIPE_SANDBOX_E2E = "true"
.\mvnw.cmd -pl services/payment-service -Dtest=StripeSandboxE2E test
```

The harness prints only the local payment UUID, the sandbox PaymentIntent ID,
webhook URL, and waiting message. Confirm that exact PaymentIntent in the same
Stripe sandbox with `pm_card_visa` from a separate operator session; do not use
`stripe trigger`, which creates an unrelated intent. Do not display full Stripe responses containing
`client_secret`. The harness never confirms the payment or marks success itself.
It waits up to 120 seconds for the verified webhook and checks preserved values
plus one relevant processed event. Normal `clean verify` never runs this harness.

This manual verification has not been run automatically. It creates a sandbox
PaymentIntent; it must never be used with live-mode credentials.
