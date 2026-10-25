# ADR 0009: Versioned Catalog and Service Error Contracts

## Status

Accepted.

## Context

Catalog retained unversioned CRUD routes and unbounded lists. Checkout also
interpreted two Inventory failures by human-readable ProblemDetail title, making
wording changes capable of changing compensation decisions.

## Decision

Catalog exposes only `/api/v1/categories` and `/api/v1/products` and their UUID
subresources. Checkout reads Products through the new route. No current external
consumer requires aliases, so legacy paths are removed.

Both lists use zero-based `page=0`, `size=20`, maximum size 100. Negative page,
size outside 1–100, or offset above Integer.MAX_VALUE returns 400. The offset guard
matches JPA's integer first-result limit. Ordering is fixed `name ASC, id ASC`.
Product `categoryId` filtering remains optional and unknown Categories return an
empty page. Spring Data `Pageable` limits database queries and `Page` provides
counts; public serialization uses a small Catalog-local DTO containing `items`,
`page`, `size`, `totalElements`, `totalPages`. Spring implementation fields and
arbitrary sort-property input are not public contracts.

Inventory owns the following ProblemDetail `code` extensions, independent of
human-readable `title` and `detail`:

| Code | HTTP status |
| --- | --- |
| INVALID_INVENTORY_INPUT | 400 |
| INVENTORY_ITEM_NOT_FOUND | 404 |
| INVENTORY_ITEM_ALREADY_EXISTS | 409 |
| INVALID_STOCK_ADJUSTMENT | 409 |
| RESERVATION_NOT_FOUND | 404 |
| INVALID_STOCK_RESERVATION | 409 |
| INVALID_RESERVATION_STATE | 409 |
| RESERVATION_IDENTITY_CONFLICT | 409 |

Checkout reservation creation recognizes only 404/INVENTORY_ITEM_NOT_FOUND and
409/INVALID_STOCK_RESERVATION as definitive stock rejection. The ProblemDetail
status must match the actual HTTP status. Missing, unknown, malformed, or mismatched
codes remain CheckoutUnavailableException, preserving resumable orchestration
rather than inventing a known business result. Causes are preserved. Other clients
already use HTTP status and structured lifecycle/identity fields; they are unchanged.
No service shares a Java error enum or common domain library.

## Consequences

Catalog/Inventory/Checkout currently deploy in coordination. Deploying Checkout
before Inventory codes produces unavailable/reconciliation failures, not a
title-based compatibility fallback or unsafe compensation. Independent rolling
deployment would need an explicit contract rollout plan; none is implemented here.

No migrations, indexes, dependencies, locking, Identity, payment outbox, or checkout
state-machine changes are needed. Offset pagination can move under concurrent data
changes and becomes expensive for deep pages; snapshot/keyset semantics and index
tuning are deferred until concrete requirements or query measurements justify them.

Reference: [Spring Data pagination](https://docs.spring.io/spring-data/data-jpa/reference/4.0/repositories/query-methods-details.html).
