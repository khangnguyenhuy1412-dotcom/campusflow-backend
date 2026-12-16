#!/usr/bin/env bash
# One-time server setup for Ubuntu 24.04 (run as root). Terraform passes this file to EC2 as user data,
# so it runs on the first boot; it can also be run by hand: sudo DEPLOY_PUBLIC_KEY="ssh-ed25519 ..." ./bootstrap.sh
#
# Result: Docker, 2 GB swap, SSH by key only, fail2ban, automatic security updates, log rotation,
# a "deploy" user for the CI pipeline and the /srv/campusflow layout with a nightly backup.
set -euo pipefail
export DEBIAN_FRONTEND=noninteractive

: "${DEPLOY_PUBLIC_KEY:?Set DEPLOY_PUBLIC_KEY to the public key the CI pipeline uses}"
APP_DIR=/srv/campusflow

apt-get update
apt-get -y upgrade
apt-get install -y docker.io docker-compose-v2 fail2ban unattended-upgrades rsync jq

# Docker: rotate container logs so they never fill the disk
mkdir -p /etc/docker
cat > /etc/docker/daemon.json <<'JSON'
{
  "log-driver": "json-file",
  "log-opts": { "max-size": "10m", "max-file": "5" }
}
JSON
systemctl enable docker
systemctl restart docker

# 2 GB swap: blue and green run side by side for about a minute during each deploy
if ! grep -q /swapfile /proc/swaps; then
    fallocate -l 2G /swapfile
    chmod 600 /swapfile
    mkswap /swapfile
    swapon /swapfile
    echo '/swapfile none swap sw 0 0' >> /etc/fstab
fi
echo 'vm.swappiness=10' > /etc/sysctl.d/90-campusflow.conf
sysctl --system >/dev/null

# SSH: keys only, no root login (fail2ban's sshd jail is on by default on Ubuntu)
cat > /etc/ssh/sshd_config.d/90-campusflow.conf <<'SSH'
PasswordAuthentication no
KbdInteractiveAuthentication no
PermitRootLogin no
SSH
systemctl restart ssh || systemctl restart sshd || true
systemctl enable --now fail2ban
systemctl enable --now unattended-upgrades

# The CI pipeline logs in as "deploy". Being in the docker group is root-equivalent on this server,
# so its private key lives only in GitHub Secrets.
id deploy >/dev/null 2>&1 || useradd --create-home --shell /bin/bash --groups docker deploy
install -d -m 700 -o deploy -g deploy /home/deploy/.ssh
printf '%s\n' "$DEPLOY_PUBLIC_KEY" > /home/deploy/.ssh/authorized_keys
chown deploy:deploy /home/deploy/.ssh/authorized_keys
chmod 600 /home/deploy/.ssh/authorized_keys

# App layout (files are copied in by the pipeline; .env and certs/ by you, once)
install -d -o deploy -g deploy "$APP_DIR" "$APP_DIR/caddy" "$APP_DIR/state" "$APP_DIR/backups" \
    "$APP_DIR/web" "$APP_DIR/web/releases"
install -d -m 750 -o deploy -g deploy "$APP_DIR/certs"

# Nightly backup at 20:30 UTC (server clock) = 03:30 in Vietnam, when nobody trades
cat > /etc/cron.d/campusflow-backup <<CRON
30 20 * * * deploy [ -x $APP_DIR/backup.sh ] && $APP_DIR/backup.sh >> $APP_DIR/backups/backup.log 2>&1
CRON
chmod 644 /etc/cron.d/campusflow-backup

echo "campusflow bootstrap finished" > /var/log/campusflow-bootstrap.done
