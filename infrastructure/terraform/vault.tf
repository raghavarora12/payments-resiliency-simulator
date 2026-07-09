# vault.tf - Vault dev-mode as its own Fargate task/service (SPEC.md explicitly allows dev-mode in
# the cloud path too, "clearly labeled demo-only" - the same disclosure docker-compose.yaml already
# carries locally), plus the one-shot vault-seed task definition that writes secrets.tf's generated
# credentials into it. Every application service (ecs-fargate.tf) points at
# vault.internal.local:8200 via the same spring.config.import=vault:// wiring Phase 12 already
# built - no application code differs between the local and cloud paths, only where Vault happens
# to be running.

resource "aws_service_discovery_service" "vault" {
  name = "vault"
  dns_config {
    namespace_id = aws_service_discovery_private_dns_namespace.internal.id
    dns_records {
      type = "A"
      ttl  = 10
    }
    routing_policy = "MULTIVALUE"
  }
}

resource "aws_ecs_task_definition" "vault" {
  family                   = "${var.project_name}-vault"
  requires_compatibilities = ["FARGATE"]
  network_mode             = "awsvpc"
  cpu                      = var.infra_task_cpu
  memory                   = var.infra_task_memory
  execution_role_arn       = aws_iam_role.ecs_task_execution.arn

  container_definitions = jsonencode([{
    name         = "vault"
    image        = "hashicorp/vault:latest" # same image as the local demo
    portMappings = [{ containerPort = 8200, protocol = "tcp" }]
    environment = [
      { name = "VAULT_DEV_ROOT_TOKEN_ID", value = var.vault_dev_root_token }, # non-secret fixed dev value - see variables.tf's comment
      { name = "VAULT_DEV_LISTEN_ADDRESS", value = "0.0.0.0:8200" },
      { name = "VAULT_ADDR", value = "http://127.0.0.1:8200" }, # same reasoning as docker-compose.yaml: the vault CLI's own healthcheck defaults to https://127.0.0.1:8200 otherwise
      # docker-compose.yaml grants the container Linux capability IPC_LOCK (cap_add) so Vault's
      # mlock() memory-protection succeeds. Fargate does not support adding IPC_LOCK the way EC2-
      # backed ECS or plain Docker does - linuxParameters.capabilities.add has a much narrower
      # allow-list on the Fargate launch type, and IPC_LOCK isn't on it. Disabling mlock is Vault's
      # own documented workaround for exactly this constrained-environment case, and costs nothing
      # extra here: dev-mode already keeps all data unencrypted in memory with no real security
      # boundary to protect (SPEC.md's "dev-mode is demo-only, never production" disclosure already
      # covers this).
      { name = "VAULT_DISABLE_MLOCK", value = "true" },
    ]
    logConfiguration = {
      logDriver = "awslogs"
      options = {
        "awslogs-group"         = aws_cloudwatch_log_group.this.name
        "awslogs-region"        = var.aws_region
        "awslogs-stream-prefix" = "vault"
      }
    }
  }])
}

resource "aws_ecs_service" "vault" {
  name            = "${var.project_name}-vault"
  cluster         = aws_ecs_cluster.this.id
  task_definition = aws_ecs_task_definition.vault.arn
  desired_count   = 1
  launch_type     = "FARGATE"

  network_configuration {
    subnets          = aws_subnet.public[*].id
    security_groups  = [aws_security_group.internal.id]
    assign_public_ip = true
  }
  service_registries {
    registry_arn = aws_service_discovery_service.vault.arn
  }
}

# vault-seed: a task DEFINITION only, deliberately not an aws_ecs_service (there is nothing to keep
# running - it seeds Vault once and exits, same job as docker-compose.yaml's one-shot vault-seed
# service). Not auto-triggered by a Terraform provisioner (e.g. local-exec running `aws ecs
# run-task`): a provisioner would make `terraform apply` depend on the operator's local AWS CLI
# being configured against this exact account/region, and on network timing between "Vault's
# service is registered in Cloud Map" and "the seed task can resolve vault.internal.local" - a
# well-known source of Terraform-provisioner flakiness. Instead, outputs.tf prints the exact
# `aws ecs run-task` command to run by hand once `terraform apply` finishes - an explicit, visible
# manual step (documented in infrastructure/terraform/README.md), not a silent gap.
#
# `command` embeds scripts/seed-vault.sh's own literal file content via Terraform's file() function,
# rather than a re-typed copy - this is the exact same script the local demo already uses (and
# already relies on for the "one generation source, not a second independent one" requirement,
# PLAN.md Phase 12), read directly from disk so the cloud and local paths can never silently drift
# out of sync with each other.
resource "aws_ecs_task_definition" "vault_seed" {
  family                   = "${var.project_name}-vault-seed"
  requires_compatibilities = ["FARGATE"]
  network_mode             = "awsvpc"
  cpu                      = var.infra_task_cpu
  memory                   = var.infra_task_memory
  execution_role_arn       = aws_iam_role.ecs_task_execution.arn

  container_definitions = jsonencode([{
    name    = "vault-seed"
    image   = "hashicorp/vault:latest" # bundles the `vault` CLI scripts/seed-vault.sh calls - no custom image needed
    command = ["/bin/sh", "-c", file("${path.module}/../../scripts/seed-vault.sh")]
    environment = [
      { name = "VAULT_ADDR", value = "http://vault.internal.local:8200" },
      { name = "VAULT_TOKEN", value = var.vault_dev_root_token },
      { name = "KAFKA_CLIENT_USERNAME", value = var.kafka_client_username },
    ]
    secrets = [
      { name = "POSTGRES_AUTHORIZER_PASSWORD", valueFrom = aws_secretsmanager_secret.postgres_authorizer_password.arn },
      { name = "POSTGRES_CLEARING_PASSWORD", valueFrom = aws_secretsmanager_secret.postgres_clearing_password.arn },
      { name = "REDIS_PASSWORD", valueFrom = aws_secretsmanager_secret.redis_password.arn },
      { name = "KAFKA_CLIENT_PASSWORD", valueFrom = aws_secretsmanager_secret.kafka_client_password.arn },
    ]
    logConfiguration = {
      logDriver = "awslogs"
      options = {
        "awslogs-group"         = aws_cloudwatch_log_group.this.name
        "awslogs-region"        = var.aws_region
        "awslogs-stream-prefix" = "vault-seed"
      }
    }
  }])
}
