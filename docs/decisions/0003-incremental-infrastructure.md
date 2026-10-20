# ADR 0003: Incremental Infrastructure

## Status

Accepted

## Context

CommerceCore currently has only a root project foundation. Adding infrastructure
before a working use case would increase setup, maintenance, and failure modes
without demonstrating useful behavior.

## Decision

Introduce infrastructure only when a concrete requirement justifies it.
The following are future adoption triggers, not implemented integrations:

| Technology or capability | Trigger |
| --- | --- |
| PostgreSQL | The first persistent service needs durable relational storage. |
| Flyway | Schema evolution starts. |
| Testcontainers | Infrastructure integration tests exist. |
| Redis | Cart or another concrete use case benefits from its characteristics. |
| Kafka | A workflow requires asynchronous events or messaging. |
| Transactional outbox | Reliable event publication alongside local state changes is required. |
| API Gateway | Multiple callable backend services exist. |
| Observability | Services worth observing exist. |
| CI | Meaningful builds or tests exist to automate. |
| Stripe test mode | Payment Service reaches external provider integration. |

Reject adding technology solely to collect resume keywords. Every addition must
solve a current problem and remain explainable and defensible.

## Consequences

- Small changes keep the repository understandable and local setup manageable.
- Infrastructure choices can be evaluated against actual service requirements.
- Roadmap technologies remain unimplemented until justified; adoption may need
  later configuration, testing, and operational work.
- Teams cannot assume a listed technology or platform capability is available
  merely because it appears in the planned architecture.
