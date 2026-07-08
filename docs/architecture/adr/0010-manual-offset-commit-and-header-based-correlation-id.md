# ADR-0010: Manual Kafka offset commit with unlimited backoff; correlation id from the message header

## Status

Accepted

## Context

Two related design questions came up while building `network-clearing-processor`'s Kafka consumer
(`PaymentAuthorizedListener`), both flagged for this ADR during Phase 6.

**Offset commit strategy.** SPEC.md requires that a `clearing_db` outage "naturally pauses
consumption rather than losing events - Kafka redelivers once the database recovers." Spring Kafka's
default auto-commit behavior (or even a manual commit with a *bounded* retry-then-skip error
handler) would eventually advance past a message that keeps failing to persist, which either loses
the event outright (auto-commit before processing completes) or silently drops it after N failed
attempts (bounded retry) - neither satisfies "Kafka redelivers once the database recovers," which
implies the message must still be there, unconsumed, whenever recovery happens, no matter how long
the outage lasts.

**Correlation id source.** SPEC.md requires end-to-end traceability: one payment's correlation id
should appear in all three services' logs, including through an outage and recovery. The
`correlationId` is present both as a Kafka message header and inside the JSON payload itself
(`docs/events/payment-authorized.schema.json`). Reading it only after deserializing the payload
means a deserialization failure has no correlation id to log alongside it - exactly the case where
having it would matter most for debugging.

## Decision

- **Manual offset commit** (`AckMode.MANUAL`) paired with a `DefaultErrorHandler` configured with an
  **unlimited-attempt** `FixedBackOff` (1s between retries, no cap) - not a bounded retry count. A
  message is only acknowledged after `ClearingService.process` completes its database write
  successfully; any persistence failure is deliberately left to propagate uncaught out of
  `PaymentAuthorizedListener`, so the container's error handler seeks back to the same offset and
  retries indefinitely rather than treating exhausted attempts as "recovered" and moving on.
- **`correlationId` read from the Kafka message header** (`@Header("correlationId")`), independent
  of whether payload deserialization succeeds, rather than only extracted from the deserialized
  event object.

## Consequences

- A sustained database outage genuinely pauses consumption rather than skipping or losing events -
  verified by Phase 6's `ClearingServiceTest`/`PaymentAuthorizedListenerTest` (a persistence failure
  propagates rather than being swallowed, and `Acknowledgment.acknowledge()` is never called on
  failure); full end-to-end verification against a real stopped-and-restarted Postgres alongside
  live Kafka traffic is still open work, not yet exercised as of this writing.
- The unlimited-backoff choice is deliberately different from a mock-network failure (a
  `MockClearingNetworkException` after `@Retry`'s bounded attempts are exhausted): that case *does*
  get recorded (as a `FAILED` settlement, PLAN.md D11) and acknowledged, because it's a terminal
  business outcome, not an infrastructure outage - the two failure categories need different
  handling, and conflating them (e.g. applying unlimited backoff to a mock-network failure too)
  would mean a single always-failing mock-network call blocks the partition forever for no reason.
- Any exception from `PaymentAuthorizedListener`, including a malformed/undeserializable message,
  currently triggers the same unlimited-backoff retry loop - there is no poison-pill detection or
  dead-lettering for a message that can never succeed no matter how many times it's retried. This is
  an accepted gap for this demo: the only producer of this topic is this same repo's own
  `OutboxPublisher`, so a malformed message is not a realistic failure mode here. A system consuming
  from producers it doesn't control would need to add that.
- The correlation id is now visible in logs even when deserialization itself is what's failing,
  which is exactly the scenario where SPEC.md's "traceable through an outage" requirement is hardest
  to satisfy any other way.
