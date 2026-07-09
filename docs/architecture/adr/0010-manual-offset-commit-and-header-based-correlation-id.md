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
  successfully.
- **`correlationId` read from the Kafka message header** (`@Header("correlationId")`), rather than
  only extracted from the deserialized event object.

## Rationale

A message is only acknowledged after a successful database write, and any persistence failure is
deliberately left to propagate uncaught out of `PaymentAuthorizedListener`, so the container's error
handler seeks back to the same offset and retries indefinitely rather than treating exhausted
attempts as "recovered" and moving on. This is the only combination that satisfies SPEC.md's
requirement literally: a `clearing_db` outage must pause consumption rather than lose events, and
"paused, unconsumed, however long the outage lasts" is what "Kafka redelivers once the database
recovers" actually implies - auto-commit or a bounded-retry-then-skip handler would each eventually
advance past a message that keeps failing, either losing it outright or silently dropping it after N
attempts.

Reading `correlationId` from the header rather than only the payload means it's available for
logging even when deserialization itself is what fails - exactly the scenario where SPEC.md's
"traceable through an outage" requirement is hardest to satisfy any other way, since a payload-only
extraction has nothing to log alongside a deserialization failure.

## Options Considered

- **Auto-commit offsets.** Rejected: advances past a message before processing is confirmed
  complete, so a crash between consume and persist loses the event outright - directly violates
  SPEC.md's "Kafka redelivers" requirement.
- **Manual commit with a *bounded* retry-then-skip error handler.** Rejected: eventually treats a
  persistently-failing message as "handled" and moves on, silently dropping it after N attempts -
  satisfies neither "redelivers" nor "no lost events" once the outage outlasts the retry budget.
- **Manual commit, unlimited-attempt backoff** (chosen) - the only strategy where a sustained outage
  genuinely pauses consumption rather than skipping or losing events.
- **Extract `correlationId` only from the deserialized payload**, not the header. Rejected: leaves
  nothing to log when deserialization itself is the failure, which is exactly the case where having
  it would matter most for debugging.

## Consequences

- A sustained database outage genuinely pauses consumption rather than skipping or losing events -
  verified by Phase 6's `ClearingServiceTest`/`PaymentAuthorizedListenerTest` (a persistence failure
  propagates rather than being swallowed, and `Acknowledgment.acknowledge()` is never called on
  failure). Phase 15 live-verified `--fail-db`/`--restore-db` end-to-end against the real compose
  stack (both services fail fast with a clear error and reconnect automatically on restore, no
  manual intervention), but that pass exercised the authorizer's write path specifically - no new
  `PaymentAuthorized` events were flowing during the DB-outage window to exercise
  network-clearing-processor's own pause-on-unacked-message behavior against live traffic. That
  specific scenario (a message already in-flight on Kafka when `clearing_db` goes down) remains
  proven by the Phase 6 tests above, not by a fresh live run - a good candidate for the optional
  Phase 15 e2e smoke test if one gets built.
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
- This ADR's header-based *design* was correct from Phase 6 onward, but Phase 15 found the
  *implementation* had a gap one level up the call stack: `ClearingService.process` only logged
  `correlationId` on its two failure branches (already-settled skip, exhausted-retries) - the
  successful `CLEARED` happy path, the most common outcome, never logged it at all. Fixed by adding
  the missing `log.info` on that branch; unrelated to this ADR's own header-vs-payload decision,
  which needed no change.
