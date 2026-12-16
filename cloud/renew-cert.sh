#!/usr/bin/env bash
# Tailscale(Let's Encrypt) 인증서를 텔레메트리 서버용으로 복사. 바뀌었을 때만 텔레메트리 재시작
set -euo pipefail
cd "$(dirname "$0")"
HOST=$(sed -n 's/^PUBLIC_HOST=//p' .env)
[ -n "$HOST" ] || { echo "PUBLIC_HOST 없음"; exit 1; }
mkdir -p data/telemetry
tailscale cert --cert-file /tmp/dl.crt --key-file /tmp/dl.key "$HOST" >/dev/null
if ! cmp -s /tmp/dl.crt data/telemetry/server-chain.crt; then
  install -m 644 /tmp/dl.crt data/telemetry/server-chain.crt
  install -m 644 /tmp/dl.key data/telemetry/server.key
  docker compose restart telemetry >/dev/null 2>&1 || true
  echo "인증서 갱신됨"
fi
rm -f /tmp/dl.crt /tmp/dl.key
