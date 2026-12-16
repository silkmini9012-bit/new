#!/usr/bin/env bash
# DriveLog 클라우드 서버 설치 (Ubuntu 22.04/24.04, x86_64·arm64, 공인 IP)
#   curl -fsSL https://raw.githubusercontent.com/silkmini9012-bit/new/main/cloud/install.sh | sudo bash
set -euo pipefail
DIR=/opt/drivelog
REPO=https://github.com/silkmini9012-bit/new.git
say() { printf '\n\033[1;34m▶ %s\033[0m\n' "$*"; }
ask() { local v; read -rp "$1: " v </dev/tty; echo "$v"; }
setenv() { grep -q "^$1=" .env && sed -i "s|^$1=.*|$1=$2|" .env || echo "$1=$2" >> .env; }

say "1/5 필요한 프로그램 설치 (docker, git)"
command -v docker >/dev/null || curl -fsSL https://get.docker.com | sh
command -v git >/dev/null || (apt-get update -qq && apt-get install -y -qq git)

say "2/5 프로그램 받기"
if [ -d "$DIR/.git" ]; then git -C "$DIR" pull -q; else git clone -q --depth 1 "$REPO" "$DIR"; fi
cd "$DIR/cloud"
[ -f .env ] || cp .env.example .env

say "3/5 도메인 설정"
BASE=$(sed -n 's/^BASE_DOMAIN=//p' .env)
if [ -z "$BASE" ]; then BASE=$(ask "운영자 도메인 (예: mydrivelog.duckdns.org)"); setenv BASE_DOMAIN "$BASE"; fi
if [[ "$BASE" == *.duckdns.org ]]; then
  TOK=$(sed -n 's/^DUCKDNS_TOKEN=//p' .env)
  [ -n "$TOK" ] || { TOK=$(ask "DuckDNS 토큰 (duckdns.org 첫 화면의 token)"); setenv DUCKDNS_TOKEN "$TOK"; }
  SUB=${BASE%.duckdns.org}
  echo "*/5 * * * * root curl -fsS 'https://www.duckdns.org/update?domains=$SUB&token=$TOK&ip=' >/dev/null 2>&1" > /etc/cron.d/drivelog-duckdns
  curl -fsS "https://www.duckdns.org/update?domains=$SUB&token=$TOK&ip=" && echo " ← DuckDNS IP 갱신"
fi
chmod 600 .env

say "4/5 방화벽 열기 (80, 443, 8443)"
if command -v ufw >/dev/null && ufw status | grep -q active; then ufw allow 80,443,8443/tcp; fi
# Oracle Cloud Ubuntu 이미지는 iptables로 막혀 있음
if iptables -S INPUT 2>/dev/null | grep -q "REJECT"; then
  for p in 80 443 8443; do iptables -C INPUT -p tcp --dport $p -j ACCEPT 2>/dev/null || iptables -I INPUT 5 -p tcp --dport $p -j ACCEPT; done
  command -v netfilter-persistent >/dev/null && netfilter-persistent save || true
fi
echo "※ 클라우드 콘솔의 보안 규칙(Oracle: Security List / GCP: 방화벽)에서도 TCP 80, 443, 8443을 열어 주세요."

say "5/5 서버 시작"
mkdir -p data/telemetry caddy-data
docker compose up -d --build
echo "17 */6 * * * root $DIR/cloud/renew-cert.sh >/dev/null 2>&1" > /etc/cron.d/drivelog-cert
for i in $(seq 1 30); do "$DIR/cloud/renew-cert.sh" >/dev/null 2>&1 && [ -s data/telemetry/server-chain.crt ] && break; sleep 10; done
[ -s data/telemetry/server-chain.crt ] && echo "인증서 준비 완료" || echo "⚠ 아직 인증서가 없어요. 도메인이 이 서버 IP를 가리키는지, 80/443 포트가 열렸는지 확인하세요."
cat <<MSG

완료! 휴대폰에서 https://$BASE 를 열거나 DriveLog 앱을 설치하면 돼요.
사용자는 각자 자기 테슬라 개발자 앱을 만들고(앱이 안내), 내 서버는 기록·알림만 처리해요.
MSG
