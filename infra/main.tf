# One small server in the default VPC: Docker Compose runs MySQL, the blue/green app and Caddy (see deploy/).
# Deliberately no RDS, load balancer or NAT gateway: they would cost more per month than the whole server.

data "aws_ami" "ubuntu" {
  most_recent = true
  owners      = ["099720109477"] # Canonical

  filter {
    name   = "name"
    values = ["ubuntu/images/hvm-ssd-gp3/ubuntu-noble-24.04-arm64-server-*"]
  }

  filter {
    name   = "architecture"
    values = ["arm64"]
  }
}

# Cloudflare publishes the address ranges its proxies use
data "http" "cloudflare_ipv4" {
  url = "https://www.cloudflare.com/ips-v4"
}

data "http" "cloudflare_ipv6" {
  url = "https://www.cloudflare.com/ips-v6"
}

locals {
  cloudflare_ipv4 = compact(split("\n", trimspace(data.http.cloudflare_ipv4.response_body)))
  cloudflare_ipv6 = compact(split("\n", trimspace(data.http.cloudflare_ipv6.response_body)))
  web_ipv4        = var.restrict_web_to_cloudflare ? local.cloudflare_ipv4 : ["0.0.0.0/0"]
  web_ipv6        = var.restrict_web_to_cloudflare ? local.cloudflare_ipv6 : ["::/0"]
}

resource "aws_security_group" "web" {
  name        = "campusflow-web"
  description = "CampusFlow: HTTP/HTTPS (from Cloudflare) and SSH (keys only)"

  ingress {
    description = "SSH"
    from_port   = 22
    to_port     = 22
    protocol    = "tcp"
    cidr_blocks = var.ssh_cidrs
  }

  dynamic "ingress" {
    for_each = [80, 443]
    content {
      description      = "Web"
      from_port        = ingress.value
      to_port          = ingress.value
      protocol         = "tcp"
      cidr_blocks      = local.web_ipv4
      ipv6_cidr_blocks = local.web_ipv6
    }
  }

  egress {
    description      = "All outbound (package updates, image pulls, SMTP, payOS, Claude API)"
    from_port        = 0
    to_port          = 0
    protocol         = "-1"
    cidr_blocks      = ["0.0.0.0/0"]
    ipv6_cidr_blocks = ["::/0"]
  }
}

resource "aws_key_pair" "admin" {
  key_name   = "campusflow-admin"
  public_key = trimspace(file(pathexpand(var.admin_public_key_path)))
}

resource "aws_instance" "app" {
  ami                    = data.aws_ami.ubuntu.id
  instance_type          = var.instance_type
  key_name               = aws_key_pair.admin.key_name
  vpc_security_group_ids = [aws_security_group.web.id]

  # "standard" credits: if the CPU stays busy the server slows down instead of billing extra (the
  # default for t4g is "unlimited", which can cost money)
  credit_specification {
    cpu_credits = "standard"
  }

  # IMDSv2 only: blocks SSRF tricks that read instance credentials through the metadata service
  metadata_options {
    http_endpoint = "enabled"
    http_tokens   = "required"
  }

  root_block_device {
    volume_size = var.disk_gb
    volume_type = "gp3"
    encrypted   = true
  }

  # First boot: run deploy/bootstrap.sh (Docker, swap, SSH hardening, deploy user, backup cron)
  user_data = join("\n", [
    "#!/bin/bash",
    "export DEPLOY_PUBLIC_KEY='${trimspace(file(pathexpand(var.deploy_public_key_path)))}'",
    file("${path.module}/../deploy/bootstrap.sh"),
  ])

  lifecycle {
    # A newer Ubuntu image or an edited bootstrap script must not replace the running server
    ignore_changes = [ami, user_data]
  }

  tags = {
    Name = "campusflow-prod"
  }
}

# Fixed public IP: Cloudflare DNS points here and it survives stop/start
resource "aws_eip" "app" {
  domain   = "vpc"
  instance = aws_instance.app.id

  tags = {
    Name = "campusflow-prod"
  }
}

# Alerts on real usage. Credits are left out on purpose: with them included the cost always shows 0
# and an alert would only fire once the credits are gone.
resource "aws_budgets_budget" "monthly" {
  name         = "campusflow-monthly"
  budget_type  = "COST"
  limit_amount = tostring(var.monthly_budget_usd)
  limit_unit   = "USD"
  time_unit    = "MONTHLY"

  cost_types {
    include_credit = false
    include_refund = false
  }

  notification {
    comparison_operator        = "GREATER_THAN"
    threshold                  = 25
    threshold_type             = "PERCENTAGE"
    notification_type          = "ACTUAL"
    subscriber_email_addresses = [var.budget_email]
  }

  notification {
    comparison_operator        = "GREATER_THAN"
    threshold                  = 80
    threshold_type             = "PERCENTAGE"
    notification_type          = "ACTUAL"
    subscriber_email_addresses = [var.budget_email]
  }

  notification {
    comparison_operator        = "GREATER_THAN"
    threshold                  = 100
    threshold_type             = "PERCENTAGE"
    notification_type          = "FORECASTED"
    subscriber_email_addresses = [var.budget_email]
  }
}
