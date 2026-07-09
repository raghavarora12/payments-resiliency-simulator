# Architecture — Payments Resiliency Simulator

Every architectural choice below exists to make one of seven resiliency patterns - idempotency,
circuit breakers, retries, multi-region failover, outbox/Kafka reliability, database reliability,
idempotency-store reliability - independently demonstrable and independently *broken on purpose* via
[chaos.sh](../../chaos.sh). This is an illustrative sample, not a reproduction of any specific
production system (see the root [SPEC.md](../../SPEC.md)); all seven patterns were live-verified
against the running stack in [PLAN.md](../../PLAN.md)'s Phase 15, including two real bugs this
project's own verification pass caught and fixed - see
[docs/test-reports/](../test-reports/phase-15-verification.html) for the evidence.

## C4: System context

```mermaid
flowchart LR
    Client([Merchant / API client])
    System[Payments Resiliency Simulator]
    Client -- "POST /payments, GET /payments/{id}" --> System
```

The system exposes one public surface: `POST /payments` (submit a payment, get a synchronous
approve/decline result) and `GET /payments/{id}` (look up a prior result), both fronted by the
router. Everything else - the internal authorization call, the outbox, Kafka, clearing - is internal
machinery a client never talks to directly.

## C4: Containers

```mermaid
flowchart LR
    Client([Merchant / API client])
    Router[["router (Nginx)\nactive-active, passive health checks"]]
    A["merchant-api\nregion-a"]
    B["merchant-api\nregion-b"]
    Auth[payment-network-authorizer]
    Clear[network-clearing-processor]
    Redis[(Redis\nidempotency store)]
    AuthDB[(Postgres: authorizer_db)]
    ClearDB[(Postgres: clearing_db)]
    Kafka[(Kafka)]
    MockAuth[[Mocked auth network]]
    MockClear[[Mocked clearing network]]
    Vault[(Vault OSS - dev mode)]

    Client --> Router
    Router --> A
    Router --> B
    A -- "check idempotency key" --> Redis
    B -- "check idempotency key" --> Redis
    A -- "REST: POST /internal/authorize" --> Auth
    B -- "REST: POST /internal/authorize" --> Auth
    Auth -- "authorization_result + outbox\n(one transaction)" --> AuthDB
    Auth -. "mock call" .-> MockAuth
    Auth -- "OutboxPublisher polls,\npublishes PaymentAuthorized" --> Kafka
    Kafka -- "payment-authorized.region-a\npayment-authorized.region-b" --> Clear
    Clear -- "mock call, retry+backoff" --> MockClear
    Clear -- "settlement\n(manual offset commit)" --> ClearDB
    Vault -.->|"secrets"| A
    Vault -.->|"secrets"| Auth
    Vault -.->|"secrets"| Clear
```

**Note on the Kafka box above**: the local Docker Compose demo runs Kafka as a **single shared
broker** hosting both region topics (ADR-0011), not two independent per-region clusters. The
documented *production-intent* design (ADR-0001) is two genuinely independent single-broker
clusters, specifically so a region-a Kafka outage cannot affect region-b's clearing pipeline - that
property does not hold in the current local demo topology, which is a disclosed, memory-driven
scope reduction for running ten containers on a typical reviewer's machine, not a reversal of the
production design. `chaos.sh --fail-kafka` in the local demo takes both region topics down together.

## Components

| Component | Role | Depends on | Resiliency pattern(s) demonstrated |
|---|---|---|---|
| **router** (Nginx OSS) | Active-active reverse proxy in front of both merchant-api regions. Passive health checks only (Nginx OSS has no active-polling health check) - see [router/README.md](../../router/README.md). | merchant-api ×2 | Multi-region failover (`--kill-region-a`) |
| **merchant-api** (×2, region-a/region-b) | Public entry point. Validates the idempotency key against Redis, then synchronously calls the authorizer. See [services/merchant-api/README.md](../../services/merchant-api/README.md). | Redis, payment-network-authorizer | Idempotency; client-side circuit breaker/retry around the authorizer call; fails closed on Redis outage |
| **payment-network-authorizer** | Simulates the payment network's authorization processor: mock auth-network check behind its own circuit breaker, transactional-outbox persistence, polling publish to Kafka. See [services/payment-network-authorizer/README.md](../../services/payment-network-authorizer/README.md). | authorizer_db (Postgres), Kafka | Circuit breaker (`--fail-auth`); idempotent replay; outbox/Kafka reliability (`--fail-kafka`); database reliability (`--fail-db`) |
| **network-clearing-processor** | Simulates the payment network's settlement/clearing process: consumes `PaymentAuthorized`, retries the mock clearing network with backoff, writes a settlement record with manual offset commit. See [services/network-clearing-processor/README.md](../../services/network-clearing-processor/README.md). | clearing_db (Postgres), Kafka | Retry with backoff (`--fail-clearing`); database reliability, pause-not-lose consumption (`--fail-db`) |
| **Redis** | Single shared idempotency store (not split per-region - ADR-0007). `requirepass`-protected (D16). | - | Idempotency-store reliability (`--fail-redis`) |
| **Postgres** | Single shared container, two databases (`authorizer_db`, `clearing_db` - ADR-0006). | - | Database reliability (`--fail-db`) |
| **Kafka** | Local demo: one shared SASL_PLAIN-authenticated broker (ADR-0011). Production-intent: two independent per-region clusters (ADR-0001). | - | Outbox/Kafka reliability (`--fail-kafka`) |
| **Vault** (dev-mode) | Sources Postgres/Redis/Kafka credentials for all three services at runtime via `spring.config.import: vault://` (Phase 12), seeded by a one-shot `vault-seed` Compose service from the same values `scripts/seed-secrets.sh` generates. Explicitly demo-only/insecure in dev mode (SPEC.md). | - | Not itself a chaos target - out of scope for `chaos.sh` |

## Resiliency patterns (cross-reference)

See the root [SPEC.md](../../SPEC.md#resiliency-patterns-to-implement-each-independently-demonstrable)
for the authoritative pattern table and how to prove each one via `chaos.sh`. In brief, all seven:

1. Idempotency - merchant-api (no chaos flag needed; replay the same `Request-Id`)
2. Circuit breaker - merchant-api ↔ payment-network-authorizer ↔ mock auth network (`--fail-auth`)
3. Retry with backoff - network-clearing-processor → mock clearing network (`--fail-clearing`)
4. Multi-region failover - router → merchant-api (`--kill-region-a`)
5. Outbox / Kafka reliability - payment-network-authorizer → Kafka (`--fail-kafka`)
6. Database reliability - both Postgres-backed services (`--fail-db`)
7. Idempotency-store reliability - merchant-api → Redis (`--fail-redis`)

## Design decisions

Each non-obvious architectural choice is recorded as an ADR in
[docs/architecture/adr/](adr/) rather than repeated here - see that directory for the full list and
the `adr-template.md` format they follow.
