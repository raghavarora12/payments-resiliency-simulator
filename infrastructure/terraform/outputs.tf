# outputs.tf - everything an operator needs after `terraform apply` to finish standing up the demo
# (build/push images, seed Vault) and to tear it down again.

output "alb_dns_name" {
  description = "Public ALB DNS name - POST payments here once the stack is up (e.g. http://<this>/payments)."
  value       = aws_lb.this.dns_name
}

output "ecr_repository_urls" {
  description = "Push built images here before the ECS services can start - see infrastructure/terraform/README.md's build-and-push step."
  value = {
    merchant_api               = aws_ecr_repository.merchant_api.repository_url
    payment_network_authorizer = aws_ecr_repository.payment_network_authorizer.repository_url
    network_clearing_processor = aws_ecr_repository.network_clearing_processor.repository_url
  }
}

# The exact command to seed Vault once the stack is up - see vault.tf's comment on why this is a
# printed manual step rather than a Terraform provisioner. `--network-configuration` reuses this
# stack's own subnets/security group so the task can actually reach vault.internal.local.
output "vault_seed_run_task_command" {
  description = "Run this once after `terraform apply` (and after Vault's ECS service is healthy) to seed Vault with generated credentials - required before the 3 app services can fetch secrets and start successfully."
  value = join(" ", [
    "aws ecs run-task",
    "--region ${var.aws_region}",
    "--cluster ${aws_ecs_cluster.this.name}",
    "--launch-type FARGATE",
    "--task-definition ${aws_ecs_task_definition.vault_seed.family}",
    "--network-configuration \"awsvpcConfiguration={subnets=[${join(",", aws_subnet.public[*].id)}],securityGroups=[${aws_security_group.internal.id}],assignPublicIp=ENABLED}\"",
  ])
}

output "ecs_cluster_name" {
  description = "For `aws ecs` CLI commands (e.g. manually stopping a task to simulate --kill-region-a in the cloud - see README.md)."
  value       = aws_ecs_cluster.this.name
}
