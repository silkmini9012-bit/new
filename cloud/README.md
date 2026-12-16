# DriveLog 클라우드 서버

여러 사람이 쓰는 주행 기록·출발/주차 알림 서버예요. **사용자마다 자기 테슬라 개발자 앱(자기 API)** 을 써요.
운영자 서버는 기록·알림만 처리하고, 테슬라 API 요금은 각 사용자 계정의 월 $10 무료 할인으로 처리돼요.

## 사용자 흐름 (앱이 단계별로 안내)
1. 앱 설치 → 위치정보 동의 → **시작하기**
2. 앱이 보여 주는 두 주소(허용된 출처, 리디렉션 URI)를 복사해서 developer.tesla.com에서 내 앱 만들기
3. Client ID / Secret 붙여 넣기 → 서버가 테슬라에 확인·도메인 등록 자동 처리
4. 테슬라 로그인 → 차에 키 추가 → 실시간 기록 켜기 → 알림 구독

사용자마다 `u-xxxxxx.<운영자 도메인>` 전용 주소와 전용 키가 만들어져요 (테슬라는 개발자 앱마다 다른 도메인을 요구함).

## 운영자가 한 번 할 일
1. 무료 도메인: duckdns.org 로그인 → 하위 도메인 하나 만들기 (예: `mydrivelog`) → token 복사
2. 클라우드 VM 만들기 (Oracle Cloud Always Free / GCP e2-micro 등, Ubuntu 22.04/24.04, 공인 IP)
   - 콘솔 방화벽에서 TCP **80, 443, 8443** 열기
3. VM에서 설치: `curl -fsSL https://raw.githubusercontent.com/silkmini9012-bit/new/main/cloud/install.sh | sudo bash`
   - 도메인(`mydrivelog.duckdns.org`)과 DuckDNS 토큰 입력
4. 앱 빌드: GitHub 저장소 변수 `DRIVELOG_SERVER=https://mydrivelog.duckdns.org` 설정 후 릴리스
5. (선택) 카카오 지도: JavaScript 키의 사이트 도메인에 `https://<도메인>` 추가 → `.env`에 KAKAO_JS_KEY

업데이트: `sudo /opt/drivelog/cloud/update.sh`

## 비용
- 테슬라 Fleet API: **각 사용자 본인 계정**에 청구, 월 $10 할인 포함. 스트리밍은 차 1대 1시간 주행에 약 $0.006~0.01.
- 서버: VM 요금 (무료 등급 가능), 도메인 무료(DuckDNS)

## 법적 안내 (한국)
다른 사람의 차량 위치정보를 받아 서비스하면 「위치정보의 보호 및 이용 등에 관한 법률」에 따른
위치기반서비스사업 신고와 이용약관·동의 절차가 필요할 수 있어요. 운영 전에 확인하세요.
