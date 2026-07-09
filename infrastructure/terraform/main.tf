# main.tf - provider/terraform-block wiring plus the one resource that doesn't belong in any of the
# more specific files below (the ECS cluster itself, since every service in ecs-fargate.tf,
# data-services.tf, and vault.tf runs inside it). See infrastructure/terraform/README.md before
# running anything here - this provisions real, billed AWS infrastructure (ECS Fargate has no free
# tier) and must be torn down with `terraform destroy` after any demo session.
#
# File layout (a deliberate expansion of SPEC.md's originally-named 6 files -
# {main,variables,outputs,vpc,ecs-fargate,vault}.tf - documented here and in PLAN.md's Phase 14
# notes): cramming the ALB, ECR repos, Postgres/Redis/Kafka task definitions, and secret generation
# all into one already-large "ecs-fargate.tf" would produce an unmaintainable file that contradicts
# this repo's own small-focused-file convention (CLAUDE.md's design standard). Split instead into:
#   main.tf           - provider, ECS cluster, CloudWatch log group shared by every task
#   variables.tf       - all inputs
#   outputs.tf          - ALB DNS name, ECR repo URLs, the manual vault-seed command, etc.
#   vpc.tf              - VPC, subnets, routing, the base security groups
#   secrets.tf          - random_password + Secrets Manager (single generation source, per D10/D16)
#   ecr.tf              - the 3 ECR repos for this repo's custom-built service images
#   alb.tf              - the ALB itself (SPEC's "ALB as router - native ALB routing, no duplicate
#                         Nginx layer")
#   data-services.tf   - Postgres/Redis/Kafka Fargate tasks + Cloud Map DNS (the local demo's
#                         infrastructure dependencies, not "the three services" SPEC's task/service
#                         bullet refers to)
#   vault.tf            - Vault Fargate task/service + the one-shot vault-seed task definition
#   ecs-fargate.tf     - the 3 application services' task definitions/ECS services specifically

terraform {
  required_version = ">= 1.7.0"
  required_providers {
    aws = {
      source  = "hashicorp/aws"
      version = "~> 5.0"
    }
    random = {
      source  = "hashicorp/random"
      version = "~> 3.6"
    }
  }
}

provider "aws" {
  region = var.aws_region
  default_tags {
    tags = {
      Project   = "payments-resiliency-simulator"
      ManagedBy = "terraform"
      # Cheap safety net for a demo project: makes every resource this stack owns greppable/
      # filterable in the AWS console/CLI when it's time to confirm `terraform destroy` left nothing
      # behind (Phase 15's "if Terraform was deployed for testing, terraform destroy run and
      # confirmed" requirement).
      Illustrative = "true"
    }
  }
}

# One ECS cluster hosts every task in this stack (app services, Postgres/Redis/Kafka, Vault) -
# mirrors the local demo's single docker-compose.yaml project running everything together, and
# avoids per-service cluster overhead a demo doesn't need.
resource "aws_ecs_cluster" "this" {
  name = "${var.project_name}-cluster"
  # Container Insights is a paid CloudWatch feature (extra per-metric cost) - left off by default
  # for a short-lived demo; flip on manually in the console if deeper observability is ever needed
  # for a specific debugging session.
  setting {
    name  = "containerInsights"
    value = "disabled"
  }
}

# One shared CloudWatch log group for every task's stdout/stderr (per-task log streams within it,
# named by the aws_ecs_task_definition family below) - mirrors `make logs`' "tail everything
# together" local behavior, and keeps this file list from needing a log-group resource duplicated
# in every other .tf file.
resource "aws_cloudwatch_log_group" "this" {
  name              = "/ecs/${var.project_name}"
  retention_in_days = 3 # short retention - a demo session's logs have no reason to outlive the stack itself
}
