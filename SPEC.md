# SPEC — Payments Resiliency Simulator

## One-line pitch
Demonstrates the resiliency patterns of a high-availability payments platform — built as a sample application designed around a 99.999%-availability target and 1M+ transaction events — without claiming to replicate every production practice (e.g., Kafka cross-region replication) that a live system at that scale would require.

## Why this repo exists
This shows, hands-on, the resiliency engineering patterns behind real high-availability payments systems: idempotency, circuit breakers, retries, and multi-region failover. A reviewer should be able to clone this, run one command, and watch the system survive a simulated regional outage. This is an illustrative sample, not a reproduction of any specific production system.

## Tech stack
- **Language/framework:** Java 17, Spring Boot 4
- **Messaging:** Apache Kafka (Confluent Docker images)
- **Resiliency library:** Resilience4j (circuit breaker, retry, rate limiter)
- **Idempotency store:** Redis
- **Database:** PostgreSQL (single container, two databases — `authorizer_db`, `clearing_db`)
- **Secrets:** HashiCorp Vault OSS (self-hosted container — free, no managed-service cost)
- **Orchestration (local):** Docker Compose
- **Orchestration (cloud, optional):** Terraform → AWS ECS Fargate
- **Diagramming:** Mermaid (embedded in docs)

## Architecture

Three services, two simulated "regions," one shared Kafka topic per region. Authorization is synchronous (client gets a real result immediately); clearing/settlement is asynchronous, matching how real payment networks split real-time auth from batch clearing:

1. **merchant-api** — mimics the merchant-facing entry point. Accepts POST `/payments` (amount, card token, idempotency key). Validates the idempotency key against Redis before accepting, then calls **payment-network-authorizer** synchronously over REST (an internal call within the payment network), passing the originating region along with the request and a correlation ID. This call is wrapped in its own Resilience4j TimeLimiter + Retry + CircuitBreaker — defense-in-depth against the authorizer being slow or down, distinct from the breaker in step 2. The authorizer's result is relayed straight back to the client as the response — no polling required. If Redis itself is unreachable, merchant-api fails closed (503) rather than skipping the idempotency check and risking a duplicate charge; Redis is deliberately a single shared instance rather than split per-region, since the router has no session affinity and an idempotent retry can land on either region during a failover — a per-region split would make that retry invisible to whichever instance didn't see the original attempt.
2. **payment-network-authorizer** — mimics a payment network's authorization processor. Receives the synchronous REST call from merchant-api, simulates an authorization check (randomized latency + configurable failure-injection rate) against a mocked external authorization network, wrapped in a Resilience4j circuit breaker — the breaker should visibly open when the mock network is failed via the chaos script. If a request arrives with an idempotency key already recorded, the authorizer returns the stored result directly rather than re-invoking the mock network or rewriting the outbox row. Otherwise, in one local PostgreSQL (`authorizer_db`) transaction it persists the authorization result (idempotently keyed on the idempotency key) plus an outbox row (tagged with the originating region and the correlation ID), then responds synchronously to merchant-api. A polling publisher drains unpublished outbox rows and publishes `PaymentAuthorized` — with the correlation ID carried as a Kafka message header — to the matching region's Kafka topic (`PaymentDeclined` is terminal — recorded in the DB and returned in the response, never published, since nothing downstream consumes it). This outbox step decouples the DB write from the Kafka publish, so Kafka being unavailable never blocks a client response.
3. **network-clearing-processor** — mimics the payment network's settlement/clearing process. Consumes `PaymentAuthorized` from its region's Kafka topic, reads the correlation ID from the message header into its own logs and settlement record (so one payment's journey is traceable end-to-end across all three services, including through an outage and recovery), applies retry-with-exponential-backoff when the mocked clearing network fails, and writes a final cleared record to its PostgreSQL settlement store (`clearing_db`), queryable via `/settlements`. The Kafka offset is only committed after a successful settlement write, so a database outage naturally pauses consumption rather than losing events — Kafka redelivers once the database recovers.

A **router** (Nginx or Spring Cloud Gateway config) sits in front of two merchant-api instances tagged `region-a` and `region-b`, active-active, using Nginx's passive health checks against live traffic (not active polling of an endpoint). Kafka stays split per region even though the authorizer is a singleton service — the split now serves regional blast-radius isolation (region-a's Kafka being down doesn't block region-b's clearing pipeline) rather than routing to different consumers.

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

## Resiliency patterns to implement (each independently demonstrable)

| Pattern | Where | How to prove it works |
|---|---|---|
| Idempotency | merchant-api | Same idempotency key sent twice — second request returns the original result |
| Circuit breaker | merchant-api → payment-network-authorizer (REST), and payment-network-authorizer → mock auth network | `chaos.sh --fail-auth` forces failures at the mock network; the authorizer's own breaker opens, and merchant-api's client-side breaker/retry/timeout guards against the authorizer being slow or down |
| Retry with backoff | network-clearing-processor → mock clearing network | `chaos.sh --fail-clearing` causes transient failures; logs show increasing backoff before success or dead-lettering |
| Multi-region failover | router → region-a / region-b | `chaos.sh --kill-region-a` stops the container; router reroutes within seconds, zero failed client requests |
| Outbox / Kafka reliability | payment-network-authorizer → Kafka | `chaos.sh --fail-kafka` stops the broker(s) — client requests keep succeeding since the DB write and response don't depend on Kafka; the outbox backlog grows. `chaos.sh --restore-kafka` brings Kafka back and the polling publisher drains the backlog, with network-clearing-processor catching up |
| Database reliability | payment-network-authorizer & network-clearing-processor → PostgreSQL | `chaos.sh --fail-db` stops the shared Postgres container — both services fail fast with a clear error (or retry briefly) instead of hanging; `chaos.sh --restore-db` brings it back and both recover automatically (connection pool reconnects, Kafka redelivers any unacked messages) |
| Idempotency-store reliability | merchant-api → Redis | `chaos.sh --fail-redis` stops Redis — merchant-api fails closed (503, safe rejection) rather than risking a duplicate charge; `chaos.sh --restore-redis` brings it back and idempotency checks resume normally |

## Chaos script (`chaos.sh`)
Every line must have an inline comment explaining what it does — this script is the demo's centerpiece and should be readable by a non-author at a glance. Commands:
```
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
```
Each prints a one-line before/after status.

## Repo structure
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
    README.md                   (cost disclaimer: Fargate has no free tier, pay-per-second;
                                  includes `terraform destroy` reminder and estimated demo-session cost)
docker-compose.yml
chaos.sh
Makefile                        (make demo -> starts everything + sample load script)
load-test.sh
CLAUDE.md
README.md
```

## CLAUDE.md — project standards file (ask Claude Code to create and follow this from the start)
Instruct Claude Code to generate `CLAUDE.md` covering:
- **Code Standards:** Java naming conventions (PascalCase classes, camelCase methods/fields, package-per-service e.g. `com.portfolio.merchantapi`), consistent package structure (`controller`, `service`, `repository`, `model`, `exception`)
- **Formatting:** Spotless + Google Java Format, enforced via a Gradle/Maven plugin, CI fails on unformatted code
- **Design Patterns:** hexagonal/ports-and-adapters separation between domain logic and Kafka/Redis/HTTP adapters; repository pattern for the settlement store; circuit breaker/retry as declarative Resilience4j annotations, not hand-rolled
- **Validations:** all inbound DTOs validated with Jakarta Bean Validation (`@NotNull`, `@Positive`, etc.) at the controller boundary; fail fast with a 400 before any business logic runs
- **Error Handling:** this is central to the chaos-engineering intent — every external call (Kafka publish, Redis lookup, mocked network call) wrapped in try/catch with structured logging (include a correlation ID), a `finally` block guaranteeing resource cleanup, a custom exception hierarchy (e.g., `PaymentProcessingException`, `AuthorizationTimeoutException`), and centralized handling via `@ControllerAdvice` — no swallowed exceptions, ever. Client-facing error responses carry a generic message/error code only — full exception details (stack traces, SQL errors, internal class names) go to server-side structured logs, never the HTTP response body. `cardToken` (and any future PAN-like field) is masked in all log output (e.g., last 4 characters only) — never logged in full, regardless of the data being synthetic
- **Test writing:** JUnit 5 + Mockito; minimum one happy-path and one failure-path test per public method; Testcontainers for integration tests against real Kafka/Redis instances
- **Documentation standards:** Javadoc on all public classes/methods; every ADR follows the template in `/docs/architecture/adr/adr-template.md` (Status, Context, Decision, Rationale, Options Considered, Consequences); README required per service explaining its role in the flow
- **Security:** no secrets in code or config files — all secrets sourced from Vault at runtime, including Redis and Kafka credentials, not just the database (Redis runs with `requirepass`, Kafka with SASL_PLAIN — neither runs unauthenticated, even on the Docker-internal network); input sanitization on all external-facing fields, including a UUID-format check on the idempotency-key header; dependency vulnerability scanning noted as a CI step (even if not fully wired up, document the intent)

## API and event schema documentation
- **OpenAPI spec** (`/docs/api/merchant-api.openapi.yaml`): document the merchant-api's public REST surface (`POST /payments`, `GET /payments/{id}`) — request/response schemas, status codes, the idempotency-key header requirement. `POST /payments` now returns the synchronous authorization result (approved/declined) rather than an accept-style response.
- **OpenAPI spec** (`/docs/api/payment-network-authorizer.openapi.yaml`): document the internal REST endpoint merchant-api calls to request an authorization — request (amount, card token, idempotency key, region), response (result, reason, timestamp).
- **Kafka event schema** (`/docs/events/payment-authorized.schema.json`): JSON Schema (or Avro if Claude Code prefers, document the choice in an ADR) for `PaymentAuthorized` — the only event published via the outbox, since `PaymentDeclined` is terminal (response-only, no downstream consumer) — field names, types, required fields, versioning approach.

## Infrastructure (optional cloud deployment)
- Terraform provisions: VPC, ECS Fargate cluster + services for the three services, a self-hosted Vault OSS task (or Vault dev-mode container for demo purposes only, clearly labeled as such — dev-mode Vault is not secure enough for anything beyond a portfolio demo), and an ALB as the router.
- `infrastructure/terraform/README.md` must state plainly: **Fargate has no free tier** (unlike EC2's 750-hours/month-for-12-months allowance); this is pay-per-second compute, and the estimated cost for a short demo session (spin up, demo, `terraform destroy`) should be calculated and stated in dollars.
- Include a `terraform destroy` reminder directly in the demo instructions to avoid ongoing charges.

## README.md requirements (top level)
1. One-paragraph pitch (the reframed version above)
2. Mermaid architecture diagram (link to the fuller one in `/docs/architecture/Context.md`)
3. "60-Second Demo" section: `make demo`, then `./chaos.sh --kill-region-a`, then a `curl` showing continued success
4. Short "Design Decisions" pointer to the ADRs, not a repeat of their content
5. Clear statement that this is an illustrative sample, not a reproduction of any specific production system
6. Run instructions (Docker Compose first; Terraform/cloud deployment marked clearly as optional, with the cost disclaimer)

## Definition of done
- `make demo` brings up all services with one command; sample load script runs cleanly
- All seven resiliency patterns are independently demonstrable via `chaos.sh`, every line commented
- `/docs/architecture/Context.md`, ADRs, OpenAPI spec, and Kafka event schemas all present and accurate
- `CLAUDE.md` exists and the generated code actually follows it (spot-check error handling and validation in at least one service)
- README renders correctly on GitHub, diagram included, reviewer can run it in under 5 minutes
- No real credentials, no real company data — entirely synthetic
- If Terraform is deployed for testing, `terraform destroy` is run and confirmed before considering the task complete

## Explicitly out of scope
- Real payment network integration
- Authentication/authorization for the demo API itself
- Production-grade database high-availability/clustering/replication/backups (a single-instance PostgreSQL container is sufficient — the resiliency story is about the services' handling of DB unavailability, not about making the DB itself highly available)
- Frontend/UI of any kind
- Kubernetes manifests (Fargate via Terraform covers the "cloud-native" story; K8s would be a separate repo)
- Production-hardened Vault (dev-mode/self-hosted is fine and should be labeled as demo-only)