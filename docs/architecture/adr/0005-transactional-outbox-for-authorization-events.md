# ADR-0005: Transactional outbox for publishing PaymentAuthorized, JSON Schema for the event

## Status

Accepted

## Context

payment-network-authorizer needs to durably persist an approved authorization *and* eventually get
a `PaymentAuthorized` event onto Kafka for network-clearing-processor to consume - but the client
response can't depend on Kafka being reachable (SPEC.md: a Kafka outage must never block a client
response, only grow a backlog). A naive "write to Postgres, then publish to Kafka" sequence has a
dual-write problem: if the process crashes (or Kafka is down) between the two steps, the DB commit
succeeds but the event is silently never published, and there is no durable record that it should
have been.

Separately, the event needs a schema. A schema registry (Avro/Protobuf-with-registry) would add a
new container to the demo's dependency graph for a single event type on two topics - a real cost
for a capability this system doesn't otherwise need.

## Decision

**Transactional outbox**: `AuthorizationPersistenceService.persist` writes the `authorization_result`
row and (for an APPROVED result only) an `outbox` row in the same database transaction. A separate
`OutboxPublisher` polls for unpublished outbox rows on a schedule and publishes them to Kafka,
marking each row published only after a successful send. This guarantees the event is published
*eventually* for every durably-persisted approval, without ever making the Kafka publish part of
the client-facing transaction.

**JSON Schema, not Avro**, for `payment-authorized.schema.json` - no schema registry container
needed; the schema lives as a versioned file in `docs/events/`, with a `schemaVersion` field for the
demo's own light-weight versioning discipline (bumped only on breaking changes; new optional fields
don't require a bump, and `additionalProperties: true` keeps consumers forward-compatible).

## Consequences

- A client's response never depends on Kafka's availability - `chaos.sh --fail-kafka` demonstrates
  exactly this: `POST /payments` keeps succeeding while the outbox backlog visibly grows, and
  `--restore-kafka` drains it.
- The DB write and the eventual publish are decoupled but not decoupled from *correctness* - because
  both the result row and the outbox row commit in one transaction, there is no window where a
  client sees an APPROVED result that has no corresponding outbox row (or vice versa).
- Adds one moving part (the polling publisher, `~1-2s` interval) and one extra table
  (`outbox`) compared to a naive direct-publish design - the cost of durability here.
- The producer is configured `acks=all`. At this demo's replication factor of 1 (single broker, or
  even the per-region single-broker production-intent design in ADR-0001), `acks=all` is
  functionally equivalent to `acks=1` - there's only one replica to acknowledge from. It's set
  anyway for correctness of intent: it's the config a real multi-replica deployment would need, and
  it costs nothing to declare now rather than silently relying on a weaker default that would need
  to be remembered and changed later.
- No schema registry means no compile-time/publish-time schema enforcement - the JSON Schema file is
  documentation and a manual contract, not something Kafka itself validates against. Acceptable for
  a demo with one producer and one consumer of this event type, both maintained in this same repo.
