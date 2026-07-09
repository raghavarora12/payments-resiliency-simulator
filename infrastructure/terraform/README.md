# Terraform - optional cloud deployment (AWS ECS Fargate)

This deploys the Payments Resiliency Simulator to AWS instead of running it locally via Docker
Compose. **It is explicitly optional** (SPEC.md) - a Compose-only review is complete and sufficient
on its own; nothing about the local demo depends on this directory existing.

## Cost disclaimer - read before running `terraform apply`

**AWS Fargate has no free tier.** Unlike EC2's 750-hours/month-for-12-months allowance, Fargate is
pay-per-second compute from the first task onward - this stack starts costing money the moment
`terraform apply` finishes, not after some threshold.

Rough estimate for this stack running in `us-east-1` (check
[AWS's current pricing](https://aws.amazon.com/fargate/pricing/) - these numbers move):

| Resource | Approx. hourly cost |
|---|---|
| 9 Fargate tasks (4 app services + 4 infra containers + Vault, `~3.25 vCPU` / `~7 GB` combined) | ~$0.16/hr |
| Application Load Balancer (base charge + LCU) | ~$0.03/hr |
| Secrets Manager (5 secrets, immediate-delete on destroy - see `secrets.tf`) | ~$0.01/hr while running |
| ECR image storage | negligible for a short session |
| NAT Gateway | **$0** - deliberately not used (`vpc.tf`'s comment explains why) |

**Total: roughly $0.20/hour while the stack is up.** A typical short demo session (spin up, run
through the resiliency patterns, tear down within an hour) costs well under $1. Leaving it running
for days would not.

**Run `terraform destroy` as soon as the demo session is over.** This is not optional cleanup - it is
the step that stops billing. Confirm it completed (an empty `terraform plan` afterward, or checking
the AWS console for lingering ECS/ALB/Secrets Manager resources) before considering a cloud demo
session complete, per PLAN.md's Phase 15 definition of done.

## What this deploys

- A dedicated VPC (2 public subnets across 2 AZs, no NAT Gateway - see `vpc.tf`).
- One ECS Fargate cluster running 9 tasks: the 3 application services (`merchant-api` x2,
  `payment-network-authorizer`, `network-clearing-processor`), Postgres (as 2 single-database
  tasks - see `data-services.tf`'s comment on why this differs from the local demo's one-shared-
  container design), Redis, Kafka (single broker, matching ADR-0011), and Vault (dev-mode). Postgres/
  Redis/Kafka run as Fargate containers rather than RDS/ElastiCache/MSK - see ADR-0012 for why.
- An Application Load Balancer fronting both `merchant-api` regions in one target group - **native
  ALB routing, no Nginx container** (SPEC.md). No certificate is configured by default, so the ALB
  serves plain HTTP; supply `certificate_arn` to enable HTTPS (see `alb.tf`).
- AWS Cloud Map private DNS (`*.internal.local`) for service-to-service discovery - the cloud
  equivalent of Docker Compose's automatic per-service DNS names.
- Every real credential (Postgres, Redis, Kafka SASL) generated once via `random_password` and
  stored in Secrets Manager (`secrets.tf`), then written into Vault by a one-shot ECS task
  (`vault.tf`) that runs the exact same `scripts/seed-vault.sh` the local demo uses - every
  application service fetches its secrets from Vault at runtime via the same
  `spring.config.import=vault://` wiring built in Phase 12. **No application code differs between
  the local and cloud paths.**

See each `.tf` file's own header comment for what it covers and why it's split out the way it is -
this expands on SPEC.md's originally-named 6 files (`main`/`variables`/`outputs`/`vpc`/
`ecs-fargate`/`vault.tf`) into a few more, smaller, single-purpose files (documented in `main.tf`
and in PLAN.md's Phase 14 notes) rather than cramming the ALB, ECR, secrets, and 3 infrastructure
containers all into one already-large `ecs-fargate.tf`.

## Deploying

Requires an AWS account, credentials configured for the Terraform AWS provider (e.g. `aws
configure` or environment variables), and Docker installed locally to build images.

```
# 1. Provision the VPC/ECS/ALB/Secrets Manager/ECR resources (no app images running yet - the ECS
#    services will fail to start until step 2 pushes real images).
terraform init
terraform plan
terraform apply

# 2. Build and push the 3 custom service images - Terraform provisions the ECR repos but does not
#    build or push images itself (see ecr.tf's comment on why). Run from the repo root:
aws ecr get-login-password --region <region> | docker login --username AWS --password-stdin <account-id>.dkr.ecr.<region>.amazonaws.com

docker build -f services/merchant-api/Dockerfile -t <ecr-url-from-output>/merchant-api:latest .
docker push <ecr-url-from-output>/merchant-api:latest
# ... repeat for payment-network-authorizer and network-clearing-processor (see
#     `terraform output ecr_repository_urls` for the exact repo URLs)

# 3. Force the ECS services to pick up the newly-pushed images (or just wait - the initial
#    `terraform apply` already created them, they'll be in a failed/restarting state until an image
#    exists to pull).
aws ecs update-service --cluster <cluster-name> --service <project>-merchant-api-region-a --force-new-deployment
# ... repeat for the other 3 app services

# 4. Seed Vault - required before any app service can fetch its secrets and start successfully.
#    Run the exact command from:
terraform output vault_seed_run_task_command

# 5. Confirm it's up.
curl http://$(terraform output -raw alb_dns_name)/payments -X POST \
  -H "Content-Type: application/json" -H "Request-Id: $(uuidgen)" \
  -d '{"amount": 10.00, "cardToken": "tok_synthetic_0000000000000000"}'

# 6. Tear it down when done - see the cost disclaimer above.
terraform destroy
```

## Simulating chaos.sh scenarios in the cloud

`chaos.sh` itself targets `docker compose`/local admin-endpoint ports and is not meant to run
against this cloud deployment. The same resiliency stories can still be demonstrated manually via
the AWS CLI/console, using `terraform output ecs_cluster_name`:

- **Multi-region failover**: `aws ecs update-service --cluster <cluster> --service
  <project>-merchant-api-region-a --desired-count 0` (then `--desired-count 1` to restore) - the ALB
  target group deregisters the stopped region's task automatically.
- **Database/Kafka/Redis outage**: set the corresponding service's `--desired-count 0`/`1`.
- **Circuit breaker / retry**: the admin `/admin/chaos/*` endpoints (management ports 9090/9091) are
  reachable from within the VPC (not the public internet, by design - see `ecs-fargate.tf`'s header
  comment) - reach them via ECS Exec into another task in the same security group, or a bastion.

## Known simplifications versus the local demo (all disclosed, none silent)

- **Postgres runs as two single-database Fargate tasks**, not ADR-0006's one-shared-container
  design - Fargate has no simple bind-mount equivalent for the local init script that creates the
  second database/role. See `data-services.tf`'s comment.
- **No NAT Gateway** - every task runs in a public subnet with security groups (not subnet
  placement) as the access boundary. See `vpc.tf`'s comment. A production deployment should use
  private subnets + NAT or VPC endpoints instead.
- **Regions are simulated logically within one AWS region**, not real cross-region AWS
  infrastructure - consistent with SPEC.md's explicit disclaimer, matching the local demo's own
  single-shared-Kafka-broker topology (ADR-0011).
- **No HTTPS by default** - the ALB serves plain HTTP unless `certificate_arn` is supplied, since a
  real ACM certificate needs a domain to validate against that this stack doesn't assume. TLS
  termination at the ALB is fully wired (`alb.tf`) and activates the moment a certificate is
  provided.
- **Not live-tested against a real AWS account** as part of building this (see PLAN.md's Phase 14
  notes) - `terraform fmt`/`init`/`validate` were run; `plan`/`apply` were not, at the user's
  explicit direction, since a live deployment bills real money and needs real AWS credentials. Treat
  this as reviewed-but-unexercised infrastructure code until a real `apply` confirms it end-to-end.
