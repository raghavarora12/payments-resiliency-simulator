# alb.tf - the ALB itself. Per SPEC.md: "ALB as router (native ALB routing rather than deploying a
# duplicate Nginx layer)" - there is no Nginx container anywhere in this stack. Both merchant-api
# ECS services (region-a and region-b, ecs-fargate.tf) register their tasks into ONE target group
# below, so the ALB round-robins across both regions exactly like the local router/nginx.conf's
# upstream block does across its two backends - except the ALB's health checks are ACTIVE (it polls
# /actuator/health itself on a schedule), an improvement over Nginx OSS's passive-only limitation
# documented in router/README.md, not something replicated from it.

resource "aws_lb" "this" {
  name               = "${var.project_name}-alb"
  internal           = false
  load_balancer_type = "application"
  security_groups    = [aws_security_group.alb.id]
  subnets            = aws_subnet.public[*].id
}

resource "aws_lb_target_group" "merchant_api" {
  name        = "${var.project_name}-merchant-api"
  port        = 8080
  protocol    = "HTTP"
  vpc_id      = aws_vpc.this.id
  target_type = "ip" # required for awsvpc-networked Fargate tasks - there's no EC2 instance to register by ID

  health_check {
    path                = "/actuator/health"
    healthy_threshold   = 2
    unhealthy_threshold = 3
    interval            = 15
    timeout             = 5
    matcher             = "200"
  }
}

# Plain HTTP listener, always present - forwards directly to merchant-api when no certificate is
# configured (the zero-config default, per variables.tf's certificate_arn comment), or redirects to
# HTTPS once one is.
resource "aws_lb_listener" "http" {
  load_balancer_arn = aws_lb.this.arn
  port              = 80
  protocol          = "HTTP"

  dynamic "default_action" {
    for_each = var.certificate_arn == null ? [1] : []
    content {
      type             = "forward"
      target_group_arn = aws_lb_target_group.merchant_api.arn
    }
  }

  dynamic "default_action" {
    for_each = var.certificate_arn != null ? [1] : []
    content {
      type = "redirect"
      redirect {
        port        = "443"
        protocol    = "HTTPS"
        status_code = "HTTP_301"
      }
    }
  }
}

# HTTPS listener - only created once a real certificate ARN is supplied (SPEC.md: "self-signed or
# ACM cert is fine for a demo"). Without one, this stack still runs end-to-end over plain HTTP -
# acceptable for a short-lived illustrative demo session, called out explicitly in
# infrastructure/terraform/README.md rather than left as a silent gap. TLS terminates here; every
# hop behind the ALB (ALB -> merchant-api -> authorizer -> ... ) stays plaintext, matching the local
# Compose demo's own internal-traffic posture.
resource "aws_lb_listener" "https" {
  count             = var.certificate_arn != null ? 1 : 0
  load_balancer_arn = aws_lb.this.arn
  port              = 443
  protocol          = "HTTPS"
  ssl_policy        = "ELBSecurityPolicy-TLS13-1-2-2021-06"
  certificate_arn   = var.certificate_arn

  default_action {
    type             = "forward"
    target_group_arn = aws_lb_target_group.merchant_api.arn
  }
}
