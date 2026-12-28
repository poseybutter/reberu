# 릴리스 점검

> 버전: v0.5.0\
> 수정일: 2026-12-28

단계(MVP 단계, [product/overview.md](../product/overview.md) §6)를 마칠 때 확인한 것을 남긴다. 완료 기준이 어느 테스트로 확인되는지를 여기서 찾는다. 보안 테스트의 정의는 [architecture/security.md](../architecture/security.md) §15를 따른다.

## 1. v0.1

### 1.1 보안 테스트 연결표

[architecture/security.md](../architecture/security.md) §15.1의 v0.1 보안 테스트 ID와 그 ID를 이름에 적은 테스트 클래스다. 이 표는 `SecurityTestIdsTest`가 실제 테스트와 대조한다. 테스트를 더하거나 옮기면 표도 함께 고친다.

| 테스트 ID | 테스트 클래스 |
| --- | --- |
| `T-AUTH-STATE` | `GoogleLoginTest` |
| `T-AUTH-NONCE` | `GoogleLoginTest` |
| `T-AUTH-TOKEN` | `GoogleLoginTest` |
| `T-AUTH-SUB` | `GoogleLoginTest` |
| `T-AUTH-REDIRECT` | `GoogleLoginTest` |
| `T-AUTH-CONSENT` | `GoogleLoginTest` |
| `T-SESS-ROTATE` | `AuthSessionRepositoryTest`, `GoogleLoginTest`, `ReauthTest`, `SessionCookieTest` |
| `T-SESS-COOKIE` | `SessionCookieTest` |
| `T-SESS-REVOKE` | `SessionRevokeTest` |
| `T-SESS-REAUTH` | `ReauthTest` |
| `T-SESS-STORE` | `AuthSessionRepositoryTest` |
| `T-CSRF` | `CsrfTest`, `GoogleLoginTest` |
| `T-ISO-ORG` | `GuestTest`, `IsolationTest`, `JoinRequestReviewTest` |
| `T-ISO-TEAM` | `IsolationTest`, `JoinRequestReviewTest` |
| `T-AUTHZ-DECLARED` | `AccessDeclarationTest` |
| `T-AUTHZ-MATRIX` | `AuthorizationMatrixTest` |
| `T-AUTHZ-MASS` | `JobTypeTest`, `OrgSettingsTest` |
| `T-AUTHZ-LASTADMIN` | `LeaveTest`, `MemberTest`, `TeamMemberTest` |
| `T-GUEST-SCOPE` | `GuestTest` |
| `T-TOKEN-*` | `InviteLinkRedeemTest`, `InviteLinkTest` |
| `T-INV-EMAIL` | `MyInvitationTest` |
| `T-ORG-HIDDEN` | `JoinRequestTest` |
| `T-ORG-LIMIT` | `OrgCreationTest` |
| `T-ORG-OPEN` | `JoinRequestTest` |
| `T-HDR` | `SecurityHeadersTest` |
| `T-RATE` | `RateLimitDeclarationTest`, `RateLimitTest`, `SlidingWindowRateLimitsTest` |
| `T-LOG-MASK` | `LogMaskingTest` |
| `T-AUDIT-RECORD` | `ActivityLogTest` |
| `T-AUDIT-IMMUTABLE` | `ActivityLogImmutabilityTest` |
| `T-PRIV-DELETE` | `WithdrawalTest` |
| `T-MODULE-OFF` | `ModuleAccessTest` |

- `T-TOKEN-*`는 `T-TOKEN`으로 시작하는 이름을 모두 센다.
- `없음`은 아직 테스트가 없는 ID다. 테스트를 더하면 `SecurityTestIdsTest`의 `NOT_YET`에서도 지운다.
- 테스트 이름에는 security.md §15.1에 있는 ID만 쓴다. 표에 없는 ID를 쓰면 `SecurityTestIdsTest`가 실패한다.

### 1.2 권한 표

[architecture/tenancy.md](../architecture/tenancy.md) §9.2 권한 표의 단계 칸이 v0.1인 행은 `AuthorizationMatrixTest`가 문서의 표를 읽어 역할마다 확인한다. 허용 칸은 권한 판정을 통과하는지, 불가 칸은 `403 FORBIDDEN_ACTION`(볼 수 없는 대상이면 `404`)인지 본다. 조직·팀·운영자 경로의 엔드포인트가 어느 행에도 없으면 이 테스트가 실패한다.

조건부(△) 칸의 조건은 아래 테스트가 확인한다.

| 행 | 조건 | 테스트 |
| --- | --- | --- |
| 이메일 초대·손님 초대·초대 링크 | 팀 관리자는 자기 팀만 | `AuthorizationMatrixTest`(조직 경로는 403), `IsolationTest`(다른 팀은 404) |
| 초대 링크 만들기·끄기 | 조직이 초대 링크를 허용할 때만 | `InviteLinkTest` |
| 공개 팀 가입 요청 | 구성원(`MEMBER`)만 | `JoinRequestTest` |
| 팀·조직 스스로 나가기 | 마지막 관리자는 불가 | `AuthorizationMatrixTest`, `LeaveTest` |

- 단계 칸이 v0.2 이후인 행과 부분(조직 삭제 요청, 휴일 달력, 업무, 프로젝트, 리포트, 오늘의 할 일·출석)은 그 기능을 만드는 변경에서 테스트에 더한다(TEN-PERM-02).

### 1.3 가입 흐름

[architecture/tenancy.md](../architecture/tenancy.md) §7.3~7.6 흐름의 분기 끝과 그 끝을 확인하는 테스트다(PRD-MVP-13). 테스트는 `클래스.메서드`로 적고, `SecurityTestIdsTest`가 그 테스트가 있는지 대조한다. 분기 끝 목록은 `SecurityTestIdsTest`에도 두어 행이 빠지거나 바뀌면 실패하게 한다. 흐름이 바뀌어 분기 끝을 고치면 둘을 함께 고친다. §7.7 도메인 자동 가입과 흐름의 알림은 v0.3이라 뺀다.

| 흐름 | 분기 끝 | 테스트 |
| --- | --- | --- |
| §7.3 이메일 초대 | 초대 만들기, 같은 대상 대기 초대는 `REVOKED` | `InvitationTest.normalizesEmails`, `InvitationTest.replacesOpenInvitation` |
| §7.3 이메일 초대 | 팀 관리자 초대는 TEN-ADM-01이면 `PENDING_APPROVAL`, 조직 관리자 초대·설정 끔은 `PENDING` | `InvitationTest.teamAdminMemberInvitationNeedsReview` |
| §7.3 이메일 초대 | 조직 관리자 승인 → `PENDING`, 거절 → `REVOKED` | `InvitationTest.reviewsPendingApproval` |
| §7.3 이메일 초대 | 새 계정은 약관 동의 뒤 `ACTIVE` | `GoogleLoginTest.firstLoginWaitsForConsent`, `GoogleLoginTest.consentCreatesAccount` |
| §7.3 이메일 초대 | 첫 화면 초대 카드 | `MyInvitationTest.listsOnlyAcceptableInvitations` |
| §7.3 이메일 초대 | 수락 → 그 팀 첫 화면, 팀 없는 초대는 조직 멤버십만 | `MyInvitationTest.newAccountAcceptsTeamInvitation`, `MyInvitationTest.orgOnlyInvitationCreatesOrgMembership` |
| §7.3 이메일 초대 | 이미 구성원·팀원, 끝난 멤버십의 수락 | `MyInvitationTest.activeMemberKeepsMemberships`, `MyInvitationTest.endedMembershipsRejoin` |
| §7.3 이메일 초대 | 수락 실패(이메일 다름, 처리됨·기한 지남, 정지, 손님) | `MyInvitationTest.acceptsOnlyExactEmail`, `MyInvitationTest.rechecksAtAcceptance`, `MyInvitationTest.suspendedMembershipCannotAccept`, `MyInvitationTest.guestCannotAcceptMemberInvitation` |
| §7.3 이메일 초대 | 거절 → `DECLINED` | `MyInvitationTest.declinesInvitations` |
| §7.4 초대 링크 | 로그인 세션 없음 → `401` | `InviteLinkRedeemTest.unauthenticatedIsRejected` |
| §7.4 초대 링크 | 쓸 수 없는 링크 공통 응답(토큰·꺼짐·만료·상한·권한 상실·손님·조직 정지·팀 정지) | `InviteLinkRedeemTest.everyFailureLooksTheSame`, `InviteLinkRedeemTest.orgAndTeamStateDisableLinks`, `InviteLinkRedeemTest.creatorSuspendedInOrgDisablesLink` |
| §7.4 초대 링크 | 이미 그 팀 `ACTIVE` → 그 팀 첫 화면, 횟수 그대로 | `InviteLinkRedeemTest.activeMemberIsAlreadyMember` |
| §7.4 초대 링크 | 승인 필요 → `REQUESTED`·A2 | `InviteLinkRedeemTest.approvalLinkRequests`, `InviteLinkRedeemTest.activeMemberRequestsTeamOnly` |
| §7.4 초대 링크 | 승인 없음 → 조직·팀 `ACTIVE`, 그 팀 첫 화면 | `InviteLinkRedeemTest.outsiderJoins` |
| §7.4 초대 링크 | 끝난 멤버십(`LEFT`·`REJECTED`·`EXPIRED`), 조직 `REQUESTED`의 다시 판정 | `InviteLinkRedeemTest.endedMembershipsRejoin`, `InviteLinkRedeemTest.requestedMembershipIsJudgedAgain` |
| §7.4 초대 링크 | 만든 사람 × TEN-ADM-01 표 | `InviteLinkRedeemTest.teamAdminLinkFollowsAdmissionReview`, `JoinRequestReviewTest.teamAdminLinksWaitForOrgAdmin`, `JoinRequestReviewTest.teamApproval` |
| §7.5 가입 요청 | 숨은 조직은 검색·요청 모두 같은 `404` | `JoinRequestTest.hiddenOrgsLookTheSame` |
| §7.5 가입 요청 | 승인 필요 → `REQUESTED`, 바로 가입 → `ACTIVE`·`MEMBER`(A3) | `JoinRequestTest.approvalOrgRequests`, `JoinRequestTest.instantJoinDoesNotOpenTeams` |
| §7.5 가입 요청 | 이미 구성원·정지·손님 | `JoinRequestTest.currentMembershipsAreKept` |
| §7.5 가입 요청 | 조직 관리자 승인(팀·역할 선택)·거절 | `JoinRequestReviewTest.approvalPlacesTeam`, `JoinRequestReviewTest.orgRejection` |
| §7.5 가입 요청 | 거절 뒤 다시 요청 대기, 내보내진 사람 | `JoinRequestTest.rejectedRequestCoolsDown`, `JoinRequestTest.removedPeopleMustRequest` |
| §7.5 공개 팀 가입 | 조직 밖·손님·비공개·보관 팀·팀 정지 → `404` | `JoinRequestTest.teamJoinFailures` |
| §7.5 공개 팀 가입 | `ACTIVE` → 그 팀 첫 화면, `REQUESTED` → A2, 승인 필요 → `REQUESTED`, 바로 → `ACTIVE`·`TEAM_MEMBER` | `JoinRequestTest.publicTeamJoin` |
| §7.5 공개 팀 가입 | 내보내진 사람 → `REQUESTED` | `JoinRequestTest.removedPeopleMustRequest` |
| §7.5 공개 팀 가입 | 팀 관리자 승인·거절 | `JoinRequestReviewTest.teamApproval`, `JoinRequestReviewTest.teamRejection` |
| §7.6 손님 초대 | 승인 필요 → `PENDING_APPROVAL`, 승인 끔·조직 관리자가 만듦 → `PENDING` | `InvitationTest.guestInvitations` |
| §7.6 손님 초대 | 조직 관리자 승인 → `PENDING`, 거절 → `REVOKED` | `InvitationTest.reviewsGuestInvitation` |
| §7.6 손님 초대 | 수락 → 조직 `GUEST`·팀 `ACTIVE`, 만료 시각 = 수락 시각 + 이용 일수 | `MyInvitationTest.guestExpiryFollowsTeams`, `MyInvitationTest.memberAcceptsGuestInvitationWithoutExpiry` |

### 1.4 완료 기준

[product/overview.md](../product/overview.md) §6의 v0.1 완료 기준과 그 기준을 확인하는 테스트다.

- PRD-MVP-10: `IsolationTest`. 조직 2개·팀 3개·두 조직에 걸친 계정으로 만든 데이터에서 모든 조직·팀 엔드포인트가 남의 조직·팀에 같은 `404` 본문을 준다.
- PRD-MVP-11: `AuthorizationMatrixTest`와 §1.2의 조건부 칸 테스트
- PRD-MVP-12: `ModuleManagementTest.followsModuleLifecycle`
- PRD-MVP-13: §1.3의 테스트와 `SecurityTestIdsTest.flowChecklistNamesRealTests`
- PRD-MVP-14: CI(`ci.yml`)가 PR마다 PostgreSQL·MySQL·MariaDB에서 `./gradlew test bootJar`를 돌린다.

### 1.5 주기 작업

정해진 때 도는 작업(`@Scheduled`)과 서버가 여러 대일 때의 처리다. 모두 사용자 권한이나 세션 없이 돈다([architecture/security.md](../architecture/security.md) SEC-AUTHZ-14). 이 표는 `ScheduledJobsTest`가 코드의 `@Scheduled` 메서드와 대조한다. 작업을 더하거나 빼면 표도 함께 고친다.

| 작업 | 하는 일 | 서버가 여러 대일 때 |
| --- | --- | --- |
| `ActivityLogCleanup.scheduled` | 보관 기간이 지난 활동 기록 삭제 | 같은 조건의 삭제라 겹쳐도 결과가 같다 |
| `SignupService.deleteExpired` | 기한이 지난 가입 대기 정보 삭제 | 같은 조건의 삭제 |
| `AuthSessionCleanup.deleteExpired` | 기한이 지난 세션 삭제 | 같은 조건의 삭제 |
| `EventBacklogMetrics.refresh` | 미완료 이벤트 수를 지표로 읽기 | 읽기만 하고 지표는 서버마다 따로 |
| `EventPublicationCleanup.deleteExpired` | 보관 기간이 지난 완료 이벤트 기록 삭제 | 같은 조건의 삭제(ARCH-EVT-12) |
| `EventRetry.scheduled` | 미완료 이벤트 다시 보내기 | `JobLocks` 잠금을 잡은 서버 하나만(ARCH-EVT-12) |
| `IdempotencyKeyCleanup.scheduled` | 기한이 지난 중복 방지 키 삭제 | 같은 조건의 삭제 |
| `SlidingWindowRateLimits.purgeStale` | 지난 요청 제한 기록을 메모리에서 비우기 | 서버 메모리만 다룬다 |
| `GuestExpiry.scheduled` | 기한이 지난 손님 멤버십 만료 | 조직 행을 잠그고 상태를 다시 읽어 한 번만 처리 |

### 1.6 릴리스 전 점검

[architecture/security.md](../architecture/security.md) §15.2 점검의 v0.1 결과다.

| 점검 | 결과 |
| --- | --- |
| §15.1 v0.1 테스트가 CI에서 통과 | §1.1의 모든 ID가 테스트에 있고 `NOT_YET`은 비었다. CI 세 DB 통과 |
| 엔드포인트·구독·정해진 때 작업의 권한 선언 | 엔드포인트는 `AccessDeclarationTest`가 확인한다. v0.1에는 모듈 구독이 없다. 정해진 때 작업은 §1.5 |
| 요청 DTO 문자열의 길이 상한 | `RequestLengthLimitTest`. 점검에서 찾은 `@Valid` 누락은 #91에서 고쳤다 |
| 의존성의 이유·유지 상태·취약점 | 목록과 이유는 [docs/ai/backend.md](../ai/backend.md) §1. 판은 Spring Boot 4.1.2가 관리한다. Dependabot 알림 0건(2026-11-30) |
| 비밀값이 코드·설정·로그에 없음 | 전체 이력(커밋 176개)에서 키·토큰 모양을 찾았다. 걸린 3곳은 테스트용 가짜 값이다. `.env`는 올라간 적이 없고 `.env.example`의 비밀값 칸은 늘 비어 있었다. 로그는 `LogMaskingTest` |
| 보안 검토(`/security-review`) | v0.1 전체 코드를 인증·세션, 권한·격리, 가입 흐름, 입력·오류·노출의 네 영역으로 검토했다. 보고 기준을 넘는 취약점은 없었다. 찾은 정합성 버그(조직에서 정지된 팀 관리자의 초대 링크)는 #89에서 고쳤다 |
| 규칙을 바꿨으면 연결된 테스트도 바꿈 | v0.1에서 바꾼 SEC 규칙(SEC-INPUT-01, SEC-AUTHZ-14)은 `RequestLengthLimitTest`, `ScheduledJobsTest`로 확인한다 |

보안 검토에서 고치지 않고 남긴 낮은 위험은 아래와 같다. 다음 단계에서 다시 본다.

- CSRF 쿠키(`XSRF-TOKEN`)에 `__Host-` 접두어가 없다.
- ID 토큰에 `auth_time`이 없으면 지금 시각을 최근 인증 시각으로 쓴다.
- 가입 동의 직후 한 시간은 최근 인증으로 본다.
- 조직 활동 기록 커서는 필터를 바꿔 다시 써도 거부하지 않는다.

## 2. v0.2

### 2.1 보안 테스트 연결표

[architecture/security.md](../architecture/security.md) §15.1의 v0.2 보안 테스트 ID와 그 ID를 이름에 적은 테스트 클래스다. §1.1과 같은 규칙으로 `SecurityTestIdsTest`가 대조한다.

| 테스트 ID | 테스트 클래스 |
| --- | --- |
| `T-XSS-SANITIZE` | `RichTextTest` |
| `T-INPUT-LIMIT` | `RequestBodyLimitTest`, `RequestLengthLimitTest` |
| `T-AUTHZ-TASK` | `TaskTest` |
| `T-AUTHZ-RELOCK` | `AccessRecheckTest` |
