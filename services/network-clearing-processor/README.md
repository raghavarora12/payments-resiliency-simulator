# network-clearing-processor

Mimics the payment network's settlement/clearing process for the Payments Resiliency Simulator
(see the root [SPEC.md](../../SPEC.md)). Consumes `PaymentAuthorized` off both region Kafka
topics, clears it against a mocked clearing network with retry-with-backoff, and writes a final
settlement record - the only one of the three services with no synchronous, client-facing write
path; everything here happens off the back of a Kafka event.

## Endpoints

| Endpoint | Notes |
|---|---|
| `GET /settlements` | All settlement records. |
| `GET /settlements/{requestId}` | `requestId` is the same idempotency key used throughout the pipeline (merchant-api's `Request-Id`, the authorizer's `requestId`) - one id addresses a payment's record in all three services. `404` if nothing has settled (or failed) for it yet. |

Chaos-injection admin endpoints (`POST /admin/chaos/fail-clearing`, `POST
/admin/chaos/restore-clearing`) are bound to the separate management port (`9091` by default),
never the business port above - see `ChaosEndpoint`.

## How an event flows

1. `PaymentAuthorizedListener` consumes `PaymentAuthorized` from `payment-authorized.region-a` and
   `payment-authorized.region-b` under a single consumer group (this service is a singleton per
   SPEC.md). It reads `correlationId` from the Kafka message header - not only the deserialized
   payload - so it's available for logging even if deserialization itself fails.
2. `ClearingService` first checks for an existing settlement by `requestId`: a message redelivered
   after a crash between the settlement write and the offset commit is skipped, not reprocessed.
3. Otherwise it calls `MockClearingNetworkClient.clear` (randomized latency, configurable
   failure-injection rate, wrapped in `@Retry` with exponential backoff). A success is recorded as
   `CLEARED`; retries exhausted is recorded as `FAILED` (PLAN.md D11's dead-letter-via-status-column
   - not a separate DLQ topic) - either way, that's a terminal outcome the message doesn't need
   redelivered for.
4. `SettlementPersistenceService` writes the row. The Kafka offset is only committed
   (`Acknowledgment.acknowledge()`) after this succeeds - see Resilience notes below for what
   happens when it doesn't.

## Resilience notes

- **Retry with backoff** is this service's assigned pattern (SPEC.md) - `MockClearingNetworkClient`
  is the only place in the codebase using Resilience4j's exponential backoff (`@Retry` with
  `enable-exponential-backoff: true`); unlike the authorizer's mock auth network, there's
  deliberately no circuit breaker here.
- **Manual offset commit + unlimited-backoff error handling** (`KafkaConsumerConfig`) is what makes
  a `clearing_db` outage pause consumption rather than lose events: `AckMode.MANUAL` means the
  offset only advances when `PaymentAuthorizedListener` explicitly acknowledges a record, and a
  persistence failure is deliberately left uncaught so it propagates to the container's
  `DefaultErrorHandler`, configured with an *unlimited* `FixedBackOff` - the record is retried in
  place forever, not skipped after N attempts, until Postgres recovers.
- `SettlementPersistenceService` is kept as its own bean, separate from `ClearingService`, so its
  `@Transactional`/`@Retry` apply through a real Spring proxy rather than being self-invoked - same
  pattern as payment-network-authorizer's `AuthorizationPersistenceService`.

## Running locally

Needs a local PostgreSQL (`clearing_db`, migrated by Flyway on startup) and Kafka reachable at
`KAFKA_BOOTSTRAP_SERVERS` (defaults to `localhost:9092`, `PLAINTEXT` - unauthenticated, matching a
plain local `docker run postgres`/Kafka). Under Docker Compose, real Postgres/Kafka SASL_PLAIN
credentials are sourced from Vault instead (Phase 12) - see `VaultStartupLogger`.

```
./gradlew :services:network-clearing-processor:bootRun
```

## Tests

`./gradlew :services:network-clearing-processor:test` - unit tests for the mock clearing network,
the idempotent-redelivery/CLEARED-vs-FAILED logic, the listener's ack-only-on-success behavior, and
the settlement read endpoints (all mocked), plus a Testcontainers-backed integration test against a
real Postgres and a real Kafka broker: `PaymentAuthorizedKafkaIntegrationTest` publishes a
`PaymentAuthorized` message onto `payment-authorized.region-a` (the same shape
payment-network-authorizer's `OutboxPublisher` produces) and asserts a `CLEARED` settlement row
appears with the matching `correlationId`, end to end through the real `PaymentAuthorizedListener`
→ `ClearingService` → `SettlementPersistenceService` path.
