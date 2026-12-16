#!/usr/bin/env bash
# 새 버전으로 업데이트 (기록·키·설정은 data/ 와 .env 에 그대로 남음)
set -euo pipefail
cd "$(dirname "$0")"
git pull -q
docker compose up -d --build
echo "업데이트 완료"
