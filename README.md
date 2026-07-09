# Payments Resiliency Simulator

![Java](https://img.shields.io/badge/Java-17-ED8B00?logo=openjdk&logoColor=white)
![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4-6DB33F?logo=springboot&logoColor=white)
![Resilience4j](https://img.shields.io/badge/Resilience4j-circuit%20breaker%20%7C%20retry-orange)
![Kafka](https://img.shields.io/badge/Apache%20Kafka-SASL__PLAIN-000000?logo=apachekafka&logoColor=white)
![Docker Compose](https://img.shields.io/badge/Docker%20Compose-9%20services-2496ED?logo=docker&logoColor=white)
![Terraform](https://img.shields.io/badge/Terraform-AWS%20Fargate-7B42BC?logo=terraform&logoColor=white)

**A payments platform engineered around a 99.999%-availability target — then chaos-tested, live,
to prove it survives failure instead of just claiming to.**

Three Spring Boot services split synchronous authorization from asynchronous clearing - the same
shape real payment networks use - fronted by an active-active router across two regions, backed by
Kafka, PostgreSQL, Redis, and HashiCorp Vault. Seven resiliency patterns (idempotency, circuit
breakers, retry with backoff, multi-region failover, outbox/Kafka reliability, database reliability,
idempotency-store reliability) are each independently provable on demand via one chaos script - not
just implemented and hoped to work.

**The proof, not just the pitch.** A full live-verification pass against the running Docker Compose
stack caught two real, previously-undetected bugs - a circuit breaker that was silently never
engaging, and a database outage returning the wrong HTTP status - both root-caused, fixed, and
re-verified live, not just written down and moved past. The full evidence trail, including the
diagnostic path for each bug, is in [`docs/test-reports/`](docs/test-reports/) and
[`PLAN.md`](PLAN.md)'s Phase 15.

*This is an illustrative sample built to demonstrate resiliency-engineering patterns hands-on - not
a reproduction of any specific production payments system, and it integrates with no real payment
network.*

## How this was built

Built with [Claude Code](https://claude.ai/code) (Anthropic's agentic CLI) under continuous human
direction - not prompt-and-pray. The process, in order: a spec written before any code existed
([SPEC.md](SPEC.md)), a standards file the AI was held to on every file it touched
([CLAUDE.md](CLAUDE.md)), a 17-phase build plan with every non-trivial architectural tradeoff
decided explicitly and recorded ([PLAN.md](PLAN.md)), contract-first APIs (OpenAPI specs and event
schemas written before the code that implements them), and a live verification pass against the
running system that caught two real, previously-undetected bugs through systematic root-causing -
not "the tests are green, ship it" (see [docs/test-reports/](docs/test-reports/)).

The skill on display isn't "can this system type Java." It's directing a multi-week, multi-service
build: making the architecture calls that matter (Kafka topology, credential handling, timeout
budgets), knowing which claims to trust and which to verify live, and catching subtle failures - a
circuit breaker that silently never engaged, a wrong HTTP status on a database outage - that a
"tests are green" bar would have missed entirely.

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

Confirmed live in Phase 15 against a running Docker Compose stack, not just designed:

```
make demo                                          # bring up every service, run a load-test burst
./load-test.sh --duration 40 --rate 3 &             # start sustained traffic in the background
./chaos.sh --kill-region-a                          # kill one region mid-traffic
# ... watch load-test.sh's live pass/fail counter - failover should be invisible to the client
./chaos.sh --restore-region-a
```

A real run of this exact sequence produced **16 passed, 0 failed** for the full duration, spanning
the moment region-a was killed and the moment it was restored - the router's passive health checks
plus `proxy_next_upstream` retried every in-flight request against region-b transparently, with
zero client-visible errors. [`docs/test-reports/phase-15-verification.html`](docs/test-reports/phase-15-verification.html)
has the full run-by-run evidence for all seven patterns, including the two real bugs this pass
caught, root-caused, and fixed.

Each of the seven resiliency patterns can be triggered individually via `./chaos.sh <flag>` - run
`./chaos.sh --help` for the full list, or see [chaos.sh](chaos.sh) itself, where every line is
commented. All seven were independently live-verified in Phase 15:

| Pattern | Verified result |
|---|---|
| Idempotency | Same `Request-Id` + same body -> byte-identical cached response; same `Request-Id` + different body -> `409` |
| Circuit breaker | `--fail-auth` opens both the authorizer's `mock-auth-network` breaker *and* merchant-api's own `authorizer` breaker (`CallNotPermittedException` observed on both sides); `--restore-auth` closes both |
| Retry with backoff | `--fail-clearing` exhausts 3 retries (~3.6s, exponential backoff) then records a `FAILED` settlement; `--restore-clearing` clears normally again |
| Multi-region failover | `--kill-region-a` mid-traffic: 16/16 requests still passed, 0 failures; `--restore-region-a` brings it back |
| Outbox / Kafka reliability | `--fail-kafka`: client requests kept succeeding (4/4 approved), outbox backlog grew to 4 unpublished rows; `--restore-kafka` drained it to 0 and all 4 settled `CLEARED` |
| Database reliability | `--fail-db`: both services return a clear, typed error (not a hang); `--restore-db` reconnects automatically and the very next request clears end-to-end |
| Idempotency-store reliability | `--fail-redis`: merchant-api fails closed with `503 IDEMPOTENCY_STORE_UNAVAILABLE`; `--restore-redis` resumes normal idempotency checks |

Resource usage during a real `make demo` + sustained load-test run on this project's own
memory-constrained dev environment (Docker Desktop capped around 2.8GB):

![Docker Desktop resource usage during load-test](docs/test-reports/docker-containers-view.jpg)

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

An AWS ECS Fargate deployment via Terraform (PLAN.md Phase 14, `infrastructure/terraform/`) is
implemented and `fmt`/`init`/`validate` all pass clean, but has not been deployed against a real AWS
account (`plan`/`apply` were deliberately not run - see `infrastructure/terraform/README.md`'s
"known simplifications" section). Docker Compose is the primary, complete way to run this system; a
Compose-only review is sufficient. Fargate has no free tier (pay-per-second compute) -
`infrastructure/terraform/README.md` carries the estimated per-session dollar cost and a
`terraform destroy` reminder for anyone who does deploy it.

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
