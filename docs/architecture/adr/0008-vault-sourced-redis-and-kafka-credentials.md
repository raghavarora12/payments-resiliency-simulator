# ADR-0008: Redis and Kafka authenticated and Vault-sourced, not just Postgres

## Status

Accepted and implemented (Vault wiring landed in Phase 12 - see Consequences)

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
`scripts/seed-secrets.sh`) and sourced from Vault at runtime (Phase 12), extending the same
Vault-backed-credential pattern used for Postgres (D10) to the two non-relational dependencies.

## Rationale

"Only reachable internally" is exactly the assumption behind two of the most common real-world
data-plane breaches: an internal network boundary is not a substitute for authentication, because
internal networks get breached, misconfigured, or exposed by an unrelated mistake elsewhere in the
stack (a debug port left open, a misconfigured security group, a compromised adjacent container).
Redis and Kafka specifically have a well-documented history of exactly this failure mode in the
wild - unauthenticated instances reachable from somewhere they shouldn't have been. Extending an
already-required pattern (Vault-sourced credentials, mandatory for Postgres) to two more
dependencies is also materially cheaper than introducing authentication as a new concept twice - one
secret-seeding mechanism, one Vault KV layout convention, reused three times.

## Options Considered

- **Leave Redis/Kafka unauthenticated**, relying on the Docker-internal network boundary as the only
  protection. Rejected: an internal-only network is not a security boundary against misconfiguration,
  a debug port left open, or a compromised adjacent container - exactly the failure mode behind
  well-documented real-world Redis/Kafka breaches.
- **Authenticate Postgres only, leave Redis/Kafka open** (the state of the system before this
  decision). Rejected: no principled reason to hold the relational store to a higher bar than the
  other two dependencies - all three sit on the same internal network with the same threat model.
- **Vault-sourced credentials for all three dependencies** (chosen) - one consistent
  secret-management pattern, no internal dependency running unauthenticated.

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
  consumed directly by `docker-compose.yaml`. This ADR originally documented the *target*
  authenticated topology (D16) and the decision to eventually source these values from Vault, not a
  claim that Vault was already wired into request-time credential resolution.
- **Phase 12 landed this.** `scripts/seed-vault.sh` writes the exact same `.env`-generated values
  (never a second, independently-generated set) into Vault KV v2 at `secret/<service-name>`, run by
  a one-shot `vault-seed` Compose service gated on `vault: condition: service_healthy` and gating,
  in turn, all three app services via `condition: service_completed_successfully` - Compose's own
  dependency graph guarantees secrets exist in Vault before any service tries to fetch them at boot,
  rather than a Makefile racing a host-side seed script against container startup. Each service now
  sets `spring.config.import: vault://` (Spring Cloud's config-data loader, the current replacement
  for a bootstrap.yml - see application.yml's own comment for why) and
  `spring.cloud.vault.enabled: ${VAULT_ENABLED:false}`, defaulting to disabled so local `bootRun`
  without Docker/Vault is unaffected. Live-verified: Postgres, Kafka SASL_PLAIN, and Redis
  `requirepass` credentials are now genuinely fetched from Vault at startup (confirmed via each
  service's `VaultStartupLogger`, which logs presence only, never values), and a full request -
  `POST /payments` through the router, including a byte-identical idempotent replay - succeeded
  end-to-end on the Vault-sourced credential path.
- `docker-compose.yaml`'s Kafka SASL configuration surfaced several env-var-translation gotchas
  specific to the `apache/kafka` Docker image (a listener literally named `SASL_PLAINTEXT` breaks
  the image's underscore-to-dot property translator; `KAFKA_OPTS` and
  `sasl.mechanism.inter.broker.protocol` have legacy requirements even for a single-node broker with
  no real inter-broker traffic) - authentication was not free to add, but the cost was in Kafka's
  own Docker packaging quirks, not in the underlying SASL_PLAIN mechanism itself.
