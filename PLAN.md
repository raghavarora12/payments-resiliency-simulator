# PLAN.md — Payments Resiliency Simulator: Build Roadmap

Source of truth for scope/behavior: SPEC.md. Source of truth for code/process standards: CLAUDE.md.
Dependency-ordered — later phases assume earlier phases' deliverables exist.

## Phase 0 — Housekeeping: align existing scaffolding with SPEC.md (complete)

The repo had empty scaffold directories that didn't match SPEC.md's naming. Resolved:
- [x] Rename `services/network-authorizer` → `services/payment-network-authorizer`
- [x] Rename `docs/apis` → `docs/api`
- [x] Repurpose `docs/sequence` for optional Mermaid sequence diagrams (referenced from
      `docs/architecture/Context.md`) showing the sync-auth / async-clearing request flow —
      marked with a README explaining its purpose, content to be added in Phase 10
- [x] Create `router/` (was missing)
- [x] Delete `docs/architecture/Decisions.md` — orphaned scaffold file, not part of SPEC.md's
      repo structure (superseded by `Context.md` + the numbered `/adr` folder)

## Phase 1 — Open decisions to lock before writing code

| # | Decision | Recommendation |
|---|---|---|
| D1 | Build tool | Gradle multi-module (Kotlin DSL), one root `settings.gradle.kts` including all 3 services — avoids tripling plugin/version boilerplate across 3 services that don't need independent release cadences, while each still produces its own independently-runnable Spring Boot jar/image |
| D2 | Port numbers | merchant-api region-a `8081`, region-b `8082`; payment-network-authorizer `8090`; network-clearing-processor `8091`; router `8080`; Redis `6379`; Vault `8200`; Postgres `5432`; Kafka `9092` (single shared broker, see D4) |
| D3 | Kafka topic naming | `payment-authorized.region-a`, `payment-authorized.region-b` — 1 partition / replication factor 1 (both topics on the single shared broker, see D4) |
| D4 | Kafka cluster topology | **Revised in Phase 9** (documented in ADR-0011): originally specified as two independent single-broker Kafka clusters (KRaft mode, no Zookeeper) so killing one truly doesn't affect the other. Collapsed to **one shared single-broker Kafka** hosting both region topics, specifically for the local Docker Compose demo — running two Kafka JVMs alongside the rest of the 10-container stack was infeasible on a typical reviewer's Docker memory budget (this repo hit real OOM crashes on far lighter loads during development), and the app code needs zero changes either way since it already routes by topic name through a single client. The genuinely-isolated two-cluster design remains the documented production-intent architecture (ADR-0001) - this is an explicit, disclosed demo-scope reduction, not a silent shortcut. `chaos.sh --fail-kafka` now stops the one shared broker (both region topics go down together) rather than one region at a time |
| D5 | Database | **PostgreSQL**, one container, two databases: `authorizer_db` (payment-network-authorizer: authorization + outbox tables) and `clearing_db` (network-clearing-processor: settlement table). Chosen specifically over embedded H2 because H2 runs in-process and can't be killed independently of the service — Postgres as its own container makes a genuine "DB unavailable" chaos scenario possible (see D7, D13) |
| D6 | Router technology | Nginx OSS — single lightweight container, no JVM cost, config directly expresses "two backends, mark one down after N failures, retry in-flight requests against the survivor." Spring Cloud Gateway would mean writing/maintaining a 4th Spring Boot service for no additional resiliency pattern not already demonstrated elsewhere |
| D7 | Chaos-injection mechanism | `--fail-auth` / `--fail-clearing` flip a runtime admin endpoint (`POST /admin/chaos/...`) toggling an `AtomicBoolean` — NOT a container restart, which would wipe in-memory/DB state and defeat the demo. `--kill-region-a`, `--fail-kafka`, `--fail-db`, and `--fail-redis` all use real `docker compose stop/start` since those simulate genuine infra loss |
| D8 | Request Id semantics | Same key + same payload → cached result; same key + different payload → `409 Conflict`. Redis TTL: 24h. The idempotency-key header must be a well-formed UUID (rejected otherwise) — a cheap mitigation against casual key-guessing given SPEC.md's explicit no-auth scope (see the ADR-0003 note below). Document in ADR-0003, which covers both merchant-api's Redis check-before-call *and* the authorizer's own idempotent check-before-process |
| D9 | Event schema format | JSON Schema (not Avro) — no schema registry container needed for a demo. Documented in ADR-0005 |
| D10 | Vault secret payload | Vault stores **real** per-service Postgres, Redis, and Kafka credentials (least-privilege roles) plus placeholder/synthetic secrets for the mocked auth/clearing networks (e.g. `mock-auth-network-api-key`) — document this split explicitly so reviewers understand which secrets are "real" (infra credentials) vs. illustrative (mock network keys) |
| D11 | Dead-letter mechanism (clearing) | A `failed` status column on the settlement table, not a separate DLQ topic — avoids introducing a 3rd Kafka topic type for a demo |
| D12 | merchant-api `GET /payments/{id}` | Proxies to payment-network-authorizer's stored result (merchant-api itself has no DB beyond Redis) |
| D13 | Postgres failure domain | One shared Postgres container for both services (not one each) — simpler compose file, at the cost of `--fail-db` affecting both services' DB access simultaneously rather than one at a time. Accepted tradeoff for demo simplicity; documented in ADR-0006 |
| D14 | Container/service naming convention | `merchant-api-region-a`, `merchant-api-region-b`, `payment-network-authorizer`, `network-clearing-processor`, `router`, `redis`, `postgres`, `vault`, `kafka` (single shared broker per D4's Phase 9 revision) — fixed now so chaos.sh (Phase 7) and docker-compose.yaml (Phase 8) can be written independently against the same names rather than one depending on the other's file |
| D15 | Redis topology + failure mode | Redis stays a **single shared instance**, not split per-region like Kafka — the router has no session affinity, so a client's idempotent retry can land on either region, especially during a `--kill-region-a` failover; a per-region split would make that retry invisible to whichever instance didn't see the original attempt, silently breaking idempotency exactly when it matters most. This is the correct architecture, not a shortcut. On Redis being unreachable, merchant-api **fails closed** (503) rather than skipping the check and risking a duplicate charge. Demonstrated as a 7th resiliency pattern via `chaos.sh --fail-redis`/`--restore-redis` (real container stop, no admin endpoint needed — same category as D7's infra-loss flags). Documented in ADR-0007 |
| D16 | Redis and Kafka authentication | Redis runs with `requirepass` and Kafka runs with SASL_PLAIN, both credentials generated once and sourced from Vault — same Vault-backed-credential pattern already used for Postgres (D10), applied twice more so no internal dependency runs with zero authentication, even on the Docker-internal network. Cheap to add since the pattern already exists; not adding it would leave the two data-plane dependencies with the most well-known real-world unauthenticated-access breach history running wide open |

## Phase 2 — Repo/build scaffolding (complete)

Depends on: Phase 0, Phase 1 (D1, D2).
- [x] Root `settings.gradle.kts` including `services:merchant-api`, `services:payment-network-authorizer`, `services:network-clearing-processor`
- [x] Root `build.gradle.kts`: Spring Boot plugin, `io.spring.dependency-management`, Spotless (Google Java Format) applied to all subprojects, Java 17 toolchain
- [x] `gradle/libs.versions.toml`: Spring Boot 4.1.0, Resilience4j 2.4.0 (`resilience4j-spring-boot4`), Spring Cloud 2025.1.2 BOM (for `spring-cloud-starter-vault-config`); Jakarta Validation/Testcontainers/JUnit 5/Mockito/PostgreSQL JDBC/Flyway/Kafka clients/Redis client deliberately left unversioned in the catalog and resolved via the Spring Boot BOM instead, so they stay in lockstep with the Boot version rather than needing independent upkeep
- [x] Per-service thin `build.gradle.kts`, package layout stub: `controller/`, `service/`, `repository/`, `model/`, `exception/`, `config/` (with a `package-info.java` per package and a `@SpringBootApplication` entry point per service)
- [x] Gradle wrapper committed (Gradle 9.6.1)
- [x] `./gradlew build` verified green (compiles + Spotless check passes) on the target Windows environment

## Phase 3 - Create contracts (complete)

Follow contract based implementation, where contract gets created first and then code aligns to it. We do not want to do code first and then contract later.
- [x] `docs/api/merchant-api.openapi.yaml` — `POST /payments`, `GET /payments/{id}`, idempotency-key header (UUID format), sync auth-result response shape
- [x] `docs/api/payment-network-authorizer.openapi.yaml` — internal authorize endpoint contract. Also
      specifies `GET /internal/authorize/{requestId}` - a read-only lookup endpoint not
      previously called out in Phase 5's bullets below, added here because merchant-api's
      `GET /payments/{id}` (D12) has nothing to proxy to without it. Phase 5 must implement it.
- [x] `docs/events/payment-authorized.schema.json` — with a `schemaVersion` field and a `correlationId` field
- Create all API and Event schema contracts and persist them in `/docs/api` and `docs/events` directory

## Phase 4 — merchant-api (complete)

Depends on: Phase 2. Coordinate `AuthorizerClient` contract with Phase 4.
- [x] `PaymentController`: `POST /payments` (amount, cardToken, request id via header), `GET /payments/{id}` (proxies per D12); guarded by a Resilience4j `@RateLimiter` — the one publicly-reachable endpoint currently has no abuse protection otherwise, and the rate-limiter dependency is already pulled in but unused without this
- [x] DTOs with Jakarta Bean Validation (`@NotNull @Positive amount`, `@NotBlank cardToken`, `Request-Id` header validated as a well-formed UUID per D8 — rejects casual key-guessing given no-auth is out of scope)
- [x] `IdempotencyService` — Redis check-and-store per D8 semantics; **fails closed** (returns 503) on Redis connection failure/timeout rather than proceeding without the check (per D15). Vault-sourced password lands in Phase 12 - currently reads `REDIS_PASSWORD` directly
- [x] `AuthorizerClient` — REST call to payment-network-authorizer wrapped in Resilience4j `@Retry` + `@CircuitBreaker` (named distinctly from the authorizer's own breaker). **Deviates from the original `@TimeLimiter` + `@Retry` + `@CircuitBreaker` wording**: Resilience4j's `@Retry` doesn't reliably re-invoke a `CompletableFuture`-returning method, a still-open upstream gap (resilience4j/resilience4j#823, #971, #984) - `@TimeLimiter` requires that return type. Bounding a hung call is done via the `RestClient`'s own read-timeout instead (see `AuthorizerClient`'s Javadoc), which produces the same client-visible `AuthorizationTimeoutException` outcome
- [x] Custom exceptions (`PaymentProcessingException`, `AuthorizationTimeoutException`) + `@ControllerAdvice` returning a generic client-safe message/error code only — full exception details (stack traces, SQL/internal errors) go to server-side structured logs, never the response body; correlation ID generated/propagated via header and logs
- [x] Structured logging masks `cardToken` (e.g. last 4 characters only) everywhere — never logs the full value, regardless of the data being synthetic
- [x] Region tag (`region-a`/`region-b`) read from env, sent to authorizer
- [x] `/actuator/health` — consumed by Docker Compose's `depends_on: condition: service_healthy` for startup ordering (Phase 8); **not** polled by Nginx, which uses passive checks only (see Phase 6)
- [x] Tests: JUnit 5 + Mockito (happy + failure path per method), Testcontainers w/ real Redis for idempotency replay
- [x] `services/merchant-api/README.md`

## Phase 5 — payment-network-authorizer

### Phase 5a (complete)
Depends on: Phase 2, coordinated with Phase 3's client contract.
- [x] Write tests first and then code.
- [x] Test, validate & prove the `merchant-api` works with a stubbed API request from end user (merchant) via the OpenAPI spec as documented in `/docs/api` — ran both services live (+ a local Redis) and curled the full flow: fresh `POST /payments`, an identical-body replay returning the byte-identical cached result, a different-body replay returning `409`, and `GET /payments/{id}` proxying correctly. Running it live (not just unit tests) surfaced four real startup bugs, now fixed: JPA/DataSource autoconfiguration failing with no Postgres configured yet (excluded on `PaymentNetworkAuthorizerApplication` until Phase 5b), Spring Cloud Vault autoconfiguration failing with no token configured (`spring.cloud.vault.enabled: false` in all three services' `application.yml` until Phase 12), merchant-api missing the `spring-boot-starter-restclient` dependency entirely (Boot 4 split `RestClient.Builder`'s autoconfiguration out of `spring-boot-starter-web`), and both services' catch-all `@ExceptionHandler(Exception.class)` swallowing Spring's routing `NoResourceFoundException` into a misleading 500 instead of a 404
- [x] `AuthorizationController` — internal `POST /internal/authorize` (amount, cardToken, requestId, region, correlationId). Checks for an existing `authorization_result` row by request id *before* invoking `MockAuthNetworkClient` or writing the outbox row; if found, returns the stored result directly — no re-processing, no duplicate mock-network call. Also `GET /internal/authorize/{requestId}` (read-only lookup, per the Phase 4 contract) — backs merchant-api's `GET /payments/{id}` proxy (D12); 404 via `PaymentNotFoundException` if no row exists. **Backed by `InMemoryAuthorizationStore` for now** (a `ConcurrentHashMap`, same find/save shape the real repository will have) - Phase 5b swaps in the real Postgres-backed one without touching `AuthorizationService`
- [x] `MockAuthNetworkClient` — randomized latency + a configurable failure-injection rate (technical failure) + a configurable decline rate (business decline, independent of the failure rate), wrapped in Resilience4j `@CircuitBreaker`. The deterministic chaos-toggle (`AtomicBoolean`, per D7) that `chaos.sh` flips is Phase 5b's admin-endpoint job, not added here

### Phase 5b (complete)
- [x] Chaos admin endpoints: `/admin/chaos/fail-auth`, `/admin/chaos/restore-auth` (per D7), bound to Spring Boot's management port, separate from the public business port. Implemented as an actuator `@Endpoint(id = "chaos")` (`ChaosEndpoint`) rather than a plain `@RestController` - only actuator endpoints are served on the separate management-port web server at all, so that's the only way to get something genuinely unreachable from the public business port. `management.endpoints.web.base-path: /` + `path-mapping.chaos: admin/chaos` map it to the exact literal paths above. Flips `MockAuthNetworkClient`'s `AtomicBoolean forcedFailure`
- [x] PostgreSQL schema (`authorizer_db`) via Flyway migration: `authorization_result` (request id unique index, result, reason, region, timestamp) + `outbox` (id, event type, payload, region, **correlation_id**, published flag, created_at)
- [x] Single `@Transactional` method writing both tables together, wrapped in a short Resilience4j `@Retry` for transient reconnects (e.g. right as Postgres restarts); sustained failure → `AuthorizationStoreUnavailableException` → `@ControllerAdvice` → generic error response to the client (no internal details leaked, same rule as Phase 4). Lives on its own bean, `AuthorizationPersistenceService`, not `AuthorizationService` itself - same self-invocation-defeats-AOP-proxy reason as Phase 5a's `MockAuthNetworkClient`/`AuthorizationService` split
- [x] Proved live against a real local Postgres (not just unit tests): fresh authorize writes both rows in one transaction, `--fail-auth`/`--restore-auth` correctly toggle 503s on and off via the real `/admin/chaos/*` endpoints, a request that fails mid-chaos leaves no DB row at all, and the DB-backed idempotent replay returns the exact original timestamp. Found and fixed one more Boot-4-module-split bug this way: `flyway-database-postgresql` alone doesn't pull in `FlywayAutoConfiguration` any more - needs the separate `spring-boot-starter-flyway` starter, without which Flyway silently never ran (no error, just no tables)

### Phase 5c (complete)
- [x] `OutboxPublisher` — `@Scheduled` poller (~1-2s) publishing unpublished rows to the matching region's Kafka topic over a SASL_PLAIN-authenticated connection (D16), forwarding `correlation_id` as a Kafka message header, `acks=all` (chosen for forward-compatibility/correctness of intent — at the demo's replication factor of 1 this is equivalent to `acks=1`, noted in ADR-0005 rather than implying it buys extra durability today), marks published on ack. SASL_PLAIN is config-ready (`spring.kafka.properties.security.protocol`/`sasl.*`) but defaults to `PLAINTEXT` locally, same pattern as Vault - real credentials land in Phase 9/12. `OutboxRepository.markPublished` is a `@Modifying` bulk update (a Spring Data repository method, always proxied) rather than load-mutate-save, so no self-invocation concern. Unit-tested (topic-per-region routing, `correlation_id` as both Kafka key and header, mark-published-on-success, left-unpublished-on-send-failure) and live-verified this session: a real authorize call wrote both DB rows in one transaction, and with Kafka genuinely unreachable the poller logged and retried without losing the row or crashing the app. One more Boot-4-module-split bug found and fixed: `spring-kafka` alone doesn't trigger `KafkaAutoConfiguration`/`KafkaProperties` any more - needs `spring-boot-starter-kafka`
- [x] `PaymentDeclined`: DB-only, no outbox row, returned directly in the synchronous response - implemented in Phase 5b's transactional write method, since that's the only place the APPROVED/DECLINED branch can be decided

### Phase 5d (complete)
- [x] HikariCP connection pool tuned with a reasonably short connection-timeout so a DB outage surfaces quickly rather than the request hanging - `spring.datasource.hikari.connection-timeout: 3000`
- [x] Custom exceptions + `@ControllerAdvice` (generic client-facing errors, full details server-side only), correlation ID propagation from merchant-api's header; `cardToken` masked in all log output, same rule as Phase 3 - all landed in Phase 5a's `GlobalExceptionHandler`/`CardTokenMasker`, nothing further needed here

### Phase 5e (complete)
- [x] mock-network/breaker unit tests, idempotent-replay test (same key twice → no duplicate mock-network call) - already satisfied by Phase 5a/5b's `MockAuthNetworkClientTest` and `AuthorizationServiceTest` (`openCircuitBreakerTranslatesToAuthorizationStoreUnavailable`, `replayedRequestReturnsTheStoredResultWithoutCallingTheMockNetworkAgain`). No new tests needed: this repo's established convention (see merchant-api's `AuthorizerClientTest` Javadoc) is deliberately *not* to unit-test the Resilience4j annotation/AOP wiring itself - that's config, proven live via `chaos.sh`, not unit-test logic
- [x] outbox-write-in-one-transaction test - new `AuthorizationPersistenceServiceIntegrationTest` (real Postgres via Testcontainers) proves the result-plus-outbox write is genuinely atomic (a constraint violation on one row rolls back the other), which the existing mocked `AuthorizationPersistenceServiceTest` couldn't prove (it only shows both `save()` calls happen). This surfaced a real bug: `OutboxEntity.payload` was mapped `@Lob`, which on Postgres maps a `String` to a large object (OID) rather than the plain `TEXT` column the Flyway migration actually defines - Postgres refuses to read a large object outside an explicit non-autocommit transaction, which would have broken `OutboxPublisher`'s real read path in production too, not just this test. Fixed by dropping `@Lob`
- [x] Testcontainers integration test with real Kafka and real Postgres verifying the event lands on the correct region topic with the correlation ID header set - new `OutboxKafkaIntegrationTest`, exercising the real `AuthorizationService` → `AuthorizationPersistenceService` → `OutboxPublisher` path (calls `OutboxPublisher.drain()` directly rather than racing its `@Scheduled` cadence, so the test isn't timing-dependent)
- Root `build.gradle.kts`'s `Test` tasks now pin `maxParallelForks = 1` / `maxHeapSize = "768m"` - the two new Testcontainers-backed tests above each hold a JVM + Docker container alive concurrently, which crashed the test JVM outright (native memory allocation failure) on this resource-constrained dev machine before this was added
- **Deferred, not skipped**: the merchant-api ↔ payment-network-authorizer live OpenAPI proof (originally scoped here) is pushed to whichever later phase first stands up the full stack (Phase 9's docker-compose, or Phase 15's definition-of-done pass), rather than repeated by hand now. Phase 5a already proved this integration live once, but against the in-memory authorizer stub since replaced in Phase 5b (Postgres) and Phase 5c (Kafka outbox) - re-proving it today would be a manual, uncommitted exercise that Phase 15's fuller pass (real chaos toggles, real Vault-sourced credentials) supersedes anyway. Nothing in Phase 6 depends on merchant-api either way - network-clearing-processor only consumes the Kafka topics the authorizer publishes to, so nothing here blocks or duplicates into Phase 6
- [x] `services/payment-network-authorizer/README.md`

## Phase 6 — network-clearing-processor (complete)

Depends on: Phase 4 (needs the real `PaymentAuthorized` topic/schema to consume).
- [x] Kafka consumer on both region topics (SASL_PLAIN-authenticated per D16), single consumer group (service is a singleton per SPEC) - `PaymentAuthorizedListener`, one `@KafkaListener` on `payment-authorized.region-a`/`-region-b` under consumer group `network-clearing-processor`. SASL_PLAIN is config-ready (`spring.kafka.properties.security.protocol`/`sasl.*`) but defaults to `PLAINTEXT` locally, same pattern as the authorizer - real credentials land in Phase 9/12
- [x] Manual offset commit — only ack after a successful settlement DB write, so a DB outage naturally pauses consumption and Kafka redelivers once Postgres recovers. Implemented via `KafkaConsumerConfig`: `AckMode.MANUAL` (the offset only advances when `PaymentAuthorizedListener` explicitly calls `Acknowledgment.acknowledge()`) paired with a `DefaultErrorHandler` using an *unlimited*-attempt `FixedBackOff` — critically not a bounded retry count, which would eventually skip the record instead of pausing on it. Flagged for ADR-0010 (Phase 11)
- [x] Reads the `correlation_id` Kafka message header into its own logs and into a `correlation_id` column on the settlement table, so one payment is traceable end-to-end across all three services - `PaymentAuthorizedListener` binds it via `@Header("correlationId")`, independent of payload deserialization succeeding. Flagged for ADR-0010 (Phase 11)
- [x] `MockClearingNetworkClient` — configurable failure-injection rate (+ randomized latency, for demo pacing parity with the authorizer's mock), plus the `chaos.sh --fail-clearing`/`--restore-clearing` `AtomicBoolean` toggle (D7). Deliberately no circuit breaker here - SPEC.md scopes this component's resiliency pattern to retry-with-backoff only, unlike the authorizer's mock auth network
- [x] Resilience4j `@Retry` with exponential backoff (`enable-exponential-backoff: true`, configurable `max-attempts`) around the mock clearing call, applied directly on `MockClearingNetworkClient.clear` so a real Spring proxy invokes it (not self-invoked from `ClearingService`); dead-letter via `failed` status column (D11) - `ClearingService` catches the exhausted-retries exception and persists a `FAILED` settlement rather than propagating it, since that's a terminal outcome that doesn't need Kafka redelivery. Only a genuine persistence failure is left to propagate uncaught, which is what the manual-ack/unlimited-backoff combination above depends on
- [x] Chaos admin endpoints: `/admin/chaos/fail-clearing`, `/admin/chaos/restore-clearing`, bound to Spring Boot's management port (same isolation as Phase 4's admin endpoints) - `ChaosEndpoint`, same actuator-`@Endpoint` shape as the authorizer's
- [x] PostgreSQL settlement store (`clearing_db`) via Flyway migration: `settlement` (request id unique index, correlation id, region, amount, status, reason, authorized/settled timestamps) - the unique index doubles as the redelivery guard `ClearingService` checks before reprocessing; `SettlementController` — `GET /settlements`, `GET /settlements/{id}` (addressed by `requestId`, the same id used throughout the pipeline)
- [x] `@ControllerAdvice` returns generic client-facing errors only, same rule as Phases 4-5 - `GlobalExceptionHandler`, same shape as the authorizer's (validation → 400, not-found → 404, store-unavailable → 503, catch-all → 500)
- [x] Tests written test-first per this project's Phase 5a convention: `MockClearingNetworkClientTest`, `SettlementPersistenceServiceTest`, `ClearingServiceTest` (idempotent-redelivery skip, CLEARED, FAILED-after-exhausted-retries, persistence failure propagates rather than being swallowed, read-path translation to 404/503), `PaymentAuthorizedListenerTest` (acks only on success, never acks on a processing or deserialization failure), `SettlementControllerTest`, `ChaosEndpointTest`, and `PaymentAuthorizedKafkaIntegrationTest` - a Testcontainers integration test with real Kafka and real Postgres that publishes a `PaymentAuthorized` message (the same shape the authorizer's `OutboxPublisher` produces) onto `payment-authorized.region-a` and asserts a `CLEARED` settlement row appears with the matching correlation id, through the real listener → service → persistence path. 27/27 tests pass
- [x] `services/network-clearing-processor/README.md`
- Found and fixed two Boot-4-module-split gotchas in `build.gradle.kts` before writing any code, both already known from Phase 5b/5c: `spring-kafka` alone doesn't trigger `KafkaAutoConfiguration` (needs `spring-boot-starter-kafka`) and `flyway-database-postgresql` alone doesn't trigger `FlywayAutoConfiguration` (needs `spring-boot-starter-flyway`); also added `spring-boot-webmvc-test` for `@WebMvcTest`, same as the authorizer's Phase 5a fix

## Phase 7 — Router (complete)

Depends on: Phase 4 (`/actuator/health` must exist, for Phase 8's compose healthchecks — not for Nginx itself).
- [x] `router/nginx.conf` — upstream block with both merchant-api instances (`merchant-api-region-a:8081`, `merchant-api-region-b:8082` per D2/D14), passive health checks (`max_fails=2 fail_timeout=5s`), `proxy_next_upstream` (connection errors/timeouts/5xx, capped at 2 attempts - one per region) so an in-flight request transparently retries against the surviving region before erroring back to the client. Syntax-verified live with `docker run nginx:alpine nginx -t` against this exact file - passed
- [x] `router/README.md` — passive-health-check limitation explained (no active polling of `/actuator/health`, Nginx OSS doesn't support that), the "zero failed requests" claim traced to `proxy_next_upstream` specifically (not `max_fails`/`fail_timeout` alone, which only stop routing *future* requests), and the continuous-traffic dependency (Phase 9's `load-test.sh` duration mode) called out explicitly - a one-shot burst finishes too fast to overlap with a manually-triggered chaos command. Verification of the "zero failed requests" claim itself is Phase 15's job, not asserted here

## Phase 8 — chaos.sh (complete)

Depends on: Phase 1 (D14 naming convention), Phases 3-6 (admin/health endpoints must exist).
All 12 flags (6 pattern pairs plus idempotency, which needs no flag), every line commented per SPEC:
- [x] `--kill-region-a` / `--restore-region-a` → `docker compose stop/start merchant-api-region-a`
- [x] `--fail-auth` / `--restore-auth` → curl the authorizer's admin endpoint - **live-verified** against a real running payment-network-authorizer (real Postgres, local `bootRun`): a fresh `POST /internal/authorize` returned `200 APPROVED`, `./chaos.sh --fail-auth` flipped it to a real `503 AUTHORIZATION_STORE_UNAVAILABLE` on the next request, `./chaos.sh --restore-auth` flipped it back - not just that the toggle endpoint itself returns 200
- [x] `--fail-clearing` / `--restore-clearing` → curl the clearing processor's admin endpoint - live-verified that the toggle reaches the real `MockClearingNetworkClient` bean (curl response echoes the real forced-failure state transition); the downstream "a forced failure gets recorded as a `FAILED` settlement" effect is covered by Phase 6's `PaymentAuthorizedKafkaIntegrationTest`, not re-proven manually here via a hand-crafted Kafka message
- [x] `--fail-kafka` / `--restore-kafka` → `docker compose stop/start kafka-region-a kafka-region-b`
- [x] `--fail-db` / `--restore-db` → `docker compose stop/start postgres`
- [x] `--fail-redis` / `--restore-redis` → `docker compose stop/start redis` (real container stop, per D15 — no admin endpoint needed)
- [x] Each command prints a one-line before/after status - the four docker-based flag pairs report `<state-before> -> <state-after>` via a `service_status` helper (`docker compose ps --status=running`); the four admin-endpoint flag pairs echo `ChaosEndpoint.toggle`'s own response body, which is already a one-line status message
- [x] Usage/help text when run with no args or `--help` - live-verified, both exit 1
- The four docker-based flag pairs (`--kill-region-a`, `--fail-kafka`, `--fail-db`, `--fail-redis`) can't be live-tested until Phase 9's `docker-compose.yaml` exists (they operate on compose service names) - deferred to Phase 9/15, consistent with how the merchant-api↔authorizer live proof was deferred in Phase 5e. Syntax-checked with `bash -n` and grep-verified that all 103 lines carry an inline `#` comment (Phase 15's stated verification method), so nothing here is unvalidated, just not yet exercised against real infrastructure
- Flagged a forward requirement for Phase 9: `payment-network-authorizer`/`network-clearing-processor` must publish their management ports (`9090`, `9091`) to the host, or the two admin-endpoint flag pairs above have no way to reach them once everything moves into Docker Compose - added as an explicit bullet under Phase 9

## Phase 9 — docker-compose.yaml (complete)

Depends on: Phase 1 (D2 ports, D14 naming), Phases 3-6 (each service's Dockerfile/image, router config known).
- [x] Multi-stage `Dockerfile` per service (Gradle build stage on `eclipse-temurin:17-jdk-alpine` → slim `eclipse-temurin:17-jre-alpine` runtime, non-root user). Build files copied and dependency-resolved before source, so a source-only change doesn't bust Docker's layer cache for the slow dependency-download step. Build context is the repo root (`docker build -f services/<name>/Dockerfile .`) since Gradle's multi-module structure needs every subproject's `build.gradle.kts` present to configure at all, even though only one module's `bootJar` is actually built
- [x] Compose services: `kafka` (single shared broker per D4's Phase 9 revision/ADR-0011, SASL_PLAIN enabled per D16, hosting both `payment-authorized.region-a` and `payment-authorized.region-b` topics), `redis` (`requirepass` enabled, per D16), `vault` (dev-mode), `postgres` (init script creating `authorizer_db` + `clearing_db` and per-service least-privilege roles), `merchant-api-region-a`, `merchant-api-region-b`, `payment-network-authorizer`, `network-clearing-processor`, `router` — all 9 live-verified healthy simultaneously (10th, Vault, verified healthy standalone - see below)
- [x] **Flagged by Phase 8**: `payment-network-authorizer` and `network-clearing-processor` publish their management ports to the host (`9090:9090`, `9091:9091`) - confirmed `chaos.sh --fail-auth`/`--restore-auth` reachable and working against the real compose stack (see Phase 15-style live proof below)
- [x] Postgres role passwords, the Redis password, and the Kafka SASL credentials are all generated **once**, by `scripts/seed-secrets.sh`, idempotent (skips regeneration if `.env` is already populated) and never echoes a generated value to stdout/logs - both `docker-compose.yaml`'s `${...}` substitution and Phase 12's future Vault seed step are meant to consume this same file (Phase 12 not yet built)
- [x] Env vars per service: region tag, Kafka bootstrap servers + SASL credentials, Redis host/password, Postgres JDBC URL/credentials, downstream service URLs (merchant-api → authorizer via `http://payment-network-authorizer:8090`). Vault address/token env vars intentionally not wired into the app services yet - `spring.cloud.vault.enabled: false` remains until Phase 12 flips it, consistent with ADR-0008
- [x] `depends_on: condition: service_healthy` throughout (postgres/kafka gate the two backend services; redis + the authorizer gate merchant-api; both merchant-api instances gate the router) - live-verified this ordering actually works, not just declared
- [x] Root `.env`: `scripts/seed-secrets.sh` writes both the non-secret defaults (all 11 ports, the fixed non-secret Vault dev-mode token) and the generated secrets into one file - `.gitignore` already excluded `.env`/`.env.*` (pre-existing, confirmed not something this phase needed to add) with a `!.env.example` carve-out for if one is ever hand-written later
- [x] `router/nginx.conf` gained a dedicated `/nginx-health` location for the compose healthcheck, so the router's own liveness check doesn't depend on merchant-api being reachable yet (proxying through `/` would have made router falsely report unhealthy during normal startup ordering)

### Debugging notes (Kafka SASL + Vault health, both fixed)

Getting `kafka` running with genuine SASL_PLAIN auth (D16) surfaced four real `apache/kafka`
Docker-image issues, none related to the single-broker-vs-two-cluster question (ADR-0011 records
these too):
1. `KAFKA_OPTS` must be non-empty once SASL is detected in `KAFKA_ADVERTISED_LISTENERS` (a legacy
   check for the older static-JAAS-file approach) - fixed with a harmless placeholder value.
2. `inter.broker.listener.name` has no valid default once the client listener is renamed off
   `PLAINTEXT` - fixed by adding a dedicated internal `BROKER` listener (never SASL, never
   published to the host) purely to satisfy this on a single node that has no real inter-broker
   traffic anyway.
3. The image's env-var-to-property translator converts every underscore to a dot uniformly, which
   silently breaks a listener whose *name* contains an underscore (`SASL_PLAINTEXT` as a listener
   name produces the wrong property key) - fixed by naming the listener `CLIENT` and keeping
   `SASL_PLAINTEXT` only as the protocol in `listener.security.protocol.map`.
4. The healthcheck's `CMD-SHELL` runs via `/bin/sh` (dash in this image), which doesn't support
   bash's `/dev/tcp` redirection - fixed by using `nc -z localhost 9092` instead.

A fifth, unrelated issue surfaced on `router`: its healthcheck (`wget ... http://localhost:8080/...`)
failed with "connection refused" from *inside* the container even though the port worked fine
externally - `localhost` resolves to `::1` (IPv6) first in the nginx:alpine image, but
`listen 8080;` is IPv4-only, and the JVM services' healthchecks never hit this because Spring
Boot's embedded server binds both stacks by default. Fixed by pointing the healthcheck at
`127.0.0.1` explicitly.

Separately, Vault's healthcheck failed with `Error checking seal status: ... http: server gave HTTP
response to HTTPS client` - the `vault` CLI defaults to `https://127.0.0.1:8200`, but the dev-mode
server listens on plain HTTP. Fixed by setting `VAULT_ADDR=http://127.0.0.1:8200` in the container.

### Live verification

- Real SASL_PLAIN auth confirmed both directions: a client with the generated credentials could
  list/create topics; a client with a wrong password got a genuine
  `SaslAuthenticationException: Invalid username or password` - not just "the broker started".
- Full end-to-end flow proven through the real compose stack (not mocked, not Testcontainers):
  `POST /payments` through the router → merchant-api → payment-network-authorizer →
  `authorizer_db` → outbox → Kafka (SASL-authenticated) → network-clearing-processor →
  `clearing_db` → `GET /settlements`, with the same `requestId`/`correlationId` traceable across
  every hop. Transcript saved for review (not committed to the repo - ephemeral scratchpad,
  available on request).
- Incidentally also proved the authorizer's idempotent check-before-process path under real load: a
  request that timed out client-side (merchant-api's 2s read-timeout, exceeded once under host
  memory pressure) turned out to have already been processed server-side - the retry returned the
  stored result rather than re-invoking the mock auth network.
- **Vault excluded from the full-stack run by design, tested standalone instead** - confirmed
  healthy on its own, but nothing in the current codebase consumes it yet (Phase 12), so there was
  no reason to pay its memory cost during the rest of this verification.

### Resource lesson (relevant to Phase 10's `make demo`)

Building all 3 service images concurrently (`docker compose up -d --build` with multiple targets)
caused severe swap thrashing on this development machine (WSL2/Docker Desktop capped at 2.8GB) -
`free -h` inside the Docker VM showed the 1GB swap partition fully exhausted, and the build
appeared to hang for several minutes without actually failing. Killing the concurrent build and
switching to **sequential** `docker compose build <service>` (one at a time, `up -d` before moving
to the next) resolved it cleanly, with memory recovering to >1.5GB available between each step.
**Phase 10's `Makefile`/`make demo` should build services sequentially, not rely on Compose's
default concurrent build behavior**, or should at minimum document this memory requirement/risk for
reviewers on constrained machines - flagged here for Phase 10 to actually implement.

## Phase 10 — Makefile and load-test.sh (complete)

Depends on: Phase 8.
- [x] `Makefile` targets: `demo` (sequential image build per Phase 9's memory lesson → `docker compose up -d --wait` → `load-test.sh`), `build` (the sequential build step, reusable standalone), `down`, `logs`, `test` (`./gradlew test`, Docker-independent), `clean` (`docker compose down --rmi local --volumes` + `./gradlew clean` - deliberately does not delete `.env`, so generated secrets survive a clean per Phase 9's "generated once" requirement). Live-verified: `docker compose up -d --wait` brings up all 9 services (including Vault - correctly part of the default full-stack target, unlike Phase 9's ad-hoc verification session which excluded it purely to save memory during debugging) and returns once every healthcheck passes; `./gradlew test` passes clean across all 3 modules. `make` itself isn't installed in this Windows dev environment, so `build`/`down`/`clean`'s exact commands were run directly rather than through `make` - see `Phase9-auto-approved.md`
- [x] `load-test.sh` — default (burst) mode: 30 requests (within SPEC's 20-50 range) through the router with fresh `Request-Id`s, plus a deliberate replay of request #1's exact `Request-Id`/body, asserting the replay is byte-identical (not just "some result") before printing the pass/fail summary. Live-verified: 7/7 passed including the idempotency check
- [x] `load-test.sh --duration N --rate R` — sustained mode, live-updating `pass=N fail=N` on one overwritten line so a presenter can watch counts change in real time while running `chaos.sh` in a second terminal. Live-verified for a short duration; note the per-request rate is realized as "pace after each request completes," not "exactly R requests every wall-clock second regardless of request latency" - a deliberate simplicity tradeoff for a single-threaded script, called out in-line
- A `scripts/happy-path-demo.sh` companion script (written ahead of this phase, at the user's request, to produce a baseline "happy path" HTML report before Phase 13 layers chaos scenarios on top) also exists - narrower than `load-test.sh` (proves one traceable request end-to-end through settlement, not burst/duration throughput), kept separate rather than merged in

## Phase 11 — Documentation pass (complete; drafted ahead of Phase 10, Phase 9 since completed and verified)

Depends on: Phases 3-5 (API shapes final) and Phase 0's renames.

Written out of dependency order, ahead of Phase 9/10 finishing, at the user's explicit request.
Phase 9 has since been completed and live-verified end-to-end (see Phase 9's own notes above),
which resolved the two spots flagged as provisional when this section was first drafted:
ADR-0011/`Context.md`'s single-shared-Kafka topology is now confirmed live-working, not just
designed. One spot remains genuinely open: ADR-0009's consequences still correctly note
`chaos.sh --fail-db` as not-yet-live-verified against the real compose stack - that specific chaos
scenario wasn't exercised in Phase 9's verification pass (which proved the happy path, not the
chaos flags) and remains open for Phase 15. Revisit once Phase 10's Makefile/load-test.sh exist too.
- [x] Use mixed approach of wordy sentences / paragraphs and bullet points and avoid just long paragraphs.
- [x] `docs/architecture/Context.md` — C4-style Mermaid diagrams (system context + container) + a component table covering all 3 services + router + Kafka + Redis + Postgres + Vault, a resiliency-pattern cross-reference back to SPEC.md, and an explicit callout that the local demo's single-shared-Kafka topology (ADR-0011) doesn't have the same region-independence property the container diagram's Kafka box might otherwise imply
- [x] `docs/architecture/adr/adr-template.md` — revised post-Phase-11 (by the user) to a 6-section shape: Status / Context / Decision / **Rationale** / **Options Considered** / Consequences, splitting what the original 4-section template folded into "Decision" (the choice, the why, and the alternatives rejected) into three distinct sections. All 11 ADRs (0001-0011) retrofitted to match - see the note below
- [x] `docs/architecture/adr/0001-kafka-per-region-not-global.md` — blast-radius isolation rationale; status notes it's the production-intent design, with ADR-0011 as the local-demo exception
- [x] `docs/architecture/adr/0002-resilience4j-over-alternatives.md` — Hystrix (archived)/Spring Retry (no breaker)/Sentinel (heavier ops footprint) considered and rejected
- [x] `docs/architecture/adr/0003-idempotency-key-design.md` — covers both layers: merchant-api's Redis check-before-call (D8) and the authorizer's own idempotent check-before-process (Phase 4); explicitly notes that since authentication/authorization is out of scope for the demo API (per SPEC.md), any caller who obtains another caller's request id can retrieve that payment's result — the UUID-format requirement (D8) is a cheap mitigation, not a substitute for real per-caller scoping, which a production system would add via authenticated API keys
- [x] `docs/architecture/adr/0004-synchronous-authorization-rest-call.md` — sync REST + two independent breaker layers rationale
- [x] `docs/architecture/adr/0005-transactional-outbox-for-authorization-events.md` — outbox rationale + JSON Schema choice (D9) + note that `acks=all` is equivalent to `acks=1` at the demo's RF=1 topology, chosen for correctness of intent rather than a present durability gain
- [x] `docs/architecture/adr/0006-postgres-over-embedded-h2-for-db-outage-demo.md` — why Postgres over H2 specifically to make DB-outage resiliency demonstrable; notes the shared-container tradeoff (D13)
- [x] `docs/architecture/adr/0007-shared-redis-fail-closed-idempotency.md` — why Redis stays a single shared instance (session-affinity argument, D15) and why the fail-closed choice was made over fail-open
- [x] `docs/architecture/adr/0008-vault-sourced-redis-and-kafka-credentials.md` — why Redis/Kafka got authentication added (D16) alongside Postgres rather than running open on the Docker network. Originally recorded the target topology only (Vault not yet wired into request-time credential resolution); updated in Phase 12 once that wiring actually landed and was live-verified
- [x] `docs/architecture/adr/0009-hikaricp-over-tomcat-jdbc.md` — why HikariCP (Spring Boot's default connection pool) was kept rather than switching to Tomcat JDBC, tied to Phase 5d's short connection-timeout tuning and the `--fail-db` fail-fast requirement (Phase 15). Consequences section flags that live verification against the full compose stack is still open, not yet claimed as done
- [x] `docs/architecture/adr/0010-manual-offset-commit-and-header-based-correlation-id.md` — flagged during Phase 6: (1) why network-clearing-processor commits Kafka offsets manually, only after a successful settlement write, paired with an *unlimited*-attempt backoff error handler (`KafkaConsumerConfig`) rather than a bounded retry count — a bounded count would eventually skip a record during a sustained `--fail-db` outage, defeating the "Kafka redelivers once Postgres recovers" requirement (SPEC.md); (2) why `correlationId` is read from the Kafka message header rather than only the deserialized payload, so it's available for logging/tracing even when deserialization itself is what fails. Also names the accepted gap: no poison-pill/dead-letter handling for a genuinely-malformed message, since the only producer is this repo's own OutboxPublisher
- [x] `docs/architecture/adr/0011-single-shared-kafka-broker-for-local-demo.md` — flagged during Phase 9: why the local Docker Compose demo runs **one** shared Kafka broker hosting both region topics instead of ADR-0001's two genuinely independent clusters. Explicitly a memory-driven demo-scope reduction (running two Kafka JVMs alongside the other 8 containers is infeasible on a typical reviewer's Docker memory budget), not a reversal of ADR-0001's blast-radius-isolation reasoning, which remains the documented production-intent design. Notes the one real behavioral consequence: `chaos.sh --fail-kafka` now takes both region topics down together rather than one region's Kafka independently of the other; also documents the three `apache/kafka` Docker image SASL gotchas found and fixed while wiring Phase 9 (`KAFKA_OPTS` requirement, `inter.broker.listener.name` needing a dedicated non-SASL listener, and the listener-name-with-underscore env-var-translation bug) - `docs/architecture/Context.md` carries the same region-independence caveat so it doesn't silently contradict SPEC.md's "region-a's Kafka being down doesn't block region-b's clearing pipeline" line
- [x] `docs/sequence/` — two diagrams added: `sync-authorization.md` (happy path + idempotent replay) and `async-clearing.md` (outbox → Kafka → settlement, plus the database-outage-mid-consumption scenario from ADR-0010), per Phase 0's repurposing decision
- [x] Per-service `README.md` (3x) — confirmed all three already exist and are populated (merchant-api 52 lines, payment-network-authorizer 81 lines, network-clearing-processor 72 lines), from Phases 4/5e/6

### ADR template revision (retroactive, post-Phase-12, at the user's request)

The user revised `docs/architecture/adr/adr-template.md` after Phase 11 originally shipped it,
splitting the old `Decision` section (which had been carrying the choice, the reasoning behind it,
*and* the rejected alternatives all in one place) into three: `Decision` (the choice, stated
plainly), `Rationale` (why it's the right choice), and `Options Considered` (alternatives evaluated
and why rejected). All 11 existing ADRs (0001-0011) were retrofitted to the new 6-section shape -
content was reorganized/reworded to fit the new section boundaries, not invented from scratch, since
the reasoning and alternatives were almost always already present in the old `Context`/`Decision`
prose, just not separately labeled. Two stale cross-references were corrected while in there:
ADR-0008's Consequences (no longer claims Vault wiring is future work - Phase 12 landed it) and
ADR-0009's Consequences (dropped a "Phase 9 is still in progress" line that was no longer true,
while preserving the still-accurate "not yet live-verified against `--fail-db`" note for Phase 15).

## Phase 12 — Vault wiring (complete)

Depends on: Phase 8 (Vault dev-mode container running in compose; the container itself was actually
added in Phase 9's docker-compose.yaml, healthy and unseeded until now).
- [x] Vault dev-mode container in compose, unseal/root token exposed via env (dev-mode only, clearly commented as demo-only per SPEC's out-of-scope note); the token value is never echoed/logged anywhere - already satisfied by Phase 9, confirmed still true here (`VAULT_DEV_ROOT_TOKEN` in `.env`, never echoed)
- [x] Seed step writing per-service Postgres credentials, the Redis password, the Kafka SASL credentials, and placeholder mock-network secrets into Vault KV at a known path per service (per D10, D16) — implemented as `scripts/seed-vault.sh`, run by a one-shot `vault-seed` Compose service (not a Makefile step) gated on `vault: condition: service_healthy`, which in turn gates all three app services via `condition: service_completed_successfully` - Compose's own dependency graph guarantees secrets exist before any service fetches them at boot, rather than a host-side script racing container startup. Reads the exact same `.env` values `scripts/seed-secrets.sh` already generated (passed in as env vars), never a second independent set. Idempotent (`vault kv put` overwrites unconditionally). No generated secret value is ever printed to stdout or logs
- [x] Spring Cloud Vault config in each of the 3 services, fetching secrets at startup — **deviates from the literal "bootstrap.yml" wording**: implemented as `spring.config.import: ${VAULT_CONFIG_IMPORT:}` inside each service's existing `application.yml`, not a separate `bootstrap.yml`. Spring Cloud dropped the bootstrap-context-by-default behavior after the 2020.0 train; a legacy `bootstrap.yml` would need the extra `spring-cloud-starter-bootstrap` dependency for no benefit over the config-data-import approach, which is Spring Cloud Vault's current recommended mechanism. `spring.cloud.vault.enabled: ${VAULT_ENABLED:false}` defaults to disabled so local `bootRun` without Docker/Vault is unaffected (Phase 5a's reasoning preserved); docker-compose.yaml sets both `VAULT_ENABLED=true` and `VAULT_CONFIG_IMPORT=vault://` for the real path. Fetches from Vault KV v2 at `secret/<spring.application.name>` (Spring Cloud Vault's default per-application context - no extra config needed since each service's `spring.application.name` already matches its Vault seed path)
- [x] Log line confirming successful Vault fetch (never the secret value itself) — `VaultStartupLogger` (one per service, `config` package), an `ApplicationRunner` gated on `spring.cloud.vault.enabled=true` that checks its service's representative Vault-sourced properties are non-blank and logs INFO on success / WARN if blank, distinguishing real infra credentials from the D10 illustrative mock-network key in the log message. Unit-tested (happy path, mock-key-absent path, blank-credential warn path)
- Live-verified against the real compose stack: all three `VaultStartupLogger` lines observed (`"Vault secrets loaded successfully from secret/merchant-api"`, `secret/payment-network-authorizer`, `secret/network-clearing-processor`); Postgres auth, Kafka SASL_PLAIN, and Redis `requirepass` all authenticated using only Vault-sourced credentials (no plaintext secret env vars remain in docker-compose.yaml for the 4 app services); a full `POST /payments` through the router plus a byte-identical idempotent replay succeeded end-to-end on this credential path. One process note for future phases on this dev machine: rebuilding a Docker Compose service's image only updates that service's own auto-named image tag, even when two services (`merchant-api-region-a`/`-region-b`) share a Dockerfile/build context - both must be rebuilt explicitly (cache makes the second near-instant, per Phase 10's Makefile comment), or the un-rebuilt one keeps running stale code
- ADR-0008 updated to record this as implemented, not just planned

## Phase 13 — Top-level README.md (complete)

Depends on: Phases 7-11 (needs a working `make demo`, working chaos.sh, and ADRs/diagrams to link to).
- [x] One-paragraph pitch
- [x] Mermaid architecture diagram (or link to the fuller version in `docs/architecture/Context.md`) — embedded the same system-context diagram `Context.md` opens with, linked out to `Context.md` for the full C4 container diagram/component table rather than duplicating it
- [x] Placeholder "60-Second Demo" section (we will fill it in Phase 15) — explicitly marked as a placeholder, shows the command shape (`make demo` / `load-test.sh --duration` / `chaos.sh --kill-region-a`) without asserting the "zero failed requests" result, since that confirmation is Phase 15's job, not this phase's
- [x] "Design Decisions" section — short pointer to `/docs/architecture/adr/`, not repeating ADR content
- [x] Explicit "illustrative, not a reproduction of any specific production system" statement
- [x] Run instructions — Docker Compose primary path (`make demo`/`make logs`/`make down`, plus the non-`make` fallback for this Windows dev environment); Terraform/cloud explicitly marked optional and **not yet implemented** (Phase 14 hasn't run), with the cost disclaimer surfaced as a forward reference to what `infrastructure/terraform/README.md` will say once it exists, per SPEC's "Fargate has no free tier" requirement
- [x] Keep it simple and avoid having emojis — no emojis; a "Documentation map" table added at the end for reviewer navigation (SPEC.md/CLAUDE.md/PLAN.md/Context.md/ADRs/sequence diagrams/API contracts/event schema/per-service READMEs), which isn't one of this phase's literal bullets but directly serves the same "reviewer can navigate this in under 5 minutes" goal Phase 15 will verify

## Phase 14 — Terraform (optional cloud deployment) (complete)

Explicitly optional per SPEC — safe to defer or skip for a Compose-only portfolio review.

Two open decisions the user made explicitly before implementation (rather than left to the model's
judgment, since both are genuine cost/scope tradeoffs): **Postgres/Redis run as Fargate-hosted
containers**, not RDS/ElastiCache (cheaper and faster to provision/destroy for a short session,
matches the local demo's shape); and **only `terraform fmt`/`init`/`validate` were run against real
Terraform tooling - not `plan`/`apply`** (no AWS credentials used, nothing deployed, nothing billed).
Terraform itself wasn't installed in this dev environment at the start of this phase - the user
installed it mid-phase specifically so `fmt`/`init`/`validate` could run for real rather than being
skipped. The Fargate-vs-managed-services decision (Postgres/Redis, and Kafka too - not explicitly
named as an open decision in this phase's original bullets below but needing the same call, since
the application requires a broker either way) is recorded as `docs/architecture/adr/0012-fargate-
hosted-data-services-not-managed-aws-services.md`, added retroactively after this phase's
implementation at the user's explicit request, following the same 6-section template Phase 11's
ADRs were revised to.

- [x] `infrastructure/terraform/{main,variables,outputs,vpc,ecs-fargate,vault}.tf` — expanded to more files than this originally-named set (`secrets.tf`, `iam.tf`, `ecr.tf`, `alb.tf`, `data-services.tf` added), documented as a deliberate deviation in `main.tf`'s own header comment: cramming the ALB, ECR, secrets, and 3 infrastructure containers all into one `ecs-fargate.tf` would produce an unmaintainable file against this repo's own small-focused-file convention
- [x] ECS Fargate task/service definitions for all 3 services; ALB as router (native ALB routing, no Nginx) — both `merchant-api` regions register into ONE ALB target group (`alb.tf`), so the ALB round-robins across them exactly like `router/nginx.conf`'s upstream block, except with active (not passive) health checks; ALB terminates TLS on its public listener only when `certificate_arn` is supplied (defaults to plain HTTP - no real domain to validate a cert against is assumed), internal traffic stays plaintext; management ports (9090/9091) are never registered with the ALB anywhere - the exclusion is structural (no listener rule exists for them), not just a security-group restriction layered on an otherwise-public path
- [x] Postgres and Redis as Fargate-hosted containers (per the user's explicit decision above), not RDS/ElastiCache — full reasoning (provisioning/teardown speed, cost, stack simplicity, consistency with this system's own already-established single-instance/no-HA posture for these dependencies locally) recorded in ADR-0012, covering Kafka too. One further, deliberate, disclosed deviation from the local demo's own topology: Postgres runs as **two** single-database Fargate tasks (`postgres-authorizer`, `postgres-clearing`) rather than ADR-0006's one-shared-container design, since Fargate has no simple bind-mount equivalent for the local init script that creates the second database/role (would need EFS or a 4th custom image) - documented in `data-services.tf`'s header comment as a cloud-specific tradeoff, not a silent reversal of that ADR
- [x] Redis for the cloud path — Fargate-hosted, `requirepass`-protected via a Secrets-Manager-injected env var built into the container `command` at start time (D16), same authentication requirement as local
- [x] Vault dev-mode container in the cloud path too, clearly labeled demo-only (`vault.tf`) — `VAULT_DISABLE_MLOCK=true` used instead of the local demo's `cap_add: IPC_LOCK`, since Fargate's `linuxParameters.capabilities.add` doesn't support adding `IPC_LOCK` the way EC2-backed ECS or plain Docker does; a one-shot `vault-seed` ECS task definition (not an `aws_ecs_service` - nothing should keep running) embeds `scripts/seed-vault.sh`'s own literal file content via Terraform's `file()` function, so the cloud and local paths read the exact same script and can never silently drift. Not auto-triggered by a Terraform provisioner (a well-known flakiness source - depends on the operator's local AWS CLI state and on Cloud Map registration timing); instead `outputs.tf` prints the exact `aws ecs run-task` command to run by hand, documented in the Terraform README as an explicit manual step
- [x] Regions simulated logically within one AWS region, not real cross-region AWS infrastructure — two ECS services (`merchant-api-region-a`/`-region-b`) in the same region/VPC, matching the local demo's own single-shared-Kafka-broker precedent (ADR-0011)
- [x] `infrastructure/terraform/README.md` — cost disclaimer (~$0.20/hour total: ~$0.16/hr Fargate compute across 9 tasks, ~$0.03/hr ALB, ~$0.01/hr Secrets Manager, $0 NAT Gateway since deliberately not used), `terraform destroy` reminder, build-and-push steps (Terraform provisions the 3 ECR repos but does not build/push images itself - a local-exec provisioner doing that would make `apply` depend on the operator's local Docker daemon state, a known anti-pattern), the manual Vault-seed step, and a "known simplifications" section listing every disclosed deviation from the local demo in one place
- Every AWS Secrets Manager secret (`secrets.tf`) sets `recovery_window_in_days = 0` — AWS's 30-day pending-deletion default would otherwise keep billing past `terraform destroy`, directly undermining the cost disclaimer above
- `terraform fmt`/`init`/`validate` all pass clean. Manual HCL review before the user installed Terraform already caught two real issues later confirmed by tooling: `random_id`'s `b64_std` output isn't URL-safe (Kafka's `CLUSTER_ID` needs `b64_url`, matching `scripts/seed-secrets.sh`'s own `tr '+/' '-_'` transformation) and Kafka's `KAFKA_CONTROLLER_QUORUM_VOTERS` self-reference needed to use `localhost`, not the Cloud Map DNS name, to avoid a self-registration timing race that doesn't exist locally (Docker's embedded DNS has no equivalent registration lag). `terraform validate` itself then caught a third, real issue no manual read had: AWS security-group rule descriptions reject apostrophes and a few other characters (a hard AWS-side regex) - three descriptions in `vpc.tf` had to be reworded
- Not live-tested against a real AWS account (`plan`/`apply` not run) - reviewed-but-unexercised infrastructure code until a real `apply` confirms it end-to-end, called out explicitly in the Terraform README's own "known simplifications" section rather than left implicit

## Phase 15 — Final verification (Definition of Done - Services) (complete)

Depends on: all prior phases. Executed as a genuine live pass against a running Docker Compose
stack on this dev machine (not a paper exercise) - and it caught two real, previously-undetected
bugs in the process, both root-caused and fixed in this phase rather than merely documented:

- [x] `make demo` brings up all services with one command from a clean checkout; sample load script runs cleanly - `load-test.sh` burst mode: 31/31 passed (30 fresh + 1 idempotency replay), re-confirmed after both fixes below landed
- [x] Update the "60-Second Demo" section in top level README.md: `make demo`, then start `load-test.sh` in continuous mode, then `./chaos.sh --kill-region-a` in a second terminal, showing live pass/fail counts unaffected - real run: **16 passed, 0 failed** across the full kill/restore window; README updated with the actual numbers (not a placeholder) plus a resource-usage screenshot
- [x] All 7 resiliency patterns independently demonstrated end-to-end via chaos.sh, in this order for a clean narrative:
  - [x] Idempotency: same `Request-Id` + same body → byte-identical cached response (verified via `load-test.sh` and a dedicated curl trace); same `Request-Id` + different body → `409 IDEMPOTENCY_CONFLICT`
  - [x] `--fail-auth` → confirmed both breakers open: the authorizer's own `mock-auth-network` breaker **and**, after the fix below, merchant-api's own `authorizer` breaker (`CallNotPermittedException` observed in both services' logs, `CircuitBreakerAspect`/`RetryAspect` frames present); `--restore-auth` closes both, confirmed recovered
  - [x] `--fail-clearing` → `MockClearingNetworkClient$$SpringCGLIB$$0.clear` retries exhaust over ~3.6s (exponential backoff) then records a `FAILED` settlement (`MOCK_CLEARING_NETWORK_FAILED`, dead-letter per D11); `--restore-clearing` clears normally again (`CLEARED` within ~1s)
  - [x] `--kill-region-a` → 16/16 requests passed with zero failures during a 40s sustained load-test spanning the kill and restore; `--restore-region-a` brings it back (router needed a manual restart to re-resolve the recreated container's IP each time this session rebuilt images - a Nginx static-DNS quirk specific to image rebuilds, not to `chaos.sh`'s real stop/start behavior, which doesn't recreate the container)
  - [x] `--fail-kafka` → 5 client requests all returned 200 while Kafka was down (4 APPROVED, 1 DECLINED - declines never touch the outbox by design); outbox backlog grew to 4 unpublished rows (verified via `SELECT count(*) FROM outbox WHERE published = false`); `--restore-kafka` drained the backlog to 0 and all 4 settled `CLEARED`
  - [x] `--fail-db` → both services now fail with a clear, correctly-typed error (503 `AUTHORIZATION_STORE_UNAVAILABLE` direct from the authorizer) rather than a hang - **this required a real fix, see below**; `--restore-db` brings Postgres back and both recover automatically with zero manual intervention (next request clears end-to-end within ~1s)
  - [x] `--fail-redis` → merchant-api fails closed with `503 IDEMPOTENCY_STORE_UNAVAILABLE`, bounded (~5s, not a hang); `--restore-redis` resumes normal operation (confirmed the failure point correctly moved downstream once Redis recovered)
  - [x] Every line of `chaos.sh` has an inline comment - grep-confirmed: 103 lines total, zero non-blank lines without a trailing `#` comment
- [x] `CLAUDE.md` spot-check on merchant-api: confirmed custom exception hierarchy, try/catch around the Redis external call translating `DataAccessException` → `IdempotencyStoreUnavailableException` (fail-closed 503 per D15), centralized `@RestControllerAdvice` returning generic client-safe messages with full details server-side only, `@NotNull @Positive`/`@NotBlank`/UUID-pattern validation at the controller boundary. The `finally`-block requirement is satisfied where a real resource-leak risk actually exists (`CorrelationIdFilter`'s `MDC.remove`), not padded in everywhere Redis calls already get automatic connection-pool cleanup from Spring Data Redis
- [x] Grepped the codebase for a sample correlation ID after a full run and confirmed it appears in all three services' logs (`91757321-edd7-44b8-8f34-90bdd56c8351`: merchant-api's `PaymentService`, the authorizer's `AuthorizationService` + `OutboxPublisher`, and the clearing processor's `ClearingService`, matching the settlement record) - **this also required a fix, see below**; the fail-kafka backlog-drain scenario corroborates the same pattern with a second correlation ID, `87b52c59-e9c0-44da-8b8b-9037de85e1bf`
- [x] Grepped logs from a full run for `cardToken`/`tok_synthetic` and confirmed the raw value never appears - `CardTokenMasker` exists, is unit-tested, and (correctly) means the value is never logged unmasked in the first place, since no current log statement includes the request DTO's `toString()`
- [x] Confirmed Redis rejects unauthenticated connections (`NOAUTH Authentication required.` without `-a`, `PONG` with the correct Vault-sourced password) and Kafka rejects an unauthenticated client (`TimeoutException: Timed out waiting for a node assignment` with no SASL config) while the app's own SASL-authenticated producer/consumer worked throughout every other test in this phase
- [x] No real credentials, no real company data anywhere - grepped for hardcoded-secret patterns; the only matches are the deliberately-labeled `mock-auth-network.api-key`/`mock-clearing-network.api-key` illustrative placeholders in `scripts/seed-vault.sh` (D10); `.env` is untracked
- [x] Terraform: not deployed during this phase (no `apply` run), so no `terraform destroy` was needed
- [ ] Optional: a scripted e2e smoke test (`make test-e2e` or an assertive extension of `load-test.sh`) automating the walkthrough above across all 7 patterns - not built this phase, left genuinely optional per its own bullet

### Two real bugs found and fixed during this phase (not just documented)

Both were latent since early phases, undetected because this project's own testing convention
deliberately doesn't unit-test Resilience4j AOP wiring (proven live via `chaos.sh` instead, per
merchant-api's `AuthorizerClientTest` Javadoc), and neither prior phase's live verification pushed
hard enough on these specific paths (`--fail-auth` was previously only proven to open the
*authorizer's* breaker, never merchant-api's own; `--fail-db` was flagged as literally
not-yet-live-verified in ADR-0009's Consequences section since Phase 11).

1. **merchant-api's client-side `@CircuitBreaker`/`@Retry` on `AuthorizerClient` were completely
   inert** - every call to the authorizer made exactly one attempt, no retry, and the breaker never
   opened no matter how many consecutive failures occurred, despite `@CircuitBreaker(name =
   "authorizer")` + `@Retry(name = "authorizer")` being present on the method and correctly
   configured in `application.yml`. Root cause: Resilience4j's Spring annotations are real AspectJ
   `@Aspect` classes requiring `aspectjweaver` on the classpath to be turned into proxying advisors
   at all - with it absent, Spring silently never advises the bean (no error, no warning). The
   authorizer and clearing-processor both get `aspectjweaver` for free, transitively, via
   `spring-boot-starter-data-jpa` (`spring-data-jpa` → `spring-aspects` → `aspectjweaver`);
   merchant-api has no direct database dependency (only Redis) and so never picked it up. Diagnosed
   by comparing resolved dependency trees (`./gradlew :services:merchant-api:dependencies` vs. the
   authorizer's) and confirming via a temporary diagnostic log line that the injected
   `AuthorizerClient` bean's runtime class had no `$$SpringCGLIB$$` proxy suffix. Fixed by adding
   `implementation("org.springframework:spring-aspects")` to `services/merchant-api/build.gradle.kts`
   (not `spring-boot-starter-aop`, which this Spring Boot version doesn't publish) - version
   resolved by the Spring Boot BOM, same mechanism already used for every other unversioned
   `org.springframework:*` dependency in this repo. Live-reverified after the fix: stack traces now
   show `CircuitBreakerAspect`/`RetryAspect` frames, request latency during `--fail-auth` jumped from
   ~0.4s (single attempt) to ~0.6-1.8s (real retries with backoff), and `CallNotPermittedException:
   CircuitBreaker 'authorizer' is OPEN` appears once the failure threshold is crossed.
2. **`payment-network-authorizer`'s idempotency-check read had no exception handling at all**, unlike
   the write path three lines below it. `AuthorizationService.authorize()`'s very first
   statement - `authorizationResultRepository.findByRequestId(...)`, called on *every* request,
   including fresh ones, to check for a replay - was unguarded. On a genuine Postgres outage this
   read throws a raw `DataAccessResourceFailureException` that falls through to
   `GlobalExceptionHandler`'s catch-all `Exception.class` handler, producing a generic `500`/"An
   unexpected error occurred" instead of the intended, purpose-built `503
   AUTHORIZATION_STORE_UNAVAILABLE`/"please retry" response the write-path failure mode already
   correctly returns. This is precisely the gap ADR-0009's Consequences section had flagged as open
   since Phase 11 ("not yet live-verified against `--fail-db`"). Fixed by extracting a
   `findExisting(requestId)` helper wrapping the read in the identical try/catch →
   `AuthorizationStoreUnavailableException` pattern already used for the write, and routing both
   `authorize()` and `getAuthorization()` through it. Live-reverified: a direct call to the
   authorizer during `--fail-db` now returns a clean `503 AUTHORIZATION_STORE_UNAVAILABLE` in ~4.3s
   (bounded by HikariCP's 3s `connection-timeout`) instead of a generic `500`. Through the full
   merchant-api → authorizer path the client still sees a `504 AUTHORIZATION_TIMEOUT` at ~9.7s,
   since merchant-api's own defensive 2s read-timeout is shorter than the authorizer's ~4s
   DB-outage response time and is hit on all 3 retry attempts first - not a hang, still a bounded,
   clearly-typed error, and a reasonable consequence of two independently-sane timeout budgets not
   being tuned against each other; noted here rather than left as an unexplained latency, and a
   candidate for future tuning (shortening HikariCP's connection-timeout or lengthening merchant-api's
   read-timeout) rather than something this phase needed to resolve further.

Both fixes were made directly against the running dev stack this session (sequential image
rebuilds, per the Phase 9 memory lesson - Kafka was stopped during each rebuild to free headroom on
this 2.8GB-budget machine and brought back only for the tests that needed it), each backed by its
own service's Gradle test suite passing afterward and a live chaos.sh re-run proving the fix, not
just a passing build.

## Phase 16 — Final verification (Definition of Done - Documentation) (complete)

Depends on: Phase 15's findings (two real bugs, one correlation-ID logging gap) needed to be
cross-checked against every doc that describes the behavior they touched, not just fixed in code.

- [x] `docs/architecture/Context.md`, all ADRs, both OpenAPI specs, and the Kafka event schema all present and accurate to the shipped implementation:
  - `Context.md` - read in full, cross-checked against everything live-verified in Phase 15 (component table, resiliency-pattern list, Kafka single-broker caveat). No changes needed - already accurate.
  - All 12 ADRs read in full. **5 updated** with Phase 15 findings: ADR-0009 (HikariCP) had a stale "not yet verified live" claim in its Consequences, now replaced with the actual live result and a pointer to the read-path bug fix; ADR-0002 (Resilience4j) gained a new Consequences bullet documenting the `aspectjweaver`/AOP-proxying gotcha found this phase, since any future service adding `@CircuitBreaker`/`@Retry` without a JPA dependency will hit the same silent no-op; ADR-0004 (sync authorization) and ADR-0003 (idempotency key) each got a one-paragraph note that the "two independent breakers"/"internal retry replays into the authorizer" behavior they describe was designed correctly from Phase 4 but not actually *happening* until Phase 15's fix - the ADRs' own reasoning was never wrong, just describing a property the code didn't yet deliver; ADR-0010 (manual offset commit / correlation id) updated on two points - the DB-outage-pause scenario remains proven by Phase 6 tests only (Phase 15's live `--fail-db` pass exercised the authorizer's path, not a live-Kafka-traffic-plus-clearing-DB-outage scenario specifically), and a note that the header-based *design* was always correct even though the *implementation* was missing a log line on the success path (unrelated bugs, both now fixed). The other 7 ADRs (0001, 0005, 0006, 0007, 0008, 0011, 0012) were read in full and found already accurate - no changes needed.
  - Both OpenAPI specs read in full and diffed mentally against the actual controllers/exception handlers. **Already fully accurate, including for the bug that got fixed**: `payment-network-authorizer.openapi.yaml` documents `503 AUTHORIZATION_STORE_UNAVAILABLE` as the correct response for a DB outage - the Phase 15 fix brought the *implementation* into line with this *already-correct* spec, not the other way around. `merchant-api.openapi.yaml`'s error-code enum, status codes, and header names (`X-Correlation-Id`) all match what was observed live throughout Phase 15's testing.
  - `docs/events/payment-authorized.schema.json` diffed field-by-field against `OutboxEventPayload.java` (which even carries a Javadoc comment asserting the match) - exact match on every field name, order, and type. No changes needed.
- [x] README renders correctly on GitHub (Mermaid diagram renders, not just valid syntax locally); a reviewer following it start-to-finish takes under 5 minutes:
  - All 7 Mermaid diagrams in the repo (README's system-context diagram, `Context.md`'s system-context + container diagrams, and the 4 across `docs/sequence/sync-authorization.md`/`async-clearing.md`) rendered successfully via `mermaid-cli` against a real local Chrome install (`npx @mermaid-js/mermaid-cli` with `PUPPETEER_EXECUTABLE_PATH` pointed at the installed Chrome, since the default bundled-Chromium download path doesn't work in this sandboxed environment) - genuine syntax validation, not just eyeballing, matching this project's established "verify with the real tool" standard (e.g. Phase 7's `nginx -t`). Independently corroborated by visual confirmation in the IDE's own Markdown/Mermaid preview.
  - Both `docs/sequence/*.md` files' diagram *content* (not just syntax) cross-checked against the actual code paths and found accurate, including the idempotent-replay variant and the DB-outage-mid-consumption variant.
  - All 4 per-service/router READMEs read in full and cross-checked against Phase 15's findings - all accurate; the router README's line "This behavior is verified explicitly in Phase 15's end-to-end walkthrough" is now literally true (16/16 passed, 0 failures, live).
  - **One stale claim found and fixed**: the top-level README's "Cloud deployment (optional)" section stated Terraform was "**not yet implemented**," but PLAN.md's Phase 14 completed it (11 real `.tf` files, `fmt`/`init`/`validate` all passing) - corrected to accurately describe it as implemented-but-not-deployed (`plan`/`apply` deliberately not run), matching what `infrastructure/terraform/README.md` itself already said.
  - Walkthrough timing: a careful top-to-bottom read of the top-level README (pitch → architecture diagram → 60-Second Demo with real confirmed numbers → Running It → Design Decisions pointer → Documentation Map) takes roughly 3-4 minutes, under the 5-minute bar - consistent with Phase 13's own framing of this requirement as "navigate," not literally execute a full `make demo` build (which takes longer than 5 minutes on this project's own documented memory-constrained hardware and was never the claim being made).

## Phase 17 — Flagship-repo documentation pass (complete)

- [x] Review the ReadMe, Architecture documents, Design docs, sequence docs, API specs, Event Schema Docs. This repo is going to be used as flagship repo for my profile - for recruiters, for technologists, for technology leaders, for tech hiring people - so the content should stand out, make this a standout repo, approach and solution. Make amendments in those docs as needed to make them just BRILLIANT.
- [x] Top section of top-level ReadMe should be the flagship / elevator pitch that just stands out as TOP NOTCH if any of the audience above reads it within 20 seconds read.

Reviewed every document category named above (all already re-read cover-to-cover in Phase 16 for
technical accuracy, then re-assessed here specifically for impact/polish):

- **Top-level README** - rewritten opening: a badge row (Java 17, Spring Boot 4, Resilience4j,
  Kafka SASL_PLAIN, Docker Compose, Terraform/Fargate - static/informational badges, nothing tied to
  a CI service that could go stale or misreport), a bolded one-line hook anchored on SPEC.md's actual
  99.999%-availability framing, a tightened "what it is" paragraph, and a new "the proof, not just
  the pitch" paragraph surfacing the two-real-bugs-found-and-fixed story right at the top - this is
  the single most differentiating fact in the whole repo (most portfolio demos claim their resiliency
  patterns work; this one was pushed hard enough, live, to catch two that silently didn't, and shows
  the fix) and it was previously buried three sections down. Also fixed a small internal
  inconsistency this rewrite surfaced: the 60-Second Demo section said "(see below)" for the bug
  details with nothing actually below it - now points directly at
  `docs/test-reports/phase-15-verification.html`.
- **`docs/architecture/Context.md`** - opening paragraph rewritten to frame the whole document
  around one idea (every architectural choice exists to make a resiliency pattern independently
  breakable-on-purpose and independently provable), with a direct pointer to the Phase 15 evidence.
- **ADRs, sequence docs, API specs, event schema** - read again with an eye for polish, deliberately
  **left unchanged**. These already carry the strongest signal available to the stated audience
  (technologists, tech leads, hiring engineers): rigor and honesty, not marketing prose. The ADR
  template itself (Status/Context/Decision/Rationale/**Options Considered**/Consequences, with real
  rejected alternatives and disclosed tradeoffs argued through) already reads as senior-level judgment
  to anyone who opens one - rewriting that into punchier copy would trade credibility for style with
  exactly the readers most worth impressing. Same reasoning for the OpenAPI specs and JSON Schema:
  contracts should stay precise and neutral, not "sell." SPEC.md and CLAUDE.md were left alone too -
  a spec of record and a standards file aren't the flagship-pitch surface; the README is.