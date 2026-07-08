# ADR-0006: PostgreSQL over embedded H2, shared single container

## Status

Accepted

## Context

SPEC.md requires a genuine "database unavailable" chaos scenario (`chaos.sh --fail-db`/
`--restore-db`) that both payment-network-authorizer and network-clearing-processor must fail fast
against (not hang) and recover from automatically once the database returns. An in-process embedded
database (H2, the common lightweight default for demos) runs inside the same JVM as the service
itself - there is no way to "kill the database" independently of killing the service, which makes
the entire database-outage resiliency story undemonstrable. A service can't show it handles its
database going down while staying up itself if the database can't go down without the service also
going down.

Separately: one Postgres container for both services' databases, versus one container each. Two
containers would let `--fail-db` target one service's database independently of the other, at the
cost of a more complex compose file (two more init/healthcheck definitions, two more chaos targets)
for demo value that SPEC.md doesn't ask for - nothing in the seven resiliency patterns requires
partial-database-outage granularity.

## Decision

**PostgreSQL**, a real out-of-process container, rather than an embedded database.

**One shared container, two databases** (`authorizer_db`, `clearing_db`), rather than one Postgres
container per service.

## Rationale

An out-of-process Postgres container can be stopped independently of the two application services
that depend on it - that independence is what makes `chaos.sh --fail-db` a genuine
infrastructure-loss scenario rather than a simulated one. A service can't demonstrate handling its
database going down while staying up itself if the database can't go down without the service also
going down, which is exactly what an in-process embedded database would force.

Sharing one container across both databases keeps the compose file simpler (one fewer
init/healthcheck/chaos-target definition) for demo value SPEC.md doesn't ask for - nothing in the
seven resiliency patterns requires isolating "only the authorizer's database is down" from "only the
clearing processor's database is down" as two separately demonstrable scenarios. `--fail-db`
affecting both services simultaneously is an accepted, cheaper-to-build tradeoff for a single
mandated pattern, not a compromise on that pattern itself.

## Options Considered

- **Embedded H2** (the common lightweight demo default). Rejected: runs in-process inside the same
  JVM as the service, so there is no way to kill the database independently of the service -
  undemonstrable given SPEC.md's requirement for a genuine, fail-fast-then-recover DB-outage story.
- **One Postgres container per service** (two containers total). Considered as the more
  architecturally "correct" option matching production blast-radius separation (same reasoning as
  ADR-0001's Kafka split), but rejected for the demo specifically: it would let `--fail-db` target
  one service's database independently of the other, a granularity SPEC.md's resiliency-pattern
  table never asks for, at the cost of a materially more complex compose file.
- **One shared Postgres container, two databases** (chosen). Delivers the one mandated "database
  reliability" pattern at the lowest compose-file complexity; a production deployment would very
  likely still want separate instances (per-service or per-region) for the same blast-radius
  reasoning ADR-0001 applies to Kafka - this choice is a demo-scope simplification, not a claim that
  shared infrastructure is the production-correct answer.

## Consequences

- `chaos.sh --fail-db` is real: `docker compose stop postgres` genuinely removes database
  connectivity, and both services' HikariCP pools genuinely have to reconnect on `--restore-db` (see
  ADR-0009 for the connection-timeout tuning that makes the "fail fast" half of this observable).
- Both services' database-outage behavior is demonstrated together in one chaos command, which
  actually makes for a *clearer* demo moment (one command, two services visibly reacting) rather
  than a weaker one - the shared-container tradeoff turned out to align with, not against, the demo
  narrative.
- The accepted cost: `--fail-db` cannot isolate "only the authorizer's database is down" from "only
  the clearing processor's database is down" as two separate demonstrable scenarios. Given SPEC.md's
  resiliency-pattern table only asks for one "database reliability" pattern (not two, one per
  service), this granularity was never required.
- A production deployment of this system would very likely want two separate Postgres instances (or
  at minimum two separate RDS instances) for the same blast-radius reasoning as ADR-0001's Kafka
  split - this ADR's shared-container choice is a demo-scope simplification, not a claim that
  sharing infrastructure is the production-correct answer.
