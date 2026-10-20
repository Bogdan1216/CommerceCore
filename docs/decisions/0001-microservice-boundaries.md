# ADR 0001: Microservice Boundaries

## Status

Accepted

## Context

CommerceCore is a portfolio and learning project intentionally designed to
demonstrate distributed-systems engineering. Product information, stock,
shopping state, orders, and payments have different responsibilities and rates
of change. Boundaries must be explicit before implementation begins.

Microservices are not inherently better than a modular monolith. A modular
monolith could reduce operational and development costs; this project accepts
those costs to meet its learning objective.

## Decision

Use bounded microservices: Identity, Catalog, Inventory, Cart, Order, Payment,
and Notification, with an API Gateway as the external backend entry point.
Their responsibilities are defined in [the architecture](../architecture.md).

Catalog owns product information and prices, while Inventory owns physical
stock and reservations. Payment owns payment attempts and provider integration;
Order retains ownership of the order lifecycle. The gateway contains no domain
business logic. Implement services incrementally, not as placeholder modules.

## Consequences

- Explicit ownership and clearer domain boundaries make responsibilities easier
  to reason about and preserve.
- Services have independent deployment and scaling potential; neither is an
  implemented capability yet.
- Highly mutable inventory and payment concerns remain separate from product
  information and other workflows.
- Network failure and distributed-system complexity become design concerns.
- Cross-service workflows require explicit consistency decisions, including
  eventual consistency where appropriate.
- Integration testing, local development, and operations become more complex
  and carry additional overhead.
