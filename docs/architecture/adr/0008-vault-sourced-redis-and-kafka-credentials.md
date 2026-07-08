# ADR-0008: Redis and Kafka authenticated and Vault-sourced, not just Postgres

## Status

Accepted (Vault wiring itself lands in Phase 12 - see Consequences)

## Context

Postgres credentials were always going to be real, generated, per-service values (least-privilege
roles, ADR-0006) rather than a shared superuser password - that much isn't in question for any
database-backed service. The open question was whether to extend the same discipline to Redis and
Kafka, or let them run unauthenticated on the grounds that they're only reachable on the
Docker-internal network, not exposed to the internet.

"Only reachable internally" is exactly the assumption behind two of the most common real-world
data-plane breaches: an internal network boundary is not a substitute for authentication, because
internal networks get breached, misconfigured, or exposed by an unrelated mistake elsewhere in the
stack (a debug port left open, a misconfigured security group, a compromised adjacent container).
Redis and Kafka specifically have a well-documented history of exactly this failure mode in the
wild - unauthenticated instances reachable from somewhere they shouldn't have been.

## Decision

Redis runs with `requirepass`, Kafka runs with SASL_PLAIN - both credentials generated once (by
`scripts/seed-secrets.sh`) and intended to be sourced from Vault at runtime in production use,
extending the same Vault-backed-credential pattern already planned for Postgres (D10) rather than
treating infrastructure authentication as optional for the two non-relational dependencies.

## Consequences

- No internal dependency in this system runs unauthenticated, even though every one of them is
  Docker-internal-only in the local demo topology - the credential requirement doesn't get weaker
  just because the network boundary looks safe today.
- Extending an existing pattern (Vault-sourced credentials, already required for Postgres) to two
  more dependencies is materially cheaper than introducing authentication as a new concept twice -
  one secret-seeding mechanism, one Vault KV layout convention, reused three times.
- As of Phase 9, all three services still read Redis/Kafka/Postgres credentials from plain
  environment variables (`spring.cloud.vault.enabled: false` in every service's
  `application.yml`), generated once by `scripts/seed-secrets.sh` into a git-ignored root `.env`
  consumed directly by `docker-compose.yaml`. This ADR documents the *target* authenticated
  topology (D16) and the decision to eventually source these values from Vault, not a claim that
  Vault is already wired into request-time credential resolution - that's Phase 12's job, which
  will point every service at the same secret values this phase already generated, rather than
  generating a second, inconsistent set.
- `docker-compose.yaml`'s Kafka SASL configuration surfaced several env-var-translation gotchas
  specific to the `apache/kafka` Docker image (a listener literally named `SASL_PLAINTEXT` breaks
  the image's underscore-to-dot property translator; `KAFKA_OPTS` and
  `sasl.mechanism.inter.broker.protocol` have legacy requirements even for a single-node broker with
  no real inter-broker traffic) - authentication was not free to add, but the cost was in Kafka's
  own Docker packaging quirks, not in the underlying SASL_PLAIN mechanism itself.
