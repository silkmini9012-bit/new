#!/usr/bin/env bash
# DriveLog 클라우드 서버 설치 (Ubuntu 22.04/24.04, x86_64 또는 arm64)
#   curl -fsSL https://raw.githubusercontent.com/silkmini9012-bit/new/main/cloud/install.sh | sudo bash
set -euo pipefail
DIR=/opt/drivelog
REPO=https://github.com/silkmini9012-bit/new.git
say() { printf '\n\033[1;34m▶ %s\033[0m\n' "$*"; }

say "1/6 필요한 프로그램 설치 (docker, git, tailscale)"
command -v docker >/dev/null || curl -fsSL https://get.docker.com | sh
command -v git >/dev/null || apt-get install -y git
command -v tailscale >/dev/null || curl -fsSL https://tailscale.com/install.sh | sh

say "2/6 프로그램 받기"
if [ -d "$DIR/.git" ]; then git -C "$DIR" pull -q; else git clone -q --depth 1 "$REPO" "$DIR"; fi
cd "$DIR/cloud"
[ -f .env ] || cp .env.example .env

say "3/6 Tailscale 연결 (인터넷 공개 주소 만들기)"
if ! tailscale status >/dev/null 2>&1; then
  if [ -n "${TS_AUTHKEY:-}" ]; then tailscale up --authkey="$TS_AUTHKEY" --hostname=drivelog
  else tailscale up --hostname=drivelog; fi   # 화면에 나오는 주소를 열어 로그인
fi
HOST=$(tailscale status --json | sed -n 's/.*"DNSName": *"\([^"]*\)\.".*/\1/p' | head -1)
echo "공개 주소: https://$HOST"
sed -i "s/^PUBLIC_HOST=.*/PUBLIC_HOST=$HOST/" .env

say "4/6 인증서 발급 + 공개 통로 열기 (Funnel 443, 8443)"
mkdir -p data/telemetry
"$DIR/cloud/renew-cert.sh" || { echo "인증서 발급 실패: Tailscale 관리 페이지에서 HTTPS를 켜 주세요 (DNS → HTTPS Certificates)"; exit 1; }
tailscale funnel --bg --https=443 http://127.0.0.1:8080
tailscale funnel --bg --tcp=8443 tcp://127.0.0.1:4443
# 인증서 매일 확인 (바뀌면 텔레메트리 재시작)
echo "17 4 * * * root $DIR/cloud/renew-cert.sh >/dev/null 2>&1" > /etc/cron.d/drivelog-cert

say "5/6 테슬라 개발자 앱 정보 입력"
grep -q '^TESLA_CLIENT_ID=.\+' .env || { read -rp "Tesla Client ID: " v </dev/tty; sed -i "s/^TESLA_CLIENT_ID=.*/TESLA_CLIENT_ID=$v/" .env; }
grep -q '^TESLA_CLIENT_SECRET=.\+' .env || { read -rsp "Tesla Client Secret (입력은 화면에 안 보여요): " v </dev/tty; echo; sed -i "s/^TESLA_CLIENT_SECRET=.*/TESLA_CLIENT_SECRET=$v/" .env; }
chmod 600 .env

say "6/6 서버 시작"
docker compose up -d --build
cat <<MSG

완료! 테슬라 개발자 앱(developer.tesla.com → 앱 → 수정)에 아래 두 가지를 추가하세요:
  허용되는 출처(Origin):   https://$HOST
  리디렉션 URI:            https://$HOST/auth/callback
그다음 휴대폰에서 https://$HOST 를 열거나 DriveLog 앱으로 로그인하면 돼요.
MSG
