# ADR-0020. 서식 있는 글 정리: jsoup 허용 목록

> 버전: v0.1.0\
> 수정일: 2026-12-07

- 상태: Accepted
- 영향: [architecture/security.md](../architecture/security.md) SEC-INPUT-04·05, [docs/ai/backend.md](../ai/backend.md) §1, `core.support.RichText`

## 맥락

- 업무 설명과 리포트 공지 칸은 서식 있는 글이다. 저장할 때 허용 목록으로 정리해야 한다(SEC-INPUT-04·05).
- HTML 정리는 브라우저의 파싱 규칙과 맞아야 안전하다. 정규식이나 직접 만든 파서로는 파싱 차이를 이용한 우회(`jav&#x09;ascript:`, 닫히지 않은 태그, 대소문자 섞기)를 다 막기 어렵다.
- 의존성은 꼭 필요할 때만 더하고, 판을 고정한다(SEC-DEP-01·04).

## 결정

- `org.jsoup:jsoup`의 `Safelist`로 정리한다. 판은 Spring Boot BOM이 관리하지 않으므로 `build.gradle.kts`에 직접 고정한다.
- 정리는 `core.support.RichText.sanitize()` 한 곳에서 한다. 허용 태그·속성·링크 스킴은 SEC-INPUT-04·05와 같다.
- 사용자 정의 허용 목록에는 내용을 그대로 두는 요소(`script`, `style`, `textarea` 등)를 넣지 않는다.
- 브라우저에서는 FE-XSS-01대로 한 번 더 정리한다.

## 검토한 대안

| 대안 | 버린 이유 |
| --- | --- |
| OWASP Java HTML Sanitizer | 정리 전용이라 맞지만, 판이 자주 바뀌고 배포 좌표를 옮기는 중이라 판 고정과 취약점 추적이 불확실하다 |
| 직접 만든 정리 코드 | 브라우저 파싱과 어긋나는 입력을 다 막기 어렵고, 보안 핵심 코드를 직접 유지해야 한다 |
| 서식 없는 글로만 받음 | 업무 설명의 목록·링크·코드 같은 서식이 화면 정의(C2)에 있다 |

## 결과

- 좋아지는 점: 브라우저와 같은 규칙으로 파싱한 뒤 허용 목록만 남긴다. 런타임 의존성을 더 끌고 오지 않는다.
- 감수하는 점: BOM 밖에서 판을 직접 올려야 한다. 취약점 알림(Dependabot)을 보고 판을 올린다.
- 후속 작업: 리포트 공지 칸(v0.3)도 `RichText`를 쓴다.
