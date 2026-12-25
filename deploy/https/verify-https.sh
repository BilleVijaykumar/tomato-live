#!/usr/bin/env bash
set -euo pipefail

PUBLIC_IP="13.232.117.116"
BASE="https://${PUBLIC_IP}"

echo "=== [1] Certificate details (issuer, SAN, validity) ==="
echo | openssl s_client -servername "${PUBLIC_IP}" -connect "${PUBLIC_IP}:443" 2>/dev/null \
  | openssl x509 -noout -issuer -subject -dates -ext subjectAltName

echo ""
echo "=== [2] HTTP -> HTTPS redirect ==="
curl -sS -o /dev/null -D - "http://${PUBLIC_IP}/" | grep -iE "HTTP/|location:"

echo ""
echo "=== [3] Frontend (/) ==="
curl -sS -o /dev/null -w "GET / -> HTTP %{http_code}\n" "${BASE}/"

echo ""
echo "=== [4] Backend Actuator Health ==="
curl -sS "${BASE}/actuator/health"
echo ""

echo "=== [5] Swagger / OpenAPI ==="
curl -sS -o /dev/null -w "GET /docs -> HTTP %{http_code}\n" "${BASE}/docs"
curl -sS -o /dev/null -w "GET /v3/api-docs -> HTTP %{http_code}\n" "${BASE}/v3/api-docs"

echo ""
echo "=== [6] Next.js BFF Session & Auth Proxy ==="
curl -sS "${BASE}/api/auth/session"
echo ""
curl -sS -o /dev/null -w "GET /api/backend/restaurants (unauth) -> HTTP %{http_code}\n" "${BASE}/api/backend/restaurants"

echo ""
echo "=== [7] Direct Spring Boot API (unauth) ==="
curl -sS -o /dev/null -w "GET /api/restaurants (unauth) -> HTTP %{http_code}\n" "${BASE}/api/restaurants"
curl -sS -o /dev/null -w "GET /api/orders/00000000-0000-0000-0000-000000000000/track (unauth) -> HTTP %{http_code}\n" \
  "${BASE}/api/orders/00000000-0000-0000-0000-000000000000/track"

echo ""
echo "=== [8] Certbot timer status ==="
systemctl list-timers --all | grep -i certbot || true
sudo certbot certificates || true
