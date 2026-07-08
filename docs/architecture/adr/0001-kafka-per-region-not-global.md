# ADR-0001: Kafka split per region, not a single global cluster

## Status

Accepted (production-intent design; see ADR-0011 for the local-demo topology that currently ships)

## Context

`payment-network-authorizer` is a singleton service (SPEC.md) - there's only ever one instance,
regardless of which region (`region-a`/`region-b`) originated the request. Its `OutboxPublisher`
publishes one `PaymentAuthorized` event per approved authorization, tagged with the originating
region (PLAN.md D3: `payment-authorized.region-a` / `payment-authorized.region-b`).

Because the authorizer is a singleton, splitting Kafka by region can't be justified by "routing to
different consumers" - `network-clearing-processor` is also a singleton, consuming both topics
under one consumer group. The only reason to split Kafka per region at all is **blast-radius
isolation**: a real payments platform at this scale would not want a single Kafka outage to take
down clearing for every region simultaneously. If region-a's Kafka infrastructure degrades (a
regional AWS/GCP outage, a bad broker config push scoped to one region, etc.), region-b's
authorizations should keep flowing to region-b's clearing pipeline uninterrupted.

## Decision

Kafka topology is two independent Kafka clusters, one per region (`kafka-region-a`,
`kafka-region-b`), each single-broker KRaft mode (no Zookeeper) for the demo's scale. Topic naming
stays region-qualified (`payment-authorized.region-a` on the region-a cluster, and so on) rather
than a single global topic with a region field, so the blast-radius property is structural (a
region's events physically cannot reach the other region's broker) rather than relying on consumers
to filter correctly.

## Consequences

- A region's Kafka outage is contained to that region's clearing pipeline - the other region's
  authorizations keep publishing and clearing normally. This is the property production
  correctness actually depends on, not just topic-level filtering.
- `payment-network-authorizer` and `network-clearing-processor` each need Kafka client
  configuration capable of reaching two independent clusters (not just a comma-separated bootstrap
  list into one cluster, which only provides alternate entry points into the *same* cluster).
- Doubles the Kafka footprint (two broker processes) compared to a single shared cluster - this is
  exactly the tradeoff ADR-0011 revisits for the local Docker Compose demo, where running two Kafka
  JVMs alongside eight other containers proved infeasible on a typical reviewer's Docker memory
  budget. ADR-0011's single-shared-broker topology is a disclosed, demo-scope-only reduction of
  this decision, not a reversal of the reasoning above - a production deployment of this system
  should still split Kafka per region.
