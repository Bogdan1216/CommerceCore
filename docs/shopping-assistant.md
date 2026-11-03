# Catalog shopping assistant

The storefront's compact **Shopping assistant** interprets Romanian and English
shopping requests with Google Gemini. It is an optional, read-only Catalog feature,
not an agent that can purchase, change stock or access another service's database.
Ordinary catalog browsing and checkout do not depend on its availability.

## Setup

The single provider is Google Gemini using its OpenAI-compatible **Chat Completions**
endpoint. The previous OpenAI integration used **Responses**, so changing only the
base URL would not work. The adapter now sends `messages`, `response_format.json_schema`,
`max_tokens` and `reasoning_effort`, then validates `choices[].message.content` and
`finish_reason`. There is no provider registry, SDK dependency or fallback.
See Google's [compatibility guide](https://aistudio.google.com/docs/openai) and
[structured-output schema support](https://aistudio.google.com/docs/structured-output).
Java still rejects unsupported fields, incomplete/refused output and invalid intent.

### Free Tier prerequisites and privacy

Checked **2026-11-03**: Google's [pricing](https://aistudio.google.com/docs/pricing#gemini-3.1-flash-lite)
lists free input/output for `gemini-3.1-flash-lite`. A key alone does not prove a free
project: an existing billed project can charge for the same model. No billing,
upgrade or paid fallback is activated by CommerceCore. Keep AI disabled until the
owner verifies the project tier and regional eligibility in AI Studio.

Google's [terms](https://aistudio.google.com/docs/terms) require Paid Services when
making API clients available to users in the EEA, Switzerland or UK, including Romania.
The Free Tier listing therefore does not authorize a free Romanian customer deployment.
Unpaid content may be used for product improvement and human review; EEA/Swiss/UK
data-handling exceptions apply even to unpaid quota. Use synthetic shopping text;
never send sensitive, confidential or personal information. Zero retention is not claimed.

### Local configuration

Use an eligible project in [Google AI Studio](https://aistudio.google.com/api-keys)
and create its API key without enabling/linking paid billing. Edit the existing ignored
root `.env` privately; do not overwrite existing credentials or put this key in
`VITE_*`, React, Git, screenshots, logs or chat. Only Catalog receives it.

```dotenv
CATALOG_AI_ENABLED=false
GEMINI_API_KEY=
CATALOG_AI_MODEL=gemini-3.1-flash-lite
CATALOG_AI_ENDPOINT=https://generativelanguage.googleapis.com/v1beta/openai/chat/completions
CATALOG_AI_TIMEOUT=PT12S
```

After eligibility and the key are configured privately, set `CATALOG_AI_ENABLED=true`.
Follow the normal [runtime prerequisites](local-runtime.md), then rebuild/recreate
Catalog to load configuration. Do not print expanded Compose configuration.

```powershell
docker compose --env-file .env.example config --quiet
docker compose up -d --build catalog-service
# Start the existing frontend as documented in frontend/README.md.
```

The endpoint environment variable is a full URL, not a base URL. Production accepts
only Google's HTTPS host and `/v1beta/openai/chat/completions` path, without credentials,
query strings or fragments; loopback HTTP exists only in the package-private test seam.
`OPENAI_API_KEY` is no longer read and must not be copied into `GEMINI_API_KEY`.
`CATALOG_AI_TIMEOUT` is positive and at most `PT20S`, default `PT12S`, covering the
complete response body. Missing/disabled credentials return safe unavailability;
ordinary Catalog use does not require a provider key.

### Model choice and limits

The [default model](https://aistudio.google.com/docs/models/gemini-3.1-flash-lite)
supports structured output, with published limits of 1,048,576 input and 65,536 output
tokens. CommerceCore uses much smaller bounds: one request, 1000 generation tokens
(including thinking), minimal reasoning, a 64 KiB response and the existing timeout.
An incomplete generation fails closed; it is not automatically retried with a larger budget.
The existing two-concurrent-call and Gateway 12/minute peer limits remain in place.
Provider [RPM/TPM/daily quotas](https://aistudio.google.com/docs/rate-limits) are project/model
specific, visible in AI Studio and not guaranteed; the local limit does not promise
that every request fits the provider quota. HTTP 429 produces safe unavailability,
without retries or automatic billing activation.

`gemini-2.5-flash` was not chosen as the new default: Google's
[model notice](https://aistudio.google.com/docs/models/gemini-2.5-flash) marks it deprecated,
limited to existing API users until December 1, 2026, then automatically routed to
3.5 Flash-Lite at that model's rates. Do not use it for a new free setup. An explicitly
configured legacy 2.5 model uses `reasoning_effort: none`; the default 3.1 model uses
`minimal` because thinking cannot be disabled for Gemini 3. No model is selected by
customer input, and no automatic migration/fallback is implemented.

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
Catalog descriptions, customer identity and credentials are not sent to Google Gemini.
The message itself is sent: the UI warns against including personal/payment data.
Gemini data-use terms above apply; no unsupported Responses `store` flag is sent.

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
.\mvnw.cmd -pl services/catalog-service "-Dtest=ShoppingAssistantServiceTests,GeminiShoppingInterpreterTests,CatalogServiceApplicationTests" test
.\mvnw.cmd -pl services/api-gateway verify
.\mvnw.cmd -pl services/catalog-service verify
```

The first command tests isolated deterministic rules, real HTTP against a controlled
provider fixture, and HTTP bootstrap. It does not prove PostgreSQL or real Gemini behavior.
`ShoppingAssistantHttpIntegrationTests` requires real PostgreSQL Testcontainers and
Flyway, with only external interpretation controlled; it must fail rather than skip
if Docker is absent. Frontend Vitest and controlled Playwright scenarios test UI
contracts; mocked API responses are not full-stack proof.

The earlier polish verification used real PostgreSQL/Flyway and a real Gateway/Catalog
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

**Gemini migration verification:** deterministic HTTP fixtures are separate from a real
provider test. The migration-session Docker engine is unavailable, so PostgreSQL/full-stack
re-execution is BLOCKED; earlier polish results are historical, not fresh Gemini proof.
**Real-provider verification remains BLOCKED**: no configured `GEMINI_API_KEY`.
Successful controlled tests prove deterministic application behavior, not Gemini's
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
5. **Minute 5:** explain `GeminiShoppingInterpreter.interpret`,
   `ShoppingAssistantService.respond`, `ProductDiscoveryRepository.search/resolve`,
   and `frontend/src/components/ShoppingAssistant.tsx`: structured interpretation,
   deterministic constraints, fresh projections, isolated context, limits and failures.

Do not run the demo with an unrestricted provider key or expose real conversations
in screenshots/logs. There are no AI cart, order, payment or Inventory operations.

For an eligible, confirmed Free Tier project, limit the first real smoke check to
three explicit sends: one English request, one Romanian request and one budget
follow-up, with synthetic Catalog data. Verify IDs/prices against Catalog. Stop on
the first error or quota response; do not repeatedly retry, enable billing or expose
raw responses/keys. This bounded real-provider check was not run without credentials.
