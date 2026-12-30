#!/bin/bash
# Prepares a new Ubuntu 26.04 server. Safe to run again.
set -euo pipefail
[ "$EUID" = 0 ] || { echo "Run this with sudo"; exit 1; }
cd "$(dirname "$0")"
export DEBIAN_FRONTEND=noninteractive

apt-get update
apt-get install -y openjdk-25-jre-headless postgresql caddy unattended-upgrades openssl curl
snap list aws-cli >/dev/null 2>&1 || snap install aws-cli --classic

# Extra room for when memory runs short.
if [ ! -f /swapfile ]; then
	fallocate -l 2G /swapfile
	chmod 600 /swapfile
	mkswap /swapfile
	echo '/swapfile none swap sw 0 0' >> /etc/fstab
	swapon /swapfile
fi

id filedock >/dev/null 2>&1 || useradd --system --no-create-home --shell /usr/sbin/nologin filedock
mkdir -p /srv/filedock/web

# The database password is made here and never leaves the server.
if [ ! -f /etc/filedock.env ]; then
	password=$(openssl rand -hex 24)
	db() { runuser -u postgres -- psql -v ON_ERROR_STOP=1 -qtA; }
	[ -n "$(echo "SELECT 1 FROM pg_roles WHERE rolname = 'filedock'" | db)" ] || echo "CREATE ROLE filedock LOGIN" | db
	echo "ALTER ROLE filedock PASSWORD '$password'" | db
	[ -n "$(echo "SELECT 1 FROM pg_database WHERE datname = 'filedock'" | db)" ] || echo "CREATE DATABASE filedock OWNER filedock" | db
	(umask 077; cat > /etc/filedock.env <<ENV
SPRING_PROFILES_ACTIVE=prod
DB_URL=jdbc:postgresql://localhost:5432/filedock
DB_USERNAME=filedock
DB_PASSWORD=$password
ENV
	)
fi

install -m 755 install.sh /usr/local/bin/filedock-install
install -m 755 backup.sh /usr/local/bin/filedock-backup
install -m 644 filedock.service filedock-backup.service filedock-backup.timer /etc/systemd/system/
install -m 644 Caddyfile /etc/caddy/Caddyfile
systemctl daemon-reload
systemctl enable filedock
systemctl enable --now filedock-backup.timer caddy
systemctl reload-or-restart caddy
echo "The server is ready. Run deploy.ps1 on your computer next."
