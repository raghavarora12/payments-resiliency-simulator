# ADR-0012: Fargate-hosted Postgres/Redis/Kafka in the cloud path, not RDS/ElastiCache/MSK

## Status

Accepted (Phase 14, cloud deployment path only - does not apply to or change anything about the
local Docker Compose demo, which was already settled separately by D5/D13, D15, and ADR-0011).

## Context

PLAN.md's Phase 14 flagged Postgres/Redis's cloud topology as an explicitly open decision ("decide
based on cost disclaimer appetite"); Kafka's cloud topology wasn't named as a separate open decision
in the plan text at all, but needed the same call made for it too, since the application absolutely
requires a broker to run.

The candidate AWS-native managed alternatives are RDS (Postgres), ElastiCache (Redis), and MSK
(Kafka) - real production-grade services with automated backups, patching, and multi-AZ options.
Weighing them against Fargate-hosted containers has to account for: SPEC.md's explicit
cost-consciousness (Fargate already has no free tier; adding RDS/ElastiCache/MSK on top raises the
bar further), the "spin up, demo, destroy" usage pattern this whole system is built around (not a
long-running environment), and - most importantly - this system's own already-established design
philosophy for these exact three dependencies: the local demo already runs a single-instance,
no-HA Postgres container (D5/D13), a single shared Redis instance (D15), and a single shared Kafka
broker (ADR-0011), not because production-grade HA wasn't considered, but because SPEC.md frames
this whole repository as an illustrative sample of resiliency *patterns*, not a demonstration of
managed-infrastructure HA.

## Decision

Postgres, Redis, and Kafka all run as Fargate-hosted containers in the Terraform-provisioned cloud
path (`infrastructure/terraform/data-services.tf`), not RDS, ElastiCache, or MSK.

## Rationale

- **Provisioning/teardown speed.** RDS instances typically take several minutes to create and
  delete; MSK cluster creation can take considerably longer. A Fargate task starts and stops in
  well under a minute. Given this system's "spin up, demo, destroy" usage pattern, that difference
  directly affects how practical - and how cheap - a short review session actually is.
- **Cost.** RDS (even the smallest instance class) and MSK (which bills per broker-hour with a much
  higher minimum footprint than a single small container) both carry a materially higher baseline
  cost than an equivalently-sized Fargate task. Minimizing the always-on-while-running cost floor
  matters more here, given this project's cost-disclaimer commitment
  (`infrastructure/terraform/README.md`), than it would in an actual production system being
  optimized for durability over cost.
- **Stack simplicity.** Keeping the entire compute layer to ECS Fargate - no RDS subnet groups, no
  MSK cluster/broker configuration, no ElastiCache parameter groups - means one AWS service family
  to reason about, one IAM permission surface, one thing to confirm is fully gone before considering
  a demo session's `terraform destroy` complete (Phase 15's definition of done).
- **Internal consistency.** Introducing RDS Multi-AZ or an MSK cluster in the cloud path while the
  local demo runs single-instance everything would model a kind of infrastructure resilience this
  project doesn't attempt to demonstrate anywhere else - for dependencies whose *application-level*
  resiliency handling (circuit breakers, retries, fail-closed idempotency, the actual subject of
  this repository) is unaffected either way.
- **Parity with the local demo.** Application services reach `postgres-authorizer.internal.local`,
  `kafka.internal.local`, etc. via Cloud Map DNS - the same shape as Docker Compose's per-service DNS
  names. Keeping each dependency as "a container" rather than "a managed service with a different
  connection/auth model" minimizes what differs between the local and cloud paths; notably, Vault
  wiring (ADR-0008/Phase 12) is completely unchanged either way.

## Options Considered

- **RDS Postgres + ElastiCache Redis + MSK Kafka** (the full managed-services option). Rejected:
  slower provision/destroy, materially higher baseline cost (especially MSK), and more Terraform
  surface for a system whose own local-demo design already doesn't attempt the HA/durability these
  services exist to provide. This would be the right choice for an actual production deployment -
  explicitly not what this repository is (SPEC.md's "illustrative sample" framing).
- **A mix** (e.g. RDS for Postgres specifically, since it reads as the most "database-like"
  dependency, Fargate for Redis/Kafka). Rejected for consistency: introducing one managed service
  and not the others means maintaining two different connection/credential patterns for no clear
  benefit, undermining the "one AWS service family" simplicity argument above.
- **Fargate-hosted containers for all three** (chosen) - fastest and cheapest to stand up and tear
  down, and structurally consistent with every decision this system has already made about these
  same three dependencies locally.

## Consequences

- No automated backups, no Multi-AZ failover, no managed patching for any of these three
  dependencies in the cloud path - identical to the local demo's own posture, and an explicit,
  disclosed gap versus a genuine production deployment (which should use RDS/ElastiCache/MSK, or
  equivalents, with real HA configured).
- Postgres specifically also deviates from ADR-0006's one-shared-container/two-databases local
  design, running as two separate single-database Fargate tasks instead - a distinct, separately
  documented tradeoff (`data-services.tf`'s own header comment), driven by Fargate having no simple
  bind-mount equivalent for the local init script, not by this ADR's managed-vs-container decision.
- No durable storage is attached to Postgres/Redis/Kafka's Fargate tasks (no EFS-backed volume) -
  data does not survive a task restart/replacement. Acceptable for a short demo session that ends in
  `terraform destroy` anyway, but worth naming explicitly: an ECS-initiated task replacement (e.g.
  recovering from a failed health check) mid-demo would lose all data, unlike RDS/ElastiCache/MSK's
  durable-by-default storage.
- Reversing this decision later - if this stack were ever adapted into a longer-lived environment -
  is scoped entirely to `data-services.tf` (swapping in `aws_db_instance`/`aws_elasticache_cluster`/
  `aws_msk_cluster` resources), not an application-code change: every app service already reaches
  these dependencies by a stable Cloud Map DNS name with credentials sourced from Vault, never a
  hardcoded RDS/ElastiCache/MSK endpoint shape.
