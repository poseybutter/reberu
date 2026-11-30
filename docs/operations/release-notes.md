# 릴리스 노트

> 버전: v0.1.0\
> 수정일: 2026-11-30

`vMAJOR.MINOR.PATCH` 태그마다 새 마이그레이션, 새 환경 변수, 깨지는 변경을 적는다([CONTRIBUTING.md](../../CONTRIBUTING.md) §3). 복사한 저장소는 새 태그를 받기 전에 이 문서에서 해당 판을 읽는다. 단계를 마칠 때 확인한 것은 [operations/release-checklist.md](release-checklist.md)에 있다.

## v0.1.0

첫 릴리스다. 조직·팀·멤버십, Google 로그인과 세션, 가입 방법(이메일 초대, 초대 링크, 가입 요청, 공개 팀 가입, 손님 초대), 권한 판정, 모듈 켜기·끄기, 활동 기록, 운영자의 조직 정지를 담는다. 업무·출석 같은 기능은 v0.2부터 더한다([product/overview.md](../product/overview.md) §6).

### 새 마이그레이션

첫 릴리스라 모든 마이그레이션이 새것이다. 빈 DB에 `V1`부터 `V28`까지 차례로 적용된다.

- 세 DB 공통(`db/migration/core`): `V1`, `V19`, `V22`, `V23`
- DB마다 따로(`db/migration/vendor/{postgresql,mysql,mariadb}`): `V2`~`V18`, `V20`, `V21`, `V24`~`V28`

이 판을 받은 복사한 저장소는 새 company 마이그레이션을 `V28_1__`부터 쓴다. company 위치를 더하는 방법은 [CONTRIBUTING.md](../../CONTRIBUTING.md) §3을 따른다.

### 새 환경 변수

모든 환경 변수가 새것이다. 설명과 기본값은 [`.env.example`](../../.env.example)에 있다.

- 필수: `DB_PASSWORD`, `CURSOR_SIGNING_KEY`, `GOOGLE_CLIENT_ID`, `GOOGLE_CLIENT_SECRET`
- `DEPLOYMENT_MODE`가 `SINGLE_ORG`일 때 필수: `SINGLE_ORG_NAME`, `SINGLE_ORG_TIME_ZONE`, `SINGLE_ORG_ADMIN_EMAIL`
- observability 프로필을 띄울 때 필수: `GRAFANA_ADMIN_PASSWORD`
- 선택: 주소·DB(`APP_BASE_URL`, `DB_URL`, `DB_USERNAME`), 판(`APP_VERSION`, `APP_MIN_VERSION`), 약관(`TERMS_VERSION`, `PRIVACY_VERSION`), 세션(`SESSION_*`), 보관 기간(`ACTIVITY_LOG_RETENTION`, `EVENT_PUBLICATION_RETENTION`), 운영자(`OPERATOR_ACCOUNT_IDS`), 프록시(`FORWARD_HEADERS_STRATEGY`), 요청 제한(`RATE_LIMIT_*`), 관리 포트(`MANAGEMENT_PORT`, `MANAGEMENT_ADDRESS`)

### 깨지는 변경

첫 릴리스라 없다.
