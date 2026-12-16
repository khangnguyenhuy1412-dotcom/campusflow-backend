output "public_ip" {
  description = "Elastic IP: the A record in Cloudflare DNS and the EC2_HOST GitHub secret."
  value       = aws_eip.app.public_ip
}

output "ssh_admin" {
  description = "Log in as the admin user."
  value       = "ssh -i ~/.ssh/campusflow_admin ubuntu@${aws_eip.app.public_ip}"
}

output "known_hosts_command" {
  description = "Prints the server's host key line for the EC2_KNOWN_HOSTS GitHub secret (run once the server is up)."
  value       = "ssh-keyscan -t ed25519 ${aws_eip.app.public_ip}"
}

output "instance_id" {
  value = aws_instance.app.id
}
