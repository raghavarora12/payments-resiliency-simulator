Sequence diagrams for the sync-authorization / async-clearing request flow (optional, referenced
from [../architecture/Context.md](../architecture/Context.md)). Added during Phase 11 of PLAN.md.

- [sync-authorization.md](sync-authorization.md) - `POST /payments` happy path and idempotent replay
- [async-clearing.md](async-clearing.md) - outbox → Kafka → settlement, plus the database-outage
  mid-consumption scenario (ADR-0010)
