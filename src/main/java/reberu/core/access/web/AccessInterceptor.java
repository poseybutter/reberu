package reberu.core.access.web;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;
import reberu.core.access.Access;
import reberu.core.access.AccessLevel;
import reberu.core.access.TeamContext;
import reberu.core.access.TeamVisits;
import reberu.core.support.ErrorCode;
import reberu.core.support.ReberuException;
import reberu.core.support.SecurityMetrics;
import reberu.core.support.SecurityMetrics.Rejection;

class AccessInterceptor implements HandlerInterceptor {

    static final String ORG_CONTEXT = AccessInterceptor.class.getName() + ".org";
    static final String TEAM_CONTEXT = AccessInterceptor.class.getName() + ".team";
    static final String VISITED_AT =AccessInterceptor.class.getName() + ".visitedAt";
    private static final Logger log = LoggerFactory.getLogger(AccessInterceptor.class);

    private final AccessDecider decider;
    private final Operators operators;
    private final Supplier<List<TeamVisits>> visits;
    private final Clock clock;

    AccessInterceptor(AccessDecider decider, Operators operators, Supplier<List<TeamVisits>> visits, Clock clock) {
        this.decider = decider;
        this.operators = operators;
        this.visits = visits;
        this.clock = clock;
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler,
            Exception exception) {
        if (!(request.getAttribute(TEAM_CONTEXT) instanceof TeamContext team) || team.role() == null
                || !(request.getAttribute(VISITED_AT) instanceof Instant at)) {
            return;
        }
        for (TeamVisits visit : visits.get()) {
            try {
                visit.visited(team, at);
            }
            catch (RuntimeException failure) {
                log.warn("팀 방문 처리 실패: team={} visit={}", team.teamId(), visit.getClass().getSimpleName(),
                        failure);
            }
        }
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        try {
            decide(request, handler);
        }
        catch (ReberuException denied) {
            if (denied instanceof AccessHiddenException) {
                SecurityMetrics.rejected(Rejection.ACCESS_HIDDEN);
            }
            else if (denied.code() == ErrorCode.FORBIDDEN_ACTION) {
                SecurityMetrics.rejected(Rejection.ACCESS_FORBIDDEN);
            }
            throw denied;
        }
        return true;
    }

    private void decide(HttpServletRequest request, Object handler) {
        Object pattern = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        if (!(handler instanceof HandlerMethod method) || pattern == null
                || !AccessDeclarations.isApi(pattern.toString())) {
            return;
        }
        Access access = method.getMethodAnnotation(Access.class);
        if (access == null) {
            throw AccessDecider.notFound();
        }
        switch (access.value().scope()) {
            case ORG -> request.setAttribute(ORG_CONTEXT,
                    decider.org(access, accountId(), pathVariable(request, AccessDeclarations.ORG_ID)));
            case TEAM -> {
                request.setAttribute(VISITED_AT, clock.instant());
                request.setAttribute(TEAM_CONTEXT,
                        decider.team(access, accountId(), pathVariable(request, AccessDeclarations.TEAM_ID)));
            }
            case NONE -> {
                if (access.value() == AccessLevel.OPERATOR && !operators.contains(accountId())) {
                    throw AccessDecider.hidden();
                }
            }
        }
    }

    private static UUID accountId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof UUID accountId)) {
            throw new ReberuException(ErrorCode.UNAUTHENTICATED);
        }
        return accountId;
    }

    @SuppressWarnings("unchecked")
    private static String pathVariable(HttpServletRequest request, String name) {
        Object variables = request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE);
        return variables instanceof Map<?, ?> map ? ((Map<String, String>) map).get(name) : null;
    }

}
