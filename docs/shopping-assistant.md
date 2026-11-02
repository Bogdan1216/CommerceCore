# Catalog shopping assistant

The storefront's compact **Shopping assistant** interprets Romanian and English
shopping requests with OpenAI. It is an optional, read-only Catalog feature,
not an agent that can purchase, change stock or access another service's database.
Ordinary catalog browsing and checkout do not depend on its availability.

## Setup

In the ignored root `.env`, set `CATALOG_AI_ENABLED=true` and `OPENAI_API_KEY`
privately. Never put the key in `VITE_*`, Git, screenshots or command output.
Compose forwards these variables only to Catalog. Leave the feature disabled to
run CommerceCore without provider credentials. Recreate Catalog after configuration
changes; do not print `docker compose config` with secrets expanded.

`CATALOG_AI_MODEL` defaults to **gpt-6-luna**, using the official
[Responses API](https://developers.openai.com/api/docs/guides/structured-outputs?api-mode=responses)
with strict JSON Schema, `store: false`, no tools and reasoning effort `none`.
The [model reference](https://developers.openai.com/api/docs/models/gpt-6-luna)
documents Structured Outputs support. Changing the model requires verifying that
it supports this exact request contract; no automatic model fallback is attempted.
No SDK or other dependency was added: Java 21 HTTP and the existing Jackson are used.
`CATALOG_AI_TIMEOUT` defaults to `PT12S`; values must be positive and at most
`PT20S`. The limit covers headers and the complete body, not just connection setup.

Sign in through the ordinary customer account flow. No ADMIN role is required.
Gateway and Catalog both require a valid customer JWT for this feature.

## Contract

`POST /api/v1/catalog-assistant/messages`, `Authorization: Bearer …`:

```json
{"message":"Caut un mouse wireless sub 150 RON","context":null}
```

Success is `200`, `Cache-Control: no-store`, with:

- `status`: `RESULTS`, `CLARIFICATION`, `COMPARISON`, `DETAILS` or `NO_MATCHES`;
- `reply` and optional `clarification`: short localized, deterministic text;
- `products`: at most four current Catalog projections containing `id`, `categoryId`,
  `categoryName`, `sku`, `name`, `slug`, nullable `description` (first 1000 characters),
  `price` and `currency`;
- optional `comparison`: `sameCurrency`, nullable `cheaperProductId`, `samePrice`;
- `context`: language, merged `filters`, displayed `productIds`, and turn count.

Send the returned `context` with the next message. Filters contain up to three
AND groups of up to three OR keyword synonyms (`terms`), four `exclusions`,
nullable decimal `minPrice`/`maxPrice` and nullable uppercase `currency`.
The browser preserves money through the existing lossless JSON codec.

Errors use ProblemDetail: `AI_INVALID_INPUT` 400, `AI_BUSY` 429 with Retry-After,
`AI_UNAVAILABLE` / `AI_CATALOG_UNAVAILABLE` 503, `AI_TIMEOUT` 504,
`AI_INVALID_OUTPUT` 502, `AI_STALE_CONTEXT` 409.
Gateway can return `REQUEST_RATE_LIMITED` 429. Authentication errors keep the
existing 401/403 contract. Error details never include provider bodies or prompts.

## Grounding and conversation

One model call interprets the current message and bounded shopping preferences.
It never supplies product records, SQL, tools, URLs, permissions or factual replies.
Catalog descriptions, customer identity and credentials are not sent to OpenAI.
The message itself is sent: the UI warns against including personal/payment data.
`store: false` is not a claim that the provider retains no operational data.

Java validates the structured intent and queries Catalog with escaped LIKE
predicates and fixed ordering (currency, price, UUID ascending). It enforces
currency and BigDecimal price bounds in the query and checks returned budgets again.
A separate deterministic guard recognizes common explicit RO/EN maximum-budget
phrases, overriding an inconsistent model ceiling. The last explicit ceiling in a
message replaces previous ceilings. `$` and `€` mean USD and EUR respectively;
other currencies need explicit three-letter codes. There is no FX conversion.
A budget without currency asks for clarification.
Only four matching products are retrieved; no entire catalog is sent to the model.

Ordinary follow-ups retain keyword groups, exclusions, currency and price bounds
even if model output omits them. A model can tighten a monetary constraint but
cannot silently widen it. A supported explicit maximum-budget phrase can raise or
lower the ceiling. `NEW_SEARCH` replaces product keywords/exclusions for a changed
goal or conflicting preference while retaining monetary constraints. Reset removes
all monetary bounds; it is also the supported way to change an established currency
without a new explicit ceiling or lower an established minimum. Ambiguous grouped
numbers and arbitrary paraphrases are not independently parsed by the ceiling guard.
The panel displays the interpreted budget so the customer can inspect it.

The allowlisted `ASK_PREFERENCES` intent asks a concise preference/budget question;
`CLARIFY` redirects broad or off-topic requests to product discovery. Neither allows
model-generated factual replies. A sufficiently specific request searches immediately.

The model must retain preferences for follow-ups; its actual natural-language
interpretation still needs real-provider verification. Keyword synonyms improve
RO/EN matching but are not semantic/vector search. Textual matches are not proof
of a technical feature: negated or incomplete descriptions can match keywords.
Replies explicitly qualify this limitation, never assert unsupported specifications,
stock, ratings, discounts or personal suitability. Details show only the current
description; they do not infer Bluetooth support from a keyword.

“Cheaper” requires a previous same-currency result and applies a ceiling strictly
below the cheapest displayed price, preserving other filters. “Compare the first
two” resolves displayed positions to IDs and re-fetches current facts. Comparisons
show current records even if a previous budget no longer matches; they are not new
recommendations. Different currencies are explicitly incomparable.
Two or three products can be compared; lowest-price ties are explicit. Comparisons,
details and empty refinements preserve the last recommendation list's ordinal IDs.
Unknown/deleted references return `AI_STALE_CONTEXT`; a fresh search is allowed even
when an earlier product was deleted. Historical cards describe their response-time
snapshot; follow-up comparisons/details re-fetch current facts, without live polling.

State is the browser component's memory only: no chat table, storage, cookie,
shared server conversation or long transcript replay. It survives storefront route
changes while the layout is mounted; refresh, reset, logout/account switch or
leaving that layout clears it. Reset/unmount aborts outstanding requests and ignores
late replies. Context is untrusted and grants no access to private data.
Closing/reopening keeps the conversation while the storefront layout remains mounted.
Backend restart retains no server conversation: valid client-carried preferences are
revalidated on the next request. Expired authentication follows normal session clearing.
Enter sends, Shift+Enter inserts a newline, and resetting an exhausted conversation
restores focus to its now-enabled input. Submissions are serialized without a global
chat state manager.

## Bounds and failures

- Message: nonblank, at most 1000 characters; eight turns before reset.
- Context: 9 bounded keyword strings, 4 exclusions, 4 public product UUIDs.
- Provider: fixed HTTPS host, no redirects, one call/message, 1000 output tokens,
  64 KiB response limit, 2-second connection and 12-second total request deadline.
- At most two concurrent calls per Catalog process, immediate 429 instead of a queue.
- Gateway: 12 assistant POSTs/minute/connection IP, independent of login budgets;
  bounded local buckets, numeric Retry-After, existing request-body limits.
- Database retrieval is read-only with a query timeout; no provider call holds a DB transaction.
- No automatic provider retries. Missing/disabled keys, quota/HTTP failures, malformed
  output and refusals fail closed with safe errors. Browse normally or retry deliberately.

Limits are per process and connection peer, not distributed quotas. NAT users share
a Gateway budget; multiple replicas multiply it. Configure actual provider spending
limits and deployment ingress policy before public use. Direct Catalog access must
remain internal. Client resets do not reset Gateway budgets. The provider knows the
server API credential but never receives the customer's JWT.

Existing HTTP metrics and the Gateway rejection counter are reused. Catalog also
records `commercecore.catalog.assistant.duration` and
`commercecore.catalog.assistant.outcomes` with fixed, bounded outcome labels.
Provider failures, Catalog failures, empty results, stale context, validation and
busy responses remain distinguishable; no prompts, IDs or credentials become labels.

## Verification and demonstration

Focused backend tests:

```powershell
.\mvnw.cmd -pl services/catalog-service "-Dtest=ShoppingAssistantServiceTests,OpenAiShoppingInterpreterTests,CatalogServiceApplicationTests" test
.\mvnw.cmd -pl services/api-gateway verify
.\mvnw.cmd -pl services/catalog-service verify
```

The first command tests isolated deterministic rules, real HTTP against a controlled
provider fixture, and HTTP bootstrap. It does not prove PostgreSQL or OpenAI behavior.
`ShoppingAssistantHttpIntegrationTests` requires real PostgreSQL Testcontainers and
Flyway, with only external interpretation controlled; it must fail rather than skip
if Docker is absent. Frontend Vitest and controlled Playwright scenarios test UI
contracts; mocked API responses are not full-stack proof.

The final polish verification uses real PostgreSQL/Flyway and a real Gateway/Catalog
browser journey at 375/768/1440px. Its Identity issuance and external model interpretation
are explicitly controlled fixtures; both services perform normal JWT verification.
The run seeds isolated products through the real ADMIN APIs and stops only its own
processes/Testcontainer. It requires port 8087 to be free and never stops an existing stack.

```powershell
# Frontend dependencies and Chromium must be installed first.
.\mvnw.cmd -pl services/catalog-service -Dtest=ShoppingAssistantBrowserE2E test
```

CI runs this explicit browser gate after the normal reactor build. The small
`src/test/resources/ai/shopping-evaluation.json` dataset covers a university request,
preference/budget refinement, comparisons, missing specifications, goal replacement,
English discovery, no matches, currency ambiguity and an injection challenge.
Objective criteria are eligibility, real identities/prices, bounded calls and context
continuity. Human/model review must separately assess intent understanding, relevance,
usefulness and natural communication; no subjective quality percentage is claimed.

**Real-provider verification remains BLOCKED**: no configured development key.
Successful controlled tests prove deterministic application behavior, not OpenAI's
actual RO/EN interpretation quality, account access or paid-model latency.

For a real demo after those prerequisites are available:

1. **Minute 1:** use the normal [startup commands](local-runtime.md), seed real
   accessories through the existing ADMIN workflow, sign in as a customer and open
   the assistant. Explain that it helps narrow actual Catalog choices.
2. **Minute 2:** ask “Am nevoie de ceva pentru facultate”, then clarify “Un mouse
   pentru programare”. With configured real AI, inspect whether the questions are useful.
3. **Minute 3:** say “Fără fir, maxim 150 lei”, then refine “Maxim 100 RON”. Inspect
   the displayed budget and actual product IDs/prices. Do not invent matches if none exist.
4. **Minute 4:** compare the first two if available, ask about undocumented Bluetooth,
   and open a real product link. Show uncertainty and current Catalog facts.
5. **Minute 5:** explain `OpenAiShoppingInterpreter.interpret`,
   `ShoppingAssistantService.respond`, `ProductDiscoveryRepository.search/resolve`,
   and `frontend/src/components/ShoppingAssistant.tsx`: structured interpretation,
   deterministic constraints, fresh projections, isolated context, limits and failures.

Do not run the demo with an unrestricted provider key or expose real conversations
in screenshots/logs. There are no AI cart, order, payment or Inventory operations.
