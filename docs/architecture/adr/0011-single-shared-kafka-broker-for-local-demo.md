# ADR-0011: One shared Kafka broker for the local Docker Compose demo, not two independent clusters

## Status

Accepted for the local demo topology (Phase 9); does not supersede ADR-0001's production-intent
design. Live-verified: the full stack (all 9 non-Vault services) came up healthy simultaneously,
SASL_PLAIN auth was confirmed both accepting valid credentials and rejecting invalid ones against
the real broker, and a complete `POST /payments` → outbox → Kafka → settlement flow was proven
end-to-end through the real compose stack with a traceable `correlationId`.

## Context

ADR-0001 specifies two independent single-broker Kafka clusters (`kafka-region-a`,
`kafka-region-b`) for genuine blast-radius isolation. While wiring `docker-compose.yaml` in Phase 9,
two considerations pushed back on deploying that design literally in the local demo:

1. **Memory budget.** The full local stack is ten containers: two merchant-api JVMs, the authorizer,
   the clearing processor, Postgres, Redis, Vault, the router, and (per ADR-0001) two Kafka JVMs.
   Kafka brokers are among the heavier containers in this stack. This repository hit real OOM
   crashes during development from far lighter concurrent JVM loads (a handful of Testcontainers
   integration tests) than a ten-container `docker compose up` represents - and Docker Desktop's
   default memory allocation on a typical reviewer's machine is not a controlled, generous
   environment. SPEC.md's definition of done requires a reviewer can clone this repo and run it in
   under 5 minutes; a stack that reliably OOMs on ordinary developer hardware fails that bar
   regardless of architectural purity.
2. **Zero application-code cost either way.** `OutboxPublisher` (the producer) and
   `PaymentAuthorizedListener` (the consumer) already route strictly by **topic name**
   (`payment-authorized.region-a` / `payment-authorized.region-b`), through a single Kafka client
   each. That is already exactly correct behavior for "one broker, two topics." It would have been
   *wrong* only if the two regions genuinely lived on separate clusters and the existing single-
   client code tried to reach both - which was flagged and would have required real code changes
   (two `KafkaTemplate` beans, two listener container factories) had the two-cluster design been
   deployed as-is. Collapsing to one broker sidesteps that entirely: no source code in either
   service changed for this decision.

## Decision

The local Docker Compose demo runs **one shared Kafka broker** (`kafka`, KRaft single-node),
hosting both `payment-authorized.region-a` and `payment-authorized.region-b` as topics on that one
broker - not two independent clusters. `chaos.sh --fail-kafka`/`--restore-kafka` target this single
service. This is scoped explicitly to the **local demo topology**; ADR-0001's reasoning for genuine
per-region cluster isolation remains the documented production-intent design and is not reversed by
this decision.

## Rationale

Two considerations pushed back on deploying ADR-0001's two-cluster design literally in the local
demo: memory budget, and zero application-code cost either way.

The full local stack is ten containers, and Kafka brokers are among the heavier ones in it. This
repository hit real OOM crashes during development from far lighter concurrent JVM loads (a handful
of Testcontainers integration tests) than a ten-container `docker compose up` represents - and
Docker Desktop's default memory allocation on a typical reviewer's machine is not a controlled,
generous environment. SPEC.md's definition of done requires a reviewer can clone this repo and run
it in under 5 minutes; a stack that reliably OOMs on ordinary developer hardware fails that bar
regardless of architectural purity.

Collapsing to one broker was also free to do at the code level: `OutboxPublisher` and
`PaymentAuthorizedListener` already route strictly by **topic name**, through a single Kafka client
each - already exactly correct behavior for "one broker, two topics." It would have been *wrong*
only if the two regions genuinely lived on separate clusters and the existing single-client code
tried to reach both, which was flagged and would have required real code changes (two
`KafkaTemplate` beans, two listener container factories) had the two-cluster design been deployed as
literally specified. No source code in either service changed for this decision.

## Options Considered

- **Deploy ADR-0001's two independent per-region clusters as originally specified.** Rejected for
  the local demo: doubles the Kafka footprint on a stack that already hit real OOM crashes from far
  lighter loads, and directly threatens the "reviewer can run this in under 5 minutes" bar.
- **Drop the region-a/region-b topic split entirely, use one global topic.** Rejected: would require
  actual code changes to `OutboxPublisher`/`PaymentAuthorizedListener`'s routing logic and would lose
  the topic-level region tagging `docs/events/payment-authorized.schema.json` and the settlement
  store rely on for traceability - a larger, riskier change than collapsing the broker count alone.
- **One shared broker, two region-qualified topics** (chosen) - zero application-code change, and
  the memory savings that actually solve the reviewer-hardware problem.

## Consequences

- Halves the Kafka footprint of the local stack (one broker JVM instead of two), which is the entire
  point of this ADR.
- **The one real behavioral consequence**: `chaos.sh --fail-kafka` now takes both region topics down
  together. The local demo can no longer show "region-a's Kafka is down, region-b's clearing keeps
  running independently" as a live scenario, even though `docs/architecture/Context.md` and
  SPEC.md's architecture narrative describe that as the production-intent property. This is a real,
  disclosed gap between what the demo can show and what the documented architecture claims for a
  production deployment - not a silent one. A reviewer running the demo sees genuine outbox-backlog
  behavior during `--fail-kafka` (SPEC.md's "outbox reliability" pattern), just not the
  region-independence half of the story.
- Getting the single broker running with SASL_PLAIN authentication (D16) required working through
  several `apache/kafka` Docker image gotchas unrelated to the one-vs-two-cluster question itself:
  `KAFKA_OPTS` must be non-empty once SASL is detected (a legacy check for the older JAAS-file
  approach); `inter.broker.listener.name` needs an explicit listener even on a single node that
  never performs real inter-broker traffic (resolved by adding a dedicated internal `BROKER`
  listener rather than routing that non-existent traffic through SASL); and the image's env-var-to-
  property translator converts every underscore to a dot uniformly, which silently breaks any
  listener whose *name* itself contains an underscore (a listener literally named `SASL_PLAINTEXT`
  produces the property key `listener.name.sasl.plaintext...`, not the
  `listener.name.sasl_plaintext...` Kafka actually expects) - resolved by naming the listener
  `CLIENT` and keeping `SASL_PLAINTEXT` only as the protocol value in
  `listener.security.protocol.map`. None of these are specific to the shared-broker decision; they
  would have applied equally to each of the two clusters under ADR-0001's original design.
- If this project's Docker memory constraints are ever lifted (a CI runner or reviewer machine with
  a larger Docker allocation), reverting to ADR-0001's two-cluster design is a `docker-compose.yaml`
  and `chaos.sh` change only, not an application code change - the code was never coupled to this
  decision in the first place, which is exactly what made this simplification low-risk to make.
