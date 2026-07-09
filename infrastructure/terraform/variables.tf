# variables.tf - every input this stack accepts. Defaults are chosen to make `terraform apply`
# work with zero required overrides for the common "spin up, demo, destroy" path (SPEC.md); the
# handful of variables worth overriding for a specific session are called out below.

variable "aws_region" {
  description = "AWS region to deploy into. Regions are simulated logically within this one region (matching the local Compose demo), not real cross-region infrastructure - see SPEC.md's explicit disclaimer."
  type        = string
  default     = "us-east-1"
}

variable "project_name" {
  description = "Prefix applied to every resource name in this stack."
  type        = string
  default     = "payments-resiliency-simulator"
}

variable "image_tag" {
  description = "Tag to deploy for the 3 custom-built service images (merchant-api, payment-network-authorizer, network-clearing-processor). Must already exist in each service's ECR repo (see infrastructure/terraform/README.md's build-and-push step) before `terraform apply` - Terraform provisions the ECR repos but does not build or push images itself."
  type        = string
  default     = "latest"
}

variable "certificate_arn" {
  description = "ACM certificate ARN for the ALB's public HTTPS listener. Left null by default: without a real domain to validate a cert against, the ALB serves plain HTTP only (port 80) - see alb.tf's comment. Supply a validated ACM cert ARN (self-signed or otherwise) to enable HTTPS, per SPEC's 'ALB terminates TLS on its public listener' requirement."
  type        = string
  default     = null
}

variable "vault_dev_root_token" {
  description = "Vault dev-mode root token. A fixed, non-secret value by design (matching scripts/seed-secrets.sh's local equivalent) - dev-mode Vault is explicitly demo-only/insecure per SPEC.md, so this value needs no cryptographic protection, unlike the generated infra credentials in secrets.tf."
  type        = string
  default     = "dev-only-root-token"
  sensitive   = false
}

variable "kafka_client_username" {
  description = "Shared SASL/PLAIN username both Spring services' Kafka clients authenticate as (matches scripts/seed-secrets.sh's KAFKA_CLIENT_USERNAME)."
  type        = string
  default     = "kafka-client"
}

variable "app_task_cpu" {
  description = "Fargate task-level vCPU units (1024 = 1 vCPU) for the 3 JVM application services."
  type        = number
  default     = 512
}

variable "app_task_memory" {
  description = "Fargate task-level memory (MiB) for the 3 JVM application services - a Spring Boot service under light demo load fits comfortably here."
  type        = number
  default     = 1024
}

variable "infra_task_cpu" {
  description = "Fargate task-level vCPU units for the infrastructure containers (Postgres, Redis, Kafka, Vault)."
  type        = number
  default     = 256
}

variable "infra_task_memory" {
  description = "Fargate task-level memory (MiB) for the infrastructure containers."
  type        = number
  default     = 512
}

variable "kafka_task_memory" {
  description = "Fargate task-level memory (MiB) for Kafka specifically - the heaviest single container in this stack even at rest (matches the memory lesson documented in PLAN.md's Phase 9 notes for the local demo)."
  type        = number
  default     = 1024
}
