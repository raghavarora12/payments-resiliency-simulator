# vpc.tf - networking. Two public subnets across two AZs (the ALB requires at least two), and every
# Fargate task in this stack - both the ALB-fronted app services and the "internal-only" Postgres/
# Redis/Kafka/Vault tasks - runs in those SAME public subnets with a public IP assigned, rather than
# the more conventional public-subnet-for-ALB/private-subnet-for-tasks-behind-a-NAT-gateway split.
#
# This is a deliberate, disclosed cost tradeoff, not an oversight: a NAT Gateway bills hourly
# (~$0.045/hr plus per-GB data processing) for the entire time this stack is up, even though a demo
# session per SPEC.md's own cost-consciousness is meant to be short-lived (spin up, demo, destroy).
# Security is enforced by security groups, not subnet placement - "internal" tasks having a public IP
# doesn't mean they're reachable, since their security group (see below) only accepts traffic from
# the ALB or from other members of the same security group, never from the internet directly. A
# genuine production deployment of this system would use private subnets + NAT (or VPC endpoints)
# instead; this repo's own precedent (ADR-0011's single-shared-Kafka-broker reduction) already
# establishes that a disclosed demo-cost simplification is preferable to an undemonstrable stack.

data "aws_availability_zones" "available" {
  state = "available"
}

resource "aws_vpc" "this" {
  cidr_block           = "10.0.0.0/16"
  enable_dns_support   = true
  enable_dns_hostnames = true # required for Cloud Map private DNS (data-services.tf, vault.tf) to resolve
  tags = {
    Name = "${var.project_name}-vpc"
  }
}

resource "aws_internet_gateway" "this" {
  vpc_id = aws_vpc.this.id
}

resource "aws_subnet" "public" {
  count                   = 2 # minimum the ALB requires, across 2 distinct AZs
  vpc_id                  = aws_vpc.this.id
  cidr_block              = "10.0.${count.index}.0/24"
  availability_zone       = data.aws_availability_zones.available.names[count.index]
  map_public_ip_on_launch = true
  tags = {
    Name = "${var.project_name}-public-${count.index}"
  }
}

resource "aws_route_table" "public" {
  vpc_id = aws_vpc.this.id
  route {
    cidr_block = "0.0.0.0/0"
    gateway_id = aws_internet_gateway.this.id
  }
}

resource "aws_route_table_association" "public" {
  count          = length(aws_subnet.public)
  subnet_id      = aws_subnet.public[count.index].id
  route_table_id = aws_route_table.public.id
}

# alb_sg: the only security group reachable from the public internet in this stack.
resource "aws_security_group" "alb" {
  name_prefix = "${var.project_name}-alb-"
  vpc_id      = aws_vpc.this.id

  ingress {
    description = "HTTP - always open; redirects to HTTPS when a certificate is configured (alb.tf)"
    from_port   = 80
    to_port     = 80
    protocol    = "tcp"
    cidr_blocks = ["0.0.0.0/0"]
  }
  ingress {
    description = "HTTPS - only meaningful once var.certificate_arn is set (alb.tf conditional listener)"
    from_port   = 443
    to_port     = 443
    protocol    = "tcp"
    cidr_blocks = ["0.0.0.0/0"]
  }
  egress {
    from_port   = 0
    to_port     = 0
    protocol    = "-1"
    cidr_blocks = ["0.0.0.0/0"]
  }

  lifecycle {
    create_before_destroy = true
  }
}

# internal_sg: every task in this stack (both app services and Postgres/Redis/Kafka/Vault) shares
# one security group, allowing all TCP among its own members plus from the ALB. This mirrors Docker
# Compose's flat bridge-network model, where any container can reach any other by DNS name and the
# actual access control is Vault-issued credentials (D16), not network segmentation - a deliberate
# simplification consistent with this system's overall security philosophy (authenticate every
# connection, per ADR-0008) rather than modeling per-service least-privilege network ACLs a real
# production VPC would have. A self-referencing ingress rule is what grants the "all members can
# reach all members" property without enumerating every service pair by hand.
resource "aws_security_group" "internal" {
  name_prefix = "${var.project_name}-internal-"
  vpc_id      = aws_vpc.this.id

  ingress {
    description     = "ALB to app services business ports"
    from_port       = 0
    to_port         = 65535
    protocol        = "tcp"
    security_groups = [aws_security_group.alb.id]
  }
  ingress {
    description = "All members of this security group can reach all other members (flat internal network, see this file header comment)"
    from_port   = 0
    to_port     = 65535
    protocol    = "tcp"
    self        = true
  }
  egress {
    from_port   = 0
    to_port     = 0
    protocol    = "-1"
    cidr_blocks = ["0.0.0.0/0"] # outbound needed for ECR image pulls, CloudWatch logs, Vault/AWS API calls
  }

  lifecycle {
    create_before_destroy = true
  }
}
