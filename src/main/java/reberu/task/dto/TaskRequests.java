package reberu.task.dto;

import jakarta.validation.constraints.NotNull;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import reberu.task.TaskPriority;
import reberu.task.TaskState;
import reberu.task.service.TaskService.FieldInput;
import reberu.task.service.TaskService.ItemInput;
import reberu.task.service.TaskService.TaskInput;

public final class TaskRequests {

    private TaskRequests() {
    }

    public record Create(
            String title,
            String description,
            UUID projectId,
            UUID assigneeId,
            TaskPriority priority,
            LocalDate startDate,
            LocalDate dueDate,
            List<Item> items,
            List<UUID> labelIds,
            List<FieldValue> fields,
            Boolean important,
            Boolean inReport) {

        public TaskInput toInput() {
            return input(title, description, projectId, assigneeId, priority, startDate, dueDate, items, labelIds,
                    fields, important, inReport);
        }

    }

    public record Update(
            @NotNull Integer version,
            String title,
            String description,
            UUID projectId,
            UUID assigneeId,
            TaskPriority priority,
            LocalDate startDate,
            LocalDate dueDate,
            List<Item> items,
            List<UUID> labelIds,
            List<FieldValue> fields,
            Boolean important,
            Boolean inReport) {

        public TaskInput toInput() {
            return input(title, description, projectId, assigneeId, priority, startDate, dueDate, items, labelIds,
                    fields, important, inReport);
        }

    }

    public record ChangeState(@NotNull TaskState state) {
    }

    public record Item(String content, Integer effortMinutes, Boolean done) {
    }

    public record FieldValue(UUID fieldId, String value) {
    }

    public record Created(UUID taskId) {
    }

    private static TaskInput input(String title, String description, UUID projectId, UUID assigneeId,
            TaskPriority priority, LocalDate startDate, LocalDate dueDate, List<Item> items, List<UUID> labelIds,
            List<FieldValue> fields, Boolean important, Boolean inReport) {
        return new TaskInput(title, description, projectId, assigneeId, priority, startDate, dueDate,
                items == null ? null : items.stream()
                        .map(item -> item == null ? null : new ItemInput(item.content(), item.effortMinutes(),
                                item.done()))
                        .toList(),
                labelIds,
                fields == null ? null : fields.stream()
                        .map(field -> field == null ? null : new FieldInput(field.fieldId(), field.value()))
                        .toList(),
                important, inReport);
    }

}
