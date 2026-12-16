variable "region" {
  # Sydney: the only region the account's organization SCP allows. Singapore (ap-southeast-1) is closer to
  # Vietnam if the SCP is ever opened; change it here and in the IAM policy (DEPLOYMENT.md 4.3) together.
  description = "AWS region (must be allowed by the organization's SCP)."
  type        = string
  default     = "ap-southeast-2"
}

variable "instance_type" {
  description = "Graviton (ARM) burstable instance. t4g.small = 2 GB RAM; t4g.medium = 4 GB if memory gets tight."
  type        = string
  default     = "t4g.small"

  validation {
    condition     = contains(["t4g.small", "t4g.medium"], var.instance_type)
    error_message = "Only t4g.small or t4g.medium: anything bigger burns the free credits."
  }
}

variable "disk_gb" {
  description = "Root disk (gp3): OS, Docker images, MySQL data, uploads and 7 days of backups."
  type        = number
  default     = 30
}

variable "admin_public_key_path" {
  description = "Your own SSH public key, to log in as ubuntu (e.g. ~/.ssh/campusflow_admin.pub)."
  type        = string
}

variable "deploy_public_key_path" {
  description = "Public key of the CI pipeline's \"deploy\" user; its private key goes into GitHub Secrets only."
  type        = string
}

variable "ssh_cidrs" {
  description = "Who may reach port 22. GitHub Actions runners use changing IPs, so the default is everyone; SSH accepts keys only and fail2ban bans brute force."
  type        = list(string)
  default     = ["0.0.0.0/0"]
}

variable "restrict_web_to_cloudflare" {
  description = "Open 80/443 only to Cloudflare's IP ranges. Keep false until DNS goes through Cloudflare (to test by IP first), then set true."
  type        = bool
  default     = false
}

variable "budget_email" {
  description = "Email that receives the AWS cost alerts."
  type        = string
}

variable "monthly_budget_usd" {
  description = "Monthly budget for the alerts, in USD."
  type        = number
  default     = 20
}
