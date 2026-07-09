# iam.tf - the one ECS task execution role shared by every task definition in this stack (the role
# the ECS agent itself assumes to pull images from ECR, write to CloudWatch Logs, and inject
# Secrets Manager values via each task definition's `secrets:` block - distinct from a task's own
# runtime IAM role, which none of these containers need since Vault, not the AWS SDK, is how they
# get credentials at runtime).

data "aws_iam_policy_document" "ecs_task_assume" {
  statement {
    actions = ["sts:AssumeRole"]
    principals {
      type        = "Service"
      identifiers = ["ecs-tasks.amazonaws.com"]
    }
  }
}

resource "aws_iam_role" "ecs_task_execution" {
  name               = "${var.project_name}-ecs-task-execution"
  assume_role_policy = data.aws_iam_policy_document.ecs_task_assume.json
}

# Covers ECR image pulls and CloudWatch Logs writes - the standard AWS-managed policy for exactly
# this role.
resource "aws_iam_role_policy_attachment" "ecs_task_execution_managed" {
  role       = aws_iam_role.ecs_task_execution.name
  policy_arn = "arn:aws:iam::aws:policy/service-role/AmazonECSTaskExecutionRolePolicy"
}

# The managed policy above does NOT include Secrets Manager access - that has to be granted
# explicitly, scoped to only the secrets this stack itself created (secrets.tf), not a wildcard
# grant across the account's Secrets Manager.
data "aws_iam_policy_document" "ecs_task_execution_secrets" {
  statement {
    actions = ["secretsmanager:GetSecretValue"]
    resources = [
      aws_secretsmanager_secret.postgres_authorizer_password.arn,
      aws_secretsmanager_secret.postgres_clearing_password.arn,
      aws_secretsmanager_secret.redis_password.arn,
      aws_secretsmanager_secret.kafka_client_password.arn,
      aws_secretsmanager_secret.kafka_jaas_config.arn,
    ]
  }
}

resource "aws_iam_role_policy" "ecs_task_execution_secrets" {
  name   = "${var.project_name}-secrets-access"
  role   = aws_iam_role.ecs_task_execution.id
  policy = data.aws_iam_policy_document.ecs_task_execution_secrets.json
}
