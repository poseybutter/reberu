package reberu.core.access.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import reberu.core.access.MembershipDirectory.Role;
import reberu.core.access.TeamContext;
import reberu.core.access.TeamVisits;

class AccessInterceptorVisitTest {

    private static final Instant AT = Instant.parse("2027-03-01T01:00:00Z");

    @Test
    @DisplayName("TEN-CTX-11: 팀 역할이 있으면 요청이 끝난 뒤 판정 시각으로 방문 처리, 하나가 실패해도 응답에 영향 없고 다음 처리는 계속")
    void callsVisitsAfterCompletion() {
        List<Instant> visited = new ArrayList<>();
        TeamVisits failing = (team, at) -> {
            throw new IllegalStateException("방문 처리 실패 확인");
        };
        TeamVisits recording = (team, at) -> visited.add(at);
        AccessInterceptor interceptor = new AccessInterceptor(null, null, () -> List.of(failing, recording),
                Clock.systemUTC());

        assertThatCode(() -> interceptor.afterCompletion(request(Role.VIEWER), new MockHttpServletResponse(),
                null, null)).doesNotThrowAnyException();
        assertThat(visited).containsExactly(AT);
    }

    @Test
    @DisplayName("TEN-CTX-11: 팀 역할 없는 조직 관리자 열람, 팀 판정 없는 요청은 방문 처리 없음")
    void skipsWithoutTeamRole() {
        List<Instant> visited = new ArrayList<>();
        AccessInterceptor interceptor = new AccessInterceptor(null, null,
                () -> List.of((team, at) -> visited.add(at)), Clock.systemUTC());

        interceptor.afterCompletion(request(null), new MockHttpServletResponse(), null, null);
        interceptor.afterCompletion(new MockHttpServletRequest(), new MockHttpServletResponse(), null, null);

        assertThat(visited).isEmpty();
    }

    private static MockHttpServletRequest request(Role role) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(AccessInterceptor.TEAM_CONTEXT,
                new TeamContext(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), role, role == null, false));
        request.setAttribute(AccessInterceptor.VISITED_AT, AT);
        return request;
    }

}
