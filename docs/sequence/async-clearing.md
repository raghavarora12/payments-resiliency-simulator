# Sequence: asynchronous clearing (outbox → Kafka → settlement)

Continues from [sync-authorization.md](sync-authorization.md) - picks up after an
`authorization_result` + `outbox` row have already been committed in one transaction. See
[../architecture/Context.md](../architecture/Context.md) for the container-level view, and
ADR-0005 (transactional outbox) / ADR-0010 (manual offset commit) for the design rationale.

```mermaid
sequenceDiagram
    participant AuthDB as authorizer_db
    participant Pub as OutboxPublisher
    participant Kafka
    participant Listener as PaymentAuthorizedListener
    participant Clear as ClearingService
    participant MockClear as Mocked clearing network
    participant ClearDB as clearing_db

    loop every ~1-2s
        Pub->>AuthDB: findByPublishedFalseOrderByIdAsc
        AuthDB-->>Pub: unpublished outbox rows
        Pub->>Kafka: send(payment-authorized.{region}, key=correlationId, header correlationId)
        Kafka-->>Pub: ack
        Pub->>AuthDB: markPublished(id)
    end

    Kafka->>Listener: PaymentAuthorized (region-a or region-b topic)
    Listener->>Clear: process(event, correlationId from header)
    Clear->>ClearDB: findByRequestId (redelivery guard)
    ClearDB-->>Clear: not found
    Clear->>MockClear: clear(event)  Note over MockClear: wrapped in @Retry, exponential backoff
    MockClear-->>Clear: success
    Clear->>ClearDB: save settlement (status=CLEARED)
    ClearDB-->>Clear: committed
    Clear-->>Listener: return
    Listener->>Kafka: acknowledge() (commits the offset)
```

## Database outage mid-consumption (ADR-0010)

If `clearing_db` is unreachable when the settlement write is attempted, the failure is deliberately
**not** caught inside `ClearingService`/`PaymentAuthorizedListener` - it propagates out, so the
offset is never acknowledged:

```mermaid
sequenceDiagram
    participant Kafka
    participant Listener as PaymentAuthorizedListener
    participant Clear as ClearingService
    participant ClearDB as clearing_db (down)
    participant Handler as DefaultErrorHandler

    Kafka->>Listener: PaymentAuthorized
    Listener->>Clear: process(event, correlationId)
    Clear->>ClearDB: save settlement
    ClearDB-->>Clear: connection refused
    Clear-->>Listener: exception propagates (not caught)
    Listener-->>Handler: exception propagates (no acknowledge() called)
    Handler->>Handler: unlimited FixedBackOff - seek back, wait 1s, retry
    Note over Handler,ClearDB: retries indefinitely, offset never advances -<br/>the message is never lost, consumption is paused on it
    ClearDB->>ClearDB: (chaos.sh --restore-db)
    Handler->>Listener: redeliver the same message
    Listener->>Clear: process(event, correlationId)
    Clear->>ClearDB: save settlement
    ClearDB-->>Clear: committed
    Clear-->>Listener: return
    Listener->>Kafka: acknowledge()
```

A mock-clearing-network failure (as opposed to a database outage) is handled differently: once
`MockClearingNetworkClient`'s `@Retry` attempts are exhausted, `ClearingService` records a `FAILED`
settlement (PLAN.md D11's status-column dead-letter) and the message **is** acknowledged - that's a
terminal business outcome, not an infrastructure outage, so there's nothing to keep retrying.
