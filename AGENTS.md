# CommerceCore Engineering Guidelines

CommerceCore is a production-oriented e-commerce platform built as a portfolio
project to demonstrate professional Java, Spring Boot, database, distributed
systems, testing, and software engineering practices.

The goal is not to generate as much code as possible.

The goal is to build a codebase that is correct, understandable, maintainable,
testable, reliable, and defensible during a technical interview.

Before modifying code, read:

- this AGENTS.md file;
- README.md;
- relevant architecture documentation;
- relevant ADRs;
- existing implementation in the affected service;
- existing tests.

The codebase itself is part of the specification.

Never introduce a new pattern that contradicts established project conventions
without a concrete reason.

---

# 1. Core Engineering Philosophy

Prioritize, in this order:

1. Correctness
2. Clarity
3. Maintainability
4. Testability
5. Reliability
6. Simplicity
7. Performance, when performance actually matters

Prefer clear code over clever code.

Prefer the simplest solution that correctly satisfies the current requirement.

Use:

- DRY where knowledge is genuinely duplicated;
- KISS;
- YAGNI;
- Single Responsibility Principle;
- fail-fast behavior;
- explicit domain-specific names;
- small, safe refactorings.

Do not apply principles mechanically.

Do not create abstractions merely because a design pattern exists.

Do not future-proof code for hypothetical requirements.

---

# 2. Scope Discipline

Every task should be the smallest coherent change that solves the requested
problem.

Do not implement features that were not explicitly requested.

Do not:

- generate placeholder classes for future work;
- create empty interfaces;
- create unused abstractions;
- create fake implementations;
- create generic frameworks for one current use case;
- introduce infrastructure before there is a concrete requirement;
- rewrite unrelated code;
- perform large refactorings while implementing a small feature.

If a task asks for Category creation, do not also implement Product,
Inventory, Kafka, Redis, or authentication.

Small steps are preferred.

The project must remain buildable and testable after every meaningful step.

---

# 3. AI-Assisted Development Rules

AI-generated code must be held to the same standard as human-written code.

Never accept code merely because it compiles.

Before finishing a task:

- inspect every changed file;
- understand every important line;
- verify APIs and libraries actually exist;
- verify dependency versions are valid;
- remove unnecessary generated code;
- remove duplicated logic;
- remove speculative abstractions;
- verify error paths;
- verify tests actually test behavior.

Never commit code that cannot be explained during an interview.

Generated tests must not merely reproduce the implementation.

Tests must be capable of failing when behavior is wrong.

When uncertain about an implementation decision, prefer the simpler design and
explain the trade-off.

---

# 4. Java

Use Java 21.

Do not silently change the Java version.

Prefer immutable data whenever practical.

Minimize mutable state.

Use records when they are appropriate immutable data carriers, particularly
for request/response DTOs and small value structures.

Do not use records blindly for domain objects whose identity or lifecycle
requires normal classes.

Use meaningful names.

Avoid names such as:

- data
- obj
- temp
- tmp
- result2
- handler2
- manager unless the responsibility really represents management

Names should express domain meaning.

Prefer:

availableQuantity

over:

qty

when the additional clarity matters.

Keep methods focused.

Avoid very large methods.

Extract methods when doing so improves readability or expresses a meaningful
domain operation.

Avoid boolean parameters when they make behavior ambiguous.

Use constructor injection.

Never use Spring field injection.

Do not use wildcard imports.

Do not use Lombok unless explicitly approved for a concrete reason.

Do not suppress warnings merely to hide problems.

Do not catch Throwable.

Avoid catching Exception unless operating at a deliberate top-level boundary
where broad handling is genuinely required.

---

# 5. Monetary Values

Never represent monetary values using:

- float
- Float
- double
- Double

Use BigDecimal.

A monetary amount must have an explicit currency whenever the domain requires
multiple currencies.

Do not trust prices or totals supplied by a frontend.

Authoritative pricing must come from backend-controlled data.

Define rounding behavior explicitly when rounding is required.

---

# 6. Identifiers

Use UUID identifiers for business entities unless a concrete domain or
performance requirement justifies another strategy.

Do not expose database implementation details unnecessarily through public APIs.

---

# 7. Spring Boot

Use the Spring Boot version defined by the root build.

Do not silently upgrade or downgrade Spring Boot.

Controllers handle HTTP concerns only.

Controllers may:

- accept requests;
- validate API input;
- invoke application use cases;
- translate results into HTTP responses.

Controllers must not contain business logic.

Business logic belongs in application/domain code.

Never expose JPA entities directly through REST APIs.

Use explicit request and response models.

Use Jakarta Bean Validation for API boundary validation where appropriate.

Use Spring ProblemDetail / RFC 9457 style errors for HTTP error responses.

Error responses must never expose:

- stack traces;
- SQL;
- database implementation details;
- secrets;
- internal infrastructure information.

Use constructor injection.

Keep configuration explicit.

Environment-specific configuration must not be hard-coded.

---

# 8. Package Structure

Services should generally use packages based on responsibilities such as:

api
application
domain
infrastructure

This is a guideline, not a requirement to create four empty directories for
every feature.

Do not create layers or interfaces solely to imitate Clean Architecture,
Hexagonal Architecture, or another diagram.

An abstraction must solve a real problem.

Prefer package structures that make domain responsibilities obvious.

---

# 9. Microservice Boundaries

Planned CommerceCore services are:

- identity-service
- catalog-service
- inventory-service
- cart-service
- order-service
- payment-service
- notification-service
- api-gateway

Every service owns its own data.

Direct cross-service database access is forbidden.

A service must never query another service's tables.

Do not share JPA entities between services.

Avoid a giant shared-common module.

Shared libraries must not contain business/domain models that create coupling
between services.

Communication between services must happen through explicit:

- HTTP contracts;
- event contracts;

depending on the use case.

Do not introduce distributed transactions.

---

# 10. Service Responsibilities

## Identity Service

Owns:

- authentication;
- user accounts;
- credentials;
- profiles.

## Catalog Service

Owns:

- products;
- categories;
- product descriptions;
- product metadata;
- product prices.

Catalog does NOT own physical stock quantities.

## Inventory Service

Owns:

- available stock;
- inventory reservations;
- reservation release;
- inventory commits;
- stock adjustments.

Inventory is separate from Catalog because inventory represents highly mutable,
concurrent operational state.

## Cart Service

Owns:

- shopping carts;
- cart items;
- temporary shopping state.

A cart is not an order.

## Order Service

Owns:

- order creation;
- order state;
- order lifecycle;
- order history.

Orders should contain snapshots of important commercial data when needed so
that historical orders do not change because the live catalog changes.

## Payment Service

Owns:

- payment attempts;
- payment state;
- payment provider integration;
- Stripe webhook processing.

Payment Service does not own the Order lifecycle.

## Notification Service

Owns:

- customer notifications;
- notification delivery attempts;
- handling relevant asynchronous events.

A notification failure must not invalidate an otherwise successful order.

## API Gateway

Provides the external backend entry point and routing.

It must not contain domain business logic.

---

# 11. Persistence

PostgreSQL is the primary durable relational database.

Redis may be used only where Redis solves a concrete problem.

Do not use Redis merely because this is a microservice project.

Flyway is the database schema authority.

Do not rely on Hibernate automatic schema generation for production schema
management.

Production-oriented configuration should use schema validation rather than
automatic schema mutation.

Every database change must be represented by a migration.

Once a migration has been committed and considered applied, do not modify it.
Create a new migration instead.

Use database constraints to protect important invariants.

Application validation is not a replacement for important database
constraints.

Indexes must be intentional.

Do not add indexes without understanding the query they support.

---

# 12. Null Handling

Avoid invalid partial domain objects.

Required state should be validated when an object is created.

Use database NOT NULL constraints for mandatory persisted data where
appropriate.

Use Optional for meaningful absence in return values where it improves API
clarity.

Do not use Optional blindly:

- do not use it for every field;
- do not use Optional as a JPA entity field by default;
- avoid isPresent() followed immediately by get() when map, ifPresent,
  orElseThrow, or similar operations express the intention more clearly.

Do not return null merely to hide errors.

---

# 13. Exception Handling

Fail fast when an invalid condition is detected.

Throw exceptions that make sense at the current abstraction level.

Catch exceptions only when the current layer can meaningfully handle,
translate, compensate for, or enrich the failure.

Never swallow exceptions.

Never write code such as:

catch (Exception e) {
    return null;
}

without an explicit and defensible reason.

Prefer specific exceptions.

Preserve the original cause when wrapping an exception.

Bad:

throw new CommerceException(e.getMessage());

Better:

throw new CommerceException("Unable to create order", e);

Either log an exception or propagate it when appropriate.

Avoid logging the same exception and then throwing it again when this only
creates duplicate log entries.

Exceptions must not be used for ordinary control flow.

Throw early.

Catch late, at a level that can do something meaningful.

Use try-with-resources for AutoCloseable resources.

Do not manually reproduce resource cleanup mechanisms already provided by Java.

---

# 14. Comments and Documentation

Prefer self-explanatory code.

Comments should explain WHY something unusual exists, not narrate obvious code.

Avoid comments such as:

// increment quantity
quantity++;

Do not keep commented-out code.

Version control already preserves old code.

Document:

- non-obvious business rules;
- concurrency decisions;
- architectural trade-offs;
- unusual external-system behavior;
- important invariants.

Do not write redundant JavaDoc for trivial getters/setters.

Public contracts and complex domain behavior should be documented where useful.

---

# 15. Immutability

Prefer immutable value objects.

If an object can reasonably be immutable, make it immutable.

Mutable domain entities are acceptable where lifecycle/state transitions
require mutation, but expose mutation through meaningful domain operations
rather than arbitrary public setters.

Avoid public setters on domain entities when meaningful operations can express
the state transition.

Prefer:

inventory.reserve(quantity)

over:

inventory.setAvailableQuantity(...)

when reserve represents the business action.

---

# 16. Domain Modeling

Domain objects should protect their invariants.

Do not create entities that can freely enter invalid states.

Prefer meaningful behavior over public field manipulation.

Business rules should have one authoritative implementation.

Avoid duplicating the same validation rule across controllers, services, and
repositories unless multiple layers intentionally enforce different aspects of
the invariant.

Domain naming should use e-commerce terminology.

---

# 17. Transactions

Transaction boundaries must be explicit and intentional.

Do not annotate every method with @Transactional.

Use transactions around coherent database operations that require atomicity.

Read-only operations may use read-only transactions when beneficial.

Never perform slow remote network communication while holding a database
transaction open unless there is a concrete, documented reason.

A local database transaction cannot provide atomicity across microservices.

Do not pretend that it can.

---

# 18. Concurrency

CommerceCore must correctly handle concurrent requests.

Inventory is a critical concurrency boundary.

Never implement stock modification using a naive:

read current quantity
modify quantity
save

sequence without explicitly reasoning about concurrent transactions.

The system must prevent overselling.

Inventory reservations must preserve these invariants:

- available quantity must never become negative;
- reserved quantity must never become negative;
- committing more than was reserved is forbidden;
- releasing more than was reserved is forbidden;
- release must never create new inventory;
- duplicate requests must not create duplicate business effects.

The chosen locking/versioning strategy must be documented and tested.

Write real concurrent integration tests when inventory concurrency is
implemented.

---

# 19. Distributed Systems

Assume networks fail.

Assume requests can time out.

Assume clients retry.

Assume events can be duplicated.

Assume webhooks can be delivered multiple times.

Important state-changing operations must be idempotent where duplicate
execution would create incorrect behavior.

Do not introduce distributed transactions.

When reliable event publication is needed, prefer the transactional outbox
pattern.

Event consumers must tolerate duplicate delivery.

Retries must not create duplicate business effects.

Do not add Kafka before there is a workflow that needs asynchronous messaging.

Do not add a Saga merely so the README can say "Saga".

Introduce coordination patterns only when checkout behavior requires them.

---

# 20. Payments

Use Stripe test mode during development.

Never store raw card details.

Never log:

- card data;
- access tokens;
- webhook secrets;
- passwords;
- API secrets.

Verify Stripe webhook signatures.

Webhook handlers must be idempotent.

The backend must calculate or validate authoritative payment amounts.

Never charge an amount solely because the frontend submitted that value.

Payment failures and timeouts must leave the system in a recoverable state.

---

# 21. Security

Never commit secrets.

Never hard-code production credentials.

Local secrets belong in environment variables or ignored local configuration.

Provide `.env.example` files only with safe placeholder values where useful.

Validate untrusted input at system boundaries.

Authorization decisions must happen server-side.

Follow least privilege for database users and infrastructure credentials when
the project reaches that stage.

Security failures must fail closed rather than silently allowing access.

---

# 22. Testing Strategy

Tests are part of implementation, not optional follow-up work.

Use the appropriate level of testing.

Use unit tests for:

- isolated business rules;
- value objects;
- state transitions;
- validation logic that does not require infrastructure.

Use integration tests for:

- persistence;
- transaction behavior;
- database constraints;
- concurrency;
- Spring infrastructure behavior.

Use Testcontainers for real infrastructure where appropriate:

- PostgreSQL;
- Redis;
- Kafka.

Do not replace meaningful persistence integration tests with mocked
repositories.

Use API tests for REST contracts.

Use end-to-end tests for critical business flows.

Critical integration tests must not silently skip themselves because the
required infrastructure is missing.

A test suite must not produce a false green result.

When a bug is discovered, add a regression test where practical before or
together with the fix.

Tests should assert externally meaningful behavior.

Avoid tests that simply mirror implementation details.

---

# 23. Test Naming

Test names should describe behavior.

Prefer names such as:

shouldRejectReservationWhenRequestedQuantityExceedsAvailableStock

instead of:

testReserve1

Arrange tests so that their intent is immediately understandable.

Avoid excessive test setup.

Extract test fixtures/builders only when they genuinely reduce noise.

---

# 24. Dependencies

Do not add a dependency just because it is popular.

Before adding a dependency:

- confirm the library exists;
- confirm the required artifact coordinates;
- confirm compatibility with the project's Java and Spring Boot versions;
- explain which concrete problem it solves;
- verify standard Java/Spring functionality is not already sufficient.

Avoid dependency duplication.

Do not introduce libraries for trivial mapping or utilities that can be
implemented clearly with a few lines of code.

---

# 25. Logging

Use structured, meaningful log messages.

Do not log secrets or sensitive data.

Avoid logging the same exception repeatedly at multiple layers.

Logs should contain enough context to investigate failures without exposing
private information.

Do not use System.out.println for application logging.

---

# 26. API Design

Public REST APIs must be versioned.

Use paths such as:

/api/v1/products

Use appropriate HTTP methods and status codes.

Do not create a generic ApiResponse<T> wrapper without a concrete need.

Use pagination for endpoints that can return unbounded collections.

Validate pagination parameters.

Define ordering behavior where stable ordering matters.

API models must remain separate from persistence entities.

---

# 27. Code Review Checklist

Before declaring a task complete, inspect the diff as if reviewing another
engineer's pull request.

Look for:

- duplicated code;
- unclear names;
- oversized methods/classes;
- unnecessary abstractions;
- invalid transaction boundaries;
- missing validation;
- swallowed exceptions;
- incorrect error handling;
- N+1 queries;
- missing database constraints;
- missing indexes for introduced query patterns;
- concurrency problems;
- security problems;
- secrets;
- generated IDE files;
- weak tests;
- tests that cannot fail meaningfully;
- dead code;
- commented-out code;
- unnecessary dependencies.

Fix issues found within the scope of the current task.

Do not perform unrelated refactoring.

---

# 28. Quality Gate

Before finishing every coding task:

1. Inspect git diff.
2. Verify every changed file is necessary.
3. Remove unnecessary generated code.
4. Check formatting.
5. Run static analysis configured by the repository.
6. Run relevant unit tests.
7. Run relevant integration tests.
8. Run the Maven build.
9. Verify no secrets were introduced.
10. Verify no IDE/generated files were accidentally added.
11. Verify newly introduced dependencies are justified.
12. Report exactly which files were changed.
13. Report commands that were executed.
14. Report test/build results.
15. Explain important design decisions.
16. Propose exactly one Conventional Commit message.

Do not create a Git commit unless explicitly instructed.

Do not push to GitHub unless explicitly instructed.

---

# 29. Final Rule

Correctness and simplicity take priority over cleverness.

Do not write code that merely looks sophisticated.

Build software another developer can understand, test, debug, and safely
change.