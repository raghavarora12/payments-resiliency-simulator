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
`spring.datasource.hikari.connection-timeout` down to `3000` (3s) in both database-backed services.

## Rationale

No reason was found to move away from Boot's default pool - HikariCP is generally regarded as the
faster/lower-overhead option of the two, and switching away from a Boot default adds a dependency
and a justification burden with no corresponding benefit here. What actually needed deliberate
attention was the timeout, not the pool choice: the connection-timeout tuning is what delivers the
"fail fast" half of SPEC.md's requirement - Hikari's untuned 30s default would technically still
fail eventually, but 30 seconds is not a demo-friendly "fails fast" experience for a reviewer
running `chaos.sh --fail-db` and watching the terminal. This ADR exists to record that the pool
choice was actually considered and the timeout deliberately set, not left as an unexamined default.

## Options Considered

- **Switch to Tomcat JDBC**, the pool Spring Boot used before defaulting to HikariCP at 2.0. Rejected:
  no capability gap HikariCP has that Tomcat JDBC would close for this system's needs, and switching
  away from a well-supported Boot default adds a dependency for no corresponding benefit.
- **Keep HikariCP's untuned 30s default `connection-timeout`.** Rejected: technically satisfies
  "fails eventually," but 30 seconds reads as a hang, not a fail-fast response, to a reviewer running
  `chaos.sh --fail-db` live - fails the demo-friendliness bar SPEC.md's resiliency story depends on.
- **Keep HikariCP, tune `connection-timeout` down to 3s** (chosen) - default pool, deliberately
  shortened failure window.

## Consequences

- This ADR exists to record that the pool choice was actually considered (not left as an unexamined
  default) and that the timeout was deliberately shortened, not just inherited.
- This tuning is explicitly *not* a substitute for `network-clearing-processor`'s
  manual-offset-commit/unlimited-backoff Kafka consumer behavior (ADR-0010) - a short Hikari
  timeout makes a single connection attempt fail quickly, but the retry-and-eventually-resume
  behavior during a sustained outage is a separate, deliberately different mechanism at the Kafka
  consumer layer, not something Hikari's timeout alone provides.
- Live-verified against the full Docker Compose stack in Phase 15: `chaos.sh --fail-db` now
  produces a clear `503 AUTHORIZATION_STORE_UNAVAILABLE` from the authorizer in ~4.3s, bounded by
  this 3s `connection-timeout` plus request overhead, and `--restore-db` brings both services back
  automatically with zero manual intervention (the very next request clears end-to-end within ~1s).
  Getting there required a real fix, not just this timeout tuning: `AuthorizationService`'s
  idempotency-check read (`findByRequestId`, called on every request before the write path this ADR
  concerns) had no exception handling at all, so a DB outage fell through to a generic 500 instead
  of the intended 503 - the 3s timeout was firing correctly the whole time, but the *wrong* error
  was escaping. Fixed in Phase 15 by guarding that read the same way the write path already was;
  see PLAN.md's Phase 15 section for the full root-cause writeup. Through the full merchant-api →
  authorizer path, the client sees a `504 AUTHORIZATION_TIMEOUT` at ~9.7s rather than this ADR's
  503 directly, because merchant-api's own 2s read-timeout is shorter than this 3s connection-timeout
  and fires first on each of 3 retry attempts - still bounded, still a clear typed error, flagged as
  a future tuning candidate (aligning the two independently-set timeout budgets) rather than a defect.
