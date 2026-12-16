terraform {
  required_version = ">= 1.6"

  required_providers {
    aws = {
      source  = "hashicorp/aws"
      version = ">= 5.60, < 7.0"
    }
    http = {
      source  = "hashicorp/http"
      version = ">= 3.4"
    }
  }

  # State stays on the machine that runs Terraform (it is in .gitignore: it describes the server).
  # A team would keep it in an S3 bucket with locking instead.
}

provider "aws" {
  region = var.region

  default_tags {
    tags = {
      Project   = "campusflow"
      ManagedBy = "terraform"
    }
  }
}
