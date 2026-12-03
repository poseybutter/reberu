package reberu.project.controller;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reberu.core.access.Access;
import reberu.core.access.AccessLevel;
import reberu.core.access.TeamContext;
import reberu.core.support.CursorPage;
import reberu.core.support.IdempotentRequest;
import reberu.core.support.IdempotentRequests;
import reberu.project.Projects.State;
import reberu.project.dto.ProjectRequests;
import reberu.project.service.ProjectService;
import reberu.project.service.ProjectService.ProjectSummary;
import reberu.project.service.ProjectService.ProjectView;

@Validated
@RestController
@RequestMapping("/api/teams/{teamId}/projects")
class ProjectController {

    private final ProjectService projects;
    private final IdempotentRequests idempotentRequests;

    ProjectController(ProjectService projects, IdempotentRequests idempotentRequests) {
        this.projects = projects;
        this.idempotentRequests = idempotentRequests;
    }

    @GetMapping
    @Access(AccessLevel.TEAM_VIEWER)
    CursorPage<ProjectSummary> list(TeamContext team, @RequestParam(required = false) State state,
            @RequestParam(required = false) String q, @RequestParam(defaultValue = "false") boolean mine,
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "" + ProjectService.DEFAULT_LIMIT) @Min(1)
            @Max(ProjectService.MAX_LIMIT) int limit) {
        return projects.list(team.teamId(), team.accountId(), state, q, mine, cursor, limit);
    }

    @GetMapping("/{projectId}")
    @Access(AccessLevel.TEAM_VIEWER)
    ProjectView get(TeamContext team, @PathVariable UUID projectId) {
        return projects.get(team.teamId(), projectId);
    }

    @PostMapping
    @Access(value = AccessLevel.TEAM_ADMIN, write = true)
    ResponseEntity<String> create(TeamContext team,
            @RequestHeader(name = IdempotentRequest.HEADER, required = false) String key,
            @Valid @RequestBody ProjectRequests.Create body, HttpServletRequest request) {
        IdempotentRequest idempotent = IdempotentRequest.of(team.accountId(), key, request, body);
        return idempotentRequests.execute(idempotent, () -> ResponseEntity.status(HttpStatus.CREATED)
                .body(new ProjectRequests.Created(projects.create(team.orgId(), team.teamId(), team.accountId(),
                        body.toInput()))));
    }

    @PatchMapping("/{projectId}")
    @Access(value = AccessLevel.TEAM_ADMIN, write = true)
    ProjectView update(TeamContext team, @PathVariable UUID projectId,
            @Valid @RequestBody ProjectRequests.Update body) {
        return projects.update(team.orgId(), team.teamId(), projectId, team.accountId(), body.version(),
                body.toInput());
    }

    @PostMapping("/{projectId}/archive")
    @Access(value = AccessLevel.TEAM_ADMIN, write = true)
    ResponseEntity<Void> archive(TeamContext team, @PathVariable UUID projectId) {
        projects.archive(team.orgId(), team.teamId(), projectId, team.accountId());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{projectId}/restore")
    @Access(value = AccessLevel.TEAM_ADMIN, write = true)
    ResponseEntity<Void> restore(TeamContext team, @PathVariable UUID projectId) {
        projects.restore(team.orgId(), team.teamId(), projectId, team.accountId());
        return ResponseEntity.noContent().build();
    }

}
