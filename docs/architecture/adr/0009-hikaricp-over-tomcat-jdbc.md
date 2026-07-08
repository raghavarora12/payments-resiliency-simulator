# ADR-0009: HikariCP kept as the connection pool, tuned for fast failure

## Status

Accepted

## Context

`chaos.sh --fail-db` needs both payment-network-authorizer and network-clearing-processor to fail
*fast* with a clear error when Postgres is unreachable - not hang waiting for a connection that will
never come, and not silently queue requests indefinitely (SPEC.md: "both services fail fast with a
clear error (or retry briefly) instead of hanging"). Whatever connection pool is used, its default
connection-acquisition timeout needed to be re-examined against that requirement rather than
trusted as-is.

Spring Boot's default connection pool (since Boot 2.0) is HikariCP; Tomcat JDBC is the other common
option historically bundled with Spring Boot's embedded Tomcat, and was the previous default before
Boot 2.0 switched away from it.

## Decision

Keep **HikariCP** (Spring Boot's default) rather than switching to Tomcat JDBC, and explicitly tune
`spring.datasource.hikari.connection-timeout` down to `3000` (3s) in both database-backed services,
rather than trusting Hikari's own default (30s) to be short enough for a demo.

## Consequences

- No reason found to move away from Boot's default pool - HikariCP is generally regarded as the
  faster/lower-overhead option of the two, and switching away from a Boot default adds a dependency
  and a justification burden with no corresponding benefit here. This ADR exists to record that the
  choice was actually considered, not left as an unexamined default.
- The connection-timeout tuning is what actually delivers the "fail fast" half of SPEC.md's
  requirement - Hikari's untuned 30s default would technically still fail eventually, but 30 seconds
  is not a demo-friendly "fails fast" experience for a reviewer running `chaos.sh --fail-db` and
  watching the terminal.
- This tuning is explicitly *not* a substitute for `network-clearing-processor`'s
  manual-offset-commit/unlimited-backoff Kafka consumer behavior (ADR-0010) - a short Hikari
  timeout makes a single connection attempt fail quickly, but the retry-and-eventually-resume
  behavior during a sustained outage is a separate, deliberately different mechanism at the Kafka
  consumer layer, not something Hikari's timeout alone provides.
- Not yet verified live against the full Docker Compose stack as of this writing (Phase 9 is
  still in progress) - `chaos.sh --fail-db` producing a clear, fast client-visible error rather than
  a hang, and `--restore-db` bringing both services back without a restart, is exactly what Phase
  15's end-to-end walkthrough needs to confirm before this can be considered proven rather than
  just configured.
