# secrets.tf - the cloud-path equivalent of scripts/seed-secrets.sh: generates every real
# credential exactly ONCE (Postgres roles, Redis password, Kafka SASL credentials - D10, D16) and
# stores each in AWS Secrets Manager, so data-services.tf, vault.tf, and ecs-fargate.tf's task
# definitions all pull from the SAME values via `secrets:` (valueFrom) blocks rather than plaintext
# `environment:` - no generated value appears in a task definition, CloudTrail event, or Terraform
# plan output in the clear. This mirrors the local demo's own principle (PLAN.md Phase 9/12: "one
# generation source, not independently generated sets") using AWS-native primitives instead of a
# shared .env file.
#
# Only the infra credentials land here - the illustrative/synthetic mock-network API keys (D10) are
# written directly by scripts/seed-vault.sh (vault.tf's vault-seed task runs the same script), since
# those are fixed placeholder strings, not something that needs random generation.
#
# Every aws_secretsmanager_secret below sets recovery_window_in_days = 0: AWS's default is a 30-day
# pending-deletion window during which a "deleted" secret still exists (and still bills) - exactly
# the kind of lingering cost this project's own cost-consciousness (SPEC.md's Fargate disclaimer)
# means to avoid. Immediate deletion is the right default for illustrative demo credentials with no
# recovery value; it would be the wrong default for anything actually protecting production data.

resource "random_password" "postgres_authorizer" {
  length  = 32
  special = false # simplifies safe embedding in JDBC URLs/JAAS strings elsewhere in this stack - same reasoning as scripts/seed-secrets.sh's gen_hex()
}

resource "random_password" "postgres_clearing" {
  length  = 32
  special = false
}

resource "random_password" "redis" {
  length  = 32
  special = false
}

resource "random_password" "kafka_broker" {
  length  = 32
  special = false
}

resource "random_password" "kafka_client" {
  length  = 32
  special = false
}

# The Kafka broker container needs one fully-formed JAAS config string (KAFKA_LISTENER_NAME_CLIENT_
# PLAIN_SASL_JAAS_CONFIG), not separate username/password env vars the image would need to template
# itself - the apache/kafka image doesn't do that composition. docker-compose.yaml builds this same
# string via Compose's own ${...} substitution (see its comment); this local value does the
# equivalent composition in Terraform, then secrets.tf stores the composed result as one secret.
locals {
  kafka_jaas_config = "org.apache.kafka.common.security.plain.PlainLoginModule required username=\"admin\" password=\"${random_password.kafka_broker.result}\" user_admin=\"${random_password.kafka_broker.result}\" user_${var.kafka_client_username}=\"${random_password.kafka_client.result}\";"
}

resource "aws_secretsmanager_secret" "postgres_authorizer_password" {
  name_prefix             = "${var.project_name}/postgres-authorizer-password-"
  recovery_window_in_days = 0 # see this file's header - immediate delete on `terraform destroy`, not AWS's 30-day pending-deletion default
}
resource "aws_secretsmanager_secret_version" "postgres_authorizer_password" {
  secret_id     = aws_secretsmanager_secret.postgres_authorizer_password.id
  secret_string = random_password.postgres_authorizer.result
}

resource "aws_secretsmanager_secret" "postgres_clearing_password" {
  name_prefix             = "${var.project_name}/postgres-clearing-password-"
  recovery_window_in_days = 0
}
resource "aws_secretsmanager_secret_version" "postgres_clearing_password" {
  secret_id     = aws_secretsmanager_secret.postgres_clearing_password.id
  secret_string = random_password.postgres_clearing.result
}

resource "aws_secretsmanager_secret" "redis_password" {
  name_prefix             = "${var.project_name}/redis-password-"
  recovery_window_in_days = 0
}
resource "aws_secretsmanager_secret_version" "redis_password" {
  secret_id     = aws_secretsmanager_secret.redis_password.id
  secret_string = random_password.redis.result
}

resource "aws_secretsmanager_secret" "kafka_client_password" {
  name_prefix             = "${var.project_name}/kafka-client-password-"
  recovery_window_in_days = 0
}
resource "aws_secretsmanager_secret_version" "kafka_client_password" {
  secret_id     = aws_secretsmanager_secret.kafka_client_password.id
  secret_string = random_password.kafka_client.result
}

resource "aws_secretsmanager_secret" "kafka_jaas_config" {
  name_prefix             = "${var.project_name}/kafka-jaas-config-"
  recovery_window_in_days = 0
}
resource "aws_secretsmanager_secret_version" "kafka_jaas_config" {
  secret_id     = aws_secretsmanager_secret.kafka_jaas_config.id
  secret_string = local.kafka_jaas_config
}
