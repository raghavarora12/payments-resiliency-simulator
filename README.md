# Payments Resiliency Simulator

A sample payments platform that demonstrates how a high-availability payments system stays up
through the failures that actually happen to one: a slow downstream network, a dead database, a
lost region, an unreachable message broker. Three Spring Boot services simulate the synchronous
authorization / asynchronous clearing split real payment networks use, fronted by an active-active
router across two simulated regions, with seven independent resiliency patterns (idempotency,
circuit breakers, retry with backoff, multi-region failover, outbox/Kafka reliability, database
reliability, and idempotency-store reliability) each provable on demand via a single chaos script.

This is an **illustrative sample**, built to show resiliency-engineering patterns hands-on - it is
not a reproduction of any specific production payments system, and does not integrate with any real
payment network.

## Architecture

```mermaid
flowchart LR
    Client([Merchant / API client])
    System[Payments Resiliency Simulator]
    Client -- "POST /payments, GET /payments/{id}" --> System
```

One public surface (`POST /payments`, `GET /payments/{id}`) fronts everything else: an active-active
router, two merchant-api regions, an internal synchronous authorization call, a transactional
outbox publishing to Kafka, and an asynchronous clearing/settlement processor. The full C4 container
diagram, component table, and resiliency-pattern cross-reference live in
[docs/architecture/Context.md](docs/architecture/Context.md).

## 60-Second Demo

*Placeholder - the full narrated walkthrough (with a confirmed "zero failed requests during
failover" result) is written in Phase 15, once every resiliency pattern has been re-verified
end-to-end against a clean checkout.* The shape it will take:

```
make demo                                          # bring up every service, run a load-test burst
./load-test.sh --duration 60 --rate 2 &             # start sustained traffic in the background
./chaos.sh --kill-region-a                          # kill one region mid-traffic
# ... watch load-test.sh's live pass/fail counter - failover should be invisible to the client
./chaos.sh --restore-region-a
```

Each of the seven resiliency patterns can be triggered individually via `./chaos.sh <flag>` - run
`./chaos.sh --help` for the full list, or see [chaos.sh](chaos.sh) itself, where every line is
commented.

## Running it

### Docker Compose (primary path)

Requires Docker and Docker Compose.

```
make demo      # seeds secrets, builds images, starts all services, runs a load-test burst
make logs      # tail every service's logs together
make down      # stop and remove all containers (secrets in .env are left untouched)
```

`make demo` is equivalent to, in order: `scripts/seed-secrets.sh` (generates Postgres/Redis/Kafka
credentials once into a git-ignored `.env`), a sequential `docker compose build` per service
(concurrent builds were found to exhaust memory on a resource-constrained Docker Desktop VM - see
PLAN.md's Phase 9 notes), `docker compose up -d --wait`, then `./load-test.sh`. If `make` isn't
available (e.g. a plain Windows shell), run those steps directly - see the `Makefile` for the exact
commands.

Once running: `POST http://localhost:8080/payments` with a `Request-Id` header (a UUID) and a JSON
body (`amount`, `cardToken`) - see
[docs/api/merchant-api.openapi.yaml](docs/api/merchant-api.openapi.yaml) for the full contract.

### Running tests (no Docker required for unit tests)

```
./gradlew test    # or: make test
```

Some integration tests use Testcontainers and do spin up their own ephemeral Docker containers
(real Redis/Postgres/Kafka) - only the plain unit tests are Docker-independent.

### Cloud deployment (optional)

An AWS ECS Fargate deployment via Terraform is planned as an explicitly optional path (PLAN.md
Phase 14) - **not yet implemented** in this repository. Docker Compose is the primary, complete way
to run this system; a Compose-only review is sufficient. When added, Fargate has no free tier
(pay-per-second compute), and `infrastructure/terraform/README.md` will carry an estimated
per-session dollar cost plus a `terraform destroy` reminder before any deployment is considered
complete.

## Design decisions

Every non-obvious architectural choice - why Kafka is split per region, why Resilience4j over
alternatives, why idempotency is checked at two layers, why Redis stays a single shared instance and
fails closed, and more - is recorded as an ADR in
[docs/architecture/adr/](docs/architecture/adr/), rather than repeated here.

## Documentation map

| What | Where |
|---|---|
| Scope and behavior (source of truth) | [SPEC.md](SPEC.md) |
| Code/process standards | [CLAUDE.md](CLAUDE.md) |
| Build roadmap and phase-by-phase notes | [PLAN.md](PLAN.md) |
| Architecture (C4 diagrams, component table) | [docs/architecture/Context.md](docs/architecture/Context.md) |
| Architecture decision records | [docs/architecture/adr/](docs/architecture/adr/) |
| Sequence diagrams (sync auth, async clearing) | [docs/sequence/](docs/sequence/) |
| REST API contracts | [docs/api/](docs/api/) |
| Kafka event schema | [docs/events/](docs/events/) |
| Per-service READMEs | `services/*/README.md`, [router/README.md](router/README.md) |
