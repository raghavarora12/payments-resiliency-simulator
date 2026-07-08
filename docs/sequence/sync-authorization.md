# Sequence: synchronous authorization (`POST /payments`)

Happy path - a fresh payment, approved, no chaos in effect. See
[../architecture/Context.md](../architecture/Context.md) for the container-level view this zooms
into, and [../../SPEC.md](../../SPEC.md) for why this leg of the flow is synchronous (ADR-0004).

```mermaid
sequenceDiagram
    participant Client
    participant Router as router (Nginx)
    participant MA as merchant-api
    participant Redis
    participant Auth as payment-network-authorizer
    participant MockAuth as Mocked auth network
    participant AuthDB as authorizer_db

    Client->>Router: POST /payments (Request-Id header)
    Router->>MA: proxy (region-a or region-b)
    MA->>Redis: GET idempotency:{Request-Id}
    Redis-->>MA: miss
    MA->>Auth: POST /internal/authorize (requestId, region, correlationId)
    Auth->>AuthDB: findByRequestId (idempotent check-before-process)
    AuthDB-->>Auth: not found
    Auth->>MockAuth: authorize(amount, cardToken)
    MockAuth-->>Auth: APPROVED
    Auth->>AuthDB: save authorization_result + outbox row (one transaction)
    AuthDB-->>Auth: committed
    Auth-->>MA: 200 {result: APPROVED, timestamp}
    MA->>Redis: SET idempotency:{Request-Id} = result (TTL 24h)
    MA-->>Router: 200 {result: APPROVED}
    Router-->>Client: 200 {result: APPROVED}
```

The outbox row written above is not published yet - a separate `OutboxPublisher` polling loop drains
it onto Kafka asynchronously (see [async-clearing.md](async-clearing.md)), which is what keeps this
whole synchronous leg independent of Kafka's availability (`chaos.sh --fail-kafka`).

## Idempotent replay

Same `Request-Id`, same payload, sent again - no re-authorization, no duplicate outbox row:

```mermaid
sequenceDiagram
    participant Client
    participant MA as merchant-api
    participant Redis
    participant Auth as payment-network-authorizer
    participant AuthDB as authorizer_db

    Client->>MA: POST /payments (same Request-Id, same body)
    MA->>Redis: GET idempotency:{Request-Id}
    Redis-->>MA: hit - cached result
    MA-->>Client: 200 {result} (byte-identical, no call to Auth)
```

If the *same* `Request-Id` arrives with a *different* body, merchant-api returns `409 Conflict`
instead (ADR-0003) - not shown above, since that's a rejection, not a flow.
