# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Project status: spec-only, pre-implementation

This repo currently contains **no application code**. `SPEC.md` is the source of truth for what should be built. The following files exist only as empty placeholders (0 bytes, untracked in git): `Makefile`, `docker-compose.yaml`, `chaos.sh`, `docs/architecture/Context.md`, `docs/architecture/Decisions.md`. There is no `/services` directory, no build files (Gradle/Maven), and no Terraform yet.

Do not assume any command below currently runs — treat them as the target interface to build toward, per `SPEC.md`. When implementing, follow `SPEC.md` closely; it is more detailed than this file and should be treated as the spec of record. Update this section once real code/build files land.

## One-line pitch

Demonstrates the resiliency patterns of a high-availability payments platform — idempotency, circuit breakers, retries, multi-region failover — built as a sample application around a 99.999%-availability target and 1M+ transaction events. It's an illustrative sample, not a reproduction of any specific production system.

## Tech stack

| Concern | Choice |
|---|---|
| Language/framework | Java 17, Spring Boot 4 |
| Messaging | Apache Kafka (Confluent Docker images) |
| Resiliency | Resilience4j (circuit breaker, retry, rate limiter) |
| Idempotency store | Redis |
| Database | PostgreSQL (single container, two databases — `authorizer_db`, `clearing_db`) |
| Secrets | HashiCorp Vault OSS (self-hosted container) |
| Local orchestration | Docker Compose |
| Cloud orchestration (optional) | Terraform → AWS ECS Fargate (no free tier — pay-per-second; `terraform destroy` required after any demo session) |
| Diagramming | Mermaid, embedded in docs |

## Architecture

Three services, two simulated "regions," one shared Kafka topic per region, fronted by a router. Authorization is synchronous (client gets a real result immediately); clearing/settlement is asynchronous, matching how real payment networks split real-time auth from batch clearing:

1. **merchant-api** — merchant-facing entry point. Accepts `POST /payments` (amount, card token, idempotency key), validates the idempotency key against Redis before accepting, then calls **payment-network-authorizer** synchronously over REST (an internal call within the payment network), passing the originating region and a correlation ID. Wrapped in its own Resilience4j TimeLimiter + Retry + CircuitBreaker — defense-in-depth against the authorizer being slow or down. Relays the authorizer's result straight back to the client — no polling required. If Redis is unreachable, fails closed (503) rather than skipping the idempotency check; Redis stays a single shared instance rather than split per-region, since the router has no session affinity and an idempotent retry can land on either region during failover — a per-region split would make that retry invisible to whichever instance missed the original attempt.
2. **payment-network-authorizer** — receives the synchronous REST call, simulates an authorization check (randomized latency + configurable failure-injection rate) against a mocked external authorization network, wrapped in a Resilience4j circuit breaker that should visibly open when the mock is failed via `chaos.sh`. If a request arrives with an idempotency key already recorded, returns the stored result directly rather than re-invoking the mock network or rewriting the outbox row. Otherwise, in one local PostgreSQL (`authorizer_db`) transaction, persists the authorization result (idempotently keyed on the idempotency key) plus an outbox row (tagged with the originating region and correlation ID), then responds synchronously. A polling publisher drains unpublished outbox rows and publishes `PaymentAuthorized` — correlation ID carried as a Kafka message header — to the matching region's Kafka topic (`PaymentDeclined` is terminal — recorded in the DB and returned in the response, never published). The outbox decouples the DB write from the Kafka publish so Kafka being down never blocks a client response.
3. **network-clearing-processor** — consumes `PaymentAuthorized` from its region's Kafka topic, reads the correlation ID from the message header into its own logs and settlement record (so one payment is traceable end-to-end across all three services, including through an outage and recovery), applies retry-with-exponential-backoff against a mocked clearing network, writes a final cleared record to its PostgreSQL settlement store (`clearing_db`), queryable via `/settlements`. The Kafka offset commits only after a successful settlement write, so a database outage pauses consumption rather than losing events — Kafka redelivers once the database recovers.

A **router** (Nginx or Spring Cloud Gateway) sits in front of two `merchant-api` instances tagged `region-a` and `region-b`, active-active, using Nginx's passive health checks against live traffic (not active polling — Nginx OSS doesn't call `/actuator/health` directly). Kafka stays split per region even though the authorizer is a singleton service — the split serves regional blast-radius isolation (region-a's Kafka being down doesn't block region-b's clearing pipeline) rather than routing to different consumers.

```mermaid
flowchart LR
    Client --> Router
    Router --> A[merchant-api: region-a]
    Router --> B[merchant-api: region-b]
    A -- REST --> Auth[payment-network-authorizer]
    B -- REST --> Auth
    Auth --> AuthDB[(Authorization store + outbox)]
    Auth -. mock call .-> MockAuth[[Mocked auth network]]
    AuthDB -- outbox relay --> KafkaA[(Kafka: region-a)]
    AuthDB -- outbox relay --> KafkaB[(Kafka: region-b)]
    KafkaA --> Clear[network-clearing-processor]
    KafkaB --> Clear
    Clear --> DB[(Settlement store)]
    Vault[(Vault OSS)] -.secrets.-> A
    Vault -.secrets.-> Auth
    Vault -.secrets.-> Clear
```

## Resiliency patterns (each independently demonstrable)

| Pattern | Where | How to prove it works |
|---|---|---|
| Idempotency | merchant-api | Same idempotency key sent twice — second request returns the original result |
| Circuit breaker | merchant-api → payment-network-authorizer (REST), and payment-network-authorizer → mock auth network | `chaos.sh --fail-auth` forces failures at the mock network; the authorizer's own breaker opens, and merchant-api's client-side breaker/retry/timeout guards against the authorizer being slow or down |
| Retry with backoff | network-clearing-processor → mock clearing network | `chaos.sh --fail-clearing` causes transient failures; logs show increasing backoff before success or dead-lettering |
| Multi-region failover | router → region-a / region-b | `chaos.sh --kill-region-a` stops the container; router reroutes within seconds, zero failed client requests |
| Outbox / Kafka reliability | payment-network-authorizer → Kafka | `chaos.sh --fail-kafka` stops the broker(s) — client requests keep succeeding since the DB write and response don't depend on Kafka; the outbox backlog grows. `chaos.sh --restore-kafka` drains the backlog and network-clearing-processor catches up |
| Database reliability | payment-network-authorizer & network-clearing-processor → PostgreSQL | `chaos.sh --fail-db` stops the shared Postgres container — both services fail fast with a clear error (or retry briefly) instead of hanging; `chaos.sh --restore-db` brings it back and both recover automatically (connection pool reconnects, Kafka redelivers any unacked messages) |
| Idempotency-store reliability | merchant-api → Redis | `chaos.sh --fail-redis` stops Redis — merchant-api fails closed (503, safe rejection) rather than risking a duplicate charge; `chaos.sh --restore-redis` brings it back and idempotency checks resume normally |

## Planned repo structure

```
/services
  /merchant-api
  /payment-network-authorizer
  /network-clearing-processor
/router                         (nginx.conf or gateway config)
/docs
  /architecture
    Context.md                  (C4-style context diagram + component descriptions, Mermaid)
    /adr
      adr-template.md
      0001-kafka-per-region-not-global.md
      0002-resilience4j-over-alternatives.md
      0003-idempotency-key-design.md
      0004-synchronous-authorization-rest-call.md
      0005-transactional-outbox-for-authorization-events.md
      0006-postgres-over-embedded-h2-for-db-outage-demo.md
      0007-shared-redis-fail-closed-idempotency.md
      0008-vault-sourced-redis-and-kafka-credentials.md
  /api
    merchant-api.openapi.yaml    (OpenAPI 3.0 spec for merchant-api's public endpoints)
    payment-network-authorizer.openapi.yaml  (OpenAPI 3.0 spec for the internal REST authorization call)
  /events
    payment-authorized.schema.json
/infrastructure
  /terraform
    main.tf / variables.tf / outputs.tf / vpc.tf / ecs-fargate.tf / vault.tf
    README.md                   (cost disclaimer + terraform destroy reminder)
docker-compose.yaml
chaos.sh
Makefile                        (make demo -> starts everything + sample load script)
load-test.sh
```

## Commands (target interface — not yet runnable)

```
make demo                       # bring up all services + run sample load
./chaos.sh --kill-region-a
./chaos.sh --restore-region-a
./chaos.sh --fail-auth
./chaos.sh --restore-auth
./chaos.sh --fail-clearing
./chaos.sh --restore-clearing
./chaos.sh --fail-kafka
./chaos.sh --restore-kafka
./chaos.sh --fail-db
./chaos.sh --restore-db
./chaos.sh --fail-redis
./chaos.sh --restore-redis
docker-compose up               # local orchestration
```

`chaos.sh` is the demo's centerpiece: every line must carry an inline comment explaining what it does, and each command should print a one-line before/after status.

## Code standards

- **Naming/structure**: PascalCase classes, camelCase methods/fields, package-per-service (e.g. `com.portfolio.merchantapi`), standard layout within each service: `controller`, `service`, `repository`, `model`, `exception`.
- **Formatting**: Spotless + Google Java Format, enforced via Gradle/Maven plugin; CI fails on unformatted code.
- **Design**: hexagonal/ports-and-adapters separation between domain logic and Kafka/Redis/HTTP adapters; repository pattern for the settlement store; circuit breaker/retry expressed as declarative Resilience4j annotations, not hand-rolled; transactional outbox (DB write + outbox row in one transaction, drained by a polling publisher) for reliably publishing `PaymentAuthorized` to Kafka without a dual-write.
- **Validation**: all inbound DTOs validated with Jakarta Bean Validation (`@NotNull`, `@Positive`, etc.) at the controller boundary; fail fast with a 400 before any business logic runs.
- **Error handling** (central to the chaos-engineering intent): every external call (Kafka publish, Redis lookup, mocked network call) wrapped in try/catch with structured logging that includes a correlation ID, a `finally` block guaranteeing resource cleanup, a custom exception hierarchy (e.g. `PaymentProcessingException`, `AuthorizationTimeoutException`), centralized handling via `@ControllerAdvice`. No swallowed exceptions, ever. Client-facing error responses carry a generic message/error code only — full exception details (stack traces, SQL errors, internal class names) go to server-side structured logs, never the HTTP response body. `cardToken` (and any future PAN-like field) is masked in all log output (e.g. last 4 characters only) — never logged in full, regardless of the data being synthetic.
- **Testing**: JUnit 5 + Mockito; minimum one happy-path and one failure-path test per public method; Testcontainers for integration tests against real Kafka/Redis instances.
- **Documentation**: Javadoc on all public classes/methods; ADRs follow the template in `/docs/architecture/adr/adr-template.md` (Status, Context, Decision, Rationale, Options Considered, Consequences); each service gets its own README explaining its role in the flow.
- **Security**: no secrets in code or config — sourced from Vault at runtime, including Redis and Kafka credentials, not just the database (Redis runs with `requirepass`, Kafka with SASL_PLAIN — neither runs unauthenticated, even on the Docker-internal network); input sanitization on all external-facing fields, including a UUID-format check on the idempotency-key header; dependency vulnerability scanning noted as a CI step even if not fully wired up.

## Explicitly out of scope

- Real payment network integration
- Authentication/authorization for the demo API itself
- Production-grade database high-availability/clustering/replication/backups (a single-instance PostgreSQL container is sufficient — the resiliency story is about the services' handling of DB unavailability, not about making the DB itself highly available)
- Frontend/UI of any kind
- Kubernetes manifests (Fargate via Terraform covers "cloud-native"; K8s would be a separate repo)
- Production-hardened Vault (dev-mode/self-hosted is fine, labeled as demo-only)
