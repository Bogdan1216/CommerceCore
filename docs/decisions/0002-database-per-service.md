# ADR 0002: Database Per Service

## Status

Accepted

## Context

Sharing tables would let services bypass each other's contracts and couple
their implementation to schemas they do not own. CommerceCore needs data
boundaries consistent with its [service boundaries](0001-microservice-boundaries.md).

## Decision

Each service owns its persistence boundary. Other services may not access its
tables directly. Access to another service's data must use explicit HTTP or
event contracts. JPA entities remain private implementation details; shared
JPA/domain entities between services are forbidden.

Ownership and isolation are logical requirements, not a mandate for a unique
physical database server or container per service. For example, one local
PostgreSQL server may host multiple isolated databases with service-specific
access boundaries. PostgreSQL is planned, not currently configured.

## Consequences

- Schema encapsulation reduces accidental coupling and clarifies ownership.
- Services can evolve their schemas independently while preserving contracts.
- Cross-service SQL joins are forbidden; workflows must use APIs or events.
- Cross-service consistency becomes more complex and cannot rely on a single
  shared database transaction or distributed transactions.
- Reporting across service data may require a dedicated approach later; none
  is selected now.
