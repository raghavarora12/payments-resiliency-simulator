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
| D2 | Port numbers | merchant-api region-a `8081`, region-b `8082`; payment-network-authorizer `8090`; network-clearing-processor `8091`; router `8080`; Redis `6379`; Vault `8200`; Postgres `5432`; Kafka region-a `9092`, region-b `9192` |
| D3 | Kafka topic naming | `payment-authorized.region-a`, `payment-authorized.region-b` — 1 partition / replication factor 1 (single-broker-per-region demo) |
| D4 | Kafka cluster topology | Two independent single-broker Kafka clusters (KRaft mode, no Zookeeper): `kafka-region-a`, `kafka-region-b` — so killing one truly doesn't affect the other |
| D5 | Database | **PostgreSQL**, one container, two databases: `authorizer_db` (payment-network-authorizer: authorization + outbox tables) and `clearing_db` (network-clearing-processor: settlement table). Chosen specifically over embedded H2 because H2 runs in-process and can't be killed independently of the service — Postgres as its own container makes a genuine "DB unavailable" chaos scenario possible (see D7, D13) |
| D6 | Router technology | Nginx OSS — single lightweight container, no JVM cost, config directly expresses "two backends, mark one down after N failures, retry in-flight requests against the survivor." Spring Cloud Gateway would mean writing/maintaining a 4th Spring Boot service for no additional resiliency pattern not already demonstrated elsewhere |
| D7 | Chaos-injection mechanism | `--fail-auth` / `--fail-clearing` flip a runtime admin endpoint (`POST /admin/chaos/...`) toggling an `AtomicBoolean` — NOT a container restart, which would wipe in-memory/DB state and defeat the demo. `--kill-region-a`, `--fail-kafka`, `--fail-db`, and `--fail-redis` all use real `docker compose stop/start` since those simulate genuine infra loss |
| D8 | Request Id semantics | Same key + same payload → cached result; same key + different payload → `409 Conflict`. Redis TTL: 24h. The idempotency-key header must be a well-formed UUID (rejected otherwise) — a cheap mitigation against casual key-guessing given SPEC.md's explicit no-auth scope (see the ADR-0003 note below). Document in ADR-0003, which covers both merchant-api's Redis check-before-call *and* the authorizer's own idempotent check-before-process |
| D9 | Event schema format | JSON Schema (not Avro) — no schema registry container needed for a demo. Documented in ADR-0005 |
| D10 | Vault secret payload | Vault stores **real** per-service Postgres, Redis, and Kafka credentials (least-privilege roles) plus placeholder/synthetic secrets for the mocked auth/clearing networks (e.g. `mock-auth-network-api-key`) — document this split explicitly so reviewers understand which secrets are "real" (infra credentials) vs. illustrative (mock network keys) |
| D11 | Dead-letter mechanism (clearing) | A `failed` status column on the settlement table, not a separate DLQ topic — avoids introducing a 3rd Kafka topic type for a demo |
| D12 | merchant-api `GET /payments/{id}` | Proxies to payment-network-authorizer's stored result (merchant-api itself has no DB beyond Redis) |
| D13 | Postgres failure domain | One shared Postgres container for both services (not one each) — simpler compose file, at the cost of `--fail-db` affecting both services' DB access simultaneously rather than one at a time. Accepted tradeoff for demo simplicity; documented in ADR-0006 |
| D14 | Container/service naming convention | `merchant-api-region-a`, `merchant-api-region-b`, `payment-network-authorizer`, `network-clearing-processor`, `router`, `redis`, `postgres`, `vault`, `kafka-region-a`, `kafka-region-b` — fixed now so chaos.sh (Phase 7) and docker-compose.yaml (Phase 8) can be written independently against the same names rather than one depending on the other's file |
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

## Phase 6 — network-clearing-processor

Depends on: Phase 4 (needs the real `PaymentAuthorized` topic/schema to consume).
- [ ] Kafka consumer on both region topics (SASL_PLAIN-authenticated per D16), single consumer group (service is a singleton per SPEC)
- [ ] Manual offset commit — only ack after a successful settlement DB write, so a DB outage naturally pauses consumption and Kafka redelivers once Postgres recovers (record this as an ADR to be documented in Phase 11 - as it is a good point from resiliency perspective)
- [ ] Reads the `correlation_id` Kafka message header into its own logs and into a `correlation_id` column on the settlement table, so one payment is traceable end-to-end across all three services (record this as an ADR to be documented in Phase 11 - as it is a good point from resiliency perspective)
- [ ] `MockClearingNetworkClient` — configurable failure-injection rate
- [ ] Resilience4j `@Retry` with exponential backoff (with configurable limited number of tries) around the mock clearing call; dead-letter via `failed` status column (D11)
- [ ] Chaos admin endpoints: `/admin/chaos/fail-clearing`, `/admin/chaos/restore-clearing`, bound to Spring Boot's management port (same isolation as Phase 4's admin endpoints)
- [ ] PostgreSQL settlement store (`clearing_db`); `SettlementController` — `GET /settlements`, `GET /settlements/{id}`
- [ ] `@ControllerAdvice` returns generic client-facing errors only, same rule as Phases 4-5
- [ ] Tests: retry/backoff unit test (Awaitility or mock clock), Testcontainers integration test with real Kafka and real Postgres (publish `PaymentAuthorized` with a correlation ID → assert settlement row appears with the same correlation ID)
- [ ] `services/network-clearing-processor/README.md`

## Phase 7 — Router

Depends on: Phase 4 (`/actuator/health` must exist, for Phase 8's compose healthchecks — not for Nginx itself).
- [ ] `router/nginx.conf` — upstream block with both merchant-api instances, passive health checks (`max_fails`/`fail_timeout`), `proxy_next_upstream` so an in-flight request transparently retries against the surviving region before erroring back to the client
- [ ] Router README note: Nginx OSS supports **passive** health checks only — it reacts to real proxied requests failing, it does **not** poll `/actuator/health` or any endpoint. The "zero failed requests" claim depends entirely on `proxy_next_upstream` correctly retrying live traffic, verified explicitly in Phase 14 — and requires continuous traffic during the demo (see Phase 9's duration mode)

## Phase 8 — chaos.sh

Depends on: Phase 1 (D14 naming convention), Phases 3-6 (admin/health endpoints must exist).
All 12 flags (6 pattern pairs plus idempotency, which needs no flag), every line commented per SPEC:
- [ ] `--kill-region-a` / `--restore-region-a` → `docker compose stop/start merchant-api-region-a`
- [ ] `--fail-auth` / `--restore-auth` → curl the authorizer's admin endpoint
- [ ] `--fail-clearing` / `--restore-clearing` → curl the clearing processor's admin endpoint
- [ ] `--fail-kafka` / `--restore-kafka` → `docker compose stop/start kafka-region-a kafka-region-b`
- [ ] `--fail-db` / `--restore-db` → `docker compose stop/start postgres`
- [ ] `--fail-redis` / `--restore-redis` → `docker compose stop/start redis` (real container stop, per D15 — no admin endpoint needed)
- [ ] Each command prints a one-line before/after status
- [ ] Usage/help text when run with no args or `--help`

## Phase 9 — docker-compose.yaml

Depends on: Phase 1 (D2 ports, D14 naming), Phases 3-6 (each service's Dockerfile/image, router config known).
- [ ] Multi-stage `Dockerfile` per service (Gradle build stage → slim JRE runtime)
- [ ] Compose services: `kafka-region-a`, `kafka-region-b` (SASL_PLAIN enabled, per D16), `redis` (`requirepass` enabled, per D16), `vault` (dev-mode), `postgres` (init script creating `authorizer_db` + `clearing_db` and per-service least-privilege roles), `merchant-api-region-a`, `merchant-api-region-b`, `payment-network-authorizer`, `network-clearing-processor`, `router`
- [ ] Postgres role passwords, the Redis password, and the Kafka SASL credentials are all generated **once**, by a single seed step (not independently by the compose init scripts and the Vault seed step in Phase 11) — see Phase 11 for how both sides consume the same values. The seed step never echoes/prints any generated secret value to stdout or logs
- [ ] Env vars per service: region tag, Vault address/token, Kafka bootstrap servers, Redis host, Postgres JDBC URL (credentials sourced from Vault), downstream service URLs
- [ ] `depends_on: condition: service_healthy` for dependency ordering so `make demo` doesn't race startup
- [ ] Populate root `.env` with non-secret defaults (ports, Vault dev token) — confirm nothing here counts as a real credential. If a `.env.example` is ever created for onboarding, it must be hand-written with placeholder values, never generated by copying the real `.env`

## Phase 10 — Makefile and load-test.sh

Depends on: Phase 8.
- [ ] `Makefile` targets: `make demo` (compose up -d, wait for health, run load-test.sh), `make down`, `make logs`, `make build`, `make test`, `make clean`
- [ ] `load-test.sh` — default mode: small burst (20-50 requests) of `POST /payments` through the router, including at least one deliberate idempotency-key repeat; prints pass/fail summary
- [ ] `load-test.sh` — add a `--duration`/`--rate` mode (loop for N seconds at a steady low rate) so a presenter can start it, then run chaos commands in a second terminal and watch pass/fail counts update live — the one-shot burst alone finishes too fast to overlap with a manually-triggered chaos command

## Phase 11 — Documentation pass

Depends on: Phases 3-5 (API shapes final) and Phase 0's renames.
- [ ] `docs/architecture/Context.md` — C4-style Mermaid diagram + component descriptions for all 3 services + router + Kafka + Redis + Postgres + Vault
- [ ] `docs/architecture/adr/adr-template.md` (Context / Decision / Status / Consequences)
- [ ] `docs/architecture/adr/0001-kafka-per-region-not-global.md` — blast-radius isolation rationale
- [ ] `docs/architecture/adr/0002-resilience4j-over-alternatives.md`
- [ ] `docs/architecture/adr/0003-idempotency-key-design.md` — covers both layers: merchant-api's Redis check-before-call (D8) and the authorizer's own idempotent check-before-process (Phase 4); explicitly notes that since authentication/authorization is out of scope for the demo API (per SPEC.md), any caller who obtains another caller's request id can retrieve that payment's result — the UUID-format requirement (D8) is a cheap mitigation, not a substitute for real per-caller scoping, which a production system would add via authenticated API keys
- [ ] `docs/architecture/adr/0004-synchronous-authorization-rest-call.md` — sync REST + two independent breaker layers rationale
- [ ] `docs/architecture/adr/0005-transactional-outbox-for-authorization-events.md` — outbox rationale + JSON Schema choice (D9) + note that `acks=all` is equivalent to `acks=1` at the demo's RF=1 topology, chosen for correctness of intent rather than a present durability gain
- [ ] `docs/architecture/adr/0006-postgres-over-embedded-h2-for-db-outage-demo.md` — why Postgres over H2 specifically to make DB-outage resiliency demonstrable; notes the shared-container tradeoff (D13)
- [ ] `docs/architecture/adr/0007-shared-redis-fail-closed-idempotency.md` — why Redis stays a single shared instance (session-affinity argument, D15) and why the fail-closed choice was made over fail-open
- [ ] `docs/architecture/adr/0008-vault-sourced-redis-and-kafka-credentials.md` — why Redis/Kafka got authentication added (D16) alongside Postgres rather than running open on the Docker network
- [ ] `docs/architecture/adr/0009-hikaricp-over-tomcat-jdbc.md` — why HikariCP (Spring Boot's default connection pool) was kept rather than switching to Tomcat JDBC, tied to Phase 5d's short connection-timeout tuning and the `--fail-db` fail-fast requirement (Phase 15)
- [ ] `docs/sequence/` — optional Mermaid sequence diagram(s) for the sync-auth / async-clearing flow, per Phase 0's repurposing decision
- [ ] Per-service `README.md` (3x — cross-check they exist from Phases 3-5)

## Phase 12 — Vault wiring

Depends on: Phase 8 (Vault dev-mode container running in compose).
- [ ] Vault dev-mode container in compose, unseal/root token exposed via env (dev-mode only, clearly commented as demo-only per SPEC's out-of-scope note); the token value is never echoed/logged anywhere
- [ ] Seed script or init container writing per-service Postgres credentials, the Redis password, the Kafka SASL credentials, and placeholder mock-network secrets into Vault KV at a known path per service (per D10, D16) — this seed step must consume the **same** generated values Phase 8's init scripts used (e.g. all read from one `scripts/seed-secrets.sh` output or shared generated env vars), not independently generate their own, so every service authenticates successfully on first boot, including after a clean `make demo`. No generated secret value is ever printed to stdout or logs
- [ ] Spring Cloud Vault config (`bootstrap.yml`) in each of the 3 services, fetching secrets at startup
- [ ] Log line confirming successful Vault fetch (never the secret value itself), useful for the Phase 14 spot-check

## Phase 13 — Top-level README.md

Depends on: Phases 7-10 (needs a working `make demo`, working chaos.sh, and ADRs/diagrams to link to).
- [ ] One-paragraph pitch
- [ ] Mermaid architecture diagram (or link to the fuller version in `docs/architecture/Context.md`)
- [ ] "60-Second Demo" section: `make demo`, then start `load-test.sh` in continuous mode, then `./chaos.sh --kill-region-a` in a second terminal, showing live pass/fail counts unaffected
- [ ] "Design Decisions" section — short pointer to `/docs/architecture/adr/`, not repeating ADR content
- [ ] Explicit "illustrative, not a reproduction of any specific production system" statement
- [ ] Run instructions — Docker Compose primary path; Terraform/cloud clearly marked optional, with the cost disclaimer surfaced

## Phase 14 — Terraform (optional cloud deployment)

Explicitly optional per SPEC — safe to defer or skip for a Compose-only portfolio review.
- [ ] `infrastructure/terraform/{main,variables,outputs,vpc,ecs-fargate,vault}.tf`
- [ ] ECS Fargate task/service definitions for all 3 services; ALB as router (native ALB routing rather than deploying a duplicate Nginx layer); ALB terminates TLS on its public listener (self-signed or ACM cert is fine for a demo — internal service-to-service traffic can stay plaintext, matching the local Compose path); ALB listener rules exclude each service's management port (where the `/admin/chaos/*` endpoints live) from public exposure
- [ ] An RDS Postgres instance (single instance, no Multi-AZ, consistent with D13's scope) or a Fargate-hosted Postgres container for parity with the local demo — decide based on cost disclaimer appetite
- [ ] Redis for the cloud path too (ElastiCache with an auth token, or a small Fargate-hosted Redis container with `requirepass`) — parity with the local Compose demo and with D16's authentication requirement
- [ ] Self-hosted Vault OSS task or Vault dev-mode container, clearly labeled demo-only if dev-mode is used in the cloud too
- [ ] Regions simulated logically within one AWS region (matching the local Compose demo), not real cross-region AWS infrastructure — consistent with SPEC's explicit disclaimer about not replicating true cross-region Kafka replication
- [ ] `infrastructure/terraform/README.md` — Fargate has no free tier, pay-per-second, estimated dollar cost for a short demo session, `terraform destroy` reminder inline in the demo instructions

## Phase 15 — Final verification (Definition of Done)

Depends on: all prior phases.
- [ ] `make demo` brings up all services with one command from a clean checkout; sample load script runs cleanly
- [ ] All 7 resiliency patterns independently demonstrated end-to-end via chaos.sh, in this order for a clean narrative:
  - [ ] Idempotency: repeat the same request id, confirm identical cached response returned
  - [ ] `--fail-auth` → confirm the authorizer's circuit breaker opens and merchant-api's client-side breaker/retry engages; `--restore-auth` closes it
  - [ ] `--fail-clearing` → confirm increasing backoff in logs before success or dead-letter; `--restore-clearing` recovers
  - [ ] `--kill-region-a` → confirm router reroutes within seconds and zero failed client requests during the load script; `--restore-region-a` brings it back
  - [ ] `--fail-kafka` → confirm client requests keep succeeding, outbox backlog visibly grows; `--restore-kafka` drains the backlog and clearing processor catches up
  - [ ] `--fail-db` → confirm both services fail fast with a clear error (not a hang); `--restore-db` brings Postgres back and both recover automatically (pool reconnects, Kafka redelivers any unacked messages)
  - [ ] `--fail-redis` → confirm merchant-api returns 503 (fails closed) rather than silently processing without an idempotency check; `--restore-redis` resumes normal operation
  - [ ] Every line of `chaos.sh` has an inline comment (grep-check, don't eyeball)
- [ ] `docs/architecture/Context.md`, all 8 ADRs, both OpenAPI specs, and the Kafka event schema all present and accurate to the shipped implementation
- [ ] `CLAUDE.md` spot-check: pick at least one service, verify error handling (try/catch + correlation ID + `finally` + custom exception + `@ControllerAdvice` returning generic client-safe errors) and validation (`@NotNull`/`@Positive`/UUID idempotency-key format at controller boundary) actually match what's described
- [ ] Grep the codebase for one sample correlation ID after a full run and confirm it appears in all three services' logs, including across a simulated outage/redelivery
- [ ] Grep logs from a full run for `cardToken` and confirm it never appears unmasked
- [ ] Confirm Redis and Kafka both reject unauthenticated connections (e.g. `redis-cli` without `-a` fails, a Kafka client without SASL credentials fails)
- [ ] README renders correctly on GitHub (Mermaid diagram renders, not just valid syntax locally); a reviewer following it start-to-finish takes under 5 minutes
- [ ] No real credentials, no real company data anywhere — grep the repo before considering done (Vault's Postgres/Redis/Kafka passwords should be randomly generated demo values, never hardcoded, never echoed to logs)
- [ ] If Terraform was deployed for testing, `terraform destroy` run and confirmed before considering the task complete
- [ ] Optional: a scripted e2e smoke test (`make test-e2e` or an assertive extension of `load-test.sh`) automating the walkthrough above across all 7 patterns, so it's repeatable after future changes rather than a one-time manual pass
