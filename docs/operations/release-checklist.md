# 릴리스 점검

> 버전: v0.3.0\
> 수정일: 2026-11-30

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
| §7.4 초대 링크 | 쓸 수 없는 링크 공통 응답(토큰·꺼짐·만료·상한·권한 상실·손님·조직 정지·팀 정지) | `InviteLinkRedeemTest.everyFailureLooksTheSame`, `InviteLinkRedeemTest.orgAndTeamStateDisableLinks` |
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
