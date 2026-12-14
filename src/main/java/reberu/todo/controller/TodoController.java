package reberu.todo.controller;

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
import reberu.todo.dto.TodoRequests;
import reberu.todo.service.TodoService;
import reberu.todo.service.TodoService.DayView;
import reberu.todo.service.TodoService.TodoView;

@Validated
@RestController
@RequestMapping("/api/teams/{teamId}/todos")
class TodoController {

    private final TodoService todos;
    private final IdempotentRequests idempotentRequests;

    TodoController(TodoService todos, IdempotentRequests idempotentRequests) {
        this.todos = todos;
        this.idempotentRequests = idempotentRequests;
    }

    @GetMapping
    @Access(AccessLevel.TEAM_MEMBERSHIP)
    DayView day(TeamContext team, @RequestParam(required = false) @DateTimeFormat(iso = ISO.DATE) LocalDate day) {
        return todos.day(team, day);
    }

    @GetMapping("/overdue")
    @Access(AccessLevel.TEAM_MEMBERSHIP)
    CursorPage<TodoView> overdue(TeamContext team, @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "" + TodoService.DEFAULT_LIMIT) @Min(1) @Max(TodoService.MAX_LIMIT)
            int limit) {
        return todos.overdue(team, cursor, limit);
    }

    @PostMapping
    @Access(value = AccessLevel.TEAM_MEMBERSHIP, write = true)
    ResponseEntity<String> create(TeamContext team,
            @RequestHeader(name = IdempotentRequest.HEADER, required = false) String key,
            @Valid @RequestBody TodoRequests.Create body, HttpServletRequest request) {
        IdempotentRequest idempotent = IdempotentRequest.of(team.accountId(), key, request, body);
        return idempotentRequests.execute(idempotent, () -> ResponseEntity.status(HttpStatus.CREATED)
                .body(new TodoRequests.Created(todos.create(team, body.day(), body.content()))));
    }

    @PatchMapping("/{todoId}")
    @Access(value = AccessLevel.TEAM_MEMBERSHIP, write = true)
    TodoView update(TeamContext team, @PathVariable UUID todoId, @Valid @RequestBody TodoRequests.Update body) {
        return todos.update(team, todoId, body.version(), body.content());
    }

    @PutMapping("/{todoId}/done")
    @Access(value = AccessLevel.TEAM_MEMBERSHIP, write = true)
    TodoView setDone(TeamContext team, @PathVariable UUID todoId, @Valid @RequestBody TodoRequests.SetDone body) {
        return todos.setDone(team, todoId, body.done());
    }

    @PutMapping("/order")
    @Access(value = AccessLevel.TEAM_MEMBERSHIP, write = true)
    DayView reorder(TeamContext team, @Valid @RequestBody TodoRequests.Reorder body) {
        return todos.reorder(team, body.day(), body.todoIds());
    }

    @PostMapping("/{todoId}/move-to-today")
    @Access(value = AccessLevel.TEAM_MEMBERSHIP, write = true)
    TodoView moveToToday(TeamContext team, @PathVariable UUID todoId) {
        return todos.moveToToday(team, todoId);
    }

    @DeleteMapping("/{todoId}")
    @Access(value = AccessLevel.TEAM_MEMBERSHIP, write = true)
    ResponseEntity<Void> delete(TeamContext team, @PathVariable UUID todoId) {
        todos.delete(team, todoId);
        return ResponseEntity.noContent().build();
    }

}
