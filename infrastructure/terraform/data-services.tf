# data-services.tf - Postgres, Redis, and Kafka as their own Fargate tasks, not RDS/ElastiCache/MSK
# - see ADR-0012 for the full reasoning (provisioning/teardown speed, cost, stack simplicity, and
# consistency with this system's own already-established single-instance/no-HA posture for these
# same three dependencies locally). Every app service reaches these by Cloud Map private DNS name
# (e.g. "kafka.internal.local") - the cloud equivalent of Docker Compose's automatic per-service DNS
# names on its bridge network.
#
# One deliberate, disclosed deviation from the local topology: Postgres runs as TWO separate
# single-database Fargate tasks/services here (authorizer-db, clearing-db) instead of ADR-0006's
# one-shared-container/two-databases design. Locally, the second database/role is created by
# postgres/init/01-create-clearing-db.sh, mounted into docker-entrypoint-initdb.d via a bind mount -
# Fargate has no equivalent of a local bind mount (it would need EFS, or baking a 4th custom image
# just to embed one init script). Two single-database Postgres tasks avoids that entirely using only
# the stock postgres:16-alpine image's own POSTGRES_DB/POSTGRES_USER bootstrap mechanism - this is
# exactly the "one container per service" alternative ADR-0006 already considered and rejected for
# the LOCAL demo (for compose-file-simplicity reasons that don't apply here); adopting it for the
# cloud path is a different, cloud-specific tradeoff, not a silent reversal of that ADR.

resource "aws_service_discovery_private_dns_namespace" "internal" {
  name = "internal.local"
  vpc  = aws_vpc.this.id
}

resource "random_id" "kafka_cluster_id" {
  byte_length = 16
}

# ---- Postgres: authorizer_db ----

resource "aws_service_discovery_service" "postgres_authorizer" {
  name = "postgres-authorizer"
  dns_config {
    namespace_id = aws_service_discovery_private_dns_namespace.internal.id
    dns_records {
      type = "A"
      ttl  = 10
    }
    routing_policy = "MULTIVALUE"
  }
}

resource "aws_ecs_task_definition" "postgres_authorizer" {
  family                   = "${var.project_name}-postgres-authorizer"
  requires_compatibilities = ["FARGATE"]
  network_mode             = "awsvpc"
  cpu                      = var.infra_task_cpu
  memory                   = var.infra_task_memory
  execution_role_arn       = aws_iam_role.ecs_task_execution.arn

  container_definitions = jsonencode([{
    name         = "postgres"
    image        = "postgres:16-alpine" # same image the local demo uses (docker-compose.yaml) - no cloud-specific variant needed
    portMappings = [{ containerPort = 5432, protocol = "tcp" }]
    environment = [
      { name = "POSTGRES_USER", value = "authorizer" },
      { name = "POSTGRES_DB", value = "authorizer_db" },
    ]
    secrets = [
      { name = "POSTGRES_PASSWORD", valueFrom = aws_secretsmanager_secret.postgres_authorizer_password.arn },
    ]
    logConfiguration = {
      logDriver = "awslogs"
      options = {
        "awslogs-group"         = aws_cloudwatch_log_group.this.name
        "awslogs-region"        = var.aws_region
        "awslogs-stream-prefix" = "postgres-authorizer"
      }
    }
  }])
}

resource "aws_ecs_service" "postgres_authorizer" {
  name            = "${var.project_name}-postgres-authorizer"
  cluster         = aws_ecs_cluster.this.id
  task_definition = aws_ecs_task_definition.postgres_authorizer.arn
  desired_count   = 1
  launch_type     = "FARGATE"

  network_configuration {
    subnets          = aws_subnet.public[*].id
    security_groups  = [aws_security_group.internal.id]
    assign_public_ip = true # no NAT gateway in this stack - see vpc.tf's comment
  }
  service_registries {
    registry_arn = aws_service_discovery_service.postgres_authorizer.arn
  }
}

# ---- Postgres: clearing_db ----

resource "aws_service_discovery_service" "postgres_clearing" {
  name = "postgres-clearing"
  dns_config {
    namespace_id = aws_service_discovery_private_dns_namespace.internal.id
    dns_records {
      type = "A"
      ttl  = 10
    }
    routing_policy = "MULTIVALUE"
  }
}

resource "aws_ecs_task_definition" "postgres_clearing" {
  family                   = "${var.project_name}-postgres-clearing"
  requires_compatibilities = ["FARGATE"]
  network_mode             = "awsvpc"
  cpu                      = var.infra_task_cpu
  memory                   = var.infra_task_memory
  execution_role_arn       = aws_iam_role.ecs_task_execution.arn

  container_definitions = jsonencode([{
    name         = "postgres"
    image        = "postgres:16-alpine"
    portMappings = [{ containerPort = 5432, protocol = "tcp" }]
    environment = [
      { name = "POSTGRES_USER", value = "clearing" },
      { name = "POSTGRES_DB", value = "clearing_db" },
    ]
    secrets = [
      { name = "POSTGRES_PASSWORD", valueFrom = aws_secretsmanager_secret.postgres_clearing_password.arn },
    ]
    logConfiguration = {
      logDriver = "awslogs"
      options = {
        "awslogs-group"         = aws_cloudwatch_log_group.this.name
        "awslogs-region"        = var.aws_region
        "awslogs-stream-prefix" = "postgres-clearing"
      }
    }
  }])
}

resource "aws_ecs_service" "postgres_clearing" {
  name            = "${var.project_name}-postgres-clearing"
  cluster         = aws_ecs_cluster.this.id
  task_definition = aws_ecs_task_definition.postgres_clearing.arn
  desired_count   = 1
  launch_type     = "FARGATE"

  network_configuration {
    subnets          = aws_subnet.public[*].id
    security_groups  = [aws_security_group.internal.id]
    assign_public_ip = true
  }
  service_registries {
    registry_arn = aws_service_discovery_service.postgres_clearing.arn
  }
}

# ---- Redis ----

resource "aws_service_discovery_service" "redis" {
  name = "redis"
  dns_config {
    namespace_id = aws_service_discovery_private_dns_namespace.internal.id
    dns_records {
      type = "A"
      ttl  = 10
    }
    routing_policy = "MULTIVALUE"
  }
}

resource "aws_ecs_task_definition" "redis" {
  family                   = "${var.project_name}-redis"
  requires_compatibilities = ["FARGATE"]
  network_mode             = "awsvpc"
  cpu                      = var.infra_task_cpu
  memory                   = var.infra_task_memory
  execution_role_arn       = aws_iam_role.ecs_task_execution.arn

  container_definitions = jsonencode([{
    name         = "redis"
    image        = "redis:7-alpine"
    portMappings = [{ containerPort = 6379, protocol = "tcp" }]
    # The image's own ENTRYPOINT only forwards --requirepass-style args from `command` when they're
    # passed literally on the command line - it can't read one from an env var itself. `sh -c` builds
    # the final command line at container-start time from the Secrets-Manager-injected env var below,
    # so the real password never appears in this task definition's own JSON (D16's authentication
    # requirement, satisfied without a plaintext requirepass value anywhere in Terraform state's
    # container_definitions field either).
    command = ["sh", "-c", "exec redis-server --requirepass \"$REDIS_PASSWORD\""]
    secrets = [
      { name = "REDIS_PASSWORD", valueFrom = aws_secretsmanager_secret.redis_password.arn },
    ]
    logConfiguration = {
      logDriver = "awslogs"
      options = {
        "awslogs-group"         = aws_cloudwatch_log_group.this.name
        "awslogs-region"        = var.aws_region
        "awslogs-stream-prefix" = "redis"
      }
    }
  }])
}

resource "aws_ecs_service" "redis" {
  name            = "${var.project_name}-redis"
  cluster         = aws_ecs_cluster.this.id
  task_definition = aws_ecs_task_definition.redis.arn
  desired_count   = 1
  launch_type     = "FARGATE"

  network_configuration {
    subnets          = aws_subnet.public[*].id
    security_groups  = [aws_security_group.internal.id]
    assign_public_ip = true
  }
  service_registries {
    registry_arn = aws_service_discovery_service.redis.arn
  }
}

# ---- Kafka (single shared broker, matching ADR-0011's local-demo topology) ----

resource "aws_service_discovery_service" "kafka" {
  name = "kafka"
  dns_config {
    namespace_id = aws_service_discovery_private_dns_namespace.internal.id
    dns_records {
      type = "A"
      ttl  = 10
    }
    routing_policy = "MULTIVALUE"
  }
}

resource "aws_ecs_task_definition" "kafka" {
  family                   = "${var.project_name}-kafka"
  requires_compatibilities = ["FARGATE"]
  network_mode             = "awsvpc"
  cpu                      = var.infra_task_cpu
  memory                   = var.kafka_task_memory # Kafka needs materially more headroom than the other infra containers, even single-node/idle (PLAN.md's Phase 9 memory lesson)
  execution_role_arn       = aws_iam_role.ecs_task_execution.arn

  container_definitions = jsonencode([{
    name         = "kafka"
    image        = "apache/kafka:latest" # same image and single-node KRaft config as the local demo (ADR-0011) - the env vars below are a direct cloud-DNS-name translation of docker-compose.yaml's Kafka service
    portMappings = [{ containerPort = 9092, protocol = "tcp" }]
    environment = [
      { name = "KAFKA_NODE_ID", value = "1" },
      # b64_url, not b64_std: Kafka's CLUSTER_ID must be URL-safe base64 (matching
      # scripts/seed-secrets.sh's gen_cluster_id(), which does the same std->url transformation by
      # hand via `tr '+/' '-_'` - random_id's b64_url attribute does it natively).
      { name = "CLUSTER_ID", value = random_id.kafka_cluster_id.b64_url },
      { name = "KAFKA_PROCESS_ROLES", value = "broker,controller" },
      { name = "KAFKA_CONTROLLER_LISTENER_NAMES", value = "CONTROLLER" },
      # "localhost", not "kafka.internal.local" (unlike docker-compose.yaml's "kafka:9093") -
      # deliberately avoids a chicken-and-egg dependency on this task's own Cloud Map registration
      # having propagated before the controller quorum needs to resolve its own advertised address.
      # Docker's embedded DNS resolves a container's own service name the instant it joins the
      # network, with no equivalent registration lag - Cloud Map's is eventually-consistent enough
      # that self-referencing by DNS name here would be a real (if usually brief) startup race.
      { name = "KAFKA_CONTROLLER_QUORUM_VOTERS", value = "1@localhost:9093" },
      { name = "KAFKA_LISTENERS", value = "CLIENT://:9092,CONTROLLER://:9093,BROKER://:9094" },
      # Advertised on the Cloud Map DNS name so app services (ecs-fargate.tf) can resolve it -
      # docker-compose.yaml's equivalent advertises "kafka:9092" on Docker's own DNS.
      { name = "KAFKA_ADVERTISED_LISTENERS", value = "CLIENT://kafka.internal.local:9092,BROKER://kafka.internal.local:9094" },
      { name = "KAFKA_LISTENER_SECURITY_PROTOCOL_MAP", value = "CONTROLLER:PLAINTEXT,CLIENT:SASL_PLAINTEXT,BROKER:PLAINTEXT" },
      { name = "KAFKA_INTER_BROKER_LISTENER_NAME", value = "BROKER" },
      { name = "KAFKA_SASL_ENABLED_MECHANISMS", value = "PLAIN" },
      { name = "KAFKA_OPTS", value = "-Dkafka.demo.sasl.opts.placeholder=true" }, # same harmless-placeholder requirement as the local image - see docker-compose.yaml's comment
      { name = "KAFKA_OFFSETS_TOPIC_REPLICATION_FACTOR", value = "1" },
    ]
    secrets = [
      { name = "KAFKA_LISTENER_NAME_CLIENT_PLAIN_SASL_JAAS_CONFIG", valueFrom = aws_secretsmanager_secret.kafka_jaas_config.arn },
    ]
    logConfiguration = {
      logDriver = "awslogs"
      options = {
        "awslogs-group"         = aws_cloudwatch_log_group.this.name
        "awslogs-region"        = var.aws_region
        "awslogs-stream-prefix" = "kafka"
      }
    }
  }])
}

resource "aws_ecs_service" "kafka" {
  name            = "${var.project_name}-kafka"
  cluster         = aws_ecs_cluster.this.id
  task_definition = aws_ecs_task_definition.kafka.arn
  desired_count   = 1
  launch_type     = "FARGATE"

  network_configuration {
    subnets          = aws_subnet.public[*].id
    security_groups  = [aws_security_group.internal.id]
    assign_public_ip = true
  }
  service_registries {
    registry_arn = aws_service_discovery_service.kafka.arn
  }
}
