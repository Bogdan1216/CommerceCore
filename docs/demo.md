# Five-minute demo and interview walkthrough

Use the actual local application, synthetic accounts/data and Stripe Test Mode.
Do not present controlled browser fixtures as real backend or payment evidence.
Follow [local setup](local-runtime.md) first; it includes operator-only ADMIN setup.
The [release review](public-release.md) records the latest verification results.

## Before presenting

- Verify Docker health, Gateway and the frontend before inviting a reviewer.
- Use two accounts: an operator-provisioned ADMIN and an ordinary USER. Public
  registration never grants ADMIN. A reload needs login because tokens are in memory.
- Prepare one category, two clearly synthetic products and stock for the purchase.
  There is no seeded demo dataset, real product photography or fabricated ratings.
- If paying, privately verify matching sandbox server/public keys and a running
  signed-webhook listener. Never show its terminal, `.env`, tokens or browser Network tab.
- Open storefront :5173, Mailpit :8025 and Grafana :3000 beforehand. Sign in to
  Grafana privately. Keep unrelated customer records and other desktop windows out of view.
- If Stripe or Docker is unavailable, say so and demonstrate only available paths.
  Use the dated evidence report to explain prior results; do not invent completion.

## Live walkthrough

| Time | Real action | Engineering point |
| --- | --- | --- |
| 0:00–1:00 | Browse `/`, category filter and `/products/:id`; explain the service diagram | Catalog owns descriptions/prices; Inventory owns mutable stock. Eight owned databases, nine applications, one Gateway. |
| 1:00–2:00 | Sign in as USER, add a product, inspect `/cart` | Authorization is enforced by services, not React guards. Checkout reads current backend prices rather than trusting the browser. |
| 2:00–3:00 | Prepare `/checkout`; confirm once with the official test card if configured | One stable plan/key; signed webhook makes payment success authoritative. Wait for COMPLETED, not merely confirmation submitted. |
| 3:00–4:00 | Show the confirmed Order snapshot/Mailpit message, then ADMIN products/categories/inventory | Order snapshots survive catalog edits. Inventory initialization/adjustments are explicit, not Catalog fields. Never adjust a real user's stock for a demo. |
| 4:00–5:00 | Show Grafana request/health panels and one outbox explanation | Payment success survives a downstream outage. Bounded delivery and idempotent effects provide eventual consistency, not distributed atomicity. |

Payment and asynchronous completion may take longer than one minute; skip the
payment step rather than repeatedly clicking or concealing pending state. Do not
delete demonstration records that still have reservations/payment work in flight.

## Interview source guide (approximately one minute per topic)

1. **Architecture:** start with `docs/architecture.md` and `compose.yaml`. Follow
   `GatewaySecurityConfiguration.securityWebFilterChain` for edge access rules.
   Each service owns its schema/database role; HTTP/OAuth contracts cross boundaries.
   Separation makes operational state explicit but adds network and recovery cost.
2. **Checkout/idempotency:** follow `InitiateCheckoutService.initiate` and
   `CheckoutStore.createOrLoad`. One immutable plan fixes downstream UUIDs.
   `CreateStripePaymentIntentService.create` reuses a linked Intent and derives
   the provider key from the attempt. Provider key retention is finite, not eternal.
3. **Payment reliability:** follow `StripeWebhookVerifier.verify`,
   `ProcessStripeWebhookService.process`, `PaymentOutboxDispatcher.dispatchOne`
   and `FulfillCheckoutService.fulfill`. Local atomic success/outbox precedes
   remote work. Lease tokens fence stale acknowledgements; downstream identities
   make repeats safe. Exhaustion/conflicts require operator investigation.
4. **Testing/security:** show `PaymentOutboxIntegrationTests`,
   `CheckoutFulfillmentIntegrationTests` and `InventoryItemRepository` locking.
   Explain PostgreSQL/Testcontainers versus controlled UI versus real-provider
   evidence. `AuthProvider` keeps tokens in memory; role/ownership checks stay on
   the server. CI needs no private sandbox credentials.
5. **Limits:** explain no shipping/tax/refunds/history listing, no automatic
   exhausted-work redrive, SMTP duplication ambiguity, local HTTP and deployment
   security work. Performance reports describe a small local VM, not capacity.

Methods live under the service-owned `src/main/java/com/commercecore/` trees;
the class names above can be found directly with `rg`. See the release report
for exact commands/results instead of memorizing a timeless test count.

## Genuine screenshots to capture manually

Fresh backend screenshot capture was blocked by Docker availability during this
review. No mock screenshots or AI-generated images were added. Once restored,
capture only these real synthetic states:

1. Catalog grid with the actual category filter and clearly labeled image placeholders.
2. ADMIN Product/Category management, with synthetic names and no customer details.
3. Checkout COMPLETED with matching paid Order; redact identifiers if unnecessary.
4. CommerceCore Overview showing real requests/targets; exclude Grafana credentials.

Crop to the application, avoid browser developer tools and personal desktop chrome,
and inspect every image before adding it to Git. Do not capture Stripe card-entry
frames, client-secret URLs, account emails, listener output or authentication forms
with entered credentials. A screenshot illustrates UI state, not durable consistency.
