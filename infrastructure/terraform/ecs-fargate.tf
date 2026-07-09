# ecs-fargate.tf - the 3 application services' task definitions and ECS services (SPEC.md's "ECS
# Fargate task/service definitions for all 3 services"). Images come from ecr.tf's repositories at
# var.image_tag - build and push them (from this repo's existing services/*/Dockerfile, no
# cloud-specific variant) before `terraform apply` succeeds; see
# infrastructure/terraform/README.md.
#
# Management ports (9090/9091, where /admin/chaos/* lives - PLAN.md D7) are never registered with
# the ALB anywhere in this file - there is no target group, listener rule, or path for them. That's
# what "ALB listener rules exclude each service's management port from public exposure" (SPEC.md)
# means in practice here: the exclusion is structural (no rule exists to expose them), not a
# security-group-only restriction layered on top of an otherwise-public path. They remain reachable
# from within the VPC (aws_security_group.internal's self-referencing rule, vpc.tf) for the same
# kind of manual/administrative access chaos.sh's admin-endpoint flags rely on locally, just not
# from the public internet.

# ---- merchant-api (region-a and region-b, both registered into the SAME ALB target group) ----

resource "aws_ecs_task_definition" "merchant_api" {
  count                    = 2 # index 0 = region-a, index 1 = region-b
  family                   = "${var.project_name}-merchant-api-region-${count.index == 0 ? "a" : "b"}"
  requires_compatibilities = ["FARGATE"]
  network_mode             = "awsvpc"
  cpu                      = var.app_task_cpu
  memory                   = var.app_task_memory
  execution_role_arn       = aws_iam_role.ecs_task_execution.arn

  container_definitions = jsonencode([{
    name         = "merchant-api"
    image        = "${aws_ecr_repository.merchant_api.repository_url}:${var.image_tag}"
    portMappings = [{ containerPort = 8080, protocol = "tcp" }]
    environment = [
      { name = "REGION", value = count.index == 0 ? "region-a" : "region-b" },
      # 8080 for both regions here, unlike the local demo's 8081/8082 (docker-compose.yaml) - that
      # split existed purely to avoid a host-port collision when both containers publish to the same
      # Docker host. Fargate's awsvpc mode gives every task its own ENI/IP, so there's no collision
      # to avoid and no reason to keep the local demo's arbitrary port split in the cloud path.
      { name = "SERVER_PORT", value = "8080" },
      { name = "AUTHORIZER_BASE_URL", value = "http://payment-network-authorizer.internal.local:8090" },
      { name = "REDIS_HOST", value = "redis.internal.local" },
      { name = "REDIS_PORT", value = "6379" },
      { name = "VAULT_ENABLED", value = "true" },
      { name = "VAULT_CONFIG_IMPORT", value = "vault://" },
      { name = "VAULT_ADDR", value = "http://vault.internal.local:8200" },
      { name = "VAULT_TOKEN", value = var.vault_dev_root_token },
    ]
    logConfiguration = {
      logDriver = "awslogs"
      options = {
        "awslogs-group"         = aws_cloudwatch_log_group.this.name
        "awslogs-region"        = var.aws_region
        "awslogs-stream-prefix" = "merchant-api-region-${count.index == 0 ? "a" : "b"}"
      }
    }
  }])
}

resource "aws_ecs_service" "merchant_api" {
  count           = 2
  name            = "${var.project_name}-merchant-api-region-${count.index == 0 ? "a" : "b"}"
  cluster         = aws_ecs_cluster.this.id
  task_definition = aws_ecs_task_definition.merchant_api[count.index].arn
  desired_count   = 1
  launch_type     = "FARGATE"

  network_configuration {
    subnets          = aws_subnet.public[*].id
    security_groups  = [aws_security_group.internal.id]
    assign_public_ip = true
  }

  # Both region-a's and region-b's service register into the ONE target group defined in alb.tf -
  # this, not two separate target groups, is what makes the ALB actually load-balance across both
  # regions (native ALB routing, per SPEC.md - no Nginx layer in this stack at all).
  load_balancer {
    target_group_arn = aws_lb_target_group.merchant_api.arn
    container_name   = "merchant-api"
    container_port   = 8080
  }

  depends_on = [aws_lb_listener.http] # the ALB listener must exist before ECS can attach a task to its target group
}

# ---- payment-network-authorizer ----

resource "aws_service_discovery_service" "payment_network_authorizer" {
  name = "payment-network-authorizer"
  dns_config {
    namespace_id = aws_service_discovery_private_dns_namespace.internal.id
    dns_records {
      type = "A"
      ttl  = 10
    }
    routing_policy = "MULTIVALUE"
  }
}

resource "aws_ecs_task_definition" "payment_network_authorizer" {
  family                   = "${var.project_name}-payment-network-authorizer"
  requires_compatibilities = ["FARGATE"]
  network_mode             = "awsvpc"
  cpu                      = var.app_task_cpu
  memory                   = var.app_task_memory
  execution_role_arn       = aws_iam_role.ecs_task_execution.arn

  container_definitions = jsonencode([{
    name  = "payment-network-authorizer"
    image = "${aws_ecr_repository.payment_network_authorizer.repository_url}:${var.image_tag}"
    portMappings = [
      { containerPort = 8090, protocol = "tcp" },
      { containerPort = 9090, protocol = "tcp" }, # management port - reachable within the VPC only, never via the ALB (see this file's header comment)
    ]
    environment = [
      { name = "DB_URL", value = "jdbc:postgresql://postgres-authorizer.internal.local:5432/authorizer_db" },
      { name = "KAFKA_BOOTSTRAP_SERVERS", value = "kafka.internal.local:9092" },
      { name = "KAFKA_SECURITY_PROTOCOL", value = "SASL_PLAINTEXT" },
      { name = "SERVER_PORT", value = "8090" },
      { name = "MANAGEMENT_PORT", value = "9090" },
      { name = "VAULT_ENABLED", value = "true" },
      { name = "VAULT_CONFIG_IMPORT", value = "vault://" },
      { name = "VAULT_ADDR", value = "http://vault.internal.local:8200" },
      { name = "VAULT_TOKEN", value = var.vault_dev_root_token },
    ]
    logConfiguration = {
      logDriver = "awslogs"
      options = {
        "awslogs-group"         = aws_cloudwatch_log_group.this.name
        "awslogs-region"        = var.aws_region
        "awslogs-stream-prefix" = "payment-network-authorizer"
      }
    }
  }])
}

resource "aws_ecs_service" "payment_network_authorizer" {
  name            = "${var.project_name}-payment-network-authorizer"
  cluster         = aws_ecs_cluster.this.id
  task_definition = aws_ecs_task_definition.payment_network_authorizer.arn
  desired_count   = 1
  launch_type     = "FARGATE"

  network_configuration {
    subnets          = aws_subnet.public[*].id
    security_groups  = [aws_security_group.internal.id]
    assign_public_ip = true
  }
  service_registries {
    registry_arn = aws_service_discovery_service.payment_network_authorizer.arn
  }
}

# ---- network-clearing-processor ----

resource "aws_service_discovery_service" "network_clearing_processor" {
  name = "network-clearing-processor"
  dns_config {
    namespace_id = aws_service_discovery_private_dns_namespace.internal.id
    dns_records {
      type = "A"
      ttl  = 10
    }
    routing_policy = "MULTIVALUE"
  }
}

resource "aws_ecs_task_definition" "network_clearing_processor" {
  family                   = "${var.project_name}-network-clearing-processor"
  requires_compatibilities = ["FARGATE"]
  network_mode             = "awsvpc"
  cpu                      = var.app_task_cpu
  memory                   = var.app_task_memory
  execution_role_arn       = aws_iam_role.ecs_task_execution.arn

  container_definitions = jsonencode([{
    name  = "network-clearing-processor"
    image = "${aws_ecr_repository.network_clearing_processor.repository_url}:${var.image_tag}"
    portMappings = [
      { containerPort = 8091, protocol = "tcp" },
      { containerPort = 9091, protocol = "tcp" }, # management port - VPC-internal only, same reasoning as the authorizer above
    ]
    environment = [
      { name = "DB_URL", value = "jdbc:postgresql://postgres-clearing.internal.local:5432/clearing_db" },
      { name = "KAFKA_BOOTSTRAP_SERVERS", value = "kafka.internal.local:9092" },
      { name = "KAFKA_SECURITY_PROTOCOL", value = "SASL_PLAINTEXT" },
      { name = "SERVER_PORT", value = "8091" },
      { name = "MANAGEMENT_PORT", value = "9091" },
      { name = "VAULT_ENABLED", value = "true" },
      { name = "VAULT_CONFIG_IMPORT", value = "vault://" },
      { name = "VAULT_ADDR", value = "http://vault.internal.local:8200" },
      { name = "VAULT_TOKEN", value = var.vault_dev_root_token },
    ]
    logConfiguration = {
      logDriver = "awslogs"
      options = {
        "awslogs-group"         = aws_cloudwatch_log_group.this.name
        "awslogs-region"        = var.aws_region
        "awslogs-stream-prefix" = "network-clearing-processor"
      }
    }
  }])
}

resource "aws_ecs_service" "network_clearing_processor" {
  name            = "${var.project_name}-network-clearing-processor"
  cluster         = aws_ecs_cluster.this.id
  task_definition = aws_ecs_task_definition.network_clearing_processor.arn
  desired_count   = 1
  launch_type     = "FARGATE"

  network_configuration {
    subnets          = aws_subnet.public[*].id
    security_groups  = [aws_security_group.internal.id]
    assign_public_ip = true
  }
  service_registries {
    registry_arn = aws_service_discovery_service.network_clearing_processor.arn
  }
}
