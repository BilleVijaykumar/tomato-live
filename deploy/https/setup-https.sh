#!/usr/bin/env bash
set -euo pipefail

# Safe, backup-first HTTPS setup for Tomato Live on Ubuntu EC2 using
# Nginx + Certbot 5.4+ + Let's Encrypt short-lived IP certificate.
# Does NOT touch Docker volumes, PostgreSQL, Redis, JWT secrets, or webhook secrets.

PUBLIC_IP="13.232.117.116"
WEBROOT="/var/www/certbot"
BACKUP_DIR="/root/tomato-https-backup-$(date +%Y%m%d-%H%M%S)"
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

echo "=== [1/8] Inspecting EC2 deployment ==="
lsb_release -a 2>/dev/null || cat /etc/os-release
echo "--- Services ---"
systemctl status tomato-frontend --no-pager -l | head -n 12 || true
echo "--- Docker containers ---"
docker ps --format "table {{.Names}}\t{{.Image}}\t{{.Status}}\t{{.Ports}}" || true
echo "--- Local health probes ---"
curl -fsS http://127.0.0.1:8080/actuator/health || echo "WARN: backend not responding on 127.0.0.1:8080"
echo ""
curl -fsS -o /dev/null -w "frontend HTTP %{http_code}\n" http://127.0.0.1:3000 || echo "WARN: frontend not responding on 127.0.0.1:3000"

echo ""
echo "IMPORTANT: Verify in AWS Console that ${PUBLIC_IP} is an Elastic IP."
echo "If it is ephemeral, stopping/starting EC2 will change the IP and break this IP certificate."
read -r -p "Continue with HTTPS setup for ${PUBLIC_IP}? [y/N] " CONFIRM
if [[ "${CONFIRM}" != "y" && "${CONFIRM}" != "Y" ]]; then
  echo "Aborted by user."
  exit 0
fi

echo "=== [2/8] Backing up existing Nginx configs to ${BACKUP_DIR} ==="
sudo mkdir -p "${BACKUP_DIR}"
if [[ -d /etc/nginx ]]; then
  sudo cp -a /etc/nginx "${BACKUP_DIR}/nginx"
fi

echo "=== [3/8] Installing Nginx and ensuring Certbot >= 5.4 via snap ==="
sudo apt-get update -y
sudo apt-get install -y nginx snapd curl
sudo systemctl enable --now nginx

# Ubuntu apt certbot is often too old for --ip-address / shortlived profiles.
if ! command -v certbot >/dev/null 2>&1 || ! certbot --version | grep -qE "certbot (5\.[4-9]|[6-9]\.)"; then
  echo "Installing latest Certbot from snap..."
  sudo apt-get remove -y certbot python3-certbot-nginx >/dev/null 2>&1 || true
  sudo snap install --classic certbot
  sudo ln -sf /snap/bin/certbot /usr/bin/certbot
fi
nginx -v
certbot --version

# Guard against older Certbot versions
if ! certbot --help certonly | grep -q -- "--ip-address"; then
  echo "ERROR: Installed Certbot does not support --ip-address. Upgrade to Certbot 5.4+."
  exit 1
fi

echo "=== [4/8] Installing HTTP bootstrap config for ACME HTTP-01 ==="
sudo mkdir -p "${WEBROOT}/.well-known/acme-challenge"
sudo chown -R www-data:www-data "${WEBROOT}"
sudo cp "${SCRIPT_DIR}/nginx-http-bootstrap.conf" /etc/nginx/sites-available/tomato-live
sudo ln -sf /etc/nginx/sites-available/tomato-live /etc/nginx/sites-enabled/tomato-live
sudo rm -f /etc/nginx/sites-enabled/default
sudo nginx -t
sudo systemctl reload nginx

echo "=== [5/8] Testing HTTP-01 validation against Let's Encrypt STAGING (dry-run) ==="
sudo certbot certonly \
  --dry-run  \
  --non-interactive \
  --agree-tos \
  --register-unsafely-without-email \
  --preferred-profile shortlived \
  --webroot \
  --webroot-path "${WEBROOT}" \
  --ip-address "${PUBLIC_IP}"

echo "=== [6/8] Issuing production Let's Encrypt short-lived IP certificate ==="
sudo certbot certonly \
  --non-interactive \
  --agree-tos \
  --register-unsafely-without-email \
  --preferred-profile shortlived \
  --webroot \
  --webroot-path "${WEBROOT}" \
  --ip-address "${PUBLIC_IP}" \
  --deploy-hook "systemctl reload nginx"

echo "=== [7/8] Enabling production HTTPS Nginx config ==="
sudo cp "${SCRIPT_DIR}/nginx-tomato-https.conf" /etc/nginx/sites-available/tomato-live
sudo nginx -t
sudo systemctl reload nginx

echo "=== [8/8] Verifying automatic renewal timer & dry-run ==="
sudo systemctl enable --now snap.certbot.renew.timer 2>/dev/null || sudo systemctl enable --now certbot.timer
systemctl list-timers --all | grep -i certbot || true
sudo certbot renew --dry-run

echo ""
echo "HTTPS setup finished. Run ./verify-https.sh to validate all endpoints."
echo "Next step: update tomato-frontend env so:"
echo "  API_BASE_URL=http://127.0.0.1:8080"
echo "  NEXT_PUBLIC_API_BASE_URL=https://${PUBLIC_IP}"
echo "and restart only the frontend service: sudo systemctl restart tomato-frontend"
