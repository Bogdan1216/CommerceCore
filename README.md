# CommerceCore

CommerceCore is an incremental, production-oriented e-commerce portfolio project
for demonstrating professional Java and Spring backend engineering.

## Currently implemented

- Root Maven parent/aggregator (`pom` packaging), with no application modules.
- Java 21 configuration and Spring Boot 4.1.1 dependency/plugin management
  inherited from `spring-boot-starter-parent`.
- Repository directories, ignore rules, and editor formatting defaults.

There are no running services, frontend application, infrastructure, or tests yet.

The root build requires JDK 21. The Maven Wrapper downloads and uses Maven
3.10.0; a global Maven installation is not required.

Windows:

```powershell
.\mvnw.cmd validate
.\mvnw.cmd verify
```

Unix/macOS/Linux:

```shell
./mvnw validate
./mvnw verify
```

At this stage, these commands validate/build the parent project only.

## Planned

The intended architecture consists of independently deployable microservices.
Each service will own its data and communicate through explicit HTTP or event
contracts. Cross-service database access and shared domain entities are forbidden.

| Service | Intended responsibility |
| --- | --- |
| `identity-service` | Accounts, authentication, and profiles |
| `catalog-service` | Products, categories, and prices |
| `inventory-service` | Stock and inventory reservations |
| `cart-service` | Shopping carts |
| `order-service` | Order lifecycle and history |
| `payment-service` | Payment attempts and provider integration |
| `notification-service` | Customer notifications |
| `api-gateway` | External entry point and routing |

Technology roadmap: PostgreSQL, Redis, Kafka, Docker, Docker Compose,
Testcontainers, Stripe test mode, React, TypeScript, Prometheus, Grafana,
distributed tracing, and GitHub Actions. None is integrated yet.

## Repository layout

- `services/` — future backend services.
- `frontend/` — future frontend application.
- `infrastructure/` — future infrastructure configuration.
- `docs/` — project documentation; `docs/decisions/` will hold ADRs.

## Development philosophy

Build in small, coherent steps. Prioritize correctness, clarity, maintainability,
testability, and reliability. Introduce dependencies and infrastructure only when
a concrete requirement justifies them, and test behavior as it is implemented.
See [AGENTS.md](AGENTS.md) for the engineering guidelines.
