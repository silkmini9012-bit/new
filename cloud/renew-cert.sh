#!/usr/bin/env bash
# Caddy가 받은 운영자 도메인 인증서를 텔레메트리 서버용으로 복사. 바뀌었을 때만 텔레메트리 재시작
set -euo pipefail
cd "$(dirname "$0")"
BASE=$(sed -n 's/^BASE_DOMAIN=//p' .env)
SRC=$(find caddy-data/caddy/certificates -type d -name "$BASE" 2>/dev/null | head -1)
[ -n "$SRC" ] && [ -s "$SRC/$BASE.crt" ] || exit 1
if ! cmp -s "$SRC/$BASE.crt" data/telemetry/server-chain.crt; then
  install -m 644 "$SRC/$BASE.crt" data/telemetry/server-chain.crt
  install -m 644 "$SRC/$BASE.key" data/telemetry/server.key
  docker compose restart telemetry >/dev/null 2>&1 || true
  echo "인증서 갱신됨"
fi
