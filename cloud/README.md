# DriveLog 클라우드 서버

여러 사람이 각자 테슬라 계정으로 로그인해서 쓰는 주행 기록·출발/주차 알림 서버예요.
사용자는 **앱 설치 → 테슬라 로그인 → 키 승인 → 알림 구독** 만 하면 돼요.

## 운영자가 한 번 할 일
1. 클라우드 VM 만들기 (Ubuntu 22.04/24.04, 1 vCPU · 1GB RAM 이상이면 충분)
2. VM에서 설치: `curl -fsSL https://raw.githubusercontent.com/silkmini9012-bit/new/main/cloud/install.sh | sudo bash`
   - Tailscale 로그인 주소가 나오면 열어서 로그인 (또는 `TS_AUTHKEY=... ` 를 앞에 붙여 실행)
   - 테슬라 Client ID / Secret 입력
3. developer.tesla.com → 앱 → 수정: 허용 출처 `https://<호스트>`, 리디렉션 URI `https://<호스트>/auth/callback` 추가
4. (선택) 카카오 개발자 콘솔: JavaScript 키의 사이트 도메인에 `https://<호스트>` 추가 → `.env`에 KAKAO_JS_KEY

업데이트: `sudo /opt/drivelog/cloud/update.sh`

## 비용
- 테슬라 Fleet API: 운영자 계정에 청구. 계정당 월 $10 할인 포함. 스트리밍은 차 1대가 1시간 주행할 때 약 $0.006~0.01.
- 서버: VM 요금 (무료 등급 가능)

## 법적 안내 (한국)
다른 사람의 차량 위치정보를 받아 서비스하면 「위치정보의 보호 및 이용 등에 관한 법률」에 따른
위치기반서비스사업 신고와 이용약관·동의 절차가 필요할 수 있어요. 운영 전에 확인하세요.
