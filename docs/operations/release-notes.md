# 릴리스 노트

> 버전: v0.1.1\
> 수정일: 2026-12-02

판마다 새 마이그레이션, 새 환경 변수, 깨지는 변경 기록([CONTRIBUTING.md](../../CONTRIBUTING.md) §3). 단계별 점검 결과는 [release-checklist.md](release-checklist.md).

## v0.1.0

### 포함 기능
- Google 로그인과 세션
- 조직·팀·멤버십, 권한 판정
- 가입: 이메일 초대, 초대 링크, 가입 요청, 공개 팀 가입, 손님 초대
- 모듈 켜기·끄기
- 활동 기록, 운영자의 조직 정지

### 마이그레이션
- `V1`~`V28` 전부 신규
- 복사한 저장소의 company 마이그레이션은 `V28_1__`부터

### 환경 변수
- 필수: `DB_PASSWORD`, `CURSOR_SIGNING_KEY`, `GOOGLE_CLIENT_ID`, `GOOGLE_CLIENT_SECRET`
- `SINGLE_ORG` 배포 시 필수: `SINGLE_ORG_NAME`, `SINGLE_ORG_TIME_ZONE`, `SINGLE_ORG_ADMIN_EMAIL`
- observability 프로필 사용 시 필수: `GRAFANA_ADMIN_PASSWORD`
- 그 밖의 선택 항목: [`.env.example`](../../.env.example)

### 깨지는 변경
- 없음
