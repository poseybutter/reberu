package reberu.task.controller;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.format.annotation.DateTimeFormat.ISO;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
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
import reberu.task.TaskPriority;
import reberu.task.TaskState;
import reberu.task.dto.TaskRequests;
import reberu.task.service.TaskService;
import reberu.task.service.TaskService.Filter;
import reberu.task.service.TaskService.TaskSummary;
import reberu.task.service.TaskService.TaskView;

@Validated
@RestController
@RequestMapping("/api/teams/{teamId}/tasks")
class TaskController {

    private final TaskService tasks;
    private final IdempotentRequests idempotentRequests;

    TaskController(TaskService tasks, IdempotentRequests idempotentRequests) {
        this.tasks = tasks;
        this.idempotentRequests = idempotentRequests;
    }

    @GetMapping
    @Access(AccessLevel.TEAM_VIEWER)
    CursorPage<TaskSummary> list(TeamContext team, @RequestParam(required = false) TaskState state,
            @RequestParam(required = false) UUID assigneeId, @RequestParam(required = false) UUID projectId,
            @RequestParam(required = false) TaskPriority priority, @RequestParam(defaultValue = "false") boolean mine,
            @RequestParam(required = false) @DateTimeFormat(iso = ISO.DATE) LocalDate dueFrom,
            @RequestParam(required = false) @DateTimeFormat(iso = ISO.DATE) LocalDate dueTo,
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "" + TaskService.DEFAULT_LIMIT) @Min(1) @Max(TaskService.MAX_LIMIT)
            int limit) {
        return tasks.list(team.teamId(), team.accountId(), new Filter(state, assigneeId, projectId, priority, mine,
                dueFrom, dueTo), cursor, limit);
    }

    @GetMapping("/{taskId}")
    @Access(AccessLevel.TEAM_VIEWER)
    TaskView get(TeamContext team, @PathVariable UUID taskId) {
        return tasks.get(team.teamId(), taskId);
    }

    @PostMapping
    @Access(value = AccessLevel.TEAM_MEMBER, write = true)
    ResponseEntity<String> create(TeamContext team,
            @RequestHeader(name = IdempotentRequest.HEADER, required = false) String key,
            @Valid @RequestBody TaskRequests.Create body, HttpServletRequest request) {
        IdempotentRequest idempotent = IdempotentRequest.of(team.accountId(), key, request, body);
        return idempotentRequests.execute(idempotent, () -> ResponseEntity.status(HttpStatus.CREATED)
                .body(new TaskRequests.Created(tasks.create(team, body.toInput()))));
    }

    @PatchMapping("/{taskId}")
    @Access(value = AccessLevel.TEAM_MEMBER, write = true)
    TaskView update(TeamContext team, @PathVariable UUID taskId, @Valid @RequestBody TaskRequests.Update body) {
        return tasks.update(team, taskId, body.version(), body.toInput());
    }

    @PutMapping("/{taskId}/state")
    @Access(value = AccessLevel.TEAM_MEMBER, write = true)
    TaskView changeState(TeamContext team, @PathVariable UUID taskId,
            @Valid @RequestBody TaskRequests.ChangeState body) {
        return tasks.changeState(team, taskId, body.state());
    }

    @DeleteMapping("/{taskId}")
    @Access(value = AccessLevel.TEAM_MEMBER, write = true)
    ResponseEntity<Void> delete(TeamContext team, @PathVariable UUID taskId) {
        tasks.delete(team, taskId);
        return ResponseEntity.noContent().build();
    }

}
