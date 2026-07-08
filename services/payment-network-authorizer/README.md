# payment-network-authorizer

Mimics a payment network's authorization processor for the Payments Resiliency Simulator (see the
root [SPEC.md](../../SPEC.md)). Receives merchant-api's internal REST call, checks a mocked
external auth network, and durably persists the result before responding - no client ever sees a
result that isn't already safely on disk.

## Endpoints

See
[docs/api/payment-network-authorizer.openapi.yaml](../../docs/api/payment-network-authorizer.openapi.yaml)
for the full contract. Summary:

| Endpoint | Notes |
|---|---|
| `POST /internal/authorize` | Body: `amount`, `cardToken`, `requestId`, `region`, `correlationId`. A replayed `requestId` returns the stored result directly - the mock auth network is never re-invoked and no new outbox row is written. |
| `GET /internal/authorize/{requestId}` | Read-only lookup - backs merchant-api's `GET /payments/{id}` proxy (PLAN.md D12). `404` if no result is stored. |

Chaos-injection admin endpoints (`POST /admin/chaos/fail-auth`, `POST /admin/chaos/restore-auth`)
are bound to the separate management port (`9090` by default), never the business port above - see
`ChaosEndpoint`.

## How a request flows

1. `AuthorizationController` validates the request and delegates to `AuthorizationService`.
2. `AuthorizationService` checks `authorization_result` for an existing row by `requestId` first
   (the idempotent check-before-process flow, PLAN.md D8). On a miss, it calls
   `MockAuthNetworkClient` (randomized latency, configurable failure/decline rates, wrapped in its
   own `@CircuitBreaker`).
3. The result, plus an outbox row for an APPROVED decision only (`PaymentDeclined` is terminal -
   SPEC.md), is written together in one transaction by `AuthorizationPersistenceService`.
4. `OutboxPublisher` polls for unpublished outbox rows on a schedule and publishes
   `PaymentAuthorized` to the matching region's Kafka topic (`payment-authorized.region-a` /
   `payment-authorized.region-b`), with `correlationId` carried as both the message key and a
   header - see
   [docs/events/payment-authorized.schema.json](../../docs/events/payment-authorized.schema.json).
   A row is marked published only after a successful send, so a Kafka outage grows the backlog
   instead of losing events.

## Resilience notes

- `MockAuthNetworkClient.authorize` is wrapped in its own `@CircuitBreaker` (`mock-auth-network`),
  distinct from merchant-api's client-side breaker around the REST call into this service entirely
  (SPEC.md). `chaos.sh --fail-auth`/`--restore-auth` flip `ChaosEndpoint`'s `AtomicBoolean` toggle,
  not a container restart, so in-memory/DB state survives the toggle.
- `AuthorizationPersistenceService.persist` is `@Transactional` with a short `@Retry` for transient
  reconnects (e.g. right as Postgres restarts) - not a substitute for `chaos.sh --fail-db`'s
  fail-fast requirement, which HikariCP's short `connection-timeout` (`application.yml`) covers
  instead.
- Both `MockAuthNetworkClient` and `AuthorizationPersistenceService` are kept as separate beans
  from `AuthorizationService`, which calls them through their real Spring proxies rather than
  self-invoking - a self-invoked call bypasses Resilience4j/`@Transactional` AOP advice entirely.

## Running locally

Needs a local PostgreSQL (`authorizer_db`, migrated by Flyway on startup) and Kafka reachable at
`KAFKA_BOOTSTRAP_SERVERS` (defaults to `localhost:9092`, `PLAINTEXT` - unauthenticated, matching a
plain local `docker run postgres`/Kafka). Under Docker Compose, real Postgres/Kafka SASL_PLAIN
credentials are sourced from Vault instead (Phase 12) - see `VaultStartupLogger`.

```
./gradlew :services:payment-network-authorizer:bootRun
```

## Tests

`./gradlew :services:payment-network-authorizer:test` - unit tests for the mock network, the
idempotent-replay/breaker-translation logic, and the outbox-routing logic (all mocked), plus two
Testcontainers-backed integration tests against a real Postgres and a real Kafka:

- `AuthorizationPersistenceServiceIntegrationTest` proves the result-plus-outbox write is actually
  atomic - a constraint violation on one row rolls back the other, not just that both `save()`
  calls happen (which the mocked `AuthorizationPersistenceServiceTest` already covers).
- `OutboxKafkaIntegrationTest` proves an APPROVED authorization ends up on the correct region's
  Kafka topic with the `correlationId` header set, end to end through `AuthorizationService` →
  `AuthorizationPersistenceService` → `OutboxPublisher`.

These two tests found a real bug during Phase 5e: `OutboxEntity.payload` was mapped `@Lob`, which
on Postgres maps a `String` to a large object (OID) rather than the `TEXT` column the migration
actually defines - Postgres refuses to read a large object outside an explicit non-autocommit
transaction, which would have broken `OutboxPublisher`'s real read path too. Fixed by dropping
`@Lob` in favor of the plain `TEXT` mapping.
