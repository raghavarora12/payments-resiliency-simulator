# ecr.tf - one ECR repository per custom-built service image (the 3 services with their own
# Dockerfile - merchant-api, payment-network-authorizer, network-clearing-processor). Terraform
# provisions the repositories; it does NOT build or push images itself (no Terraform-native Docker
# build step exists, and inventing one via a local-exec provisioner would make `terraform apply`
# depend on the operator's local Docker daemon being in a specific state - a well-known Terraform
# anti-pattern). Build and push are a documented manual/CI step in
# infrastructure/terraform/README.md, reusing the exact same Dockerfiles the local demo already
# builds from (services/*/Dockerfile) - no cloud-specific image variant needed.

resource "aws_ecr_repository" "merchant_api" {
  name                 = "${var.project_name}/merchant-api"
  image_tag_mutability = "MUTABLE" # a demo repo re-pushing the same `latest` tag across sessions is the common case, not immutable release artifacts
  force_delete         = true      # lets `terraform destroy` remove the repo even if it still holds images - a demo repo has nothing worth protecting from accidental deletion
}

resource "aws_ecr_repository" "payment_network_authorizer" {
  name                 = "${var.project_name}/payment-network-authorizer"
  image_tag_mutability = "MUTABLE"
  force_delete         = true
}

resource "aws_ecr_repository" "network_clearing_processor" {
  name                 = "${var.project_name}/network-clearing-processor"
  image_tag_mutability = "MUTABLE"
  force_delete         = true
}
