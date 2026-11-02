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
`AI_UNAVAILABLE` 503, `AI_TIMEOUT` 504, `AI_INVALID_OUTPUT` 502.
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
phrases, overriding an inconsistent model ceiling. New ceilings replace previous
ceilings. There is no FX conversion. A budget without currency asks for clarification.
Only four matching products are retrieved; no entire catalog is sent to the model.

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
Unknown/deleted context IDs are rejected; reset and search again.

State is the browser component's memory only: no chat table, storage, cookie,
shared server conversation or long transcript replay. It survives storefront route
changes while the layout is mounted; refresh, reset, logout/account switch or
leaving that layout clears it. Reset/unmount aborts outstanding requests and ignores
late replies. Context is untrusted and grants no access to private data.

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

At implementation time, **real-provider verification is BLOCKED** (no configured
development key), and **PostgreSQL/full-stack execution is BLOCKED** (Docker engine
unavailable). Successful controlled tests must not be described as successful live AI.

For a real demo after those prerequisites are available:

1. Seed genuine Catalog accessories using the existing ADMIN workflow; do not invent results.
2. Sign in as a customer, open the storefront assistant.
3. Ask “Caut un mouse wireless sub 150 RON”.
4. Refine “Dar sub 100 RON?” and observe current prices within the new bound.
5. If at least two match, ask “Compară primele două”; show authoritative prices.
6. Open a real product link, then ask about a specification absent from its description.
7. Explain the strict intent schema, Java price enforcement, current DB projections,
   session reset and bounded provider call. Acknowledge unknown information.

Do not run the demo with an unrestricted provider key or expose real conversations
in screenshots/logs. There are no AI cart, order, payment or Inventory operations.
